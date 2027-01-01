"""
localstorage - command line for the localStorage server.

    localstorage init --storage D:\\Share --pin 123456 --quota-gb 200 --autostart --firewall
    localstorage serve                 run the server in this window (what autostart runs)
    localstorage start | stop | status
    localstorage quota [--set GB | --unlimited]
    localstorage autostart enable [--boot] | disable | status
    localstorage firewall enable | disable
    localstorage paths | version

Works the same from source (python localstorage_cli.py ...) and as the packaged executable.
Run `init`, `autostart --boot` and `firewall` from an elevated prompt / with sudo.
"""

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

VERSION = "3.3.0"
FROZEN = getattr(sys, "frozen", False)
TASK = "LocalStorageServer"
UNIT = "localstorage.service"
FW_NAME = "localStorage Server"


def _config():
    import config  # imported lazily so `--help` is instant

    return config


def _self_cmd() -> list[str]:
    """Command that launches this program (works frozen or from source)."""
    return [sys.executable] if FROZEN else [sys.executable, str(Path(__file__).resolve())]



def _env_path() -> Path:
    return _config().HOME / ".env"


def _write_env(updates: dict[str, str]) -> None:
    path = _env_path()
    lines = path.read_text(encoding="utf-8").splitlines() if path.exists() else []
    seen = set()
    for i, ln in enumerate(lines):
        key = ln.split("=", 1)[0].strip()
        if key in updates:
            lines[i] = f"{key}={updates[key]}"
            seen.add(key)
    lines += [f"{k}={v}" for k, v in updates.items() if k not in seen]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def _port() -> int:
    return int(os.getenv("PORT", "8000"))


def _api(path: str, method="GET", body=None, token=None, timeout=3):
    req = urllib.request.Request(f"http://127.0.0.1:{_port()}{path}", method=method)
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    data = None
    if body is not None:
        data = json.dumps(body).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, data=data, timeout=timeout) as r:
        return json.loads(r.read() or b"{}")


def _running() -> bool:
    try:
        return _api("/health").get("status") == "ok"
    except Exception:
        return False


def _fmt(n) -> str:
    if n is None:
        return "unlimited"
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return f"{n:.1f} {unit}" if unit != "B" else f"{n} B"
        n /= 1024


# ---------------------------------------------------------------- serve -------------------

def _lower_priority() -> None:
    try:
        if os.name == "nt":
            import ctypes

            BELOW_NORMAL = 0x00004000
            ctypes.windll.kernel32.SetPriorityClass(ctypes.windll.kernel32.GetCurrentProcess(), BELOW_NORMAL)
        else:
            os.nice(10)
    except Exception:
        pass


def cmd_serve(a) -> int:
    cfg = _config()
    if cfg.LOW_PRIORITY:
        _lower_priority()
    import uvicorn

    from main import app

    uvicorn.run(
        app,
        host=a.host or cfg.HOST,
        port=a.port or cfg.PORT,
        workers=1,                # one process: lowest RAM
        access_log=False,         # no per-request logging overhead
        log_level="warning",
        timeout_keep_alive=15,
        limit_concurrency=64,
    )
    return 0


# ---------------------------------------------------------------- init --------------------

