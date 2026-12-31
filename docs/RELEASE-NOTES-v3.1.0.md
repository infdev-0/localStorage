# localStorage v3.1.0

**Title:** localStorage v3.1.0: Documents control and a faster Rust-powered Gallery

**Tag:** `v3.1.0`  ·  **Target:** `main`  ·  **Asset to attach:** `app-debug.apk` (rename to `localStorage-3.1.0.apk`)

---

## Highlights

- **Cloud documents control.** The Documents tab has a new button that manages one allotted folder on your server. Add any non-photo/video files, create folders, and delete. The server enforces the scope.
- **Rust sync engine.** Backup index, scanning and resumable chunked uploads now run in a native engine. Reinstalling the app no longer re-uploads photos already on the server.
- **Google-Photos-style Gallery.** Date-grouped timeline, rounded tiles, pinch to change density, fast scroller with date bubble, cloud-only items you can restore.
- **New sync indicator.** A small two-arrow glyph that spins while backing up.
- **One-command server installers** for Windows and Linux.

## Documents control

- Server routes: `/documents`, `/documents/info`, `/documents/upload`, `/documents/mkdir`, `DELETE /documents`.
- Paths cannot leave the Documents folder. Photos and videos are refused (`415`).
- Settings in `.env`: `DOCUMENTS_FOLDER`, `DOCUMENTS_ALLOW_DELETE`, `DOCUMENTS_MAX_UPLOAD_MB`.

## Fixes

- Delete requests from the app used a request form Retrofit rejects; they now work.
- Server credentials file is now owner-only.

## Upgrade notes

The app now needs the updated server (`/tree`, `/upload/session`, `/documents*`).

```powershell
# copy the new server\backend files over your old backend, then:
net stop StorageServer
net start StorageServer
```

Then install the new APK over the old one. Your existing API key and PIN keep working.

## Requirements

- Android 8.0+ (API 26), arm64 device
- Server: Windows 10/11 or Linux with Python 3.10+ (the installer sets this up)

## Known limitations

- Android build and the Windows installer have had limited testing; report problems using the issue templates.
- Deleting is permanent (no recycle bin). Set `DOCUMENTS_ALLOW_DELETE=false` for an add-only folder.
- The APK is a debug build.

## Full changelog

See [CHANGELOG.md](../CHANGELOG.md).
