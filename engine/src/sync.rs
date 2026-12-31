//! Background sync worker: reconcile -> upload queue (newest first) with back-off,
//! pausing instantly when network conditions stop matching the user's policy.

use crate::error::EngineError;
use crate::net::Route;
use crate::{scan, Shared};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

#[derive(Clone, Copy, PartialEq, Eq, Debug, uniffi::Enum)]
pub enum Phase {
    Stopped,
    Idle,
    Syncing,
    Reconciling,
    Waiting,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct Conditions {
    pub paused: bool,
    pub online: bool,
    pub on_wifi: bool,
    pub allow_wifi: bool,
    pub allow_cellular: bool,
}

impl Default for Conditions {
    fn default() -> Self {
        Conditions { paused: false, online: true, on_wifi: true, allow_wifi: true, allow_cellular: true }
    }
}

pub struct StatusInner {
    pub phase: Phase,
    pub waiting: String,
    pub current: String,
    pub done: u64,
    pub total: u64,
    pub route: Route,
    pub last_error: String,
    pub last_reconcile: Option<Instant>,
}

impl Default for StatusInner {
    fn default() -> Self {
        StatusInner {
            phase: Phase::Stopped,
            waiting: String::new(),
            current: String::new(),
            done: 0,
            total: 0,
            route: Route::Offline,
            last_error: String::new(),
            last_reconcile: None,
        }
    }
}

pub fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0)
}

pub fn blocked(c: &Conditions) -> Option<&'static str> {
    if c.paused {
        Some("Backup paused")
    } else if !c.online {
        Some("Waiting for network")
    } else if c.on_wifi && !c.allow_wifi {
        Some("Waiting for mobile data")
    } else if !c.on_wifi && !c.allow_cellular {
        Some("Waiting for Wi-Fi")
    } else {
        None
    }
}

fn set_phase(sh: &Shared, p: Phase, waiting: &str) {
    let mut s = sh.status.lock().unwrap();
    s.phase = p;
    s.waiting = waiting.to_string();
    if p != Phase::Syncing {
        s.current.clear();
        s.done = 0;
        s.total = 0;
    }
}

fn sleep_or_wake(sh: &Shared, d: Duration) {
    let mut flag = sh.wake.lock().unwrap();
    if !*flag && sh.running.load(Ordering::SeqCst) {
        flag = sh.cv.wait_timeout(flag, d).unwrap().0;
    }
    *flag = false;
}

pub fn do_reconcile(sh: &Shared) -> Result<u32, EngineError> {
    let cfg = sh.cfg.read().unwrap().clone();
    let tree = sh.net.list_tree(&cfg.remote_root)?;
    let marked = scan::reconcile(&sh.db, &tree, &cfg.storage_root, &cfg.remote_root, sh.tz.load(Ordering::SeqCst))?;
    sh.status.lock().unwrap().last_reconcile = Some(Instant::now());
    sh.bump();
    Ok(marked)
}

pub fn run(sh: Arc<Shared>) {
    while sh.running.load(Ordering::SeqCst) {
        if catch_unwind(AssertUnwindSafe(|| cycle(&sh))).is_err() {
            sh.status.lock().unwrap().last_error = "internal error (recovered)".into();
            sleep_or_wake(&sh, Duration::from_secs(30));
        }
    }
    set_phase(&sh, Phase::Stopped, "");
    sh.bump();
}

fn cycle(sh: &Arc<Shared>) {
    let cond = sh.cond.lock().unwrap().clone();
    if let Some(why) = blocked(&cond) {
        set_phase(sh, Phase::Waiting, why);
        sleep_or_wake(sh, Duration::from_secs(60));
        return;
    }

    let due = {
        let s = sh.status.lock().unwrap();
        sh.force_reconcile.load(Ordering::SeqCst)
            || s.last_reconcile.map(|t| t.elapsed() > Duration::from_secs(600)).unwrap_or(true)
    };
    if due {
        set_phase(sh, Phase::Reconciling, "");
        match do_reconcile(sh) {
            Ok(_) => {
                sh.force_reconcile.store(false, Ordering::SeqCst);
                sh.status.lock().unwrap().last_error.clear();
            }
            Err(e) => {
                fail_wait(sh, &e);
                return;
            }
        }
    }
    {
        let (r, _) = sh.net.route();
        sh.status.lock().unwrap().route = r;
    }

    let now = now_ms();
    let next = match sh.db.lock().unwrap().next_pending(now) {
        Ok(n) => n,
        Err(e) => {
            sh.status.lock().unwrap().last_error = e.to_string();
            sleep_or_wake(sh, Duration::from_secs(30));
            return;
        }
    };
    let Some(row) = next else {
        set_phase(sh, Phase::Idle, "");
        let wait = sh
            .db
            .lock()
            .unwrap()
            .soonest_retry()
            .ok()
            .flatten()
            .map(|t| ((t - now).max(1000) as u64).min(60_000))
            .unwrap_or(60_000);
        sleep_or_wake(sh, Duration::from_millis(wait));
        return;
    };

    if !std::path::Path::new(&row.path).exists() {
        let _ = sh.db.lock().unwrap().forget_paths(&[row.path.clone()]);
        sh.bump();
        return;
    }

    {
        let mut s = sh.status.lock().unwrap();
        s.phase = Phase::Syncing;
        s.waiting.clear();
        s.current = row.path.clone();
        s.done = 0;
        s.total = row.size.max(0) as u64;
    }
    let chunk = if cond.on_wifi { 4 << 20 } else { 1 << 20 };
    let sh2 = sh.clone();
    let mut progress = move |d: u64, t: u64| {
        let mut s = sh2.status.lock().unwrap();
        s.done = d;
        s.total = t;
    };
    let sh3 = sh.clone();
    let keep_going = move || sh3.running.load(Ordering::SeqCst) && blocked(&sh3.cond.lock().unwrap()).is_none();

    match sh.net.upload(&row.remote, &row.path, row.mtime, chunk, &mut progress, &keep_going) {
        Ok(true) => {
            let _ = sh.db.lock().unwrap().mark_synced(row.id);
            sh.status.lock().unwrap().last_error.clear();
            sh.bump();
        }
        Ok(false) => {} // paused mid-file; session stays resumable on the server
        Err(EngineError::Io { msg }) => {
            sh.status.lock().unwrap().last_error = msg;
            let _ = sh.db.lock().unwrap().mark_failed(row.id, now_ms());
            sh.bump();
        }
        Err(EngineError::Net { msg }) => {
            sh.net.invalidate();
            sh.status.lock().unwrap().last_error = msg;
            let _ = sh.db.lock().unwrap().mark_failed(row.id, now_ms());
            sh.bump();
            sleep_or_wake(sh, Duration::from_secs(5));
        }
        Err(e) => fail_wait(sh, &e),
    }
}

fn fail_wait(sh: &Shared, e: &EngineError) {
    let (why, secs) = match e {
        EngineError::Auth => ("Sign-in failed - check credentials", 120),
        EngineError::Offline => ("Server unreachable", 30),
        _ => ("Server error", 30),
    };
    {
        let mut s = sh.status.lock().unwrap();
        s.last_error = e.to_string();
        s.route = if matches!(e, EngineError::Offline) { Route::Offline } else { s.route };
    }
    sh.net.invalidate();
    set_phase(sh, Phase::Waiting, why);
    sh.bump();
    sleep_or_wake(sh, Duration::from_secs(secs));
}
