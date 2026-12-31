"""
Central configuration for the storage server.

Everything here can be overridden with environment variables (see .env.example).
Nothing sensitive is hardcoded - secrets are generated on first run and stored
in data/credentials.json (never commit that file anywhere).
"""

import os
from pathlib import Path
from dotenv import load_dotenv

load_dotenv()

# --- Folder you are exposing to the app -------------------------------------------------
# CHANGE THIS to the real folder on your PC you want to share.
# Example: r"D:\SharedStorage"
STORAGE_ROOT = Path(os.getenv("STORAGE_ROOT", r"C:\Users\infdev.DESKTOP-T35L9B0\localhost")).resolve()

# --- Server ------------------------------------------------------------------------------
HOST = os.getenv("HOST", "0.0.0.0")   # 0.0.0.0 = reachable on LAN, not just localhost
PORT = int(os.getenv("PORT", "8000"))

# --- Documents control (scoped "allotted directory") ---------------------------------------
# The app may add/delete NON-media files only inside this folder (relative to STORAGE_ROOT).
DOCUMENTS_FOLDER = os.getenv("DOCUMENTS_FOLDER", "Documents").strip("/\\") or "Documents"
DOCUMENTS_ALLOW_DELETE = os.getenv("DOCUMENTS_ALLOW_DELETE", "true").lower() in ("1", "true", "yes")
DOCUMENTS_MAX_UPLOAD_MB = int(os.getenv("DOCUMENTS_MAX_UPLOAD_MB", "2048"))  # 0 = unlimited

# --- Auth --------------------------------------------------------------------------------
JWT_ALGORITHM = "HS256"
ACCESS_TOKEN_EXPIRE_MINUTES = int(os.getenv("ACCESS_TOKEN_EXPIRE_MINUTES", "60"))

# Where generated secrets (hashed API key, hashed login code, JWT signing key) live.
DATA_DIR = Path(__file__).parent / "data"
CREDENTIALS_FILE = DATA_DIR / "credentials.json"

# --- Login attempt rate limiting ----------------------------------------------------------
MAX_LOGIN_ATTEMPTS = 5
LOGIN_LOCKOUT_SECONDS = 300  # 5 minutes lockout after too many failed attempts

DATA_DIR.mkdir(exist_ok=True)
STORAGE_ROOT.mkdir(parents=True, exist_ok=True)
(STORAGE_ROOT / DOCUMENTS_FOLDER).mkdir(parents=True, exist_ok=True)
