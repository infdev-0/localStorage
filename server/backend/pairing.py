"""
QR pairing, extra device keys and PIN changes.

Only hashes are stored, so an existing API key can never be shown again. Each new QR
code therefore issues an extra key for the new device; phones already paired keep working.
A QR code contains the API key and the PIN - treat it like a password.
"""

import hashlib
import html
import os
import secrets
import shutil
import socket
import subprocess
from pathlib import Path
from urllib.parse import urlencode

import bcrypt

import auth
import config

MAX_DEVICE_KEYS = 20


def lan_ips() -> list[str]:
    found: list[str] = []

    def add(ip: str) -> None:
        if ip and not ip.startswith(("127.", "169.254.", "0.")) and ip not in found:
            found.append(ip)

    # The address used for the default route comes first (connect() on UDP sends nothing).
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("10.255.255.255", 1))
            add(s.getsockname()[0])
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            add(info[4][0])
    except OSError:
        pass
    if not found and shutil.which("ip"):
        out = subprocess.run(["ip", "-4", "-o", "addr"], capture_output=True, text=True).stdout
        for line in out.splitlines():
            parts = line.split()
            if len(parts) > 3:
                add(parts[3].split("/")[0])
    return found[:4]


def check_pin(pin: str) -> bool:
    creds = auth._load_credentials()
    return bool(creds) and bcrypt.checkpw(pin.encode(), creds["login_code_hash"].encode())


def valid_pin(pin: str) -> bool:
    return pin.isdigit() and 6 <= len(pin) <= 32


def random_pin() -> str:
    return f"{secrets.randbelow(10**6):06d}"


def new_device_key() -> str:
    creds = auth._load_credentials()
    if creds is None:
        raise RuntimeError("Not set up yet. Run: localstorage setup")
    key = secrets.token_urlsafe(32)
    keys = creds.get("device_key_hashes", [])
    keys.append(hashlib.sha256(key.encode()).hexdigest())
    creds["device_key_hashes"] = keys[-MAX_DEVICE_KEYS:]
    auth._save_credentials(creds)
    return key


def change_pin(new_pin: str) -> None:
    if not valid_pin(new_pin):
        raise ValueError("The PIN must be 6 or more digits.")
    creds = auth._load_credentials()
    if creds is None:
        raise RuntimeError("Not set up yet. Run: localstorage setup")
    creds["login_code_hash"] = bcrypt.hashpw(new_pin.encode(), bcrypt.gensalt()).decode()
    creds["jwt_secret"] = secrets.token_urlsafe(32)  # signs out every current session
    auth._save_credentials(creds)


def payload(api_key: str, pin: str, public_url: str = "", name: str = "") -> str:
    q = [("v", "1"), ("n", name or socket.gethostname()), ("k", api_key), ("p", pin)]
    q += [("lan", f"http://{ip}:{config.PORT}") for ip in lan_ips()]
    if public_url:
        q.append(("net", public_url))
    return "localstorage://connect?" + urlencode(q)


def _qr(text: str):
    import segno

    return segno.make(text, error="m", micro=False)


def print_terminal(text: str) -> None:
    try:
        _qr(text).terminal(compact=True, border=2)
    except (UnicodeError, OSError):
        print("(This terminal cannot draw the QR code. Use the saved page or the link below.)")


def page_body(text: str, api_key: str, pin: str) -> str:
    svg = _qr(text).svg_inline(scale=5, border=4, dark="#000", light="#fff")
    return (
        "<h1>Scan with the localStorage app</h1>"
        f"<p>{svg}</p>"
        f"<p>API key: <code>{html.escape(api_key)}</code><br>PIN: <code>{html.escape(pin)}</code></p>"
        f"<p>No camera? Paste this link in the app:<br><code>{html.escape(text)}</code></p>"
        "<p><b>This page is a password. Delete it after pairing.</b></p>"
    )


def html_page(body: str) -> str:
    return (
        "<!doctype html><html><head><meta charset='utf-8'>"
        "<meta name='viewport' content='width=device-width,initial-scale=1'><title>localStorage</title><style>"
        "body{background:#000;color:#eee;font:16px system-ui,sans-serif;max-width:560px;margin:32px auto;padding:0 20px}"
        "code{word-break:break-all;color:#fff}input{width:100%;box-sizing:border-box;padding:10px;margin:6px 0 2px;"
        "background:#111;color:#fff;border:1px solid #333;border-radius:10px}"
        "button{padding:12px 22px;border:0;border-radius:24px;background:#fff;color:#000;font-weight:600;margin-top:18px}"
        "label{display:block;margin-top:14px}small{color:#999}progress{width:100%;height:8px;accent-color:#fff}"
        "</style></head><body>" + body + "</body></html>"
    )


def save_page(path: str, text: str, api_key: str, pin: str) -> None:
    fd = os.open(Path(path).expanduser(), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write(html_page(page_body(text, api_key, pin)))
