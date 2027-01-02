# APK signing

Android only installs an update over an app when both are signed with the same key. Builds up to 3.x used a
throwaway debug key that changed on every CI run, which caused the "package conflicts with an existing
package" error. From 4.0 every build uses one permanent key.

## One-time setup

1. Open the repository on GitHub: **Settings → Secrets and variables → Actions → New repository secret**.
2. Add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.
3. Run **Actions → Build Android APK → Run workflow**. The APK is in the `localStorage-apk` artifact.

Or from PowerShell with the GitHub CLI, in the folder that holds your key files:

```powershell
Get-Content -Raw .\KEYSTORE_BASE64.txt | gh secret set KEYSTORE_BASE64 --repo <owner>/localStorage
gh secret set KEYSTORE_PASSWORD --repo <owner>/localStorage   # paste when asked
gh secret set KEY_ALIAS --repo <owner>/localStorage
gh secret set KEY_PASSWORD --repo <owner>/localStorage
```

## Upgrading from 3.x (once)

Uninstall the old app, then install the 4.0 APK. Your files on the server are not touched; connect again by
scanning the server's QR code. Later updates install straight over the top.

## Keep the key safe

Keep the keystore and passwords private and backed up outside the repository. Anyone who has them can sign
an app that replaces yours; if you lose them, users must uninstall before the next update.

## Making your own key

```powershell
keytool -genkeypair -keystore release.jks -alias localstorage -keyalg RSA -keysize 4096 -validity 10950
[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks")) | Set-Content -NoNewline KEYSTORE_BASE64.txt
```
