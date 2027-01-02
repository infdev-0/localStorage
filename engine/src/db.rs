//! SQLite media index. One row per photo/video, local or cloud-only.

use crate::dates::DAY_MS;
use crate::error::Res;
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashMap;

pub const PENDING: i64 = 0;
pub const SYNCED: i64 = 1;
pub const FAILED: i64 = 2;
pub const EXCLUDED: i64 = 3;
/// Removed from the server on purpose while the phone copy stays: never upload it again unless asked.
pub const HELD: i64 = 4;

pub struct Db {
    pub conn: Connection,
}

#[derive(Clone, Debug)]
pub struct Row {
    pub id: i64,
    pub path: String,
    pub remote: String,
    pub is_video: bool,
    pub size: i64,
    pub mtime: i64,
    pub taken: i64,
    pub local: bool,
    pub state: i64,
    pub attempts: i64,
}

const COLS: &str = "id,path,remote,kind,size,mtime,taken,local,state,attempts";

fn row(r: &rusqlite::Row) -> rusqlite::Result<Row> {
    Ok(Row {
        id: r.get(0)?,
        path: r.get(1)?,
        remote: r.get(2)?,
        is_video: r.get::<_, i64>(3)? == 1,
        size: r.get(4)?,
        mtime: r.get(5)?,
        taken: r.get(6)?,
        local: r.get::<_, i64>(7)? == 1,
        state: r.get(8)?,
        attempts: r.get(9)?,
    })
}

impl Db {
    pub fn open(path: &str) -> Res<Db> {
        let conn = Connection::open(path)?;
        conn.execute_batch(
            "PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA temp_store=MEMORY;
             CREATE TABLE IF NOT EXISTS media(
               id INTEGER PRIMARY KEY,
               path TEXT UNIQUE NOT NULL,
               remote TEXT NOT NULL,
               kind INTEGER NOT NULL,
               size INTEGER NOT NULL,
               mtime INTEGER NOT NULL,
               taken INTEGER NOT NULL,
               local INTEGER NOT NULL,
               state INTEGER NOT NULL,
               attempts INTEGER NOT NULL DEFAULT 0,
               next_try INTEGER NOT NULL DEFAULT 0);
             CREATE INDEX IF NOT EXISTS media_taken ON media(taken DESC, id DESC);
             CREATE INDEX IF NOT EXISTS media_queue ON media(state, local, taken);",
        )?;
        Ok(Db { conn })
    }

    pub fn existing(&self) -> Res<HashMap<String, (i64, i64, i64, bool, i64)>> {
        let mut st = self.conn.prepare("SELECT path,id,size,mtime,local,state FROM media")?;
        let it = st.query_map([], |r| {
            Ok((r.get::<_, String>(0)?, (r.get(1)?, r.get(2)?, r.get(3)?, r.get::<_, i64>(4)? == 1, r.get(5)?)))
        })?;
        Ok(it.collect::<Result<_, _>>()?)
    }

    pub fn count(&self) -> Res<u32> {
        Ok(self.conn.query_row("SELECT COUNT(*) FROM media", [], |r| r.get::<_, i64>(0))? as u32)
    }

    /// (day, count) newest first, where day = local-day number.
    pub fn day_counts(&self, offset_min: i32) -> Res<Vec<(i64, u32)>> {
        let off = offset_min as i64 * 60_000;
        let mut st = self.conn.prepare(
            "SELECT (taken + ?1) / ?2 AS d, COUNT(*) FROM media GROUP BY d ORDER BY d DESC",
        )?;
        let it = st.query_map(params![off, DAY_MS], |r| Ok((r.get(0)?, r.get::<_, i64>(1)? as u32)))?;
        Ok(it.collect::<Result<_, _>>()?)
    }

    pub fn page(&self, start: u32, count: u32) -> Res<Vec<Row>> {
        let mut st = self.conn.prepare(&format!(
            "SELECT {COLS} FROM media ORDER BY taken DESC, id DESC LIMIT ?1 OFFSET ?2"
        ))?;
        let it = st.query_map(params![count, start], row)?;
        Ok(it.collect::<Result<_, _>>()?)
    }

