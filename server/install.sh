#!/usr/bin/env bash
# =============================================================================
# localStorage server installer - Linux (systemd)
#
#   sudo ./install.sh                       # defaults: /opt/localstorage, port 8000
#   sudo ./install.sh --storage /data/photos --port 8000
#   sudo ./install.sh --hostname storage.example.com   # also sets up a Cloudflare Tunnel
#
# What it does (safe to re-run to update; your data/ and .env are kept):
#   1. makes sure Python 3.10+ (and venv) exists, installing it with your package manager
#   2. copies the backend to the install dir and builds a virtualenv
#   3. writes .env (storage folder + port), pairs the server (API key + login PIN)
#   4. installs + starts a systemd service that restarts on failure and starts on boot
#   5. optionally installs cloudflared and a systemd service for a named tunnel
# =============================================================================
set -euo pipefail

INSTALL_DIR=/opt/localstorage
PORT=""
STORAGE=""
PIN=""
HOSTNAME_=""
TUNNEL_NAME="storage-tunnel"
NO_SERVICE=0
GUI=0
QUOTA=""
ORIG_ARGS=("$@")

say()  { printf '\033[1m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[33mwarning:\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
  cat <<'USAGE'

Options:
  --install-dir DIR     where to install            (default /opt/localstorage)
  --storage DIR         folder to share with the app (default ~/localStorage of the invoking user)
  --port N              TCP port                     (default 8000)
  --pin NNNNNN          login PIN, 6+ digits         (default: random)
  --hostname HOST       set up Cloudflare Tunnel for HOST (e.g. storage.example.com)
  --tunnel-name NAME    tunnel to create/reuse       (default storage-tunnel)
  --gui                 set folder, storage limit and PIN in a web page
  --quota-gb N          storage limit in GB          (default: no limit)
  --no-service          do not create systemd units; creates run.sh instead
  -h, --help
USAGE
}

while [ $# -gt 0 ]; do
  case "$1" in
    --install-dir) INSTALL_DIR="$2"; shift 2 ;;
    --storage)     STORAGE="$2"; shift 2 ;;
    --port)        PORT="$2"; shift 2 ;;
    --pin)         PIN="$2"; shift 2 ;;
    --hostname)    HOSTNAME_="$2"; shift 2 ;;
    --tunnel-name) TUNNEL_NAME="$2"; shift 2 ;;
    --no-service)  NO_SERVICE=1; shift ;;
    --gui)         GUI=1; shift ;;
    --quota-gb)    QUOTA="$2"; shift 2 ;;
    -h|--help)     usage; exit 0 ;;
    *) die "unknown option: $1 (see --help)" ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SRC="$SCRIPT_DIR/backend"
[ -f "$SRC/main.py" ] || die "backend/ folder not found next to install.sh"

# ---- privileges --------------------------------------------------------------------------------
parent="$(dirname "$INSTALL_DIR")"
if [ "$(id -u)" -ne 0 ]; then
  if [ "$NO_SERVICE" -eq 0 ] || [ ! -w "$parent" ]; then
    command -v sudo >/dev/null || die "run as root (sudo not found)"
    say "Re-running with sudo..."
    exec sudo -E bash "$0" "${ORIG_ARGS[@]}"
  fi
fi

RUN_USER="${SUDO_USER:-$(id -un)}"
RUN_HOME="$(getent passwd "$RUN_USER" | cut -d: -f6)"
[ -n "$STORAGE" ] || STORAGE="$RUN_HOME/localStorage"
as_user() { if [ "$(id -u)" -eq 0 ] && [ "$RUN_USER" != root ]; then runuser -u "$RUN_USER" -- "$@"; else "$@"; fi; }

# ---- 1. Python ---------------------------------------------------------------------------------
find_python() {
  for c in python3.13 python3.12 python3.11 python3.10 python3; do
    if command -v "$c" >/dev/null 2>&1 && "$c" -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)' 2>/dev/null; then
      echo "$c"; return 0
    fi
  done
  return 1
}
pkg_install() {
  if   command -v apt-get >/dev/null; then DEBIAN_FRONTEND=noninteractive apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq "$@"
  elif command -v dnf     >/dev/null; then dnf install -y -q "$@"
  elif command -v pacman  >/dev/null; then pacman -Sy --noconfirm --needed "$@"
  elif command -v zypper  >/dev/null; then zypper --non-interactive install "$@"
  else die "no supported package manager found; install Python 3.10+ manually and re-run"; fi
}
if ! PY="$(find_python)"; then
  say "Installing Python 3..."
  if command -v pacman >/dev/null; then pkg_install python python-pip; else pkg_install python3 python3-pip python3-venv; fi
  PY="$(find_python)" || die "Python 3.10+ is required but could not be installed (your distro's python3 is too old)"
fi
say "Using $($PY --version)"

# ---- 2. Files + virtualenv -------------------------------------------------------------------
say "Installing backend to $INSTALL_DIR"
mkdir -p "$INSTALL_DIR/backend"
tar -C "$SRC" --exclude=./data --exclude=./venv --exclude=./.env --exclude='__pycache__' -cf - . | tar -C "$INSTALL_DIR/backend" -xf -

