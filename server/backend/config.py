"""
Central configuration for the storage server.

Everything here can be overridden with environment variables (see .env.example).
Nothing sensitive is hardcoded - secrets are generated on first run and stored
in data/credentials.json (never commit that file anywhere).
"""

import os
import sys
from pathlib import Path
from dotenv import load_dotenv


def _home() -> Path:
    """
    Where .env and data/ live.
      * LOCALSTORAGE_HOME overrides everything.
      * Packaged executable (PyInstaller): a per-machine folder, because the bundle itself is read-only/temporary.
      * Running from source: this folder (unchanged behaviour for existing installs).
    """
    env = os.getenv("LOCALSTORAGE_HOME")
    if env:
        return Path(env).expanduser().resolve()
    if getattr(sys, "frozen", False):
        if os.name == "nt":
            return Path(os.getenv("PROGRAMDATA", r"C:\ProgramData")) / "localStorage"
        if os.geteuid() == 0:
            return Path("/var/lib/localstorage")
        return Path(os.getenv("XDG_DATA_HOME", Path.home() / ".local" / "share")) / "localstorage"
    return Path(__file__).parent


HOME = _home()
HOME.mkdir(parents=True, exist_ok=True)
load_dotenv(HOME / ".env")
load_dotenv()  # also honour a .env in the working directory

# --- Folder you are exposing to the app -------------------------------------------------
# CHANGE THIS to the real folder on your PC you want to share.
# Example: r"D:\SharedStorage"
_default_root = r"C:\Users\infdev.DESKTOP-T35L9B0\localhost" if os.name == "nt" else str(HOME / "storage")
STORAGE_ROOT = Path(os.getenv("STORAGE_ROOT", _default_root)).resolve()

# --- Server ------------------------------------------------------------------------------
HOST = os.getenv("HOST", "0.0.0.0")   # 0.0.0.0 = reachable on LAN, not just localhost
PORT = int(os.getenv("PORT", "8000"))

# --- Documents control (scoped "allotted directory") ---------------------------------------
# The app may add/delete NON-media files only inside this folder (relative to STORAGE_ROOT).
DOCUMENTS_FOLDER = os.getenv("DOCUMENTS_FOLDER", "Documents").strip("/\\") or "Documents"
DOCUMENTS_ALLOW_DELETE = os.getenv("DOCUMENTS_ALLOW_DELETE", "true").lower() in ("1", "true", "yes")
DOCUMENTS_MAX_UPLOAD_MB = int(os.getenv("DOCUMENTS_MAX_UPLOAD_MB", "2048"))  # 0 = unlimited

# --- Storage quota -----------------------------------------------------------------------
# Max total size of STORAGE_ROOT in GB (0 = unlimited). Can also be changed from the app
# or the CLI; that value is saved in data/settings.json and wins over this one.
STORAGE_QUOTA_GB = float(os.getenv("STORAGE_QUOTA_GB", "0"))

# --- Resource use ------------------------------------------------------------------------
# Small defaults keep the server light on a daily-driver PC.
WORKER_THREADS = int(os.getenv("WORKER_THREADS", "8"))
LOW_PRIORITY = os.getenv("LOW_PRIORITY", "true").lower() in ("1", "true", "yes")

# --- Auth --------------------------------------------------------------------------------
JWT_ALGORITHM = "HS256"
ACCESS_TOKEN_EXPIRE_MINUTES = int(os.getenv("ACCESS_TOKEN_EXPIRE_MINUTES", "60"))

# Where generated secrets (hashed API key, hashed login code, JWT signing key) live.
DATA_DIR = HOME / "data"
CREDENTIALS_FILE = DATA_DIR / "credentials.json"

# --- Login attempt rate limiting ----------------------------------------------------------
MAX_LOGIN_ATTEMPTS = 5
LOGIN_LOCKOUT_SECONDS = 300  # 5 minutes lockout after too many failed attempts

DATA_DIR.mkdir(exist_ok=True)
STORAGE_ROOT.mkdir(parents=True, exist_ok=True)
(STORAGE_ROOT / DOCUMENTS_FOLDER).mkdir(parents=True, exist_ok=True)
