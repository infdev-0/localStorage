> Legacy client overview, kept for reference. The up-to-date entry point is the root [README](../README.md).

# Storage Client (Android)

A minimalist black-and-white file client for your PC storage server, with
four tabs: **Gallery** (auto-backed-up photos/videos, Google-Photos-style
grid), **Music** (manual backup), **Documents** (manual backup), and
**Manage** (full remote file manager - cut/copy/paste/rename/new folder on
your PC's root folder).

## Architecture at a glance

```
MainActivity
 ├─ Permissions screen   (All-files-access, one-time)
 ├─ Setup screen         (paste api_key/login_code/URLs, one-time)
 ├─ Locked screen        (fingerprint gate)
 └─ MainAppScaffold       (after unlock)
     ├─ Top bar: LocalhostLogo + Lock button
     ├─ TabRow: Gallery | Music | Documents | Manage
     └─ AnimatedContent switches screens with a fade
```

- **Gallery** scans `DCIM/`, `Pictures/`, `Movies/` on-device and shows a
  3-column thumbnail grid. Nothing here needs a button - `GalleryBackupWorker`
  (WorkManager) runs every 15 minutes in the background and uploads any file
  not yet marked backed-up (tracked in `BackupStateStore`), landing in a
  `Photos and Videos/` folder on the server, mirroring the on-device
  subfolder structure.
- **Music** scans the device `Music/` folder. Tap songs to select them, then
  the "Back up N selected" button uploads only those, to a `Music/` folder
  on the server. Nothing uploads automatically.
- **Documents** works identically, scanning `Documents/`, uploading to a
  `Documents/` folder on the server, manual only.
- **Manage** is a full file manager talking directly to your server's root
  folder (the same one `/files`, `/mkdir`, `/move`, `/copy`, `/rename`,
  `/files DELETE` expose) — navigate folders, long-press to multi-select,
  cut/copy/paste, rename, create folders, delete.

## Required backend version

This app needs the **updated** backend with `/mkdir`, `/move`, `/copy`, and
`/rename` endpoints (added alongside this app) — make sure you're running
the latest `backend` folder on your PC, not an earlier version.

## Permissions

The app requests **"All files access"** (`MANAGE_EXTERNAL_STORAGE`) rather
than the narrower media permissions, because the Manage tab and Documents
tab need to read/write anywhere in shared storage, not just
photos/videos/audio. This is normal for file-manager-style apps (same
category as Solid Explorer, MiXplorer, etc.) — Android will show a
dedicated settings screen on first launch to grant it.

## Opening and running

1. Android Studio → **Open** → select the `android` folder.
2. Let Gradle sync (first sync needs internet to fetch dependencies,
   including Coil, WorkManager, and Navigation Compose - newly added for
   this version).
3. Run on a real device (fingerprint testing needs real hardware, not the
   emulator).
4. First launch: grant All-files-access → paste your `api_key`/login
   code/LAN URL/internet URL → unlock with fingerprint.

## Design notes

- **Theme** (`ui/theme/Theme.kt`): pure black/white palette, no accent
  color — active states are shown via weight/contrast (bold text, filled
  vs outline icons), not color, both in light and dark mode.
- **Logo** (`ui/components/LocalhostLogo.kt`): a small `Canvas`-drawn
  mark (a ">" prompt + cursor, evoking "localhost") rendered in the
  current theme color — no bitmap asset, so it's always crisp and
  theme-correct.
- **Icons**: Material's Outlined icon set (`PhotoLibrary`, `MusicNote`,
  `Description`, `Folder`) — deliberately plain line icons to match the
  minimalist brief.
- **Animation**: tab switches use `AnimatedContent` with a fade;
  selection FABs (paste, backup) slide in/out; gallery thumbnails fade in
  as they load. All standard Compose animation APIs, tuned for smooth
  scrolling without custom frame-timing code.

## Known simplifications (flagged intentionally, not bugs)

- `Delete` in the Manage tab only removes **empty** folders (see backend
  `storage.py`) — a deliberate safety choice to avoid an app bug wiping a
  whole tree in one tap. Deleting a non-empty folder currently fails; say
  the word if you'd rather have recursive delete with a confirmation
  dialog instead.
- The background Gallery backup logs in using the stored `api_key`/login
  code directly (bypassing the fingerprint prompt) since WorkManager can
  run with the app fully closed — the fingerprint gate protects the
  foreground UI, not the background sync service, which is the same
  trust model most auto-backup apps use.
- Gallery/Music/Documents scan on-device folders directly by path
  (`DCIM/`, `Music/`, `Documents/` etc.) rather than via MediaStore —
  simpler and consistent with the Manage tab's direct file access, at the
  cost of not picking up files outside those specific top-level folders.


## Repo layout (v3)

| Path | What |
|---|---|
| `app/` | Android client (Kotlin + Compose) |
| `engine/` | Rust core (media index, timeline, sync, upload) - built by CI with cargo-ndk |
| `server/` | FastAPI backend + one-command installers for Windows and Linux (`server/README.md`) |
