//! storage_engine: Rust core of the localStorage Android client.
//! Exposed to Kotlin through UniFFI (proc-macro flavour, no UDL).

mod dates;
mod db;
mod error;
mod net;
mod scan;
mod sync;

pub use error::EngineError;
pub use net::Route;
pub use scan::ScanResult;
pub use sync::{Conditions, Phase};

use db::Db;
use error::Res;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex, RwLock};

uniffi::setup_scaffolding!();

#[derive(Clone, Debug, uniffi::Record)]
pub struct Config {
    pub db_path: String,
    pub lan_url: String,
    pub remote_url: String,
    pub api_key: String,
    pub login_code: String,
    /// Server folder that mirrors device storage, e.g. "Photos and Videos".
    pub remote_root: String,
    /// Device storage root, e.g. "/storage/emulated/0".
    pub storage_root: String,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug, uniffi::Enum)]
pub enum SyncState {
    Pending,
    Synced,
    Failed,
    Excluded,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct MediaItem {
    pub id: i64,
    /// Absolute device path (where it lives, or would live if restored).
    pub local_path: String,
    pub remote_path: String,
    pub is_video: bool,
    pub taken_ms: i64,
    pub size: i64,
    pub on_device: bool,
    pub state: SyncState,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct Section {
    pub day: i64,
    pub label: String,
    pub count: u32,
    /// Index of this section's first item in the global newest-first ordering.
    pub start: u32,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct SyncStatus {
    pub phase: Phase,
    pub waiting_reason: String,
    pub pending: u32,
    pub synced: u32,
    pub failed: u32,
    pub total_local: u32,
    pub excluded: u32,
    pub current_path: String,
    pub current_done: u64,
    pub current_total: u64,
    pub route: Route,
    pub last_error: String,
    pub version: u64,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct RemoteAuth {
    pub base_url: String,
    pub bearer: String,
}

pub struct Shared {
    pub db: Mutex<Db>,
    pub net: net::Net,
    pub cfg: RwLock<Config>,
    pub cond: Mutex<Conditions>,
    pub status: Mutex<sync::StatusInner>,
    pub version: AtomicU64,
    pub wake: Mutex<bool>,
    pub cv: Condvar,
    pub running: AtomicBool,
    pub force_reconcile: AtomicBool,
    pub tz: AtomicI32,
    pub worker: Mutex<Option<std::thread::JoinHandle<()>>>,
    pub excluded: RwLock<Vec<String>>,
}

impl Shared {
    pub fn bump(&self) {
        self.version.fetch_add(1, Ordering::SeqCst);
    }
    fn wake_worker(&self) {
        *self.wake.lock().unwrap() = true;
        self.cv.notify_all();
    }
}

fn net_cfg(c: &Config) -> net::NetCfg {
    net::NetCfg { lan_url: c.lan_url.clone(), remote_url: c.remote_url.clone(), api_key: c.api_key.clone(), login_code: c.login_code.clone() }
}

#[derive(uniffi::Object)]
pub struct Engine {
    sh: Arc<Shared>,
}

#[uniffi::export]
impl Engine {
    #[uniffi::constructor]
    pub fn new(config: Config) -> Res<Arc<Engine>> {
        let db = Db::open(&config.db_path)?;
        let sh = Arc::new(Shared {
            db: Mutex::new(db),
            net: net::Net::new(net_cfg(&config)),
            cfg: RwLock::new(config),
            cond: Mutex::new(Conditions::default()),
            status: Mutex::new(sync::StatusInner::default()),
            version: AtomicU64::new(1),
            wake: Mutex::new(false),
            cv: Condvar::new(),
            running: AtomicBool::new(false),
            force_reconcile: AtomicBool::new(true),
            tz: AtomicI32::new(0),
            worker: Mutex::new(None),
            excluded: RwLock::new(Vec::new()),
        });
        Ok(Arc::new(Engine { sh }))
    }

    /// Credentials/URLs changed in Settings.
    pub fn update_config(&self, config: Config) {
        *self.sh.cfg.write().unwrap() = config.clone();
        self.sh.net.set_cfg(net_cfg(&config));
        self.sh.force_reconcile.store(true, Ordering::SeqCst);
        self.sh.wake_worker();
    }

    /// Local timezone offset in minutes east of UTC (IST = 330). Call on start and when it changes.
    pub fn set_timezone(&self, offset_minutes: i32) {
        self.sh.tz.store(offset_minutes, Ordering::SeqCst);
    }

    pub fn set_excluded_folders(&self, folders: Vec<String>) {
        *self.sh.excluded.write().unwrap() = folders;
    }

    /// Incremental scan of the given device folders (blocking; call off the main thread).
    pub fn scan(&self, roots: Vec<String>) -> Res<ScanResult> {
        let cfg = self.sh.cfg.read().unwrap().clone();
        let excl = self.sh.excluded.read().unwrap().clone();
        let r = scan::scan(&self.sh.db, &roots, &cfg.storage_root, &cfg.remote_root, &excl, self.sh.tz.load(Ordering::SeqCst))?;
        if r.added + r.changed + r.removed > 0 {
            self.sh.bump();
            self.sh.wake_worker();
        }
        Ok(r)
    }

    /// Pull the server listing now (manual refresh). Returns how many items were newly marked as backed up.
    pub fn reconcile_now(&self) -> Res<u32> {
        sync::do_reconcile(&self.sh)
    }

    // ---- timeline ---------------------------------------------------------------------

    pub fn item_count(&self) -> Res<u32> {
        self.sh.db.lock().unwrap().count()
    }

    pub fn sections(&self, now_ms: i64) -> Res<Vec<Section>> {
        let off = self.sh.tz.load(Ordering::SeqCst);
        let today = (now_ms + off as i64 * 60_000).div_euclid(dates::DAY_MS);
        let counts = self.sh.db.lock().unwrap().day_counts(off)?;
        let mut start = 0u32;
        Ok(counts
            .into_iter()
            .map(|(day, count)| {
                let s = Section { day, label: dates::day_label(day, today), count, start };
                start += count;
                s
            })
            .collect())
    }

    pub fn page(&self, start: u32, count: u32) -> Res<Vec<MediaItem>> {
        let rows = self.sh.db.lock().unwrap().page(start, count)?;
        Ok(rows.into_iter().map(to_item).collect())
    }

    // ---- sync -------------------------------------------------------------------------

    pub fn set_conditions(&self, c: Conditions) {
        *self.sh.cond.lock().unwrap() = c;
        self.sh.wake_worker();
    }

    pub fn start_sync(&self) {
        let mut w = self.sh.worker.lock().unwrap();
        if w.is_some() && self.sh.running.load(Ordering::SeqCst) {
            return;
        }
        self.sh.running.store(true, Ordering::SeqCst);
        let sh = self.sh.clone();
        *w = Some(std::thread::Builder::new().name("sync".into()).spawn(move || sync::run(sh)).expect("spawn"));
    }

    pub fn stop_sync(&self) {
        self.sh.running.store(false, Ordering::SeqCst);
        self.sh.wake_worker();
        if let Some(h) = self.sh.worker.lock().unwrap().take() {
            let _ = h.join();
        }
    }

    /// Retry failures immediately and re-check the server.
    pub fn sync_now(&self) {
        let _ = self.sh.db.lock().unwrap().retry_failed_now();
        self.sh.force_reconcile.store(true, Ordering::SeqCst);
        self.sh.net.invalidate();
        self.sh.wake_worker();
    }

    /// Cheap enough to poll every few hundred ms while the UI is visible.
    pub fn status(&self) -> SyncStatus {
        let (pending, synced, failed, total_local, excluded) = self.sh.db.lock().unwrap().counts().unwrap_or_default();
        let s = self.sh.status.lock().unwrap();
        SyncStatus {
            phase: s.phase,
            waiting_reason: s.waiting.clone(),
            pending,
            synced,
            failed,
            total_local,
            excluded,
            current_path: s.current.clone(),
            current_done: s.done,
            current_total: s.total,
            route: s.route,
            last_error: s.last_error.clone(),
            version: self.sh.version.load(Ordering::SeqCst),
        }
    }

    /// Bumps whenever the index changes; lets the UI refresh only when something actually changed.
    pub fn version(&self) -> u64 {
        self.sh.version.load(Ordering::SeqCst)
    }

    // ---- remote helpers ----------------------------------------------------------------

    /// Base URL (LAN if reachable) + bearer for image loaders fetching /thumb and /download.
    pub fn remote_auth(&self) -> Res<RemoteAuth> {
        let (_, base_url, bearer) = self.sh.net.session()?;
        Ok(RemoteAuth { base_url, bearer })
    }

    /// Download a cloud-only item back to its original location on the device.
    pub fn restore_item(&self, id: i64) -> Res<String> {
        let row = self.sh.db.lock().unwrap().by_id(id)?.ok_or(EngineError::Io { msg: "no such item".into() })?;
        self.sh.net.download(&row.remote, &row.path, row.mtime)?;
        let mtime = std::fs::metadata(&row.path)
            .ok()
            .and_then(|m| m.modified().ok())
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as i64)
            .unwrap_or(row.mtime);
        self.sh.db.lock().unwrap().set_local(id, true, mtime)?;
        self.sh.bump();
        Ok(row.path)
    }

    /// "Delete from cloud" while keeping the phone copy: stop these from being uploaded again.
    pub fn hold_off_cloud(&self, local_paths: Vec<String>) -> Res<()> {
        self.sh.db.lock().unwrap().set_state_by_path(&local_paths, None, db::HELD)?;
        self.sh.bump();
        Ok(())
    }

    /// "Back up now" on items previously removed from the cloud.
    pub fn allow_upload(&self, local_paths: Vec<String>) -> Res<()> {
        self.sh.db.lock().unwrap().set_state_by_path(&local_paths, Some(db::HELD), db::PENDING)?;
        self.sh.bump();
        self.sh.wake_worker();
        Ok(())
    }

    /// Drop rows after the UI deleted the files (device and/or server).
    pub fn forget(&self, local_paths: Vec<String>) -> Res<()> {
        self.sh.db.lock().unwrap().forget_paths(&local_paths)?;
        self.sh.bump();
        Ok(())
    }
}

fn to_item(r: db::Row) -> MediaItem {
    MediaItem {
        id: r.id,
        local_path: r.path,
        remote_path: r.remote,
        is_video: r.is_video,
        taken_ms: r.taken,
        size: r.size,
        on_device: r.local,
        state: match r.state {
            db::SYNCED => SyncState::Synced,
            db::FAILED => SyncState::Failed,
            db::EXCLUDED | db::HELD => SyncState::Excluded,
            _ => SyncState::Pending,
        },
    }
}

#[cfg(test)]
mod tests;
