"""
Storage quota ("allot a limit to localStorage").

* limit  = data/settings.json "quota_bytes" if set, else STORAGE_QUOTA_GB from .env, else unlimited.
* used   = total size of files under STORAGE_ROOT (cached ~20 s so listing stays cheap).
* Writes that would exceed the limit, or the free space on the disk, are refused with 507.
"""

import json
import os
import shutil
import threading
import time

from fastapi import HTTPException

import auth
import config

_SETTINGS = config.DATA_DIR / "settings.json"
_lock = threading.Lock()
_cache = {"at": 0.0, "used": 0}
TTL = 20.0


def _read_settings() -> dict:
    try:
        return json.loads(_SETTINGS.read_text(encoding="utf-8"))
    except Exception:
        return {}


def get_limit() -> int | None:
    """Limit in bytes, or None for unlimited."""
    s = _read_settings()
    if "quota_bytes" in s:
        v = s["quota_bytes"]
        return int(v) if v else None
    gb = config.STORAGE_QUOTA_GB
    return int(gb * 1024**3) if gb > 0 else None


def set_limit(limit_bytes: int | None) -> None:
    s = _read_settings()
    s["quota_bytes"] = int(limit_bytes) if limit_bytes else 0
    tmp = _SETTINGS.with_suffix(".tmp")
    tmp.write_text(json.dumps(s), encoding="utf-8")
    os.replace(tmp, _SETTINGS)
    auth.keep_owner(_SETTINGS)


def _walk_size() -> int:
    total = 0
    stack = [str(config.STORAGE_ROOT)]
    while stack:
        cur = stack.pop()
        try:
            with os.scandir(cur) as it:
                for e in it:
                    try:
                        if e.is_dir(follow_symlinks=False):
                            stack.append(e.path)
                        elif e.is_file(follow_symlinks=False):
                            total += e.stat().st_size
                    except OSError:
                        pass
        except OSError:
            pass
    return total


def used_bytes(force: bool = False) -> int:
    with _lock:
        if force or time.time() - _cache["at"] > TTL:
            _cache["used"] = _walk_size()
            _cache["at"] = time.time()
        return _cache["used"]


def invalidate() -> None:
    _cache["at"] = 0.0


def summary() -> dict:
    used = used_bytes()
    du = shutil.disk_usage(config.STORAGE_ROOT)
    limit = get_limit()
    # Effective space left = what the quota allows, capped by what the disk really has.
    free = du.free if limit is None else min(max(limit - used, 0), du.free)
    return {
        "used": used,
        "limit": limit,
        "free": free,
        "disk_free": du.free,
        "disk_total": du.total,
    }


def check(extra_bytes: int) -> None:
    """Raise 507 if storing `extra_bytes` more would exceed the quota or fill the disk."""
    if extra_bytes <= 0:
        return
    s = summary()
    if extra_bytes > s["free"]:
        raise HTTPException(status_code=507, detail="Not enough storage space (quota or disk full).")
