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
