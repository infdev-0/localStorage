# Server installation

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
4. At the end, tick **Show my API key and PIN**. They are also saved to `localStorage-credentials.txt` on your Desktop. Enter them in the app, then **delete that file**.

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

sudo localstorage init --storage /srv/localstorage --pin 123456 --quota-gb 200
sudo localstorage autostart enable        # systemd, starts at boot
sudo localstorage firewall enable         # ufw, if installed
localstorage status
```

`init` prints your API key and PIN once. Write them down.

Without `sudo` everything lives under `~/.local/share/localstorage` and autostart uses a systemd *user* service (with linger, so it still starts at boot).

## Termux (Android phone as the server)

1. Install **Termux** from F-Droid (the Play Store version is outdated).
2. In Termux:
   ```bash
   pkg install -y git
   git clone https://github.com/infdev-0/localStorage
   bash localStorage/server/install-termux.sh --storage ~/storage/shared/localStorage
   ```
   The first run installs Python and builds a few libraries, so it takes several minutes. If you want the storage folder on your phone's shared storage (as in the example), run `termux-setup-storage` first and allow access.
3. `init` prints your API key and PIN once. Write them down.
4. Start it: `localstorage start`
5. Keep it running in the background: run `termux-wake-lock`, install **Termux:Boot** from F-Droid, open it once, then run `localstorage autostart enable` so the server starts when the phone boots.
6. Find the phone's address with `ifconfig` (look for `wlan0`). Your app address is `http://<address>:8000`.

Tips: in Android settings, set Termux's battery use to **Unrestricted** so Android does not stop it. Uploads use the phone's own storage, so the storage limit is worth setting.

## The `localstorage` command

| Command | What it does |
| --- | --- |
| `localstorage init --storage PATH [--pin N] [--quota-gb N] [--autostart [--boot]] [--firewall] [--out FILE] [--reset]` | First-time setup and pairing |
| `localstorage start` / `stop` | Run in the background / stop it |
| `localstorage serve` | Run in this window (what autostart runs) |
| `localstorage status` | Running state, folders, used / limit / free space, autostart |
| `localstorage quota [--set GB] [--unlimited]` | Show or change the storage limit |
| `localstorage autostart enable [--boot] \| disable \| status` | Start on boot (Windows `--boot` = before login, needs admin) |
| `localstorage firewall enable \| disable` | Open or close the port |
| `localstorage paths` | Where config, data and storage are |

On Windows, run `init`, `autostart` and `firewall` from an **Administrator** prompt. Open a new terminal after installing so the PATH change is picked up (only if you ticked "Add to PATH").

## Light on your PC

The server is built to stay out of the way:

- one process, a small thread pool (`WORKER_THREADS`, default 8), no per-request logging;
- runs at below-normal CPU priority (`LOW_PRIORITY=true`); on Linux the systemd unit also sets `Nice=10`, low IO priority and a soft 256 MB memory cap;
- thumbnails are made two at a time and decoded at reduced size;
- idle use is a few tens of MB of RAM and almost no CPU.

## Storage limit

Set it in the app (**Settings → Server storage**) or with `localstorage quota --set 200`. Uploads that would pass the limit (or fill the disk) are refused with `507`; nothing is deleted. The app shows what is left in the header and in Settings.

## Troubleshooting

| Problem | Fix |
| --- | --- |
| App cannot connect | `localstorage status`. Is it running? Firewall rule on? |
| Port already in use | `localstorage init --port 8001`, restart, update the app's address |
| Lost API key or PIN | `localstorage init --reset` (the app then needs the new ones) |
| Server log | `C:\ProgramData\localStorage\data\server.log` / `~/.local/share/localstorage/data/server.log` |
