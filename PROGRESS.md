# Build Progress Tracker (Round 3)

## Carried over from interruption
- [x] A. Background sync foreground service (silent notification) + boot receiver
      + WorkManager foreground-promotion fallback
- [x] B. Reactive backup-state icons via BackupEvents bus - wired into
      BackupStateStore, SyncStatusButton's sheet, and Gallery/Music/Documents
      per-item icons
- [x] C. Cheap directory-signature check (DirectoryChangeDetector) so
      Gallery/Music/Documents skip full rescans on tab switch when nothing
      changed; Manage skips network calls entirely on tab switch (no cheap
      remote-change check is possible, so it just doesn't auto-reload there)
- [x] D. Pull-to-refresh spinner now purely gesture-driven (PullToRefreshWrapper
      rewritten, no longer wired to any external "loading" boolean)
- [x] E. Uninstall/reinstall duplicate-backup fix (BackupEngine checks
      remote existence before uploading)
- [x] F. Exclude folders from Gallery auto-backup (ExcludedFoldersStore +
      FolderDiscovery + ExcludedFoldersSheet, wired into Cloud Status sheet)
- [x] G. Settings tab: editable login credentials with eye-toggle hidden fields
      (API key, login code, LAN URL, Internet URL - each with its own Save)

## Status: ALL ITEMS COMPLETE - final consistency sweep done, packaging

## Crash fix round (post-login biometric crash)
- [x] BiometricAuthHelper: root cause was combining BIOMETRIC_STRONG |
      DEVICE_CREDENTIAL on devices without a secure lock screen configured -
      now checks KeyguardManager.isDeviceSecure() first, falls back to
      biometric-only otherwise, and the whole call is wrapped in try/catch
- [x] BackgroundSyncService.start()/wake() - now catch-and-ignore instead of
      propagating (foreground service start can rarely be refused on some
      OEM/Doze edge cases even from allowed contexts)
- [x] BackgroundSyncService.onCreate() - wrapped, calls stopSelf() on failure
      instead of crashing the host process
- [x] BackgroundSyncService's sync loop - added CoroutineExceptionHandler +
      per-iteration try/catch so one bad pass can't kill the loop or the app
- [x] GalleryBackupWorker.doWork() - wrapped, returns Result.retry() on
      unexpected failure instead of an uncaught exception

Audited and confirmed already-safe: ThumbnailCache, LivePhotoDetector
(MediaMetadataRetriever calls), FullScreenMediaViewer's dialog-window
inset manipulation (already null-safe).

## Crash fix round 2 (still crashing on lock screen after round 1)
- [x] BiometricAuthHelper: broadened catch from Exception to Throwable -
      a library version mismatch between androidx.biometric and
      androidx.fragment can surface as NoSuchMethodError/AbstractMethodError/
      LinkageError, which extend Error not Exception, and were NOT being
      caught by the round-1 fix
- [x] Added activity.isFinishing/isDestroyed guard before calling into
      BiometricPrompt (FragmentManager-related crashes can occur when
      called during an Activity lifecycle transition)
- [x] Broadened all remaining Exception-only catches in
      BackgroundSyncService.kt and GalleryBackupWorker.kt to Throwable for
      consistency

STILL UNCONFIRMED without an actual stack trace - asked user for logcat
output to pinpoint the exact line if this round doesn't resolve it.

## ACTUAL crash root cause found (via logcat)
Real stack trace showed the true cause, unrelated to biometrics entirely:

    IllegalArgumentException: foregroundServiceType 0x00000001 is not a
    subset of foregroundServiceType attribute 0x00000000 in service
    element of manifest file
    at androidx.work.impl.foreground.SystemForegroundService$Api31Impl.startForeground
    at androidx.work.impl.foreground.SystemForegroundService$1.run

GalleryBackupWorker's setForeground(ForegroundInfo(..., FOREGROUND_SERVICE_TYPE_DATA_SYNC))
routes through WorkManager's own internal SystemForegroundService, whose
default manifest entry (bundled in the androidx.work library) declares no
foregroundServiceType. Android 14+ requires the type passed to
startForeground() to be a declared subset for that exact service
component. Crashed the whole app process asynchronously via a Handler
callback - notably OUTSIDE any try/catch in GalleryBackupWorker's own
function body, which is why the round-1 and round-2 defensive try/catch
fixes (though good practice) could never have actually caught this one.

- [x] Fixed via AndroidManifest.xml: added
      <service android:name="androidx.work.impl.foreground.SystemForegroundService"
               android:foregroundServiceType="dataSync" tools:node="merge" />
      which merges the required type declaration onto WorkManager's library-
      provided service component.

This is very likely the actual, complete fix - it explains "crashes on
lock screen" precisely (the periodic worker can fire from the background
at any time, killing the whole process including the visible UI,
regardless of which screen is on top when it happens to run).


