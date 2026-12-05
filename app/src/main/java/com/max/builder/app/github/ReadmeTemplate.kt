package com.max.builder.app.github

import com.max.builder.app.model.ProjectInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The README that Max builder puts at the root of the build repository next to the project files. */
object ReadmeTemplate {

    /** Escapes text for a shields.io static badge path segment. */
    private fun badge(text: String): String =
        text.replace("-", "--").replace("_", "__").replace(" ", "_").replace("%", "%25")

    private fun shield(label: String, value: String, color: String, logo: String? = null): String {
        val logoPart = if (logo != null) "&logo=$logo&logoColor=white" else ""
        return "![${label}](https://img.shields.io/badge/${badge(label)}-${badge(value)}-$color?style=for-the-badge$logoPart)"
    }

    fun render(
        project: ProjectInfo,
        jdk: String,
        task: String,
        releaseBuild: Boolean,
        projectReadme: String?,
        owner: String,
        repo: String
    ): String {
        val built = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val releasesUrl = "https://github.com/$owner/$repo/releases"
        val actionsUrl = "https://github.com/$owner/$repo/actions"
        val sb = StringBuilder()

        // ---- Header ----
        sb.append("<div align=\"center\">\n\n")
        sb.append("# \uD83D\uDCF1 ${project.name}\n\n")
        sb.append("**Built with Max builder** \u2014 turn any Android project into an installable APK, right from your phone.\n\n")
        sb.append(shield("Android", project.language, "3DDC84", "android")).append(" ")
        sb.append(shield("Gradle", project.gradleVersion, "02303A", "gradle")).append(" ")
        sb.append(shield("JDK", jdk, "EA580C", "openjdk")).append("\n\n")
        sb.append(shield("Build", if (releaseBuild) "Release" else "Debug", if (releaseBuild) "7C3AED" else "2563EB")).append("\n\n")
        if (releaseBuild) {
            sb.append("### [\u2B07\uFE0F Download the latest APK]($releasesUrl/latest)\n\n")
        } else {
            sb.append("### [\u2699\uFE0F Open the latest build]($actionsUrl)\n\n")
        }
        sb.append("</div>\n\n---\n\n")

        // ---- Download ----
        sb.append("## \u2B07\uFE0F Download\n\n")
        if (releaseBuild) {
            sb.append("This is a **Release** build. Every build is published in the **[Releases]($releasesUrl)** section of this repository \u2014 ")
            sb.append("open the newest release and download the `.apk` file, then install it on your phone.\n\n")
        } else {
            sb.append("This is a **Debug** build. Open the **[Actions]($actionsUrl)** tab, pick the latest run and download the **apk** artifact. ")
            sb.append("Switch to **Release** in Max builder to get every build published in the **Releases** section automatically.\n\n")
        }

        // ---- Project ----
        sb.append("## \uD83D\uDCE6 Project\n\n")
        sb.append("| | |\n|---|---|\n")
        sb.append("| Project | ${project.name} |\n")
        sb.append("| Language | ${project.language} |\n")
        sb.append("| Module | `${project.module}` |\n")
        sb.append("| Gradle | ${project.gradleVersion} |\n")
        sb.append("| Android Gradle Plugin | ${project.agpVersion} |\n")
        sb.append("| JDK | $jdk |\n")
        sb.append("| Build type | ${if (releaseBuild) "Release (signed automatically, published as a GitHub Release)" else "Debug"} |\n")
        sb.append("| Gradle task | `$task` |\n")
        sb.append("| Files | ${project.fileCount} |\n")
        sb.append("| Last build | $built |\n\n")

        // ---- Features ----
        sb.append("## \u2728 About Max builder\n\n")
        sb.append("- Builds **any Gradle-based Android project** (Kotlin or Java, single or multi-module)\n")
        sb.append("- Import a project as a ZIP \u2014 no PC and no Android Studio needed\n")
        sb.append("- Runs on **GitHub Actions** in your own repository (private or public)\n")
        sb.append("- **Release** builds are signed and published to the repository's **Releases** section\n")
        sb.append("- Live progress with elapsed time, and it keeps building even when the app is closed\n")
        sb.append("- Detects the application module, AGP, Gradle and JDK automatically\n")
        sb.append("- Shows the exact error in the build log, with a one-tap copy button\n")
        sb.append("- Build history with Install and Share\n\n")

        sb.append("## \uD83D\uDD27 How it works\n\n")
        sb.append("1. **Import** the project ZIP in Max builder.\n")
        sb.append("2. Max builder **uploads** the project files and this README to this repository.\n")
        sb.append("3. The workflow in `.github/workflows/max-apk-build.yml` **runs Gradle** on GitHub's servers.\n")
        sb.append("4. The finished APK is **downloaded to your phone**${if (releaseBuild) " and **published as a release**" else ""}.\n")

        if (!projectReadme.isNullOrBlank()) {
            sb.append("\n---\n\n## \uD83D\uDCD6 Project README\n\n")
            sb.append(projectReadme.trim().take(20_000)).append("\n")
        }
        return sb.toString()
    }
}
