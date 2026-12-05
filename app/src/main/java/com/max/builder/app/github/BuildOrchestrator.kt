package com.max.builder.app.github

import android.content.Context
import com.max.builder.app.model.ApkResult
import com.max.builder.app.model.ProjectInfo
import com.max.builder.app.util.FileUtils
import com.max.builder.app.util.ProjectDetector
import com.max.builder.app.util.UploadFile
import com.max.builder.app.util.ZipUtils
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.Locale

class BuildOrchestrator(
    private val context: Context,
    private val client: GitHubClient
) {

    /**
     * Runs one full build: pushes [project]'s files, a generated README and the workflow
     * to the root of the repository's default branch (like a normal project repo), waits
     * for the GitHub Actions run that the push starts, then downloads and saves the APK.
     *
     * With [resumeRunId] the upload is skipped and the already running build is followed.
     */
    suspend fun runBuild(
        owner: String,
        repo: String,
        project: ProjectInfo,
        jdkVersion: String,
        gradleTaskOverride: String,
        releaseBuild: Boolean,
        copyToPublicDocuments: Boolean,
        resumeRunId: Long?,
        pauseSignal: kotlinx.coroutines.flow.StateFlow<Boolean>,
        onPhase: (com.max.builder.app.model.BuildPhase) -> Unit,
        onDownloadBytes: (done: Long, total: Long) -> Unit,
        onLog: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onRunStarted: (branch: String, runId: Long, runNumber: Long) -> Unit
    ): ApkResult {
        var branch = ""
        val runId: Long
        var runNumber = 0L

        if (resumeRunId != null) {
            runId = resumeRunId
            runNumber = runCatching { client.getRun(owner, repo, resumeRunId).optLong("run_number") }.getOrDefault(0L)
            onProgress(28)
        } else {
            val task = resolveTask(project, gradleTaskOverride, releaseBuild)
            val jdk = effectiveJdk(project, jdkVersion, onLog)
            onLog("Project: ${project.name} \u00b7 module ${project.module} \u00b7 task $task")
            onLog("JDK $jdk")

            // ---- Repository: the project goes to the root of the default branch ----
            branch = client.getDefaultBranch(owner, repo)
            var parentSha = client.getRefShaOrNull(owner, repo, branch)
            if (parentSha == null) {
                // Brand-new repo (ref not visible yet) or a completely empty one.
                repeat(5) { if (parentSha == null) { delay(1_500); parentSha = client.getRefShaOrNull(owner, repo, branch) } }
                if (parentSha == null) {
                    client.initEmptyRepo(owner, repo)
                    delay(1_500)
                    parentSha = client.getRefShaOrNull(owner, repo, branch)
                }
            }
            val parent = parentSha ?: error("Could not read the repository's default branch '$branch'")
            runCatching { client.setRepoDescription(owner, repo, "Built by Max builder") }
            onProgress(2)

            // ---- Files ----
            val allFiles = ZipUtils.collectUploadableFiles(File(project.rootDir))
            val projectReadme = allFiles.firstOrNull { it.path.equals("README.md", ignoreCase = true) }?.readTextOrNull()
            val files = allFiles.filter { !it.path.equals("README.md", ignoreCase = true) }
            val workflowText = WorkflowTemplate.render(
                context = context,
                jdk = jdk,
                task = task,
                moduleDir = moduleDir(project),
                gradleVersionToInstall = if (project.hasWrapperJar) null else project.gradleVersion,
                releaseBuild = releaseBuild,
                projectName = project.name
            )
            val readmeText = ReadmeTemplate.render(project, jdk, task, releaseBuild, projectReadme, owner, repo)
            onLog("${files.size + 2} files will be uploaded (build output and caches are skipped).")
            onLog("\u25b8 Uploading project")

            val entries = mutableListOf<GitHubClient.TreeEntry>()
            var inlineBytes = 0L
            files.forEachIndexed { index, f ->
                val mode = if (f.isExecutable) "100755" else "100644"
                val text = if (f.file.length() <= 300_000 && inlineBytes < 4_000_000) f.readTextOrNull() else null
                if (text != null) {
                    inlineBytes += text.length
                    entries.add(GitHubClient.TreeEntry(path = f.path, content = text, mode = mode))
                } else {
                    val encoded = Base64.getEncoder().encodeToString(f.file.readBytes())
                    entries.add(GitHubClient.TreeEntry(path = f.path, sha = client.createBlob(owner, repo, encoded), mode = mode))
                }
                onProgress(2 + (index + 1) * 20 / files.size.coerceAtLeast(1))
            }
            entries.add(GitHubClient.TreeEntry(path = "README.md", content = readmeText))
            entries.add(GitHubClient.TreeEntry(path = WorkflowTemplate.WORKFLOW_PATH, content = workflowText))

            val treeSha = client.createTree(owner, repo, entries)
            val commitSha = client.createCommit(owner, repo, "Max builder: ${project.name}", treeSha, parent)
            client.updateRef(owner, repo, branch, commitSha)
            onLog("Uploaded commit ${commitSha.take(7)}")
            onProgress(25)

            // ---- Run ----
            onLog("\u25b8 Starting build")
            val run = awaitRun(owner, repo, branch, commitSha, onLog)
            runId = run.getLong("id")
            runNumber = run.optLong("run_number")
            onLog("Workflow run #${run.optLong("run_number")} started")
            onRunStarted(branch, runId, run.optLong("run_number"))
            onProgress(28)
        }

        pollUntilComplete(owner, repo, runId, onLog, onProgress)

        val completed = client.getRun(owner, repo, runId)
        val conclusion = completed.optString("conclusion")
        if (conclusion != "success") {
            reportFailure(owner, repo, runId, onLog)
            val url = completed.optString("html_url")
            if (url.isNotBlank()) onLog("Run: $url")
            throw IllegalStateException("Build finished with status: $conclusion")
        }
        onProgress(86)

        // ---- APK ----
        onLog("\u25b8 Downloading APK")
        onPhase(com.max.builder.app.model.BuildPhase.DOWNLOADING)
        var artifacts: JSONArray = client.listArtifacts(owner, repo, runId)
        repeat(5) {
            if (artifacts.length() == 0) { delay(2_000); artifacts = client.listArtifacts(owner, repo, runId) }
        }
        if (artifacts.length() == 0) throw IllegalStateException("No build artifact was produced")
        var artifact = artifacts.getJSONObject(0)
        for (i in 0 until artifacts.length()) {
            if (artifacts.getJSONObject(i).optString("name") == "apk") artifact = artifacts.getJSONObject(i)
        }
        onProgress(88)

        val tmpZip = File(context.cacheDir, "artifact_$runId.zip")
        try {
            onPhase(com.max.builder.app.model.BuildPhase.DOWNLOADING)
            var lastLoggedPct = -1
            client.downloadArtifactToFile(
                artifact.getString("archive_download_url"), tmpZip, pauseSignal,
                onPaused = { paused ->
                    onPhase(if (paused) com.max.builder.app.model.BuildPhase.PAUSED else com.max.builder.app.model.BuildPhase.DOWNLOADING)
                    onLog(if (paused) "  download paused" else "  download resumed")
                }
            ) { done, total ->
                onDownloadBytes(done, total)
                if (total > 0) {
                    val pct = (done * 100 / total).toInt()
                    onProgress(88 + pct / 10)
                    if (pct / 25 != lastLoggedPct) {
                        lastLoggedPct = pct / 25
                        onLog("  downloaded ${FileUtils.formatSize(done)} of ${FileUtils.formatSize(total)}")
                    }
                }
            }
            onProgress(98)

            val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(java.util.Date())
            val safeName = project.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val apkName = "${safeName}_$timestamp.apk"
            val outFile = File(FileUtils.appApkDir(context), apkName)
            val size = ZipUtils.extractApkFromArtifactFile(tmpZip, outFile)

            if (copyToPublicDocuments) {
                runCatching { FileUtils.copyToPublicDocuments(context, outFile) }
            }
            onLog("Saved $apkName")
            if (releaseBuild) announceRelease(owner, repo, project.name, runNumber, onLog)
            onProgress(100)
            return ApkResult(fileName = apkName, localPath = outFile.absolutePath, sizeBytes = size)
        } finally {
            tmpZip.delete()
        }
    }

    // ---- Helpers ----

    /** After a Release build the workflow publishes a GitHub Release; show where to find it. */
    private suspend fun announceRelease(owner: String, repo: String, projectName: String, runNumber: Long, onLog: (String) -> Unit) {
        if (runNumber <= 0) return
        val tag = "${WorkflowTemplate.tagPrefixFor(projectName)}-v$runNumber"
        val url = runCatching { client.releaseUrlForTag(owner, repo, tag) }.getOrNull()
        if (url != null) onLog("\u2713 Release published: $url")
        else onLog("Release $tag was not found yet \u2014 check github.com/$owner/$repo/releases")
    }

    private fun resolveTask(project: ProjectInfo, override: String, release: Boolean): String {
        val cleaned = override.trim()
        if (cleaned.isNotEmpty()) {
            require(Regex("^[A-Za-z0-9:_.\\- ]+$").matches(cleaned)) { "The Gradle task contains invalid characters" }
            return cleaned
        }
        val variant = if (release) "assembleRelease" else "assembleDebug"
        return if (project.moduleFound && project.module != ":") "${project.module}:$variant" else variant
    }

    private fun moduleDir(project: ProjectInfo): String =
        if (project.moduleFound && project.module != ":") project.module.trimStart(':').replace(':', '/') else "."

    private fun effectiveJdk(project: ProjectInfo, chosen: String, onLog: (String) -> Unit): String {
        val needed = ProjectDetector.minimumJdkFor(project.agpVersion.takeIf { it != "unknown" })
        val picked = chosen.toIntOrNull() ?: 17
        if (picked < needed) {
            onLog("AGP ${project.agpVersion} needs JDK $needed or newer \u2014 using JDK $needed")
            return needed.toString()
        }
        return picked.toString()
    }

    /** The push starts a run by itself; if it doesn't show up, fall back to a manual dispatch. */
    private suspend fun awaitRun(owner: String, repo: String, branch: String, sha: String, onLog: (String) -> Unit): JSONObject {
        repeat(15) {
            findRunBySha(owner, repo, sha)?.let { return it }
            delay(3_000)
        }
        onLog("Run did not start from the push \u2014 triggering it manually")
        val dispatchedAt = System.currentTimeMillis()
        var dispatched = false
        var lastError = ""
        repeat(8) {
            if (!dispatched) {
                try {
                    client.dispatchWorkflow(owner, repo, WorkflowTemplate.WORKFLOW_PATH.substringAfterLast('/'), branch)
                    dispatched = true
                } catch (e: GitHubApiException) {
                    lastError = e.message.orEmpty()
                    delay(3_000)
                }
            }
        }
        if (dispatched) {
            repeat(20) {
                val runs = client.listRunsForBranch(owner, repo, branch)
                for (i in 0 until runs.length()) {
                    val candidate = runs.getJSONObject(i)
                    if (parseIso8601(candidate.getString("created_at")) >= dispatchedAt - 10_000) return candidate
                }
                delay(3_000)
            }
        }
        throw IllegalStateException(
            "The workflow did not start. Make sure GitHub Actions is enabled for the repository and the token has the 'workflow' scope." +
                if (lastError.isNotBlank()) " ($lastError)" else ""
        )
    }

    private suspend fun findRunBySha(owner: String, repo: String, sha: String): JSONObject? {
        val runs = client.listRunsForSha(owner, repo, sha)
        for (i in 0 until runs.length()) {
            val r = runs.getJSONObject(i)
            if (r.optString("head_sha") == sha) return r
        }
        return null
    }

    private suspend fun pollUntilComplete(
        owner: String, repo: String, runId: Long,
        onLog: (String) -> Unit, onProgress: (Int) -> Unit
    ) {
        val announced = mutableSetOf<String>()
        val deadline = System.currentTimeMillis() + 70 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            val run = client.getRun(owner, repo, runId)
            runCatching { client.listJobs(owner, repo, runId) }.getOrNull()?.let { jobs ->
                announceStepProgress(jobs, announced, onLog)
                var total = 0
                var done = 0
                for (i in 0 until jobs.length()) {
                    val steps = jobs.getJSONObject(i).optJSONArray("steps") ?: continue
                    for (s in 0 until steps.length()) {
                        total++
                        if (steps.getJSONObject(s).getString("status") == "completed") done++
                    }
                }
                if (total > 0) onProgress(28 + done * 57 / total)
            }
            if (run.getString("status") == "completed") return
            delay(4_000)
        }
        throw IllegalStateException("Timed out waiting for the build to finish")
    }

    private fun announceStepProgress(jobs: JSONArray, announced: MutableSet<String>, onLog: (String) -> Unit) {
        for (i in 0 until jobs.length()) {
            val steps = jobs.getJSONObject(i).optJSONArray("steps") ?: continue
            for (s in 0 until steps.length()) {
                val step = steps.getJSONObject(s)
                val name = step.getString("name")
                // GitHub lists every step up front ("pending"/"queued"); only show a step once it has really started.
                val status = step.getString("status")
                if (status != "in_progress" && status != "completed") continue
                if (step.optString("conclusion") == "skipped") continue
                if (name == "Set up job" || name == "Complete job" || name.startsWith("Post ")) continue
                if (announced.add(name)) onLog("\u25b8 $name")
            }
        }
    }

    /** Adds the failing step and the real error lines of its log, so the cause is visible (and copyable) in the app. */
    private suspend fun reportFailure(owner: String, repo: String, runId: Long, onLog: (String) -> Unit) {
        try {
            val jobs = client.listJobs(owner, repo, runId)
            for (i in 0 until jobs.length()) {
                val job = jobs.getJSONObject(i)
                if (job.optString("conclusion") != "failure") continue
                val steps = job.optJSONArray("steps")
                var failedStep = ""
                if (steps != null) {
                    for (k in 0 until steps.length()) {
                        if (steps.getJSONObject(k).optString("conclusion") == "failure") {
                            failedStep = steps.getJSONObject(k).getString("name")
                        }
                    }
                }
                onLog("\u2717 Step failed: ${failedStep.ifBlank { job.optString("name") }}")

                val log = client.getJobLog(owner, repo, job.getLong("id"))
                val lines = log.lines()
                    .map { it.replace(Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z "), "") }
                    .filter { it.isNotBlank() && !it.startsWith("##[") }
                val pathNoise = Regex("file:///home/runner/work/[^/]+/[^/]+/")

                val errors = LinkedHashSet<String>()
                for (idx in lines.indices) {
                    val line = lines[idx]
                    val trimmed = line.trimStart()
                    when {
                        line.startsWith("e: ") -> errors.add(line.replace(pathNoise, ""))
                        Regex(".*\\.java:\\d+: error:.*").matches(line) -> errors.add(line.replace(pathNoise, ""))
                        trimmed.startsWith("error:") || trimmed.startsWith("ERROR:") -> errors.add(trimmed)
                        trimmed.startsWith("AAPT:") || trimmed.startsWith("Execution failed for task") -> errors.add(trimmed)
                        trimmed.startsWith("* What went wrong:") -> {
                            for (n in 1..4) lines.getOrNull(idx + n)?.let { errors.add(it.trim()) }
                        }
                    }
                }

                if (errors.isNotEmpty()) {
                    errors.take(40).forEach { onLog(it) }
                    if (errors.size > 40) onLog("\u2026 and ${errors.size - 40} more errors")
                } else {
                    // No recognizable error line: show the end of the log without stack-trace frames.
                    lines.filter { !Regex("^\\s+at .*").matches(it) && !Regex("^\\s*\\.\\.\\. \\d+ more").matches(it) }
                        .takeLast(30)
                        .forEach { onLog(it) }
                }
            }
        } catch (e: GitHubApiException) {
            onLog("Could not read the GitHub log: ${e.message}")
        }
    }

    private fun parseIso8601(value: String): Long {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return format.parse(value)?.time ?: 0L
    }
}
