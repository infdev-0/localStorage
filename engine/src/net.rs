//! HTTP side: route probing (LAN first, then internet), login/token cache,
//! resumable chunked upload, resumable download, flat remote listing.

use crate::error::{EngineError, Res};
use crate::scan::RemoteFile;
use std::io::{Read, Seek, SeekFrom, Write};
use std::sync::Mutex;
use std::time::{Duration, Instant};

#[derive(Clone, Debug, Default)]
pub struct NetCfg {
    pub lan_url: String,
    pub remote_url: String,
    pub api_key: String,
    pub login_code: String,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug, uniffi::Enum)]
pub enum Route {
    Lan,
    Internet,
    Offline,
}

pub struct Net {
    cfg: Mutex<NetCfg>,
    route: Mutex<Option<(Route, String, Instant)>>,
    token: Mutex<Option<(String, Instant)>>,
}

fn agent(secs: u64) -> ureq::Agent {
    ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_secs(secs)))
        .http_status_as_error(false)
        .build()
        .into()
}

fn agent_ms(ms: u64) -> ureq::Agent {
    ureq::Agent::config_builder()
        .timeout_global(Some(Duration::from_millis(ms)))
        .http_status_as_error(false)
        .build()
        .into()
}

fn trim(u: &str) -> String {
    u.trim().trim_end_matches('/').to_string()
}

impl Net {
    pub fn new(cfg: NetCfg) -> Net {
        static TLS_INIT: std::sync::Once = std::sync::Once::new();
        TLS_INIT.call_once(|| {
            let _ = rustls::crypto::ring::default_provider().install_default();
        });
        Net { cfg: Mutex::new(cfg), route: Mutex::new(None), token: Mutex::new(None) }
    }

    pub fn set_cfg(&self, cfg: NetCfg) {
        *self.cfg.lock().unwrap() = cfg;
        self.invalidate();
        *self.token.lock().unwrap() = None;
    }

    pub fn invalidate(&self) {
        *self.route.lock().unwrap() = None;
    }

    fn healthy(url: &str, ms: u64) -> bool {
        if url.is_empty() {
            return false;
        }
        matches!(agent_ms(ms).get(&format!("{}/health", trim(url))).call(), Ok(r) if r.status().as_u16() == 200)
    }

    /// LAN probe 1.5 s, then internet probe 4 s. Result cached for 20 s.
    pub fn route(&self) -> (Route, String) {
        if let Some((r, u, at)) = self.route.lock().unwrap().as_ref() {
            if at.elapsed() < Duration::from_secs(20) && *r != Route::Offline {
                return (*r, u.clone());
            }
        }
        let cfg = self.cfg.lock().unwrap().clone();
        let found = if Self::healthy(&cfg.lan_url, 1500) {
            (Route::Lan, trim(&cfg.lan_url))
        } else if Self::healthy(&cfg.remote_url, 4000) {
            (Route::Internet, trim(&cfg.remote_url))
        } else {
            (Route::Offline, String::new())
        };
        *self.route.lock().unwrap() = Some((found.0, found.1.clone(), Instant::now()));
        found
    }

    fn login(&self, base: &str) -> Res<String> {
        let cfg = self.cfg.lock().unwrap().clone();
        let body = serde_json::json!({"api_key": cfg.api_key, "login_code": cfg.login_code});
        let mut resp = agent(10).post(&format!("{base}/login")).send_json(&body)?;
        match resp.status().as_u16() {
            200 => {
                let v: serde_json::Value = resp.body_mut().read_json()?;
                let t = v["access_token"].as_str().ok_or(EngineError::Auth)?.to_string();
                *self.token.lock().unwrap() = Some((t.clone(), Instant::now()));
                Ok(t)
            }
            401 | 403 | 429 => Err(EngineError::Auth),
            s => Err(EngineError::Net { msg: format!("login status {s}") }),
        }
    }

    pub fn bearer(&self, base: &str) -> Res<String> {
        if let Some((t, at)) = self.token.lock().unwrap().as_ref() {
            if at.elapsed() < Duration::from_secs(50 * 60) {
                return Ok(format!("Bearer {t}"));
            }
        }
        Ok(format!("Bearer {}", self.login(base)?))
    }

    fn reauth(&self, base: &str) -> Res<String> {
        *self.token.lock().unwrap() = None;
        self.bearer(base)
    }

    /// (route, base url, bearer) or Offline.
    pub fn session(&self) -> Res<(Route, String, String)> {
        let (r, base) = self.route();
        if r == Route::Offline {
            return Err(EngineError::Offline);
        }
        let b = self.bearer(&base)?;
        Ok((r, base, b))
    }

    pub fn list_tree(&self, remote_root: &str) -> Res<Vec<RemoteFile>> {
        let (_, base, mut bearer) = self.session()?;
        for attempt in 0..2 {
            let mut resp = agent(60)
                .get(&format!("{base}/tree"))
                .query("path", remote_root)
                .header("Authorization", &bearer)
                .call()?;
            match resp.status().as_u16() {
                200 => {
                    let v: serde_json::Value = resp.body_mut().read_json()?;
                    let mut out = Vec::new();
                    for f in v["files"].as_array().cloned().unwrap_or_default() {
                        out.push(RemoteFile {
                            path: f["path"].as_str().unwrap_or_default().to_string(),
                            size: f["size"].as_i64().unwrap_or(0),
                            mtime_ms: (f["modified"].as_f64().unwrap_or(0.0) * 1000.0) as i64,
                        });
                    }
                    return Ok(out);
                }
                401 if attempt == 0 => bearer = self.reauth(&base)?,
                s => return Err(EngineError::Net { msg: format!("tree status {s}") }),
            }
        }
        Err(EngineError::Auth)
    }

