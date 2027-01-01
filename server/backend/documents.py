"""
Documents control - a scoped "allotted directory" for NON-media files.

Every path accepted here is relative to STORAGE_ROOT/<DOCUMENTS_FOLDER> and is
confined to it (a path that escapes gets 400). Photos/videos are rejected with
415 because the Gallery backup owns those. Deleting can be switched off with
DOCUMENTS_ALLOW_DELETE=false.

Routes (all need a valid token):
    GET    /documents/info
    GET    /documents?path=sub        flat recursive listing (files + folders)
    POST   /documents/upload?path=a/b.pdf   multipart "file"; streamed, atomic
    POST   /documents/mkdir           {"path": "sub/new"}
    DELETE /documents                 {"path": "a/b.pdf"}  (file or EMPTY folder)
"""

import os
import shutil
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request, UploadFile, status

import auth
import config
import quota
import storage
from models import DeleteRequest, MkdirRequest

MEDIA_EXTENSIONS = {
    # photos
    ".jpg", ".jpeg", ".png", ".gif", ".webp", ".heic", ".heif", ".bmp", ".dng",
    ".raw", ".arw", ".cr2", ".nef", ".tif", ".tiff", ".avif", ".jfif",
    # videos
    ".mp4", ".mkv", ".mov", ".avi", ".webm", ".3gp", ".m4v", ".mts", ".wmv", ".flv",
}
RESERVED_SUFFIXES = (".part",)

router = APIRouter(prefix="/documents", dependencies=[Depends(auth.verify_token)])


def _bad(code: int, msg: str):
    return HTTPException(status_code=code, detail=msg)


def _root() -> Path:
    return storage.safe_path(config.DOCUMENTS_FOLDER)


def _scoped(rel: str) -> tuple[str, Path]:
    """Returns (path relative to STORAGE_ROOT, absolute path), confined to the Documents folder."""
    rel = (rel or "").replace("\\", "/").strip("/")
    if any(part in ("..",) for part in rel.split("/")):
        raise _bad(400, "Invalid path.")
    full_rel = f"{config.DOCUMENTS_FOLDER}/{rel}" if rel else config.DOCUMENTS_FOLDER
    target = storage.safe_path(full_rel)
    try:
        target.relative_to(_root())
    except ValueError:
        raise _bad(400, "Path is outside the Documents folder.")
    return full_rel, target


def _reject_media(name: str) -> None:
    ext = Path(name).suffix.lower()
    if ext in MEDIA_EXTENSIONS:
        raise _bad(415, "Photos and videos are managed by the Gallery, not Documents.")
    if name.endswith(RESERVED_SUFFIXES):
        raise _bad(400, "Reserved file name.")


@router.get("/info")
def info():
    return {
        "folder": config.DOCUMENTS_FOLDER,
        "allow_delete": config.DOCUMENTS_ALLOW_DELETE,
        "max_upload_mb": config.DOCUMENTS_MAX_UPLOAD_MB,
        "blocked_extensions": sorted(MEDIA_EXTENSIONS),
    }


@router.get("")
def list_documents(path: str = ""):
    _, base = _scoped(path)
    if not base.is_dir():
        raise _bad(404, "Folder not found.")
    root = _root()
    items = []
    stack = [base]
    while stack:
        cur = stack.pop()
        with os.scandir(cur) as it:
            for e in it:
                if e.name.endswith(RESERVED_SUFFIXES):
                    continue
                rel = Path(e.path).relative_to(root).as_posix()
                if e.is_dir(follow_symlinks=False):
                    items.append({"path": rel, "name": e.name, "is_dir": True, "size": None,
                                  "modified": e.stat().st_mtime})
                    stack.append(Path(e.path))
                elif e.is_file(follow_symlinks=False):
                    st = e.stat()
                    items.append({"path": rel, "name": e.name, "is_dir": False, "size": st.st_size,
                                  "modified": st.st_mtime})
    items.sort(key=lambda i: (not i["is_dir"], i["path"].lower()))
    return {"folder": config.DOCUMENTS_FOLDER, "items": items}


@router.post("/upload")
def upload_document(path: str, file: UploadFile, request: Request):
    full_rel, target = _scoped(path)
    if full_rel == config.DOCUMENTS_FOLDER:
        raise _bad(400, "Give a file name.")
    _reject_media(target.name)
    if target.is_dir():
        raise _bad(409, "A folder with that name exists.")
    quota.check(int(request.headers.get("content-length", "0") or 0))
    target.parent.mkdir(parents=True, exist_ok=True)
    limit = config.DOCUMENTS_MAX_UPLOAD_MB * 1024 * 1024
    tmp = target.with_name(target.name + ".part")
    written = 0
    try:
        with open(tmp, "wb") as out:
            while chunk := file.file.read(1024 * 1024):
                written += len(chunk)
                if limit and written > limit:
                    raise _bad(413, f"File exceeds {config.DOCUMENTS_MAX_UPLOAD_MB} MB limit.")
                out.write(chunk)
        os.replace(tmp, target)
        quota.invalidate()
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise
    return {"status": "ok", "path": Path(full_rel).relative_to(config.DOCUMENTS_FOLDER).as_posix(), "size": written}


@router.post("/mkdir")
def make_folder(body: MkdirRequest):
    _, target = _scoped(body.path)
    if target == _root():
        raise _bad(400, "Give a folder name.")
    if target.exists():
        raise _bad(409, "Already exists.")
    target.mkdir(parents=True)
    return {"status": "created", "path": body.path}


@router.delete("")
def delete_document(body: DeleteRequest):
    if not config.DOCUMENTS_ALLOW_DELETE:
        raise _bad(403, "Deleting is disabled on this server (DOCUMENTS_ALLOW_DELETE=false).")
    full_rel, target = _scoped(body.path)
    if target == _root():
        raise _bad(400, "Cannot delete the Documents folder itself.")
    if not target.exists():
        raise _bad(404, "Not found.")
    if target.is_dir():
        if any(target.iterdir()):
            raise _bad(409, "Folder is not empty.")
        target.rmdir()
    else:
        target.unlink()
    quota.invalidate()
    return {"status": "deleted", "path": body.path}
