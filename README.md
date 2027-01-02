<div align="center">

<img src="docs/assets/banner.svg" alt="localStorage" width="100%">

<br>

![Android](https://img.shields.io/badge/Android-8.0%2B-111?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-111?style=for-the-badge&logo=kotlin&logoColor=white)
![Rust](https://img.shields.io/badge/Engine-Rust-111?style=for-the-badge&logo=rust&logoColor=white)
![FastAPI](https://img.shields.io/badge/Server-FastAPI-111?style=for-the-badge&logo=fastapi&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-111?style=for-the-badge)

**A self-hosted personal cloud: a small FastAPI server on your computer and a minimalist
black-and-white Android app with a Rust sync engine.**

[Getting started](docs/GETTING-STARTED.md) · [Documents control](docs/DOCUMENTS.md) · [Changelog](CHANGELOG.md) · [Releases](../../releases)

</div>

---

## How it fits together

<p align="center"><img src="docs/assets/architecture.svg" alt="Architecture: Android app, optional Cloudflare Tunnel, FastAPI server on your PC" width="100%"></p>

## Features

| Area | What you get |
| --- | --- |
| **Gallery** | Google-Photos-style timeline, rounded tiles, pinch to change density, fast scroller with date bubble, cloud-only items, automatic background backup |
| **Sync engine** | Rust (SQLite index, resumable chunked uploads, reinstall-safe reconcile, Wi-Fi/cellular rules) |
| **Music** | Manual backup of your Music folder |
| **Documents** | Manual backup **plus the new Cloud documents control**: add and delete non-photo/video files in one allotted server folder |
| **Manage** | Full remote file manager (copy, cut, rename, new folder, delete) |
| **Security** | Biometric lock, API key + PIN login, JWT sessions, login rate limiting, path-traversal-safe storage |
| **Access** | LAN or the internet via Cloudflare Tunnel; the app picks the fastest route |

## What's new in 4.0 (pre-release)

- **QR code setup**, several servers, a folder picker per server and a **Backup** tab.
- **Full-screen photo viewer**, AMOLED black theme, unlock during the splash.
- **Offline changes** are kept and sent after reconnecting.
- **Server:** guided setup with storage limit and PIN, `change-pin`, `qr`.
- **One signing key** for all future APKs ([docs/SIGNING.md](docs/SIGNING.md)). Upgrading from 3.x needs one [uninstall and clean-up](docs/SERVER-INSTALL.md#removing-an-older-version).

See [changelog.txt](changelog.txt) for the full list.

## What's new in 3.3

- **Animated start:** a splash where the logo builds itself from dots, turns into binary and dissolves into the lock screen.
- **Guided setup:** the first screen has Windows, Linux and Termux server guides. Internet access is optional and can be added later in Settings.
- **Android phone as a server** with Termux ([docs/SERVER-INSTALL.md](docs/SERVER-INSTALL.md)).
- **Gallery date bubble** while scrolling and pixel-block thumbnail reveals.
- Smaller server download (Linux package is about 18 MB).

See [changelog.txt](changelog.txt) for the full list.

## What's new in 3.2

- **Windows installer and Linux executable** with a `localstorage` command line, start-on-boot and a light-on-resources runtime ([docs/SERVER-INSTALL.md](docs/SERVER-INSTALL.md)).
- **Storage limit**: allot space to localStorage and see what is left in the app.
- **Opens offline**, with a size-limited thumbnail cache you can resize or clear ([docs/APP-GUIDE.md](docs/APP-GUIDE.md)).
- Smoother Gallery scrolling and small, quiet micro-interactions.
- Fix: unlock no longer fails with *Expected URL scheme 'http' or 'https'* when an address field is blank.

## Documents control (3.1)

The Documents tab has a **Cloud documents** button. It opens a sheet that manages one
allotted directory on your server (default `Documents/`):

- **Add files**: pick any files with the system picker; they stream straight to the server.
- **New folder** and **Delete** (files and empty folders).
- **Scoped by the server, not just the app.** Paths cannot leave the folder, and photos/videos
  are refused with `415` (the Gallery owns those).
- **Switches** in `.env`: `DOCUMENTS_FOLDER`, `DOCUMENTS_ALLOW_DELETE`, `DOCUMENTS_MAX_UPLOAD_MB`.

Details and API: [docs/DOCUMENTS.md](docs/DOCUMENTS.md).

## Documentation

| Guide | For |
| --- | --- |
| [Getting started](docs/GETTING-STARTED.md) | Install, pair, first launch, troubleshooting |
| [Server install and CLI](docs/SERVER-INSTALL.md) | Windows exe, Linux binary, autostart, quota |
| [App guide](docs/APP-GUIDE.md) | Offline mode, cache, settings |
| [Upload to GitHub](docs/GITHUB-UPLOAD.md) | Push this repo to GitHub |
| [Remote access without a domain](docs/REMOTE-ACCESS.md) | Tailscale and other free options |
| [Documents control](docs/DOCUMENTS.md) | The allotted-folder feature and its API |
| [Server installers](server/README.md) | Windows and Linux options |

## Quick start

### 1. Server (Windows or Linux)

**Easiest:** download `localStorage-Setup-<version>.exe` (Windows) or `localstorage-linux-x86_64.tar.xz` (Linux) from [Releases](../../releases). See [docs/SERVER-INSTALL.md](docs/SERVER-INSTALL.md).

**From source (needs Python):**

```powershell
# Windows (PowerShell, from the repo folder)
cd server
.\install.cmd
```

```bash
# Linux
cd server && sudo ./install.sh
```

The installer sets up Python, a service, the firewall rule, and pairing, and ends with a QR code. More options: [server/README.md](server/README.md).

### 2. Android app

1. Download the latest `.apk` from the [Releases](../../releases) page and install it on your phone (allow "install unknown apps" when asked).
2. Open the app and scan the server's QR code (`localstorage qr`).

### 3. Updating an existing server

Run the newer installer (Windows) or replace the program folder (Linux) and restart. Coming from 3.x, [clean up the old install](docs/SERVER-INSTALL.md#removing-an-older-version) first.

## Internet access without a paid domain

Use **Tailscale** (free, private, no router changes) or a Cloudflare quick tunnel. See [docs/REMOTE-ACCESS.md](docs/REMOTE-ACCESS.md).

## Configuration (`server/backend/.env`)

| Variable | Default | Meaning |
| --- | --- | --- |
| `STORAGE_ROOT` | none (set it) | Folder on the PC that the app can see |
| `HOST` / `PORT` | `0.0.0.0` / `8000` | Bind address |
| `STORAGE_QUOTA_GB` | `0` | Storage limit in GB (0 = unlimited) |
| `WORKER_THREADS` / `LOW_PRIORITY` | `8` / `true` | Keep the server light on your PC |
| `DOCUMENTS_FOLDER` | `Documents` | Allotted folder for the Documents control |
| `DOCUMENTS_ALLOW_DELETE` | `true` | `false` makes Cloud documents add-only |
| `DOCUMENTS_MAX_UPLOAD_MB` | `2048` | Per-file limit (`0` = unlimited) |

## Repository layout

```
app/        Android client (Kotlin, Jetpack Compose)
engine/     Rust sync engine (UniFFI bindings to Kotlin)
server/     FastAPI backend + Windows/Linux installers
docs/       Feature docs
.github/    CI workflow, issue and PR templates
```

## Security notes

- The API key and PIN are shown once at pairing and stored only as bcrypt hashes.
  Lost them? Delete `server/backend/data/credentials.json` and pair again.
- Never commit `.env` or `data/`. The server is exposed to the internet only through your tunnel.
- Deleting is permanent (there is no recycle bin). Turn it off with `DOCUMENTS_ALLOW_DELETE=false`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Changes are listed in [CHANGELOG.md](CHANGELOG.md).

## License

MIT. See [LICENSE](LICENSE).
