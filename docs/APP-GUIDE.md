# App guide

## First start
1. **Splash.** Face or fingerprint is offered while the logo animates. Unlock then and the digits turn into the Gallery. **Use password** asks for the phone's screen lock instead; the gear opens the login details.
2. **Setup** (first time only). Tap **Scan QR code** and point at the code your server shows (`localstorage qr`). You can also paste the link or type the details. Add more servers here and give each a name.
3. **Folders.** Choose which folders back up to which server. Nothing uploads before you continue.

Internet access is optional. See [REMOTE-ACCESS.md](REMOTE-ACCESS.md).

## Several servers
The servers icon in the top bar shows each server and how it is connected (local network, internet, offline). Filled names are the ones shown in the Gallery; pick one, some, or **All photos**. **Use** switches the server that Music, Documents and Manage work with.

## Photos
Tap a photo for full screen on black. Swipe between photos, pinch or double-tap to zoom, drag down to close. **Info** shows the details.

Three delete actions:

| Action | Removes |
| --- | --- |
| From phone | The phone copy, only if it is already backed up |
| From cloud | The server copy. The phone copy stays and is not uploaded again until you choose **Back up** |
| Permanently | Both, after a confirmation |

## Working offline
Deleting, moving, renaming and creating folders take effect in the app at once and are sent to the server when it is reachable, even after the app is closed and reopened. Refused changes are listed on the **Backup** tab. Photos that could not upload are retried by the backup engine.

## Opening offline
The app opens even when the server cannot be reached. The header says **Offline · showing what's on this phone**, your Gallery, Music and Documents lists still work, and the app quietly retries every few seconds. When the server answers, the header switches to **Connected** and shows the free space left. Pull down on a tab to refresh it.

A wrong API key or PIN shows a sign-in message after unlocking.

## Gallery and thumbnails
- Thumbnails are made once, stored small (320 px, lossy WebP on Android 11+, JPEG before) and shown on the first frame the next time, so scrolling does not flash blank tiles.
- At most three are decoded at once, which keeps flings smooth and memory flat.
- Cloud-only photos use a size-limited disk cache of downloaded thumbnails.
- Videos cache one preview frame only, never the video.

## Backup tab
Progress, **Back up now**, pause, Wi-Fi and mobile data switches, folder choice, and **Free up space**, which removes phone copies that every server they sync to has confirmed it holds.

## Settings
| Section | What it does |
| --- | --- |
| Servers | Add a server. **Show login details** needs face, fingerprint or screen lock; each server has one **Save** button |
| Server storage | Used and allotted space (set on the server) |
| Cache | Limit 64 MB to 1 GB, **Clear cache** |
| Keep alive | Silent notification that keeps backup running |
| Lock now | Back to the lock screen |

## Scrolling the Gallery
A date bubble slides out next to the scroll handle whenever you scroll or drag, showing the day you are looking at. New thumbnails resolve in small pixel blocks instead of popping in; thumbnails you have seen before appear instantly.

## Small touches
Tiles and rows sink slightly when pressed, selection gives a light haptic tick, the connection text cross-fades, the storage bar animates, and deleted cloud documents slide out of the list.
