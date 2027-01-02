"""First-time setup: folder, storage limit and PIN - in the terminal or in a local web page."""

import html
import importlib
import os
import secrets
import shutil
import string
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

import config

GB = 1024**3


def drives() -> list[tuple[str, int, int]]:
    """(location, free bytes, total bytes) for each drive the user could store files on."""
    if os.name == "nt":
        roots = [f"{c}:\\" for c in string.ascii_uppercase if os.path.exists(f"{c}:\\")]
    else:
        roots = [str(Path.home())]
        shared = Path.home() / "storage" / "shared"  # Termux, after termux-setup-storage
        if shared.exists():
            roots.append(str(shared))
        try:
            with open("/proc/mounts", encoding="utf-8") as f:
                for line in f:
                    dev, mount = line.split()[:2]
                    if dev.startswith("/dev/") and not dev.startswith("/dev/loop") and not mount.startswith("/boot"):
                        roots.append(mount.replace("\\040", " "))
        except OSError:
            pass
    out, seen = [], set()
    for r in roots:
        try:
            du = shutil.disk_usage(r)
        except OSError:
            continue
        if r not in seen and du.total:
            seen.add(r)
            out.append((r, du.free, du.total))
    return out


def print_drives() -> None:
    print("Free space per drive:")
    for root, free, total in drives():
        print(f"  {root:<30} {free / GB:8.1f} GB free of {total / GB:.1f} GB")


def default_storage() -> str:
    if (config.HOME / ".env").exists() or config.CREDENTIALS_FILE.exists():
        return str(config.STORAGE_ROOT)
    return str(Path.home() / "localStorage")


def apply(storage: str, quota_gb: float, pin: str, url: str, write_env) -> tuple[str, str]:
    """Saves the settings, sets the PIN and returns (api_key, pin) for a new device."""
    import auth
    import pairing

    paired = auth.is_paired()
    if pin and not pairing.valid_pin(pin):
        raise ValueError("The PIN must be 6 or more digits.")
    if paired and not pin:
        raise ValueError("Enter your current PIN (or a new one).")
    if quota_gb < 0:
        raise ValueError("The storage limit cannot be negative.")

    folder = Path(storage).expanduser().resolve()
    folder.mkdir(parents=True, exist_ok=True)
    updates = {"STORAGE_ROOT": str(folder), "STORAGE_QUOTA_GB": f"{quota_gb:g}"}
    if url:
        updates["PUBLIC_URL"] = url
    write_env(updates)
    os.environ.update(updates)
    importlib.reload(config)
    import quota

    importlib.reload(quota)
    quota.set_limit(int(quota_gb * GB) if quota_gb else None)

    if not paired:
        pin = pin or pairing.random_pin()
        return auth.pair(pin), pin
    if not pairing.check_pin(pin):
        pairing.change_pin(pin)
    return pairing.new_device_key(), pin


def run_terminal(write_env) -> int:
    import auth
    import pairing

    print_drives()
    paired = auth.is_paired()
    current = default_storage()
    storage = input(f"\nFolder to store files in [{current}]: ").strip() or current
    while True:
        raw = input("Storage limit in GB (0 = no limit) [0]: ").strip() or "0"
        try:
            quota_gb = float(raw)
            if quota_gb >= 0:
                break
        except ValueError:
            pass
        print("Enter a number such as 100.")
    while True:
        pin = input("PIN, 6 or more digits" + (" (current or new): " if paired else " [random]: ")).strip()
        if pairing.valid_pin(pin) or (not pin and not paired):
            break
        print("The PIN must be at least 6 digits.")
    url = input("Internet address, e.g. https://storage.example.com (Enter to skip): ").strip()
    url = url or os.getenv("PUBLIC_URL", "")
    key, pin = apply(storage, quota_gb, pin, url, write_env)
    text = pairing.payload(key, pin, url)
    print("\nScan this in the app (it contains your key and PIN):\n")
    pairing.print_terminal(text)
    print(f"\nAPI key : {key}\nPIN     : {pin}\nLink    : {text}\n\nShown once.")
    return 0


def _form(token: str, error: str = "") -> str:
    import auth

    paired = auth.is_paired()
    rows = "".join(
        f"<label>{html.escape(r)} <small>{free / GB:.1f} GB free of {total / GB:.1f} GB</small></label>"
        f"<progress max='{total}' value='{total - free}'></progress>"
        for r, free, total in drives()
    )
    pin_label = "PIN (current, or a new one)" if paired else "PIN, 6+ digits (empty = random)"
    return (
        "<h1>Set up localStorage</h1>" + rows +
        (f"<p style='color:#f88'>{html.escape(error)}</p>" if error else "") +
        f"<form method='post' action='/?t={token}'>"
        f"<label>Folder to store files in</label><input name='storage' required value='{html.escape(default_storage(), True)}'>"
        "<label>Storage limit in GB (0 = no limit)</label><input name='quota' type='number' min='0' step='any' value='0'>"
        f"<label>{pin_label}</label><input name='pin' type='password' inputmode='numeric' pattern='[0-9]{{6,}}'>"
        "<label>Internet address (optional)</label>"
        f"<input name='url' placeholder='https://storage.example.com' value='{html.escape(os.getenv('PUBLIC_URL', ''), True)}'>"
        "<button>Save and show QR code</button></form>"
    )


def run_web(write_env, open_browser: bool = True) -> int:
    """One-shot setup page, reachable from this computer only."""
    import pairing

    token = secrets.token_urlsafe(16)
    done = threading.Event()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def _allowed(self) -> bool:
            host_ok = self.headers.get("Host") == f"127.0.0.1:{self.server.server_port}"
            given = parse_qs(urlsplit(self.path).query).get("t", [""])[0]
            if host_ok and secrets.compare_digest(given, token):
                return True
            self.send_error(403)
            return False

        def _send(self, body: str) -> None:
            data = pairing.html_page(body).encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            if self._allowed():
                self._send(_form(token))

        def do_POST(self):
            if not self._allowed():
                return
            length = min(int(self.headers.get("Content-Length", "0") or 0), 8192)
            f = {k: v[0].strip() for k, v in parse_qs(self.rfile.read(length).decode()).items()}
            try:
                key, pin = apply(f.get("storage") or default_storage(), float(f.get("quota") or 0),
                                 f.get("pin", ""), f.get("url", ""), write_env)
            except (ValueError, OSError) as e:
                self._send(_form(token, str(e)))
                return
            self._send(pairing.page_body(pairing.payload(key, pin, f.get("url", "")), key, pin))
            done.set()

    srv = HTTPServer(("127.0.0.1", 0), Handler)
    srv.timeout = 1
    address = f"http://127.0.0.1:{srv.server_port}/?t={token}"
    print(f"Open this page to finish setup:\n  {address}", flush=True)
    if open_browser:
        webbrowser.open(address)
    waited = 0
    while not done.is_set() and waited < 900:
        srv.handle_request()
        waited += 1
    srv.server_close()
    print("Setup saved." if done.is_set() else "Setup page closed without saving.")
    return 0 if done.is_set() else 1
