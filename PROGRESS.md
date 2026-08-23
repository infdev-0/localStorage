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
