# Max builder

An Android app (Kotlin + Jetpack Compose) that turns any Gradle-based Android
project into an installable APK using **GitHub Actions** — straight from your phone.
Import a project ZIP, tap **Build APK**, and the app uploads it to your GitHub
repository, runs Gradle there, downloads the APK and lets you install or share it.

Package: `com.max.builder.app` · App name: **Max builder**

## Features

- Import a project as a ZIP (Kotlin or Java, single or multi-module)
- Builds in the background (foreground service) — keep working or close the app
- **Private or public** repository (choose in Settings → Build repository)
- **Debug** or **Release** build type
  - **Release**: the APK is signed automatically and **published in the repository's
    Releases section** on GitHub (tag `<project>-v<run number>`)
- A generated, formatted **README** (badges, download link, project table) is pushed to the repository
- Notification shows only the current step and a timer — no download icon / progress bar
- Instant start: the logo splash shows the moment you tap the app (no black screen), saved data loads in the background, and the APK is small (no huge icon library)
  builds need internet and the app tells you when you're offline
- Exact build errors in the log, with a one-tap copy button
- Build history with Install and Share

## Setup

1. Create a **classic Personal Access Token** with the `repo` and `workflow` scopes
   (GitHub → Settings → Developer settings → Tokens). Release builds use the
   workflow's own token, so no extra scope is needed.
2. In the app: **Settings → GitHub**, paste the token, **Save & verify**.
3. **Settings → Build repository**: type a name, pick **Private** or **Public**, tap **Use / Create**
   (visibility applies when the repository is created; an existing repo keeps its own).
4. **Home → Import Project ZIP**, then **Build APK**.

## Building this app itself

Open the folder in Android Studio, or push it to GitHub and run the **APK Build**
workflow (`.github/workflows/build-debug-apk.yml`) from the Actions tab.
Launcher icon: adaptive, round-friendly, with a themed (monochrome) variant for Android 13+.

## Notes

- Every build (Debug and Release) is signed with the same fixed key that ships inside Max builder,
  so a new build installs as an **update** over the old one without uninstalling. A build made
  before this change used a random key, so it has to be uninstalled once; after that updates work.
  The key is the standard "debug" kind: for apps you publish, add your own `signingConfig`.
- While a build runs you can **Cancel** it (the GitHub run is stopped too). While the APK downloads,
  **Pause** stops the download and **Resume** continues from the same byte.
- The workflow is pushed with every build; the run is found by the commit SHA
  (`workflow_dispatch` is only a fallback).
