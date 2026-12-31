#!/usr/bin/env bash
# Removes the localStorage services. Your shared storage folder is NEVER touched.
#   sudo ./uninstall.sh            # stop + remove services, keep install dir (credentials, config)
#   sudo ./uninstall.sh --purge    # also delete the install dir (this un-pairs the app)
set -euo pipefail
INSTALL_DIR=/opt/localstorage; PURGE=0
while [ $# -gt 0 ]; do
  case "$1" in
    --install-dir) INSTALL_DIR="$2"; shift 2 ;;
    --purge) PURGE=1; shift ;;
    -h|--help) sed -n '2,5p' "$0"; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 1 ;;
  esac
done
[ "$(id -u)" -eq 0 ] || exec sudo bash "$0" "$@"
for unit in localstorage-tunnel localstorage; do
  if [ -f "/etc/systemd/system/$unit.service" ]; then
    systemctl disable --now "$unit.service" >/dev/null 2>&1 || true
    rm -f "/etc/systemd/system/$unit.service"
    echo "removed $unit.service"
  fi
done
systemctl daemon-reload 2>/dev/null || true
if [ "$PURGE" -eq 1 ]; then rm -rf "$INSTALL_DIR"; echo "deleted $INSTALL_DIR"; else echo "kept $INSTALL_DIR (use --purge to delete)"; fi
echo "Shared storage folder was not modified."