if [ ! -x "$INSTALL_DIR/venv/bin/python" ]; then
  if ! "$PY" -m venv "$INSTALL_DIR/venv" 2>/dev/null; then
    command -v apt-get >/dev/null && pkg_install python3-venv
    rm -rf "$INSTALL_DIR/venv"; "$PY" -m venv "$INSTALL_DIR/venv" || die "could not create a virtualenv"
  fi
fi
say "Installing Python dependencies (first run takes a minute)..."
"$INSTALL_DIR/venv/bin/pip" install -q --upgrade pip
"$INSTALL_DIR/venv/bin/pip" install -q -r "$INSTALL_DIR/backend/requirements.txt"

# ---- 3. Config + pairing -----------------------------------------------------------------------
ENV_FILE="$INSTALL_DIR/backend/.env"
if [ ! -f "$ENV_FILE" ] || [ -n "$PORT" ] || [ "$STORAGE" != "$RUN_HOME/localStorage" ]; then
  PORT="${PORT:-8000}"
  printf 'STORAGE_ROOT=%s\nHOST=0.0.0.0\nPORT=%s\n' "$STORAGE" "$PORT" > "$ENV_FILE"
fi
PORT="$(sed -n 's/^PORT=//p' "$ENV_FILE" | head -1)"; PORT="${PORT:-8000}"
STORAGE="$(sed -n 's/^STORAGE_ROOT=//p' "$ENV_FILE" | head -1)"

mkdir -p "$STORAGE" "$INSTALL_DIR/backend/data"
chown -R "$RUN_USER":"$(id -gn "$RUN_USER")" "$INSTALL_DIR" "$STORAGE"
chmod 700 "$INSTALL_DIR/backend/data"

CLI=("$INSTALL_DIR/venv/bin/python" "$INSTALL_DIR/backend/localstorage_cli.py")
printf '#!/bin/sh\nexec "%s" "%s" "$@"\n' "${CLI[0]}" "${CLI[1]}" > /usr/local/bin/localstorage 2>/dev/null \
  && chmod +x /usr/local/bin/localstorage || warn "could not create /usr/local/bin/localstorage"

# First run: ask for the limit and PIN here, or in the browser with --gui.
if [ ! -f "$INSTALL_DIR/backend/data/credentials.json" ]; then
  if [ "$GUI" -eq 1 ]; then
    say "Opening the setup page"
    as_user "${CLI[@]}" setup --gui || die "setup was not completed"
    PORT="$(sed -n 's/^PORT=//p' "$ENV_FILE" | head -1)"; PORT="${PORT:-8000}"
    STORAGE="$(sed -n 's/^STORAGE_ROOT=//p' "$ENV_FILE" | head -1)"
  elif [ -t 0 ]; then
    as_user "${CLI[@]}" disks
    [ -n "$QUOTA" ] || read -r -p "Storage limit in GB (Enter = no limit): " QUOTA
    [ -n "$PIN" ] || read -r -p "PIN, 6 or more digits (Enter = random): " PIN
  fi
fi
if [ -n "$QUOTA" ]; then
  [[ "$QUOTA" =~ ^[0-9]+([.][0-9]+)?$ ]] || die "the storage limit must be a number of GB"
  as_user "${CLI[@]}" quota --set "$QUOTA" >/dev/null
fi

API_KEY=""
if [ -f "$INSTALL_DIR/backend/data/credentials.json" ]; then
  say "Already paired - keeping existing API key and PIN"
else
  if [ -z "$PIN" ]; then PIN="$("$INSTALL_DIR/venv/bin/python" -c 'import secrets;print(f"{secrets.randbelow(10**6):06d}")')"; fi
  [[ "$PIN" =~ ^[0-9]{6,}$ ]] || die "--pin must be 6 or more digits"
  say "Pairing"
  API_KEY="$(cd "$INSTALL_DIR/backend" && as_user "$INSTALL_DIR/venv/bin/python" -c 'import sys, auth; print(auth.pair(sys.argv[1]))' "$PIN")" \
    || die "pairing failed"
fi

# ---- 4. Service --------------------------------------------------------------------------------
if [ "$NO_SERVICE" -eq 1 ]; then
  cat > "$INSTALL_DIR/run.sh" <<RUN
#!/usr/bin/env bash
cd "$INSTALL_DIR/backend" && exec "$INSTALL_DIR/venv/bin/uvicorn" main:app --host 0.0.0.0 --port $PORT
RUN
  chmod +x "$INSTALL_DIR/run.sh"; chown "$RUN_USER" "$INSTALL_DIR/run.sh"
  say "No service created. Start the server with: $INSTALL_DIR/run.sh"
else
  command -v systemctl >/dev/null || die "systemd not found; re-run with --no-service"
  say "Creating systemd service"
  cat > /etc/systemd/system/localstorage.service <<UNIT
[Unit]
Description=localStorage personal cloud server
After=network-online.target
Wants=network-online.target

[Service]
User=$RUN_USER
WorkingDirectory=$INSTALL_DIR/backend
ExecStart=$INSTALL_DIR/venv/bin/uvicorn main:app --host 0.0.0.0 --port $PORT
Restart=always
RestartSec=3
NoNewPrivileges=true