def cmd_init(a) -> int:
    if a.storage:
        os.environ["STORAGE_ROOT"] = str(Path(a.storage).expanduser())  # before config is imported
    cfg = _config()
    updates = {}
    if a.storage:
        updates["STORAGE_ROOT"] = str(Path(a.storage).expanduser())
    if a.port:
        updates["PORT"] = str(a.port)
    if a.quota_gb is not None:
        updates["STORAGE_QUOTA_GB"] = str(a.quota_gb)
    if updates:
        _write_env(updates)
    print(f"Config folder : {cfg.HOME}")
    if a.storage:
        Path(a.storage).expanduser().mkdir(parents=True, exist_ok=True)

    # Pair offline (same logic as the /pair endpoint). Re-run safe: refuses if already paired.
    # Reload config so the new STORAGE_ROOT is used by the modules below.
    for k, v in updates.items():
        os.environ[k] = v
    import importlib

    importlib.reload(cfg)
    import auth

    key_note = ""
    if cfg.CREDENTIALS_FILE.exists() and not a.reset:
        print("Already paired. Use --reset to create a new API key and PIN.")
    else:
        if a.reset and cfg.CREDENTIALS_FILE.exists():
            cfg.CREDENTIALS_FILE.unlink()
        pin = a.pin or "".join(str(int.from_bytes(os.urandom(1), "big") % 10) for _ in range(6))
        key = auth.pair(pin)
        text = f"API key : {key}\nPIN     : {pin}\n"
        if a.out:
            Path(a.out).write_text(
                text + "\nSave these in the app, then DELETE this file.\n", encoding="utf-8"
            )
            key_note = f"Credentials written to {a.out} - delete it after saving them."
        else:
            print("\n" + text + "\nShown once. Save them now.\n")
        if key_note:
            print(key_note)
    if a.firewall:
        cmd_firewall(argparse.Namespace(action="enable"))
    if a.autostart:
        cmd_autostart(argparse.Namespace(action="enable", boot=a.boot))
    print("Done. Start it with:  localstorage start")
    return 0


# ---------------------------------------------------------------- start/stop/status --------

def _pidfile() -> Path:
    return _config().DATA_DIR / "server.pid"


def cmd_start(_a) -> int:
    if _running():
        print("Already running.")
        return 0
    kw = {}
    if os.name == "nt":
        kw["creationflags"] = 0x00000008 | 0x08000000  # DETACHED_PROCESS | CREATE_NO_WINDOW
    else:
        kw["start_new_session"] = True
    # One-file builds: the child must unpack its own copy, or it loses its files when this process exits.
    kw["env"] = {**os.environ, "PYINSTALLER_RESET_ENVIRONMENT": "1"}
    log = open(_config().DATA_DIR / "server.log", "ab")  # errors end up here (warning level only)
    p = subprocess.Popen(_self_cmd() + ["serve"], stdin=subprocess.DEVNULL, stdout=log, stderr=log, **kw)
    _pidfile().write_text(str(p.pid))
    for _ in range(40):
        if _running():
            print(f"Started on port {_port()} (pid {p.pid}).")
            return 0
        time.sleep(0.25)
    print("Started, but it is not answering yet. Run `localstorage serve` to see errors.")
    return 1


def cmd_stop(_a) -> int:
    pf = _pidfile()
    if not pf.exists():
        print("No pid file. If a service/scheduled task runs it, stop that instead.")
        return 1
    pid = int(pf.read_text())
    try:
        if os.name == "nt":
            subprocess.run(["taskkill", "/PID", str(pid), "/T", "/F"], capture_output=True)
        else:
            os.kill(pid, 15)
    except ProcessLookupError:
        pass
    pf.unlink(missing_ok=True)
    print("Stopped.")
    return 0


def cmd_status(_a) -> int:
    cfg = _config()
    up = _running()
    print(f"Server        : {'running' if up else 'stopped'} (port {_port()})")
    print(f"Storage folder: {cfg.STORAGE_ROOT}")
    print(f"Config folder : {cfg.HOME}")
    print(f"Paired        : {'yes' if cfg.CREDENTIALS_FILE.exists() else 'no'}")
    import quota

    s = quota.summary()
    print(f"Used          : {_fmt(s['used'])}   limit: {_fmt(s['limit'])}   free: {_fmt(s['free'])}")
    print(f"Autostart     : {_autostart_state()}")
    return 0


# ---------------------------------------------------------------- quota -------------------

