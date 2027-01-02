# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/).

## [4.0.0-pre1] - 2027-01-02
See changelog.txt for the full list.
### Added
- QR pairing, multiple servers, per-server folder choice, Backup tab, offline change queue, full-screen viewer.
- Server `setup`, `qr`, `change-pin`, `disks`; `cleanup-old` scripts; permanent APK signing.
### Changed
- AMOLED black theme. Storage limit is set on the server only (`PUT /quota` removed).
### Fixed
- Termux install failing on the pip self-upgrade. "Delete from cloud" re-uploading the photo.

## [3.3.0-pre1] - 2027-01-01
See changelog.txt for the full list.
- Animated splash (dots to logo to binary to pixel dissolve), guided setup with Windows / Linux / Termux server guides, optional internet setup, Termux installer, Gallery date bubble and pixel-block thumbnail reveal.
- Server package is now a folder build (Linux tar.xz about 18 MB).

## [3.2.0] - 2027-01-01
### Added
- **Server packaging:** `localstorage` executable (Windows `.exe` and Linux) with a CLI (`init`, `start`, `stop`, `status`, `quota`, `autostart`, `firewall`), Inno Setup Windows installer, and a `build-server.yml` workflow that builds both and attaches them to releases.
- **Start on boot:** Windows scheduled task (at boot or logon) and systemd unit.
- **Low resource use:** single process, small thread pool, below-normal priority, reduced-size thumbnail decoding.
- **Storage limit:** `STORAGE_QUOTA_GB`, `GET/PUT /quota`, uploads refused with 507 when full; app shows free space in the header and in Settings.
- **App:** opens when the server is unreachable (offline banner, background retry); cache limit and Clear cache; Keep alive toggle; press and haptic micro-interactions.
- Docs: `SERVER-INSTALL.md`, `APP-GUIDE.md`.
### Changed
- Thumbnails are 320 px WebP/JPEG, shown on the first frame, LRU-trimmed to the cache limit; one shared image loader.
### Fixed
- Unlock failed with "Expected URL scheme 'http' or 'https' but no scheme was found for /" when an address field was blank. Addresses are now cleaned (scheme added, blanks skipped).

## [3.1.0] - 2026-12-31
### Added
- **Documents control**: server routes `/documents`, `/documents/info`, `/documents/upload`, `/documents/mkdir`, `DELETE /documents`, confined to one folder; media files refused (415).
- `.env` switches `DOCUMENTS_FOLDER`, `DOCUMENTS_ALLOW_DELETE`, `DOCUMENTS_MAX_UPLOAD_MB`.
- App: **Cloud documents** sheet on the Documents tab (add files, new folder, delete).
- `docs/REMOTE-ACCESS.md` (free ways to reach the server without a domain) and a README with banner and architecture diagram.
- Repo files: README rewrite, CONTRIBUTING, LICENSE, issue and PR templates, `docs/DOCUMENTS.md`.
### Fixed
- Documents tab: header layout no longer makes `AnimatedVisibility` ambiguous (compile error).
- Client delete calls used `@DELETE` with a body, which Retrofit rejects. Now `@HTTP(method = "DELETE", hasBody = true)`.

## [3.0.0] - 2026-12-30
### Added
- Rust sync engine, Google-Photos-style Gallery, two-arrow sync glyph.
- Resumable uploads, `/tree`, `/thumb` on the server.
- Windows and Linux installers.
