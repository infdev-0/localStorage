# App guide

## First start
1. **Splash.** The localStorage logo assembles from dots, turns into a stream of 0s and 1s, then dissolves in pixel blocks into the next screen. Tap to skip.
2. **Setup** (first time only). Three folding guides, **Windows**, **Linux** and **Termux**, explain how to set up the server. Open the one you need, follow the steps, then enter:
   - API key and PIN (shown once when the server was set up),
   - your home network address, e.g. `http://192.168.1.35:8000`.
3. **Internet access is optional.** Leave "Use it away from home too" switched off to skip it. You can add an address later in **Settings → Login details**. See [REMOTE-ACCESS.md](REMOTE-ACCESS.md) for free ways to get one.
4. **Lock screen.** Unlock with your fingerprint.

## Opening offline
The app opens even when the server cannot be reached. The header says **Offline · showing what's on this phone**, your Gallery, Music and Documents lists still work, and the app quietly retries every few seconds. When the server answers, the header switches to **Connected** and shows the free space left. Pull down on a tab to refresh it.

A wrong API key or PIN is different: that still shows a login error on the lock screen.

## Gallery and thumbnails
- Thumbnails are made once, stored small (320 px, lossy WebP on Android 11+, JPEG before) and shown on the first frame the next time, so scrolling does not flash blank tiles.
- At most three are decoded at once, which keeps flings smooth and memory flat.
- Cloud-only photos use a size-limited disk cache of downloaded thumbnails.
- Videos cache one preview frame only, never the video.

## Settings
| Section | What it does |
| --- | --- |
| Network rules | Wi-Fi only, cellular only, or both for backup |
| **Server storage** | Used vs allotted space, set or remove the limit (GB) |
| **Cache** | Limit: 64 MB, 128 MB, 256 MB (default), 512 MB, 1 GB. **Clear cache** empties it; thumbnails are rebuilt when needed |
| **Keep alive** | Silent notification that keeps the sync service running. Turn off to save a little battery; backup then relies on the 15-minute background job |
| Login details | API key, PIN, LAN and internet addresses. Blank or scheme-less addresses are handled safely (`192.168.1.35:8000` works) |

## Scrolling the Gallery
A date bubble slides out next to the scroll handle whenever you scroll or drag, showing the day you are looking at. New thumbnails resolve in small pixel blocks instead of popping in; thumbnails you have seen before appear instantly.

## Small touches
Tiles and rows sink slightly when pressed, selection gives a light haptic tick, the connection text cross-fades, the storage bar animates, and deleted cloud documents slide out of the list.