[Install]
WantedBy=multi-user.target
UNIT
  systemctl daemon-reload
  systemctl enable localstorage.service >/dev/null 2>&1
  systemctl restart localstorage.service
  for _ in $(seq 1 30); do
    curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && { HEALTHY=1; break; }; sleep 1
  done
  [ "${HEALTHY:-0}" = 1 ] && say "Server is up on port $PORT" || warn "server did not answer /health yet - check: journalctl -u localstorage -n 50"

  UFW_STATE="$(command -v ufw >/dev/null && ufw status 2>/dev/null || true)"
  if [[ "$UFW_STATE" == *"Status: active"* ]]; then
    say "Opening port $PORT to your local network in ufw"
    for net in 192.168.0.0/16 10.0.0.0/8 172.16.0.0/12; do ufw allow from "$net" to any port "$PORT" proto tcp >/dev/null; done
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state >/dev/null 2>&1; then
    say "Opening port $PORT in firewalld"
    firewall-cmd --permanent --add-port="$PORT/tcp" >/dev/null && firewall-cmd --reload >/dev/null
  fi
fi

# ---- 5. Cloudflare Tunnel (optional) -----------------------------------------------------------
if [ -n "$HOSTNAME_" ]; then
  say "Setting up Cloudflare Tunnel for $HOSTNAME_"
  if ! command -v cloudflared >/dev/null; then
    case "$(uname -m)" in x86_64) A=amd64 ;; aarch64|arm64) A=arm64 ;; armv7l|armv6l) A=arm ;; *) die "unsupported CPU for cloudflared" ;; esac
    curl -fsSL -o /usr/local/bin/cloudflared "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-$A"
    chmod +x /usr/local/bin/cloudflared
  fi
  CF_HOME="$RUN_HOME/.cloudflared"
  if [ ! -f "$CF_HOME/cert.pem" ]; then
    echo; echo "A browser login is needed once. Open the URL below on any device, pick your domain, authorise."
    as_user cloudflared tunnel login
  fi
  TID="$(as_user cloudflared tunnel list 2>/dev/null | awk -v n="$TUNNEL_NAME" '$2==n {print $1}' || true)"
  if [ -z "$TID" ]; then
    as_user cloudflared tunnel create "$TUNNEL_NAME"
    TID="$(as_user cloudflared tunnel list 2>/dev/null | awk -v n="$TUNNEL_NAME" '$2==n {print $1}')"
  fi
  [ -n "$TID" ] || die "could not find tunnel id for $TUNNEL_NAME"
  as_user cloudflared tunnel route dns -f "$TUNNEL_NAME" "$HOSTNAME_" || warn "DNS route failed (maybe it already exists)"
  mkdir -p /etc/cloudflared
  cp "$CF_HOME/$TID.json" "/etc/cloudflared/$TID.json"; chmod 600 "/etc/cloudflared/$TID.json"
  cat > /etc/cloudflared/config.yml <<CFG
tunnel: $TID
credentials-file: /etc/cloudflared/$TID.json
ingress:
  - hostname: $HOSTNAME_
    service: http://localhost:$PORT
  - service: http_status:404
CFG
  if [ "$NO_SERVICE" -eq 0 ]; then
    cat > /etc/systemd/system/localstorage-tunnel.service <<UNIT
[Unit]
Description=localStorage Cloudflare Tunnel
After=network-online.target localstorage.service
Wants=network-online.target

[Service]
ExecStart=/usr/local/bin/cloudflared --no-autoupdate --config /etc/cloudflared/config.yml tunnel run
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
    systemctl daemon-reload
    systemctl enable --now localstorage-tunnel.service >/dev/null 2>&1
    say "Tunnel running: https://$HOSTNAME_"
  else
    say "Start the tunnel with: cloudflared --config /etc/cloudflared/config.yml tunnel run"
  fi
fi

# ---- Summary -----------------------------------------------------------------------------------
LAN_IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
echo
echo "=============================================================="
echo " localStorage server installed"
echo "=============================================================="
echo " Shared folder : $STORAGE"
echo " Local URL     : http://${LAN_IP:-<this-pc-ip>}:$PORT"
[ -n "$HOSTNAME_" ] && echo " Internet URL  : https://$HOSTNAME_"
if [ -n "$API_KEY" ]; then
  echo
  echo " Enter these in the app's setup screen. They are shown ONCE:"
  echo "   API key    : $API_KEY"
  echo "   Login PIN  : $PIN"
  echo
  echo " Or scan this with the app:"
  as_user env LOCALSTORAGE_API_KEY="$API_KEY" LOCALSTORAGE_PIN="$PIN" "${CLI[@]}" qr || true
else
  echo " Already paired. Connect another phone: sudo localstorage qr    New PIN: sudo localstorage change-pin"
fi
echo
if [ "$NO_SERVICE" -eq 0 ]; then echo " Manage: systemctl status|restart|stop localstorage   logs: journalctl -u localstorage -f"; fi
echo "=============================================================="
