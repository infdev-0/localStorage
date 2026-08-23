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
