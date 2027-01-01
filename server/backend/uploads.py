"""
Resumable chunked uploads (Google-Photos-style backup transport).

Protocol (all endpoints need the normal bearer token):
  POST  /upload/session            {path, size, mtime?}  -> {id, offset, done}
  GET   /upload/session/{id}                             -> {id, offset, size, done}
  PATCH /upload/session/{id}?offset=N   (raw body bytes) -> {offset, done}

* The session id is deterministic (sha1 of path+size), so a client that was
  killed mid-upload simply calls POST again and learns the offset to resume from.
* Bytes are appended to data/uploads/<id>.part only when `offset` equals the
  current length (409 + the real offset otherwise) so chunks can never corrupt
  a file, even if a request is retried.
* When the last byte arrives the part file is atomically moved into place and
  its mtime is set to the original capture time.
"""

import hashlib
import os
from pathlib import Path

from fastapi import HTTPException, status

import config
import quota
import storage

UPLOAD_DIR = config.DATA_DIR / "uploads"
UPLOAD_DIR.mkdir(exist_ok=True)


def _sid(path: str, size: int) -> str:
    return hashlib.sha1(f"{path}\0{size}".encode()).hexdigest()[:32]


def _part(sid: str) -> Path:
    return UPLOAD_DIR / f"{sid}.part"


def _meta(sid: str) -> Path:
    return UPLOAD_DIR / f"{sid}.meta"


def _read_meta(sid: str) -> dict:
    m = _meta(sid)
    if not m.exists():
        raise HTTPException(status_code=404, detail="Unknown upload session.")
    path, size, mtime = m.read_text(encoding="utf-8").split("\n")[:3]
    return {"path": path, "size": int(size), "mtime": float(mtime) if mtime else None}


def create(path: str, size: int, mtime: float | None) -> dict:
    if size < 0:
        raise HTTPException(status_code=400, detail="Bad size.")
    target = storage.safe_path(path)  # validates the path
    sid = _sid(path, size)
    # Already on the server with the same size -> nothing to do.
    if target.exists() and target.is_file() and target.stat().st_size == size:
        return {"id": sid, "offset": size, "done": True}
    quota.check(size - (target.stat().st_size if target.exists() and target.is_file() else 0))
    part = _part(sid)
    if not _meta(sid).exists():
        _meta(sid).write_text(f"{path}\n{size}\n{'' if mtime is None else mtime}\n", encoding="utf-8")
        part.write_bytes(b"")
    offset = part.stat().st_size if part.exists() else 0
    if not part.exists():
        part.write_bytes(b"")
    if size == 0:
        return _finalize(sid)
    return {"id": sid, "offset": offset, "done": False}


def status_of(sid: str) -> dict:
    meta = _read_meta(sid)
    part = _part(sid)
    off = part.stat().st_size if part.exists() else 0
    return {"id": sid, "offset": off, "size": meta["size"], "done": False}


def _finalize(sid: str) -> dict:
    meta = _read_meta(sid)
    target = storage.safe_path(meta["path"])
    target.parent.mkdir(parents=True, exist_ok=True)
    os.replace(_part(sid), target)
    if meta["mtime"]:
        os.utime(target, (meta["mtime"], meta["mtime"]))
    _meta(sid).unlink(missing_ok=True)
    quota.invalidate()
    return {"id": sid, "offset": meta["size"], "done": True}


async def append(sid: str, offset: int, stream) -> dict:
    meta = _read_meta(sid)
    part = _part(sid)
    cur = part.stat().st_size if part.exists() else 0
    if offset != cur:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail={"error": "offset_mismatch", "offset": cur},
        )
    written = 0
    with open(part, "ab") as f:
        async for chunk in stream:
            written += len(chunk)
            if cur + written > meta["size"]:
                f.flush()
                f.truncate(cur)
                raise HTTPException(status_code=400, detail="Chunk exceeds declared size.")
            f.write(chunk)
    new = cur + written
    if new == meta["size"]:
        return _finalize(sid)
    return {"id": sid, "offset": new, "done": False}
