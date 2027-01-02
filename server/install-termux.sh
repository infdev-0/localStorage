#!/data/data/com.termux/files/usr/bin/bash
# localStorage server for Termux (Android). Run inside Termux:
#   bash install-termux.sh [--storage DIR] [--pin 123456] [--quota-gb N]
set -e

STORAGE="$HOME/localstorage-files"
PIN=""
QUOTA=""
while [ $# -gt 0 ]; do
  case "$1" in
    --storage) STORAGE="$2"; shift 2 ;;
    --pin) PIN="$2"; shift 2 ;;
    --quota-gb) QUOTA="$2"; shift 2 ;;
    *) echo "Unknown option $1"; exit 1 ;;
  esac
done

HERE="$(cd "$(dirname "$0")" && pwd)"
BACKEND="$HERE/backend"

echo "==> Installing packages (a few minutes the first time)"
pkg update -y
pkg install -y python python-pip python-pillow rust binutils clang make libffi openssl

echo "==> Installing Python libraries"
# Never upgrade pip itself on Termux: it is managed by `pkg` and pip refuses to replace it.
export ANDROID_API_LEVEL="${ANDROID_API_LEVEL:-$(getprop ro.build.version.sdk 2>/dev/null || echo 24)}"
pip install -r "$BACKEND/requirements-termux.txt"

# Make the command available as `localstorage`
mkdir -p "$PREFIX/bin"
cat > "$PREFIX/bin/localstorage" <<WRAP
#!/data/data/com.termux/files/usr/bin/bash
exec python "$BACKEND/localstorage_cli.py" "\$@"
WRAP
chmod +x "$PREFIX/bin/localstorage"

echo "==> Setting up"
if [ -t 0 ] && [ -z "$PIN$QUOTA" ] && [ "$STORAGE" = "$HOME/localstorage-files" ]; then
  localstorage setup          # asks for folder, storage limit and PIN, then shows the QR code
else
  ARGS=(init --storage "$STORAGE")
  [ -n "$PIN" ] && ARGS+=(--pin "$PIN")
  [ -n "$QUOTA" ] && ARGS+=(--quota-gb "$QUOTA")
  localstorage "${ARGS[@]}"
fi

echo
echo "Start it:            localstorage start"
echo "Connect a phone:     localstorage qr"
echo "Keep it running:     termux-wake-lock    (and install Termux:Boot, then: localstorage autostart enable)"