---

## Round 4 - Rust engine + Google-Photos-style Gallery + installers  (v test_3.0.0-rust)

Status: code complete; **needs one CI run to compile the Android side** (see "Verified vs not").

### What changed
* `engine/` (new, Rust): SQLite media index, incremental scan (filename date -> EXIF -> mtime),
  day-grouped timeline with Google-Photos labels (Today / Yesterday / "Mon, 23 Mar"), sync queue (newest first,
  retry back-off), resumable 4 MiB-chunk upload, LAN->internet route probing, one-call server reconcile
  (reinstall-safe), restore of cloud-only photos, network policy (Wi-Fi/cellular/paused). Exposed through UniFFI.
* Kotlin side: `engine/EngineHolder.kt` (single owner + central status poller), `BackupEngine` (thin bounded wrapper
  for the WorkManager fallback), `BackgroundSyncService` (MediaStore ContentObserver -> instant scan; notification
  mirrors engine status), `GalleryScreen` rewritten on top of the engine (paged timeline, rounded tiles, pinch density
  2-5 columns, fast scroller with date bubble, selection, cloud-only tiles via `/thumb`), `SyncArrows` (the two
  spinning arrows - the only new glyph; drawn in Canvas, no asset).
* Backend v2: `/tree`, `/upload/session` (resumable), `/thumb`, streamed `/upload`, `credentials.json` now 0600.
* `server/`: backend + `install.ps1` / `install.sh` (+ uninstall).
* CI: Rust toolchain, `cargo-ndk` arm64 build, bindings generated from the host build, then Gradle.
  Gradle changes are additive only: `net.java.dev.jna:jna@aar`, `abiFilters arm64-v8a`.

### Update the server first
Copy `server/backend/*.py` over the old backend (or run the installer), then restart `StorageServer`.
The new app needs `/tree` and `/upload/session`.

### Verified vs not
* Rust engine: 6 unit tests + end-to-end test against the real FastAPI server (upload, policy gating, reinstall
  with no re-upload, cloud-only restore, bad credentials) - all pass on the host.
* Backend v2: live test incl. interrupted + resumed upload.
* Linux installer: ran for real in no-service mode (install, pair, serve, login, idempotent re-run); shellcheck clean.
* NOT verified here: the Android compile (no SDK/Maven in the sandbox - only a Kotlin *parse* check), the Android
  cross-compile of the Rust crate, the systemd paths, and **install.ps1 (no PowerShell available - reviewed by hand)**.

## Round 5 (2026-12-31): Documents control + repo docs
- DONE server: `documents.py` router (list/upload/mkdir/delete), config + `.env.example` switches; live test `test_docs.py` passed.
- DONE app: `CloudDocumentsSheet.kt`, `StorageApi`/`FileRepository`/`Models` additions, button on Documents tab; `@DELETE`+body fixed with `@HTTP`.
- DONE docs: README rewrite (old one in docs/CLIENT-OVERVIEW.md), CHANGELOG, LICENSE, CONTRIBUTING, `.github` templates, docs/DOCUMENTS.md. Version 3.1.0 (code 4).
- NOT VERIFIED: Android compile (first CI run decides).