    pub fn by_id(&self, id: i64) -> Res<Option<Row>> {
        Ok(self
            .conn
            .query_row(&format!("SELECT {COLS} FROM media WHERE id=?1"), [id], row)
            .optional()?)
    }

    /// Next upload candidate, newest first, respecting retry back-off.
    pub fn next_pending(&self, now_ms: i64) -> Res<Option<Row>> {
        Ok(self
            .conn
            .query_row(
                &format!(
                    "SELECT {COLS} FROM media WHERE local=1 AND state IN (0,2) AND next_try<=?1
                     ORDER BY taken DESC LIMIT 1"
                ),
                [now_ms],
                row,
            )
            .optional()?)
    }

    pub fn soonest_retry(&self) -> Res<Option<i64>> {
        Ok(self
            .conn
            .query_row("SELECT MIN(next_try) FROM media WHERE local=1 AND state IN (0,2)", [], |r| {
                r.get::<_, Option<i64>>(0)
            })?)
    }

    /// (pending_or_failed, synced_local, failed, total_local, excluded)
    pub fn counts(&self) -> Res<(u32, u32, u32, u32, u32)> {
        let q = |sql: &str| -> Res<u32> { Ok(self.conn.query_row(sql, [], |r| r.get::<_, i64>(0))? as u32) };
        Ok((
            q("SELECT COUNT(*) FROM media WHERE local=1 AND state IN (0,2)")?,
            q("SELECT COUNT(*) FROM media WHERE local=1 AND state=1")?,
            q("SELECT COUNT(*) FROM media WHERE local=1 AND state=2")?,
            q("SELECT COUNT(*) FROM media WHERE local=1")?,
            q("SELECT COUNT(*) FROM media WHERE local=1 AND state IN (3,4)")?,
        ))
    }

    pub fn mark_synced(&self, id: i64) -> Res<()> {
        self.conn.execute("UPDATE media SET state=1, attempts=0, next_try=0 WHERE id=?1", [id])?;
        Ok(())
    }

    pub fn mark_failed(&self, id: i64, now_ms: i64) -> Res<()> {
        let attempts: i64 = self.conn.query_row("SELECT attempts FROM media WHERE id=?1", [id], |r| r.get(0))?;
        let backoff = (30_000i64 << attempts.min(7)).min(3_600_000);
        self.conn.execute(
            "UPDATE media SET state=2, attempts=attempts+1, next_try=?2 WHERE id=?1",
            params![id, now_ms + backoff],
        )?;
        Ok(())
    }

    pub fn retry_failed_now(&self) -> Res<()> {
        self.conn.execute("UPDATE media SET next_try=0 WHERE state=2", [])?;
        Ok(())
    }

    pub fn forget_paths(&mut self, paths: &[String]) -> Res<()> {
        let tx = self.conn.transaction()?;
        {
            let mut st = tx.prepare("DELETE FROM media WHERE path=?1")?;
            for p in paths {
                st.execute([p])?;
            }
        }
        tx.commit()?;
        Ok(())
    }

    /// `from` is only matched when releasing, so other states are never disturbed.
    pub fn set_state_by_path(&mut self, paths: &[String], from: Option<i64>, to: i64) -> Res<()> {
        let tx = self.conn.transaction()?;
        for p in paths {
            match from {
                Some(f) => tx.execute("UPDATE media SET state=?2, attempts=0, next_try=0 WHERE path=?1 AND state=?3", params![p, to, f])?,
                None => tx.execute("UPDATE media SET state=?2, attempts=0, next_try=0 WHERE path=?1", params![p, to])?,
            };
        }
        tx.commit()?;
        Ok(())
    }

    pub fn set_local(&self, id: i64, local: bool, mtime: i64) -> Res<()> {
        self.conn
            .execute("UPDATE media SET local=?2, mtime=?3, state=CASE WHEN ?2=1 THEN 1 ELSE state END WHERE id=?1", params![id, local as i64, mtime])?;
        Ok(())
    }
}
