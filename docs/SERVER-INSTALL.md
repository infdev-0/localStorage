# Server installation

> **Coming from 3.x?** Run the [clean-up step](#removing-an-older-version) first.

Three ways to run the server. Pick one.

| Way | For | You get |
| --- | --- | --- |
| **Windows installer** (`localStorage-Setup-<version>.exe`) | Most Windows users | Wizard, background server, start at boot, firewall rule, `localstorage` command |
| **Linux download** (`localstorage-linux-x86_64.tar.xz`) | Linux, no Python needed | Ready-to-run folder, systemd autostart |
| **Termux** | An Android phone as the server | One script, optional start at phone boot |
| Scripts (`server/install.ps1`, `server/install.sh`) | Running from source with Python | Same result, uses your Python |

Download the installer and the Linux file from the repo's **Releases** page.

## Windows installer

1. Run `localStorage-Setup-<version>.exe` (it asks for administrator rights).
2. On the setup page choose:
   - **Folder to share**: the folder the app can see.
   - **PIN**: 6 or more digits (leave empty to generate one).
   - **Storage limit (GB)**: optional.
3. Keep the boxes ticked:
   - **Start automatically when Windows starts**: the server runs at boot, even before you log in.
   - **Allow access from my home network**: opens the port on Private networks only.
4. At the end, leave **Show the QR code to connect my phone** ticked. It shows a QR code: scan it with the app (**Scan QR code**), then delete `localStorage-pairing.html` from your Desktop. Anyone who has that page can connect.

To connect another phone later: Start menu > **Connect a phone (QR code)**.

Windows may show a "SmartScreen" warning because the installer is not code-signed. Choose **More info → Run anyway**.

Files:

| What | Where |
| --- | --- |
| Program | `C:\Program Files\localStorage\localstorage.exe` |
| Settings and credentials | `C:\ProgramData\localStorage\` (`.env`, `data\`) |

Uninstall from **Settings → Apps**. It stops the server and removes the autostart task and firewall rule. Your shared folder and `C:\ProgramData\localStorage\` are kept.

## Linux

```bash
tar -xJf localstorage-linux-x86_64.tar.xz
sudo mv localstorage /opt/localstorage
sudo ln -s /opt/localstorage/localstorage /usr/local/bin/localstorage

sudo localstorage setup                   # folder, storage limit, PIN, then a QR code
# or in the browser: sudo localstorage setup --gui
sudo localstorage autostart enable        # systemd, starts at boot
sudo localstorage firewall enable         # ufw, if installed
localstorage status
```

`setup` shows how much space is free on each drive, and ends with a QR code for the app. Without a desktop, use the terminal version.

Without `sudo` everything lives under `~/.local/share/localstorage` and autostart uses a systemd *user* service (with linger, so it still starts at boot).

## Termux (Android phone as the server)

1. Install **Termux** from F-Droid (the Play Store version is outdated).
2. In Termux:
   ```bash
   pkg install -y git
   git clone https://github.com/infdev-0/localStorage
   bash localStorage/server/install-termux.sh
   ```
   The first run installs Python and builds a few libraries, so it takes several minutes. It then asks for the folder, storage limit and PIN. To store files on the phone's shared storage, run `termux-setup-storage` first, allow access, and choose `~/storage/shared/localStorage` as the folder.
3. It ends with a QR code. Scan it from another phone, or copy the printed link and paste it into the app.
4. Start it: `localstorage start`
5. Keep it running in the background: run `termux-wake-lock`, install **Termux:Boot** from F-Droid, open it once, then run `localstorage autostart enable` so the server starts when the phone boots.
6. The QR code already contains the phone's home network address. If the address changes, run `localstorage qr` again.

Tips: in Android settings, set Termux's battery use to **Unrestricted** so Android does not stop it. Uploads use the phone's own storage, so the storage limit is worth setting.

## The `localstorage` command

| Command | What it does |
| --- | --- |
| `localstorage init --storage PATH [--pin N] [--quota-gb N] [--autostart [--boot]] [--firewall] [--out FILE] [--reset]` | First-time setup and pairing |
| `localstorage setup [--gui]` | Guided setup: folder, storage limit, PIN, QR code |
| `localstorage qr [--url URL]` | Show a QR code to connect a phone (asks for the PIN). `--url` adds an internet address |
| `localstorage change-pin` | Change the PIN |
| `localstorage disks` | Free space on each drive |
| `localstorage start` / `stop` | Run in the background / stop it |
| `localstorage serve` | Run in this window (what autostart runs) |
| `localstorage status` | Running state, folders, used / limit / free space, autostart |
| `localstorage quota [--set GB] [--unlimited]` | Show or change the storage limit |
| `localstorage autostart enable [--boot] \| disable \| status` | Start on boot (Windows `--boot` = before login, needs admin) |
| `localstorage firewall enable \| disable` | Open or close the port |
| `localstorage paths` | Where config, data and storage are |

On Windows, run `init`, `setup`, `change-pin`, `autostart` and `firewall` from an **Administrator** prompt. Open a new terminal after installing so the PATH change is picked up (only if you ticked "Add to PATH").

## Light on your PC

The server is built to stay out of the way:

- one process, a small thread pool (`WORKER_THREADS`, default 8), no per-request logging;
- runs at below-normal CPU priority (`LOW_PRIORITY=true`); on Linux the systemd unit also sets `Nice=10`, low IO priority and a soft 256 MB memory cap;
- thumbnails are made two at a time and decoded at reduced size;
- idle use is a few tens of MB of RAM and almost no CPU.

## Connecting a phone

`localstorage qr` shows a QR code holding the server's home network addresses, a new access key for that phone and the PIN. Phones already connected keep working. Treat the code like a password. Internet access is optional; add it with `--url https://your-address`.

## Changing the PIN

The PIN is 6 or more digits. After changing it, update each phone: scan a new QR code, or edit it in the app under **Settings → Show login details**.

| Server | Command |
| --- | --- |
| Windows (PowerShell as Administrator) | `& "C:\Program Files\localStorage\localstorage.exe" change-pin` |
| Linux | `sudo localstorage change-pin` |
| Termux | `localstorage change-pin` |

## Storage limit

The limit is set on the server only; the app displays it. Choose it during setup, and change it any time:

```bash
localstorage disks               # free space per drive
localstorage quota --set 200     # 200 GB
localstorage quota --unlimited
```

Uploads that would pass the limit (or fill the disk) are refused with `507`; nothing is deleted.

## Removing an older version

Do this once before installing 4.0 over a 3.x (or script-based) server. Your shared folder, settings and credentials are **not** deleted. The scripts are in the repo's `server` folder.

**Windows** (PowerShell as Administrator, in the `server` folder):

```powershell
powershell -ExecutionPolicy Bypass -File .\cleanup-old.ps1 -WhatIf    # preview
powershell -ExecutionPolicy Bypass -File .\cleanup-old.ps1            # remove
```

Add `-RemoveTunnel` only if you also want the Cloudflare tunnel service removed. It is needed for internet access, so keep it if you use that.

**Linux** (`--remove-tunnel` works the same way):

```bash
sudo bash cleanup-old.sh --dry-run
sudo bash cleanup-old.sh
```

**Termux** (no `sudo`):

```bash
bash cleanup-old.sh --dry-run
bash cleanup-old.sh
```

Then install the new version as above.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| App cannot connect | `localstorage status`. Is it running? Firewall rule on? |
| Port already in use | `localstorage init --port 8001`, restart, update the app's address |
| Lost API key | `localstorage qr` issues a new one |
| Forgot the PIN | `localstorage change-pin` |
| Server log | `C:\ProgramData\localStorage\data\server.log` / `~/.local/share/localstorage/data/server.log` |
