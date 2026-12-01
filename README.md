<div align="center">

# 📱 AiChat

**Built with Max builder** — turn any Android project into an installable APK, right from your phone.

![Android](https://img.shields.io/badge/Android-Kotlin-3DDC84?style=for-the-badge&logo=android&logoColor=white) ![Gradle](https://img.shields.io/badge/Gradle-8.7-02303A?style=for-the-badge&logo=gradle&logoColor=white) ![JDK](https://img.shields.io/badge/JDK-17-EA580C?style=for-the-badge&logo=openjdk&logoColor=white)

![Build](https://img.shields.io/badge/Build-Debug-2563EB?style=for-the-badge)

### [⚙️ Open the latest build](https://github.com/aicode25/cloude/actions)

</div>

---

## ⬇️ Download

This is a **Debug** build. Open the **[Actions](https://github.com/aicode25/cloude/actions)** tab, pick the latest run and download the **apk** artifact. Switch to **Release** in Max builder to get every build published in the **Releases** section automatically.

## 📦 Project

| | |
|---|---|
| Project | AiChat |
| Language | Kotlin |
| Module | `:app` |
| Gradle | 8.7 |
| Android Gradle Plugin | 8.5.2 |
| JDK | 17 |
| Build type | Debug |
| Gradle task | `:app:assembleDebug` |
| Files | 10 |
| Last build | 2026-12-01 18:40 UTC |

## ✨ About Max builder

- Builds **any Gradle-based Android project** (Kotlin or Java, single or multi-module)
- Import a project as a ZIP — no PC and no Android Studio needed
- Runs on **GitHub Actions** in your own repository (private or public)
- **Release** builds are signed and published to the repository's **Releases** section
- Live progress with elapsed time, and it keeps building even when the app is closed
- Detects the application module, AGP, Gradle and JDK automatically
- Shows the exact error in the build log, with a one-tap copy button
- Build history with Install and Share

## 🔧 How it works

1. **Import** the project ZIP in Max builder.
2. Max builder **uploads** the project files and this README to this repository.
3. The workflow in `.github/workflows/max-apk-build.yml` **runs Gradle** on GitHub's servers.
4. The finished APK is **downloaded to your phone**.
