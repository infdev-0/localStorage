//! Incremental local scan + server reconcile. Pure functions over `Db` so they are unit-testable.

use crate::dates;
use crate::db::{self, Db};
use crate::error::{EngineError, Res};
use rusqlite::params;
use std::collections::HashSet;
use std::path::Path;
use std::sync::Mutex;
use std::time::UNIX_EPOCH;

const IMAGE_EXT: &[&str] = &["jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng"];
const VIDEO_EXT: &[&str] = &["mp4", "mkv", "mov", "3gp", "webm", "avi"];

/// Some(false)=image, Some(true)=video, None=not media.
pub fn kind_of(name: &str) -> Option<bool> {
    let ext = name.rsplit_once('.')?.1.to_ascii_lowercase();
    if IMAGE_EXT.contains(&ext.as_str()) {
        Some(false)
    } else if VIDEO_EXT.contains(&ext.as_str()) {
        Some(true)
    } else {
        None
    }
}

#[derive(Default, Debug, uniffi::Record)]
pub struct ScanResult {
    pub added: u32,
    pub changed: u32,
    pub removed: u32,
}

struct Found {
    path: String,
    size: i64,
    mtime: i64,
    video: bool,
}

pub fn remote_path_for(local: &str, storage_root: &str, remote_root: &str) -> String {
    let rel = local.strip_prefix(storage_root).unwrap_or(local).trim_start_matches(['/', '\\']);
    format!("{remote_root}/{}", rel.replace('\\', "/"))
}

fn local_path_for(remote: &str, storage_root: &str, remote_root: &str) -> String {
    let rel = remote.strip_prefix(remote_root).unwrap_or(remote).trim_start_matches('/');
    format!("{}/{}", storage_root.trim_end_matches('/'), rel)
}

fn walk(root: &Path, out: &mut Vec<Found>) {
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let Ok(rd) = std::fs::read_dir(&dir) else { continue };
        for e in rd.flatten() {
            let name = e.file_name();
            let name = name.to_string_lossy();
            if name.starts_with('.') {
                continue; // .thumbnails, .trashed-*, hidden
            }
            let Ok(ft) = e.file_type() else { continue };
            if ft.is_dir() {
                stack.push(e.path());
            } else if ft.is_file() {
                if let Some(video) = kind_of(&name) {
                    if let Ok(md) = e.metadata() {
                        let mtime = md
                            .modified()
                            .ok()
                            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                            .map(|d| d.as_millis() as i64)
                            .unwrap_or(0);
                        out.push(Found { path: e.path().to_string_lossy().into_owned(), size: md.len() as i64, mtime, video });
                    }
                }
            }
        }
    }
}

fn taken_for(path: &str, mtime: i64, tz: i32) -> i64 {
    let name = path.rsplit(['/', '\\']).next().unwrap_or(path);
    dates::parse_name_date(name, tz)
        .or_else(|| {
            let l = name.to_ascii_lowercase();
            if l.ends_with(".jpg") || l.ends_with(".jpeg") { dates::exif_taken(Path::new(path), tz) } else { None }
        })
        .unwrap_or(mtime)
        .max(0)
}

