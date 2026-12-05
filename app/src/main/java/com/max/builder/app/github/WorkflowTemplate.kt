package com.max.builder.app.github

import android.content.Context

/**
 * Renders the GitHub Actions workflow (assets/build-workflow.yml) that is
 * pushed together with every project. Placeholders: __JDK__, __TASK__,
 * __MODULE_DIR__ and the optional Gradle-install, signing and release steps
 * (assets/step-sign.yml and assets/step-release.yml are only added for Release builds).
 */
object WorkflowTemplate {

    const val WORKFLOW_PATH = ".github/workflows/max-apk-build.yml"

    /** Every project gets its own branch, so one repository can hold many projects side by side. */
    fun branchFor(projectName: String): String {
        val clean = projectName.replace(Regex("[^A-Za-z0-9_-]"), "-").trim('-').take(60)
        return "apk-" + clean.ifBlank { "project" }
    }

    /** Lower-case, URL-safe prefix used for the release tag, e.g. "my-app" -> tag "my-app-v7". */
    fun tagPrefixFor(projectName: String): String =
        projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "app" }

    /** Project name made safe to paste into a shell string / YAML value. */
    private fun safeTitle(projectName: String): String =
        projectName.replace(Regex("[^A-Za-z0-9 ._()-]"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { "App" }

    private fun asset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader().use { it.readText() }

    fun render(
        context: Context,
        jdk: String,
        task: String,
        moduleDir: String,
        gradleVersionToInstall: String?,
        releaseBuild: Boolean,
        projectName: String
    ): String {
        val template = asset(context, "build-workflow.yml")
        val gradleStep = if (gradleVersionToInstall != null) {
            "      - name: Setting up Gradle\n" +
                "        uses: gradle/actions/setup-gradle@v4\n" +
                "        with:\n" +
                "          gradle-version: \"$gradleVersionToInstall\"\n\n"
        } else ""
        // Release builds are signed, then published as a GitHub Release (visible in the repository's "Releases" section).
        val signStep = if (releaseBuild) asset(context, "step-sign.yml") else ""
        val releaseStep = if (releaseBuild) {
            asset(context, "step-release.yml")
                .replace("__TAG_PREFIX__", tagPrefixFor(projectName))
                .replace("__PROJECT__", safeTitle(projectName))
        } else ""
        // The same signing key on every build, so a new build installs as an update over the old one.
        val keyB64 = android.util.Base64.encodeToString(
            context.assets.open("max-signing.keystore").use { it.readBytes() }, android.util.Base64.NO_WRAP
        )
        val keyStep = asset(context, "step-key.yml").replace("__KEY_B64__", keyB64)
        return template
            .replace("      __KEY_STEP__\n", keyStep)
            .replace("      __GRADLE_STEP__\n", gradleStep)
            .replace("      __SIGN_STEP__\n", signStep)
            .replace("\n      __RELEASE_STEP__\n", if (releaseStep.isEmpty()) "\n" else "\n$releaseStep")
            .replace("__JDK__", jdk)
            .replace("__TASK__", task)
            .replace("__MODULE_DIR__", moduleDir.ifBlank { "." })
    }
}
