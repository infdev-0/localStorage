# Upload to GitHub (step by step)

You need a free GitHub account and [Git for Windows](https://git-scm.com/download/win).

## 1. Create the repository
1. On github.com click **New repository**.
2. Name it `localStorage`. Choose **Private** (recommended). Leave "Add a README" **unticked**.
3. Click **Create repository** and copy its URL (`https://github.com/<you>/localStorage.git`).

## 2. Unzip and push
Unzip `localStorage-v3.1-docs.zip`, open PowerShell in the unzipped `localStorage` folder, then:

```powershell
git init
git branch -M main
git add -A
git commit -m "localStorage v3.1.0"
git remote add origin https://github.com/<you>/localStorage.git
git push -u origin main
```

Already have the repo? Skip `git init`, `git branch` and `git remote`. Copy the new files over the old ones, then run `git add -A`, `git commit` and `git push`.

If Git asks who you are:
```powershell
git config --global user.name "Your Name"
git config --global user.email "you@example.com"
```

## 3. Build the APK
1. Open the repo on GitHub, then the **Actions** tab.
2. Choose **Build APK** and click **Run workflow**.
3. When it turns green (the first run takes a while), open the run and download the APK from **Artifacts**.
4. Unzip it and install the `.apk` on your phone.

If the run is red, open it and copy the first red error. Send it to me and I'll fix it. See also [GITHUB_ACTIONS_SETUP.md](../GITHUB_ACTIONS_SETUP.md).

## Safety checklist
- `.env`, `server/backend/data/` and APK keystores are in `.gitignore`. Do not force-add them.
- Your API key and PIN are never part of the repo.
