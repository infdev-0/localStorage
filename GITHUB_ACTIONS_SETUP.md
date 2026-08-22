# Building via GitHub Actions (no local Android Studio build needed)

Your PC pushes code; GitHub's servers do the actual compiling. You get a
finished `.apk` file to download and install on your phone — Gradle never
runs on your own machine.

## One-time setup

**1. Create a GitHub repository**
- Go to https://github.com/new
- Name it something like `storage-client-app`
- Set it to **Private** (this code contains your app's structure — not
  secret exactly, but no reason to make it public)
- Don't initialize with a README (you already have one)

**2. Push this project to it**

From inside the extracted `android` folder:

```powershell
git init
git add .
git commit -m "Initial commit"
git branch -M main
git remote add origin https://github.com/YOUR_USERNAME/storage-client-app.git
git push -u origin main
```

(Replace `YOUR_USERNAME` with your actual GitHub username. If `git` isn't
installed, get it from https://git-scm.com/download/win first.)

**3. Watch it build**

- Go to your repo on github.com → the **Actions** tab
- You should see a workflow run start automatically (triggered by the
  push) — click into it to watch progress live
- First build takes a few minutes (downloading dependencies, same as a
  local sync would, just on GitHub's servers instead of your PC)

**4. Download the built APK**

- Once the run finishes with a green checkmark, scroll down on that run's
  page to **Artifacts**
- Click `storage-client-debug-apk` to download a zip containing
  `app-debug.apk`
- Extract it, then transfer that `.apk` file to your phone (USB, or
  upload to Google Drive and download on the phone — either works)

**5. Install it on your phone**

- Open the `.apk` file on your phone (via a file manager or straight from
  Drive/Downloads)
- Android will warn about installing from an unknown source the first
  time — allow it for this file
- The app installs like any other app from here

## Making changes later

Any time you edit code, just commit and push again:

```powershell
git add .
git commit -m "describe what changed"
git push
```

The Actions workflow re-triggers automatically, and a fresh APK shows up
in Artifacts a few minutes later — no local build step, ever.

## Triggering a rebuild without a code change

Go to the Actions tab → select "Build APK" on the left → **Run workflow**
button → Run workflow. Useful if you just want to regenerate the APK
without pushing anything new.
