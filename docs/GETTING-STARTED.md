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
The installer asks for the folder to share, installs a background service, opens the firewall for your home network, and prints the **API key** and **PIN**. They are shown once, so write them down.

Check it works: open `http://localhost:8000/health`. You should see `{"status":"ok","paired":true}`.

## 2. (Optional) Reach it from anywhere
Use a Cloudflare Tunnel, for example `https://storage.yourdomain.com`. The installer can set this up (`install.ps1 -Hostname ...`, see [server/README.md](../server/README.md)). On home Wi-Fi the app uses your LAN address automatically.

## 3. Install the app
Download the `.apk` from the repo's **Releases** page and install it on your phone.

## 4. First launch
1. Allow **All files access** when asked.
2. Watch the short splash (tap to skip).
3. Open the guide for your server type (Windows, Linux or Termux) if you have not set the server up yet.
4. Enter the API key, PIN and your home network address, for example `http://192.168.1.35:8000`.
5. Internet access is optional: leave it off to skip it and add it later in **Settings → Login details**.
6. Unlock with your fingerprint.

## Everyday use
| Tab | What to do |
| --- | --- |
| Gallery | Nothing. New photos and videos back up on their own. |
| Music | Tap songs, then back them up. |
| Documents | Back up local files, or tap **Cloud documents** to add and delete files on the server ([details](DOCUMENTS.md)). |
| Manage | Browse and organise everything on the server. |

## Updating later
Copy new server files over the old ones and restart the service (`net stop StorageServer` then `net start StorageServer`), install the newest APK over the old app.

## Troubleshooting
| Problem | Fix |
| --- | --- |
| App can't connect on Wi-Fi | Phone and PC on the same network? Is the service running? Is the firewall rule on the Private profile? |
| App can't connect outside | Check the Cloudflare tunnel service is running. |
| Lost API key or PIN | Stop the service, delete `server/backend/data/credentials.json`, start it and pair again. |
| Photo upload to Documents fails (415) | By design. Photos and videos go through the Gallery. |
| Delete says disabled | `DOCUMENTS_ALLOW_DELETE=false` in `.env`. Change it and restart. |
| Gallery looks stale | Pull down to refresh. |
