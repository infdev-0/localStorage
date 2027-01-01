"""On-demand JPEG thumbnails for photos stored on the server (cloud-only tiles)."""

import hashlib
import threading
from pathlib import Path

from fastapi import HTTPException

import config
import storage

THUMB_DIR = config.DATA_DIR / "thumbs"
THUMB_DIR.mkdir(exist_ok=True)
_gate = threading.BoundedSemaphore(2)  # at most 2 thumbnails rendered at once (CPU/RAM friendly)
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp"}


def get_thumb(relative_path: str, size: int = 320) -> Path:
    size = max(64, min(size, 1024))
    src = storage.get_file(relative_path)
    if src.suffix.lower() not in IMAGE_EXT:
        raise HTTPException(status_code=404, detail="No thumbnail for this type.")
    st = src.stat()
    key = hashlib.sha1(f"{relative_path}|{st.st_mtime_ns}|{size}".encode()).hexdigest()
    out = THUMB_DIR / f"{key}.jpg"
    if out.exists():
        return out
    from PIL import Image, ImageOps

    with _gate:
        if out.exists():
            return out
        with Image.open(src) as im:
            im.draft("RGB", (size * 2, size * 2))  # JPEG: decode at reduced size, far less RAM/CPU
            im = ImageOps.exif_transpose(im)
            im.thumbnail((size, size))
            tmp = out.with_suffix(".tmp")
            im.convert("RGB").save(tmp, "JPEG", quality=80, optimize=True)
            tmp.replace(out)
    return out