pub fn scan(
    db: &Mutex<Db>,
    roots: &[String],
    storage_root: &str,
    remote_root: &str,
    excluded: &[String],
    tz: i32,
) -> Res<ScanResult> {
    let mut found = Vec::new();
    for r in roots {
        walk(Path::new(r), &mut found);
    }
    let existing = db.lock().unwrap().existing()?;
    let had_local = existing.values().any(|v| v.3);
    if found.is_empty() && had_local {
        // Permission lost / storage unmounted: never wipe the index on a failed walk.
        return Err(EngineError::Io { msg: "scan found no media; keeping index".into() });
    }
    let is_excl = |p: &str| excluded.iter().any(|f| p.starts_with(&format!("{}/", f.trim_end_matches('/'))));

    enum Op {
        Insert(Found, i64, i64),
        Update { id: i64, f: Found, taken: Option<i64>, state: i64 },
        State(i64, i64),
    }
    let mut ops = Vec::new();
    let mut res = ScanResult::default();
    let mut seen: HashSet<&str> = HashSet::with_capacity(found.len());

    for f in &found {
        seen.insert(f.path.as_str());
    }
    for f in found.iter() {
        let excl = is_excl(&f.path);
        match existing.get(&f.path) {
            Some(&(id, size, mtime, local, state)) => {
                if local && size == f.size && mtime == f.mtime {
                    if excl && (state == db::PENDING || state == db::FAILED) {
                        ops.push(Op::State(id, db::EXCLUDED));
                    } else if !excl && state == db::EXCLUDED {
                        ops.push(Op::State(id, db::PENDING));
                    }
                } else {
                    let same = size == f.size;
                    let new_state = if state == db::SYNCED && same { db::SYNCED } else if excl { db::EXCLUDED } else { db::PENDING };
                    let taken = if same { None } else { Some(taken_for(&f.path, f.mtime, tz)) };
                    res.changed += 1;
                    ops.push(Op::Update { id, f: Found { path: f.path.clone(), ..*f }, taken, state: new_state });
                }
            }
            None => {
                let taken = taken_for(&f.path, f.mtime, tz);
                res.added += 1;
                ops.push(Op::Insert(Found { path: f.path.clone(), ..*f }, taken, if excl { db::EXCLUDED } else { db::PENDING }));
            }
        }
    }
    // Rows that disappeared from the device.
    let mut gone_cloud = Vec::new();
    let mut gone_del = Vec::new();
    for (p, &(id, _, _, local, state)) in &existing {
        if local && !seen.contains(p.as_str()) {
            if state == db::SYNCED { gone_cloud.push(id) } else { gone_del.push(id) }
            res.removed += 1;
        }
    }

    for chunk in ops.chunks(500) {
        let mut g = db.lock().unwrap();
        let tx = g.conn.transaction()?;
        for op in chunk {
            match op {
                Op::Insert(f, taken, state) => {
                    tx.execute(
                        "INSERT OR REPLACE INTO media(path,remote,kind,size,mtime,taken,local,state) VALUES(?1,?2,?3,?4,?5,?6,1,?7)",
                        params![f.path, remote_path_for(&f.path, storage_root, remote_root), f.video as i64, f.size, f.mtime, taken, state],
                    )?;
                }
                Op::Update { id, f, taken, state } => {
                    tx.execute(
                        "UPDATE media SET size=?2,mtime=?3,local=1,state=?4,attempts=0,next_try=0,taken=COALESCE(?5,taken) WHERE id=?1",
                        params![id, f.size, f.mtime, state, taken],
                    )?;
                }
                Op::State(id, s) => {
                    tx.execute("UPDATE media SET state=?2 WHERE id=?1", params![id, s])?;
                }
            }
        }
        tx.commit()?;
    }
    if !gone_cloud.is_empty() || !gone_del.is_empty() {
        let mut g = db.lock().unwrap();
        let tx = g.conn.transaction()?;
        for id in gone_cloud {
            tx.execute("UPDATE media SET local=0 WHERE id=?1", [id])?;
        }
        for id in gone_del {
            tx.execute("DELETE FROM media WHERE id=?1", [id])?;
        }
        tx.commit()?;
    }
    Ok(res)
}

pub struct RemoteFile {
    pub path: String,
    pub size: i64,
    pub mtime_ms: i64,
}

/// One-shot reconcile against the server's flat listing. This is what makes reinstalling
/// the app safe: everything already on the server is marked synced without re-uploading,
/// and server-only files appear in the timeline as cloud-only items.
pub fn reconcile(db: &Mutex<Db>, remote: &[RemoteFile], storage_root: &str, remote_root: &str, tz: i32) -> Res<u32> {
    use std::collections::HashMap;
    let by_path: HashMap<&str, &RemoteFile> = remote.iter().map(|r| (r.path.as_str(), r)).collect();
    let mut g = db.lock().unwrap();
    let tx = g.conn.transaction()?;
    let mut known: HashSet<String> = HashSet::new();
    let mut marked = 0u32;
    {
        let mut st = tx.prepare("SELECT id,remote,size,local,state FROM media")?;
        let rows: Vec<(i64, String, i64, bool, i64)> = st
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get::<_, i64>(3)? == 1, r.get(4)?)))?
            .collect::<Result<_, _>>()?;
        drop(st);
        for (id, rem, size, local, state) in rows {
            match by_path.get(rem.as_str()) {
                Some(rf) => {
                    known.insert(rem);
                    if state != db::SYNCED && !(state == db::HELD && local) && (rf.size == size || !local) {
                        tx.execute("UPDATE media SET state=1,attempts=0,next_try=0 WHERE id=?1", [id])?;
                        marked += 1;
                    }
                }
                None => {
                    if !local {
                        tx.execute("DELETE FROM media WHERE id=?1", [id])?; // deleted on server and gone from device
                    } else if state == db::SYNCED {
                        // Removed from the server by someone else; upload it again.
                        tx.execute("UPDATE media SET state=0,attempts=0,next_try=0 WHERE id=?1", [id])?;
                    }
                }
            }
        }
    }
    for rf in remote {
        if known.contains(&rf.path) {
            continue;
        }
        let name = rf.path.rsplit('/').next().unwrap_or(&rf.path);
        let Some(video) = kind_of(name) else { continue };
        if name.starts_with('.') {
            continue;
        }
        let local = local_path_for(&rf.path, storage_root, remote_root);
        let taken = dates::parse_name_date(name, tz).unwrap_or(rf.mtime_ms).max(0);
        tx.execute(
            "INSERT OR IGNORE INTO media(path,remote,kind,size,mtime,taken,local,state) VALUES(?1,?2,?3,?4,?5,?6,0,1)",
            params![local, rf.path, video as i64, rf.size, rf.mtime_ms, taken],
        )?;
    }
    tx.commit()?;
    Ok(marked)
}
