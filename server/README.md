# localStorage server - installer

One command sets up the backend: Python + virtualenv, config, pairing (API key + login PIN),
an auto-starting service, firewall rule, and (optionally) your Cloudflare Tunnel.
Re-running it **updates** the server and keeps your data, `.env` and credentials.

## Windows

Open PowerShell **as Administrator** in this folder (or just double-click `install.cmd`):

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
# custom folder / port / tunnel:
powershell -ExecutionPolicy Bypass -File .\install.ps1 -StorageRoot D:\Photos -Port 8000 -Hostname storage.yourdomain.com
```

Installs to `C:\ProgramData\LocalStorage`, registers the **LocalStorageServer** service (NSSM; falls back
to a Scheduled Task), opens the port on the *Private* network profile, and prints the API key + PIN once.

Manage: `Restart-Service LocalStorageServer` - logs in `C:\ProgramData\LocalStorage\logs`.
Remove: `.\uninstall.ps1` (add `-Purge` to also delete credentials). Your storage folder is never touched.

## Linux (systemd)

```bash
sudo ./install.sh
# custom folder / port / tunnel:
sudo ./install.sh --storage /data/photos --port 8000 --hostname storage.yourdomain.com
./install.sh --help
```

Installs to `/opt/localstorage`, creates the `localstorage` systemd service (starts on boot, restarts on failure),
opens the port to your LAN in ufw/firewalld if active, and prints the API key + PIN once. Works on apt, dnf,
pacman and zypper distros. No systemd (container, WSL1)? add `--no-service` and use the generated `run.sh`.

Manage: `systemctl status|restart localstorage` - logs: `journalctl -u localstorage -f`.
Remove: `sudo ./uninstall.sh` (add `--purge` to also delete credentials).

## Cloudflare Tunnel (`--hostname` / `-Hostname`)

Needs a domain on Cloudflare. The installer downloads `cloudflared`, asks you to authorise **once** in a browser,
creates (or reuses) the tunnel named `storage-tunnel`, routes the hostname's DNS to it, and runs it as a service.
Skip the flag if you only use the app on your home Wi-Fi.

## Pairing

The API key and PIN are generated during install and **shown once**. Type them into the app's setup screen
(LAN URL = `http://<this-pc-ip>:8000`, internet URL = `https://your-hostname`). To re-pair: delete
`<install dir>\backend\data\credentials.json` and run the installer again.

## What the server supports (v2)

`/tree` (one-call recursive listing, used by the app to avoid re-uploading after a reinstall),
resumable chunked uploads (`/upload/session`), thumbnails (`/thumb`), streaming legacy `/upload`.

## Connecting phones, PIN and storage limit

`localstorage qr`, `localstorage change-pin` and `localstorage quota --set <GB>`; see [SERVER-INSTALL.md](../docs/SERVER-INSTALL.md). To remove an older install, use `cleanup-old.ps1` (Windows) or `cleanup-old.sh` (Linux, Termux).