def cmd_quota(a) -> int:
    import quota

    if a.unlimited:
        quota.set_limit(None)
    elif a.set is not None:
        quota.set_limit(int(a.set * 1024**3))
    quota.invalidate()
    s = quota.summary()
    print(f"Used {_fmt(s['used'])} · limit {_fmt(s['limit'])} · free {_fmt(s['free'])} · disk free {_fmt(s['disk_free'])}")
    return 0


# ---------------------------------------------------------------- autostart ---------------

def _run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, **kw)


def _unit_text() -> str:
    exe = " ".join(f'"{c}"' for c in _self_cmd())
    return f"""[Unit]
Description=localStorage server
After=network-online.target
Wants=network-online.target

[Service]
ExecStart={exe} serve
Restart=on-failure
RestartSec=5
Nice=10
IOSchedulingClass=best-effort
IOSchedulingPriority=7
CPUWeight=50
MemoryHigh=256M
Environment=LOCALSTORAGE_HOME={_config().HOME}

[Install]
WantedBy={'multi-user.target' if os.geteuid() == 0 else 'default.target'}
"""


def _unit_path() -> Path:
    if os.geteuid() == 0:
        return Path("/etc/systemd/system") / UNIT
    return Path.home() / ".config" / "systemd" / "user" / UNIT


def _is_termux() -> bool:
    return "com.termux" in os.environ.get("PREFIX", "")


def _termux_boot_script() -> Path:
    return Path.home() / ".termux" / "boot" / "localstorage.sh"


def _autostart_state() -> str:
    if _is_termux():
        return "enabled" if _termux_boot_script().exists() else "disabled"
    if os.name == "nt":
        r = _run(["schtasks", "/Query", "/TN", TASK])
        return "enabled" if r.returncode == 0 else "disabled"
    return "enabled" if _unit_path().exists() else "disabled"


def cmd_autostart(a) -> int:
    action = a.action
    if _is_termux():
        # Termux has no systemd: the Termux:Boot app runs scripts from ~/.termux/boot at phone start.
        script = _termux_boot_script()
        if action == "enable":
            script.parent.mkdir(parents=True, exist_ok=True)
            script.write_text(
                "#!/data/data/com.termux/files/usr/bin/sh\ntermux-wake-lock\n"
                + " ".join(f'"{c}"' for c in _self_cmd()) + " start\n"
            )
            script.chmod(0o755)
            print("Autostart enabled. Install the Termux:Boot app and open it once so Android allows it.")
        elif action == "disable":
            script.unlink(missing_ok=True)
            print("Autostart disabled.")
        else:
            print(_autostart_state())
        return 0
    if os.name == "nt":
        if action == "enable":
            tr = " ".join(f'"{c}"' for c in _self_cmd()) + " serve"
            sched = ["/SC", "ONSTART", "/RU", "SYSTEM"] if a.boot else ["/SC", "ONLOGON"]
            r = _run(["schtasks", "/Create", "/TN", TASK, "/TR", tr, *sched, "/RL", "HIGHEST", "/F"])
            if r.returncode:
                print(r.stderr.strip() or r.stdout.strip())
                print("Tip: run from an elevated (Administrator) prompt.")
                return 1
            print(f"Autostart enabled ({'at boot' if a.boot else 'at logon'}). Starts automatically; runs at low priority.")
        elif action == "disable":
            _run(["schtasks", "/Delete", "/TN", TASK, "/F"])
            print("Autostart disabled.")
        else:
            print(_autostart_state())
        return 0
    # Linux / macOS-like with systemd
    if action == "enable":
        if not shutil.which("systemctl"):
            print("systemd not found; add `localstorage serve` to your init system manually.")
            return 1
        up = _unit_path()
        up.parent.mkdir(parents=True, exist_ok=True)
        up.write_text(_unit_text())
        sc = ["systemctl"] + ([] if os.geteuid() == 0 else ["--user"])
        _run(sc + ["daemon-reload"])
        r = _run(sc + ["enable", "--now", UNIT])
        if os.geteuid() != 0:
            _run(["loginctl", "enable-linger", os.environ.get("USER", "")])  # start at boot without login
        print(r.stderr.strip() or "Autostart enabled (starts at boot, low priority).")
    elif action == "disable":
        sc = ["systemctl"] + ([] if os.geteuid() == 0 else ["--user"])
        _run(sc + ["disable", "--now", UNIT])
        _unit_path().unlink(missing_ok=True)
        print("Autostart disabled.")
    else:
        print(_autostart_state())
    return 0


