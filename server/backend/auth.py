"""
Handles the one-time pairing, login, and JWT session tokens.

Flow:
  1. /pair        -> run ONCE, from the laptop itself (localhost only).
                     Generates an API key + asks you to set a login code (PIN).
                     Both are hashed and stored in data/credentials.json.
                     The plaintext API key is shown ONCE - save it in the Android app.
  2. /login       -> app sends {api_key, login_code}. If both check out, returns
                     a short-lived JWT session token.
  3. Every other request must send that JWT in the Authorization header.
     Fingerprint unlock never leaves the phone - it just gates access to the
     saved api_key/login_code in the phone's secure storage. The server only
     ever sees the api_key + login_code + JWT.
"""

import hashlib
import hmac
import json
import secrets
import time
from datetime import datetime, timedelta, timezone

import bcrypt
import jwt
from fastapi import Header, HTTPException, status

import config

# ---- credential storage helpers ----------------------------------------------------------

def _load_credentials() -> dict | None:
    if not config.CREDENTIALS_FILE.exists():
        return None
    return json.loads(config.CREDENTIALS_FILE.read_text())


def _save_credentials(data: dict) -> None:
    # The file holds the JWT signing secret: owner-only (no effect on Windows, harmless there).
    import os

    tmp = config.CREDENTIALS_FILE.with_suffix(".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(json.dumps(data, indent=2))
    os.replace(tmp, config.CREDENTIALS_FILE)
    keep_owner(config.CREDENTIALS_FILE)


def keep_owner(path) -> None:
    """A file rewritten with sudo must stay readable by the user the server runs as."""
    import os

    if hasattr(os, "geteuid") and os.geteuid() == 0:
        st = os.stat(config.DATA_DIR)
        os.chown(path, st.st_uid, st.st_gid)


def is_paired() -> bool:
    return _load_credentials() is not None


def pair(login_code: str) -> str:
    """
    Generates a new API key, hashes it + the chosen login code, and persists them.
    Returns the plaintext API key (only ever shown this once).
    Raises if already paired - unpair by deleting data/credentials.json manually
    if you ever need to re-pair a new device.
    """
    if is_paired():
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Already paired. Delete data/credentials.json on the server to re-pair.",
        )

    api_key = secrets.token_urlsafe(32)
    jwt_secret = secrets.token_urlsafe(32)

    creds = {
        "api_key_hash": bcrypt.hashpw(api_key.encode(), bcrypt.gensalt()).decode(),
        "login_code_hash": bcrypt.hashpw(login_code.encode(), bcrypt.gensalt()).decode(),
        "jwt_secret": jwt_secret,
    }
    _save_credentials(creds)
    return api_key


# ---- login attempt rate limiting (simple in-memory, per-process) -------------------------

_failed_attempts: dict[str, list[float]] = {}


def _check_rate_limit(client_ip: str) -> None:
    now = time.time()
    attempts = _failed_attempts.get(client_ip, [])
    attempts = [t for t in attempts if now - t < config.LOGIN_LOCKOUT_SECONDS]
    _failed_attempts[client_ip] = attempts
    if len(attempts) >= config.MAX_LOGIN_ATTEMPTS:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"Too many failed attempts. Try again in a few minutes.",
        )


def _record_failed_attempt(client_ip: str) -> None:
    _failed_attempts.setdefault(client_ip, []).append(time.time())


def _clear_attempts(client_ip: str) -> None:
    _failed_attempts.pop(client_ip, None)


# ---- login / JWT ---------------------------------------------------------------------------

def login(api_key: str, login_code: str, client_ip: str) -> str:
    _check_rate_limit(client_ip)

    creds = _load_credentials()
    if creds is None:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Server not paired yet.")

    digest = hashlib.sha256(api_key.encode()).hexdigest()
    key_ok = any(hmac.compare_digest(digest, h) for h in creds.get("device_key_hashes", []))
    key_ok = key_ok or bcrypt.checkpw(api_key.encode(), creds["api_key_hash"].encode())
    valid = key_ok and bcrypt.checkpw(login_code.encode(), creds["login_code_hash"].encode())

    if not valid:
        _record_failed_attempt(client_ip)
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid credentials.")

    _clear_attempts(client_ip)

    expire = datetime.now(timezone.utc) + timedelta(minutes=config.ACCESS_TOKEN_EXPIRE_MINUTES)
    token = jwt.encode(
        {"sub": "android-app", "exp": expire},
        creds["jwt_secret"],
        algorithm=config.JWT_ALGORITHM,
    )
    return token


def verify_token(authorization: str | None = Header(default=None)) -> None:
    """FastAPI dependency - raises 401 if the bearer token is missing/invalid/expired."""
    if authorization is None or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing bearer token.")

    token = authorization.removeprefix("Bearer ").strip()
    creds = _load_credentials()
    if creds is None:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Server not paired yet.")

    try:
        jwt.decode(token, creds["jwt_secret"], algorithms=[config.JWT_ALGORITHM])
    except jwt.ExpiredSignatureError:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session expired, log in again.")
    except jwt.InvalidTokenError:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid token.")
