"""
Entry point. Run with:

    uvicorn main:app --host 0.0.0.0 --port 8000

See README.md for the full setup walkthrough (pairing, running as a service,
Cloudflare Tunnel / router forwarding for internet access).
"""

from fastapi import Depends, FastAPI, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse
from pydantic import BaseModel

import auth
import config
import documents
import quota
import storage
import thumbs
import uploads
from models import CopyRequest, DeleteRequest, LoginRequest, MkdirRequest, MoveRequest, PairRequest, RenameRequest

from contextlib import asynccontextmanager


@asynccontextmanager
async def _lifespan(_app):
    """Cap the worker-thread pool: fewer idle threads, lower memory, same speed for one phone."""
    import anyio.to_thread

    anyio.to_thread.current_default_thread_limiter().total_tokens = max(2, config.WORKER_THREADS)
    yield


app = FastAPI(title="Personal Storage Server", lifespan=_lifespan)
app.include_router(documents.router)  # scoped Documents control (see documents.py)


# ---- Pairing & login (no token required) --------------------------------------------------

@app.post("/pair")
def pair_device(body: PairRequest, request: Request):
    """
    Run this ONCE, from the laptop itself, before installing the app.
    For safety this only works when called from localhost.
    """
    if request.client.host not in ("127.0.0.1", "::1"):
        from fastapi import HTTPException, status

        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Pairing can only be done from localhost on the server itself.",
        )

    api_key = auth.pair(body.login_code)
    return {
        "api_key": api_key,
        "note": "Save this API key in the Android app now - it will not be shown again.",
    }


@app.post("/login")
def login(body: LoginRequest, request: Request):
    token = auth.login(body.api_key, body.login_code, request.client.host)
    return {"access_token": token, "token_type": "bearer", "expires_in_minutes": config.ACCESS_TOKEN_EXPIRE_MINUTES}


# ---- File operations (token required) ------------------------------------------------------

@app.get("/files", dependencies=[Depends(auth.verify_token)])
def list_files(path: str = ""):
    return {"path": path, "entries": storage.list_dir(path)}


@app.get("/download", dependencies=[Depends(auth.verify_token)])
def download_file(path: str):
    target = storage.get_file(path)
    return FileResponse(target, filename=target.name)


@app.post("/upload", dependencies=[Depends(auth.verify_token)])
async def upload_file(path: str, file: UploadFile, request: Request):
    """`path` is the destination relative path, e.g. "notes/todo.txt"."""
    quota.check(int(request.headers.get("content-length", "0") or 0))
    size = storage.save_upload_stream(path, file.file)  # streamed, never fully in RAM
    quota.invalidate()
    return {"status": "ok", "path": path, "size": size}


# ---- v2: tree listing, resumable uploads, thumbnails ------------------------------------

@app.get("/tree", dependencies=[Depends(auth.verify_token)])
def tree(path: str = ""):
    """Flat recursive list of files under `path` (used for reinstall-safe backup reconcile)."""
    return {"path": path, "files": storage.walk_files(path)}


class UploadSessionRequest(BaseModel):
    path: str
    size: int
    mtime: float | None = None


@app.post("/upload/session", dependencies=[Depends(auth.verify_token)])
def upload_session_create(body: UploadSessionRequest):
    return uploads.create(body.path, body.size, body.mtime)


@app.get("/upload/session/{sid}", dependencies=[Depends(auth.verify_token)])
def upload_session_status(sid: str):
    return uploads.status_of(sid)


@app.patch("/upload/session/{sid}", dependencies=[Depends(auth.verify_token)])
async def upload_session_append(sid: str, offset: int, request: Request):
    return await uploads.append(sid, offset, request.stream())


# ---- Storage quota ------------------------------------------------------------------------

class QuotaRequest(BaseModel):
    limit_gb: float | None = None  # null or 0 = unlimited


@app.get("/quota", dependencies=[Depends(auth.verify_token)])
def get_quota():
    """used / limit / free (bytes). `free` already accounts for the real disk space."""
    return quota.summary()


@app.put("/quota", dependencies=[Depends(auth.verify_token)])
def set_quota(body: QuotaRequest):
    if body.limit_gb is not None and body.limit_gb < 0:
        raise HTTPException(status_code=400, detail="Limit cannot be negative.")
    quota.set_limit(int(body.limit_gb * 1024**3) if body.limit_gb else None)
    quota.invalidate()
    return quota.summary()


@app.get("/thumb", dependencies=[Depends(auth.verify_token)])
def thumb(path: str, size: int = 320):
    return FileResponse(thumbs.get_thumb(path, size), media_type="image/jpeg",
                        headers={"Cache-Control": "private, max-age=31536000"})


@app.delete("/files", dependencies=[Depends(auth.verify_token)])
def delete_file(body: DeleteRequest):
    storage.delete_path(body.path)
    quota.invalidate()
    return {"status": "deleted", "path": body.path}


@app.post("/mkdir", dependencies=[Depends(auth.verify_token)])
def make_directory(body: MkdirRequest):
    storage.create_directory(body.path)
    return {"status": "created", "path": body.path}


@app.post("/move", dependencies=[Depends(auth.verify_token)])
def move_file(body: MoveRequest):
    """Used for both cut-paste (new parent) and general moving."""
    storage.move_path(body.source, body.destination)
    return {"status": "moved", "source": body.source, "destination": body.destination}


@app.post("/copy", dependencies=[Depends(auth.verify_token)])
def copy_file(body: CopyRequest):
    storage.copy_path(body.source, body.destination)
    return {"status": "copied", "source": body.source, "destination": body.destination}


@app.post("/rename", dependencies=[Depends(auth.verify_token)])
def rename_file(body: RenameRequest):
    from pathlib import Path

    new_path = str(Path(body.path).parent / body.new_name).replace("\\", "/")
    if new_path.startswith("."):
        new_path = body.new_name  # item was at root
    storage.move_path(body.path, new_path)
    return {"status": "renamed", "path": new_path}


@app.get("/health")
def health():
    return {"status": "ok", "paired": auth.is_paired()}
