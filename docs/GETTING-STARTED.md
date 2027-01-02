# Getting started

Four steps, about 15 minutes.

## 1. Install the server on your PC
Easiest: run the Windows installer or the Linux executable from the Releases page ([details](SERVER-INSTALL.md)). Or use the scripts below.
**Windows** (PowerShell as normal user; it asks for admin itself):
```powershell
cd server
.\install.cmd
```
**Linux:**
```bash
cd server && sudo ./install.sh
```
The installer asks for the folder to share, installs a background service, opens the firewall for your home network, and prints the **API key** and **PIN**. It ends with a QR code for the app.

Check it works: open `http://localhost:8000/health`. You should see `{"status":"ok","paired":true}`.

## 2. (Optional) Reach it from anywhere
Use a Cloudflare Tunnel, for example `https://storage.yourdomain.com`. The installer can set this up (`install.ps1 -Hostname ...`, see [server/README.md](../server/README.md)). On home Wi-Fi the app uses your LAN address automatically.

## 3. Install the app
Download the `.apk` from the repo's **Releases** page and install it on your phone.

## 4. First launch
1. Allow **All files access** when asked.
2. Tap **Scan QR code** and scan the code from your server (run `localstorage qr` to show it again).
3. Choose which folders to back up, then unlock with face, fingerprint or screen lock.

## Everyday use
| Tab | What to do |
| --- | --- |
| Gallery | Nothing. New photos and videos back up on their own. |
| Music | Tap songs, then back them up. |
| Documents | Back up local files, or tap **Cloud documents** to add and delete files on the server ([details](DOCUMENTS.md)). |
| Manage | Browse and organise everything on the server. |

## Updating later
Run the newer server installer, install the newest APK over the old app. Coming from 3.x, uninstall the old app once and run the server [clean-up](SERVER-INSTALL.md#removing-an-older-version).

## Troubleshooting
| Problem | Fix |
| --- | --- |
| App can't connect on Wi-Fi | Phone and PC on the same network? Is the service running? Is the firewall rule on the Private profile? |
| App can't connect outside | Check the Cloudflare tunnel service is running. |
| Lost API key or PIN | `localstorage qr` issues a new key; `localstorage change-pin` sets a new PIN. |
| Photo upload to Documents fails (415) | By design. Photos and videos go through the Gallery. |
| Delete says disabled | `DOCUMENTS_ALLOW_DELETE=false` in `.env`. Change it and restart. |
| Gallery looks stale | Pull down to refresh. |
