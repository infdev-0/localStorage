"""
All file operations. Every function resolves the requested path and verifies
it is still inside STORAGE_ROOT before touching disk - this blocks path
traversal attempts like "../../Windows/System32" or absolute paths.
"""

from pathlib import Path

from fastapi import HTTPException, status

import config


def safe_path(relative_path: str) -> Path:
    """
    Turns a user-supplied relative path into an absolute path, guaranteed to be
    inside STORAGE_ROOT. Raises 400 if the request tries to escape it.
    """
    # Strip leading slashes so it's always treated as relative to STORAGE_ROOT
    cleaned = relative_path.lstrip("/\\")
    candidate = (config.STORAGE_ROOT / cleaned).resolve()

    try:
        candidate.relative_to(config.STORAGE_ROOT)
    except ValueError:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid path.")

    return candidate


def list_dir(relative_path: str = "") -> list[dict]:
    target = safe_path(relative_path)
    if not target.exists() or not target.is_dir():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Directory not found.")

    entries = []
    for item in sorted(target.iterdir(), key=lambda p: (p.is_file(), p.name.lower())):
        stat = item.stat()
        entries.append(
            {
                "name": item.name,
                "path": str(item.relative_to(config.STORAGE_ROOT)).replace("\\", "/"),
                "is_dir": item.is_dir(),
                "size": stat.st_size if item.is_file() else None,
                "modified": stat.st_mtime,
            }
        )
    return entries


def get_file(relative_path: str) -> Path:
    target = safe_path(relative_path)
    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="File not found.")
    return target


def save_upload(relative_path: str, file_bytes: bytes) -> None:
    target = safe_path(relative_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(file_bytes)


def save_upload_stream(relative_path: str, src) -> int:
    """Streams a file-like object to disk atomically (no full-file RAM copy)."""
    import os, shutil

    target = safe_path(relative_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_name(target.name + ".part")
    with open(tmp, "wb") as out:
        shutil.copyfileobj(src, out, 1024 * 1024)
    size = tmp.stat().st_size
    os.replace(tmp, target)
    return size


def walk_files(relative_path: str = "") -> list[dict]:
    """
    Flat recursive listing of FILES only - one round trip replaces the old
    per-folder crawl the client used for reinstall-safe dedupe.
    """
    import os

    root = safe_path(relative_path)
    if not root.exists() or not root.is_dir():
        return []
    out: list[dict] = []
    stack = [root]
    while stack:
        cur = stack.pop()
        with os.scandir(cur) as it:
            for e in it:
                if e.name.endswith(".part"):
                    continue
                if e.is_dir(follow_symlinks=False):
                    stack.append(Path(e.path))
                elif e.is_file(follow_symlinks=False):
                    st = e.stat()
                    out.append(
                        {
                            "path": str(Path(e.path).relative_to(config.STORAGE_ROOT)).replace("\\", "/"),
                            "size": st.st_size,
                            "modified": st.st_mtime,
                        }
                    )
    return out


def delete_path(relative_path: str) -> None:
    target = safe_path(relative_path)
    if not target.exists():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Not found.")
    if target.is_dir():
        target.rmdir()  # only removes empty dirs - avoids accidental mass-delete
    else:
        target.unlink()


def create_directory(relative_path: str) -> None:
    target = safe_path(relative_path)
    if target.exists():
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Already exists.")
    target.mkdir(parents=True)


def move_path(source: str, destination: str) -> None:
    """Used for both rename (same parent, new name) and cut-paste (new parent)."""
    src = safe_path(source)
    dst = safe_path(destination)
    if not src.exists():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Source not found.")
    if dst.exists():
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Destination already exists.")
    dst.parent.mkdir(parents=True, exist_ok=True)
    src.rename(dst)


def copy_path(source: str, destination: str) -> None:
    import shutil

    src = safe_path(source)
    dst = safe_path(destination)
    if not src.exists():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Source not found.")
    if dst.exists():
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Destination already exists.")
    dst.parent.mkdir(parents=True, exist_ok=True)
    if src.is_dir():
        shutil.copytree(src, dst)
    else:
        shutil.copy2(src, dst)