# ---------------------------------------------------------------- firewall ----------------

def cmd_firewall(a) -> int:
    port = str(_port())
    if os.name == "nt":
        _run(["netsh", "advfirewall", "firewall", "delete", "rule", f"name={FW_NAME}"])
        if a.action == "enable":
            r = _run(["netsh", "advfirewall", "firewall", "add", "rule", f"name={FW_NAME}", "dir=in",
                      "action=allow", "protocol=TCP", f"localport={port}", "profile=private"])
            print("Firewall rule added (Private networks only)." if r.returncode == 0 else r.stdout + r.stderr)
        else:
            print("Firewall rule removed.")
    elif _is_termux():
        print("Termux needs no firewall rule.")
    elif shutil.which("ufw"):
        _run(["ufw", "allow", f"{port}/tcp"] if a.action == "enable" else ["ufw", "delete", "allow", f"{port}/tcp"])
        print(f"ufw: {a.action}d port {port}.")
    else:
        print("No ufw found; open the port in your firewall manually.")
    return 0


def cmd_paths(_a) -> int:
    cfg = _config()
    print(f"Config (.env) : {cfg.HOME / '.env'}\nData          : {cfg.DATA_DIR}\nStorage root  : {cfg.STORAGE_ROOT}")
    return 0


def main(argv=None) -> int:
    p = argparse.ArgumentParser(prog="localstorage", description="localStorage server command line")
    p.add_argument("--version", action="version", version=VERSION)
    sub = p.add_subparsers(dest="cmd", required=True)

    s = sub.add_parser("serve", help="run the server in the foreground")
    s.add_argument("--host"); s.add_argument("--port", type=int); s.set_defaults(fn=cmd_serve)

    s = sub.add_parser("init", help="first-time setup and pairing")
    s.add_argument("--storage"); s.add_argument("--port", type=int); s.add_argument("--pin")
    s.add_argument("--quota-gb", type=float); s.add_argument("--out", help="write key/PIN to this file")
    s.add_argument("--reset", action="store_true", help="create new credentials")
    s.add_argument("--autostart", action="store_true"); s.add_argument("--boot", action="store_true")
    s.add_argument("--firewall", action="store_true"); s.set_defaults(fn=cmd_init)

    sub.add_parser("start", help="start in the background").set_defaults(fn=cmd_start)
    sub.add_parser("stop", help="stop the background server").set_defaults(fn=cmd_stop)
    sub.add_parser("status", help="show status and storage use").set_defaults(fn=cmd_status)
    sub.add_parser("paths", help="show config/data/storage folders").set_defaults(fn=cmd_paths)

    s = sub.add_parser("quota", help="show or set the storage limit")
    s.add_argument("--set", type=float, metavar="GB"); s.add_argument("--unlimited", action="store_true")
    s.set_defaults(fn=cmd_quota)

    s = sub.add_parser("autostart", help="start automatically on boot/login")
    s.add_argument("action", choices=["enable", "disable", "status"])
    s.add_argument("--boot", action="store_true", help="Windows: start at boot (before login), needs admin")
    s.set_defaults(fn=cmd_autostart)

    s = sub.add_parser("firewall", help="open/close the LAN port")
    s.add_argument("action", choices=["enable", "disable"]); s.set_defaults(fn=cmd_firewall)

    a = p.parse_args(argv)
    return a.fn(a) or 0


if __name__ == "__main__":
    sys.exit(main())