    /// Resumable chunked upload. `progress(done,total)` is called after every chunk;
    /// `keep_going()` is checked between chunks (return false to pause, session stays resumable).
    pub fn upload(
        &self,
        remote_path: &str,
        local: &str,
        mtime_ms: i64,
        chunk: usize,
        progress: &mut dyn FnMut(u64, u64),
        keep_going: &dyn Fn() -> bool,
    ) -> Res<bool> {
        let (_, base, mut bearer) = self.session()?;
        let mut f = std::fs::File::open(local)?;
        let size = f.metadata()?.len();
        let ag = agent(120);

        let create = |bearer: &str| -> Res<serde_json::Value> {
            let body = serde_json::json!({"path": remote_path, "size": size, "mtime": mtime_ms as f64 / 1000.0});
            let mut r = ag.post(&format!("{base}/upload/session")).header("Authorization", bearer).send_json(&body)?;
            let s = r.status().as_u16();
            if s != 200 {
                return Err(if s == 401 { EngineError::Auth } else { EngineError::Net { msg: format!("session status {s}") } });
            }
            Ok(r.body_mut().read_json()?)
        };
        let sess = match create(&bearer) {
            Err(EngineError::Auth) => {
                bearer = self.reauth(&base)?;
                create(&bearer)?
            }
            other => other?,
        };
        let sid = sess["id"].as_str().unwrap_or_default().to_string();
        if sess["done"].as_bool().unwrap_or(false) {
            progress(size, size);
            return Ok(true);
        }
        let mut offset = sess["offset"].as_u64().unwrap_or(0);
        let mut buf = vec![0u8; chunk];
        let mut retries = 0;
        while offset < size {
            if !keep_going() {
                return Ok(false);
            }
            f.seek(SeekFrom::Start(offset))?;
            let want = ((size - offset) as usize).min(chunk);
            f.read_exact(&mut buf[..want])?;
            let mut r = ag
                .patch(&format!("{base}/upload/session/{sid}"))
                .query("offset", offset.to_string())
                .header("Authorization", &bearer)
                .send(&buf[..want])?;
            match r.status().as_u16() {
                200 => {
                    let v: serde_json::Value = r.body_mut().read_json()?;
                    offset = v["offset"].as_u64().unwrap_or(offset + want as u64);
                    retries = 0;
                    progress(offset.min(size), size);
                    if v["done"].as_bool().unwrap_or(false) {
                        return Ok(true);
                    }
                }
                409 => {
                    // Server is at a different offset (e.g. retried chunk) - resync.
                    let v: serde_json::Value = r.body_mut().read_json().unwrap_or_default();
                    offset = v["detail"]["offset"].as_u64().ok_or(EngineError::Net { msg: "409 without offset".into() })?;
                }
                401 if retries < 1 => {
                    bearer = self.reauth(&base)?;
                    retries += 1;
                }
                s => return Err(EngineError::Net { msg: format!("chunk status {s}") }),
            }
        }
        Ok(true)
    }

    /// Resumable download into `dest` (via dest.part + Range). Returns when complete.
    pub fn download(&self, remote_path: &str, dest: &str, mtime_ms: i64) -> Res<()> {
        let (_, base, mut bearer) = self.session()?;
        let part = format!("{dest}.part");
        if let Some(p) = std::path::Path::new(dest).parent() {
            std::fs::create_dir_all(p)?;
        }
        for attempt in 0..2 {
            let have = std::fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
            let mut req = agent(600).get(&format!("{base}/download")).query("path", remote_path).header("Authorization", &bearer);
            if have > 0 {
                req = req.header("Range", &format!("bytes={have}-"));
            }
            let resp = req.call()?;
            let s = resp.status().as_u16();
            match s {
                200 | 206 => {
                    let mut out = std::fs::OpenOptions::new().create(true).write(true).append(s == 206).truncate(s == 200).open(&part)?;
                    let mut rd = resp.into_body().into_reader();
                    std::io::copy(&mut rd, &mut out)?;
                    out.flush()?;
                    drop(out);
                    std::fs::rename(&part, dest)?;
                    if mtime_ms > 0 {
                        let t = std::time::UNIX_EPOCH + Duration::from_millis(mtime_ms as u64);
                        if let Ok(f) = std::fs::OpenOptions::new().write(true).open(dest) {
                            let _ = f.set_modified(t);
                        }
                    }
                    return Ok(());
                }
                416 => {
                    let _ = std::fs::remove_file(&part); // stale partial; start over
                }
                401 if attempt == 0 => bearer = self.reauth(&base)?,
                s => return Err(EngineError::Net { msg: format!("download status {s}") }),
            }
        }
        Err(EngineError::Net { msg: "download failed".into() })
    }
}
