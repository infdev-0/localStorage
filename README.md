<div align="center">

# localStorage

**Your own cloud. On your own PC. In your pocket.**

A self-hosted personal cloud: a small FastAPI server on your computer and a minimalist
black-and-white Android app with a Rust sync engine.

![Android](https://img.shields.io/badge/Android-8.0%2B-000?logo=android)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-000?logo=kotlin)
![Rust](https://img.shields.io/badge/engine-Rust-000?logo=rust)
![FastAPI](https://img.shields.io/badge/server-FastAPI-000?logo=fastapi)
![License](https://img.shields.io/badge/license-MIT-000)

</div>

---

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

## What's new in 3.1: Documents control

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
| [Upload to GitHub](docs/GITHUB-UPLOAD.md) | Push this repo and build the APK |
| [Documents control](docs/DOCUMENTS.md) | The allotted-folder feature and its API |
| [Server installers](server/README.md) | Windows and Linux options |

## Quick start

### 1. Server (Windows or Linux)

```powershell
# Windows (PowerShell, from the repo folder)
cd server
.\install.cmd
```

```bash
# Linux
cd server && sudo ./install.sh
```

The installer sets up Python, a service, the firewall rule, and pairing. It prints your
**API key** and **PIN once**. Save them. More options: [server/README.md](server/README.md).

### 2. Android app (built by GitHub Actions)

Android Studio is not required.

1. Push this repo to GitHub.
2. Open **Actions → Build APK → Run workflow** (see [GITHUB_ACTIONS_SETUP.md](GITHUB_ACTIONS_SETUP.md)).
3. Download the APK artifact and sideload it.
4. Enter the API key, PIN and your server address (`http://<LAN-IP>:8000` or your tunnel URL).

### 3. Updating an existing server

```powershell
# copy the new backend files over the old ones, then
net stop StorageServer
net start StorageServer
```

The new app needs the v2 + Documents backend (`/tree`, `/upload/session`, `/documents*`).

## Configuration (`server/backend/.env`)

| Variable | Default | Meaning |
| --- | --- | --- |
| `STORAGE_ROOT` | none (set it) | Folder on the PC that the app can see |
| `HOST` / `PORT` | `0.0.0.0` / `8000` | Bind address |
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

## Verification status

| Part | Status |
| --- | --- |
| Backend (`/documents`, v2 upload, `/tree`, `/thumb`) | Live-tested against a running server |
| Rust engine | Unit and end-to-end tests pass on Linux |
| Linux installer | Tested in `--no-service` mode |
| Windows installer, systemd, Cloudflare paths | **Not tested** here |
| Android app | **Not compiled here**; the first CI build is the real check |

## Security notes

- The API key and PIN are shown once at pairing and stored only as bcrypt hashes.
  Lost them? Delete `server/backend/data/credentials.json` and pair again.
- Never commit `.env` or `data/`. The server is exposed to the internet only through your tunnel.
- Deleting is permanent (there is no recycle bin). Turn it off with `DOCUMENTS_ALLOW_DELETE=false`.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Changes are listed in [CHANGELOG.md](CHANGELOG.md).

## License

MIT. See [LICENSE](LICENSE).
