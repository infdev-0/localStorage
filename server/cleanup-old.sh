#!/usr/bin/env bash
# Cleanly removes older localStorage server installs (Linux and Termux).
#   sudo bash cleanup-old.sh --dry-run     # only show what would happen
#   sudo bash cleanup-old.sh               # Linux
#   bash cleanup-old.sh                    # Termux (no sudo)
#   add --remove-tunnel to also remove the localstorage-tunnel service
# Your shared storage folder, settings and credentials are never deleted.
set -u
DRY=0; TUNNEL=0
for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY=1 ;;
    --remove-tunnel) TUNNEL=1 ;;
    *) echo "unknown option: $arg"; exit 1 ;;
  esac
done
run() { if [ "$DRY" -eq 1 ]; then echo "would run: $*"; else "$@"; fi; }

if [[ "${PREFIX:-}" == *com.termux* ]]; then
  run pkill -f "localstorage_cli.py serve"
  run pkill -f "uvicorn main:app"
  run rm -f "$HOME/.termux/boot/localstorage.sh" "$PREFIX/bin/localstorage"
  run termux-wake-unlock
  echo "Done. Old program folders and your files were left in place."
  exit 0
fi

[ "$(id -u)" -eq 0 ] || { echo "Run with sudo."; exit 1; }
units=(localstorage)
[ "$TUNNEL" -eq 1 ] && units+=(localstorage-tunnel)
user="${SUDO_USER:-root}"
home="$(getent passwd "$user" | cut -d: -f6)"
for unit in "${units[@]}"; do
  if [ -f "/etc/systemd/system/$unit.service" ]; then
    run systemctl disable --now "$unit.service"
    run rm -f "/etc/systemd/system/$unit.service"
  fi
  if [ "$user" != root ] && [ -f "$home/.config/systemd/user/$unit.service" ]; then
    run systemctl --user -M "$user@" disable --now "$unit.service"
    run rm -f "$home/.config/systemd/user/$unit.service"
  fi
done
run systemctl daemon-reload
run rm -f /usr/local/bin/localstorage
echo "Done. Left in place: /opt/localstorage, /var/lib/localstorage, $home/.local/share/localstorage (if present) and your files."
