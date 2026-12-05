package com.max.builder.app.github

import com.max.builder.app.model.RepoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class GitHubApiException(val code: Int, message: String) : Exception(message)

private class RetryLater(val waitMs: Long) : Exception()

data class TokenInfo(val login: String, val scopes: List<String>?)

/**
 * Thin wrapper around the GitHub REST API. Every call uses the token the
 * user pasted into Settings; nothing is sent anywhere except api.github.com.
 * Rate limits and transient 5xx errors are retried automatically.
 */
class GitHubClient(private val token: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val api = "https://api.github.com"

    private fun builder(url: String) = Request.Builder()
        .url(url)
        .addHeader("Authorization", "Bearer $token")
        .addHeader("Accept", "application/vnd.github+json")
        .addHeader("X-GitHub-Api-Version", "2022-11-28")

    private fun friendlyMessage(code: Int, body: String): String {
        var message = ""
        try {
            val obj = JSONObject(body)
            message = obj.optString("message")
            val errors = obj.optJSONArray("errors")
            if (errors != null && errors.length() > 0) {
                val first = errors.opt(0)
                val detail = if (first is JSONObject) first.optString("message") else first?.toString().orEmpty()
                if (detail.isNotBlank()) message = "$message ($detail)"
            }
        } catch (_: Exception) {
            message = body.take(200)
        }
        return when (code) {
            401 -> "Bad credentials: the token is invalid, expired or was revoked"
            403 -> message.ifBlank { "Forbidden: the token is missing a required permission" }
            404 -> "Not found (HTTP 404)" + if (message.isNotBlank() && message != "Not Found") ": $message" else ""
            else -> message.ifBlank { "HTTP $code" }
        }
    }

    private suspend fun <T> call(build: () -> Request, parse: (Response) -> T): T {
        var attempt = 0
        while (true) {
            try {
                return withContext(Dispatchers.IO) {
                    http.newCall(build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            parse(resp)
                        } else {
                            val body = resp.body?.string().orEmpty()
                            val message = friendlyMessage(resp.code, body)
                            val retryAfter = resp.header("Retry-After")?.toLongOrNull()
                            val limited = (resp.code == 403 || resp.code == 429) &&
                                (retryAfter != null || body.contains("rate limit", ignoreCase = true))
                            val transient = resp.code in listOf(500, 502, 503, 504)
                            if ((limited || transient) && attempt < 3) {
                                throw RetryLater(minOf((retryAfter ?: (2L shl attempt)) * 1000, 60_000L))
                            }
                            throw GitHubApiException(resp.code, message)
                        }
                    }
                }
            } catch (r: RetryLater) {
                attempt++
                delay(r.waitMs)
            } catch (e: IOException) {
                if (attempt < 2) {
                    attempt++
                    delay(1500)
                } else {
                    throw GitHubApiException(0, "Network error: ${e.message ?: "no connection"}")
                }
            }
        }
    }

    private suspend fun getJson(url: String): JSONObject =
        call({ builder(url).get().build() }) { r -> r.body?.string().orEmpty().let { if (it.isBlank()) JSONObject() else JSONObject(it) } }

    private suspend fun getArray(url: String): JSONArray =
        call({ builder(url).get().build() }) { r -> JSONArray(r.body?.string().orEmpty().ifBlank { "[]" }) }

    private suspend fun postJson(url: String, payload: JSONObject): JSONObject =
        call({ builder(url).post(payload.toString().toRequestBody(jsonMedia)).build() }) { r ->
            r.body?.string().orEmpty().let { if (it.isBlank()) JSONObject() else JSONObject(it) }
        }

    private suspend fun putJson(url: String, payload: JSONObject): JSONObject =
        call({ builder(url).put(payload.toString().toRequestBody(jsonMedia)).build() }) { r ->
            r.body?.string().orEmpty().let { if (it.isBlank()) JSONObject() else JSONObject(it) }
        }

    private suspend fun patchJson(url: String, payload: JSONObject): JSONObject =
        call({ builder(url).patch(payload.toString().toRequestBody(jsonMedia)).build() }) { r ->
            r.body?.string().orEmpty().let { if (it.isBlank()) JSONObject() else JSONObject(it) }
        }

    // ---- Account ----

    /** Returns the login and (for classic tokens) the scopes. Throws if the token is invalid. */
    suspend fun verifyToken(): TokenInfo = call({ builder("$api/user").get().build() }) { r ->
        val login = JSONObject(r.body?.string().orEmpty()).getString("login")
        val header = r.header("X-OAuth-Scopes")
        val scopes = header?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        TokenInfo(login, scopes)
    }

    /** Lists the repositories the user owns (up to 1000), newest activity first. */
    suspend fun listRepos(): List<RepoItem> {
        val result = mutableListOf<RepoItem>()
        for (page in 1..10) {
            val arr = getArray("$api/user/repos?per_page=100&page=$page&sort=updated&affiliation=owner")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(RepoItem(name = o.getString("name"), isPrivate = o.optBoolean("private")))
            }
            if (arr.length() < 100) break
        }
        return result
    }

    // ---- Repository ----

    suspend fun repoExists(owner: String, repo: String): Boolean = try {
        getJson("$api/repos/$owner/$repo")
        true
    } catch (e: GitHubApiException) {
        if (e.code == 404) false else throw e
    }

    /** Creates a repository; [isPrivate] = false makes it public. */
    suspend fun createRepo(name: String, isPrivate: Boolean): JSONObject {
        val payload = JSONObject()
            .put("name", name)
            .put("private", isPrivate)
            .put("auto_init", true)
            .put("description", "Built by Max builder")
        return postJson("$api/user/repos", payload)
    }

    /** Returns the repository's JSON, or null if it does not exist. */
    suspend fun repoInfoOrNull(owner: String, repo: String): JSONObject? = try {
        getJson("$api/repos/$owner/$repo")
    } catch (e: GitHubApiException) {
        if (e.code == 404) null else throw e
    }

    /** The web URL of the release with this tag, or null if it was not published. */
    suspend fun releaseUrlForTag(owner: String, repo: String, tag: String): String? = try {
        getJson("$api/repos/$owner/$repo/releases/tags/$tag").optString("html_url").takeIf { it.isNotBlank() }
    } catch (e: GitHubApiException) {
        if (e.code == 404) null else throw e
    }

    suspend fun setRepoDescription(owner: String, repo: String, description: String) {
        patchJson("$api/repos/$owner/$repo", JSONObject().put("description", description))
    }

    suspend fun getDefaultBranch(owner: String, repo: String): String =
        getJson("$api/repos/$owner/$repo").optString("default_branch", "main").ifBlank { "main" }

    /** Returns the commit sha a branch points to, or null if the branch (or the whole repo history) does not exist. */
    suspend fun getRefShaOrNull(owner: String, repo: String, branch: String): String? = try {
        getJson("$api/repos/$owner/$repo/git/ref/heads/$branch").getJSONObject("object").getString("sha")
    } catch (e: GitHubApiException) {
        if (e.code == 404 || e.code == 409) null else throw e
    }

    suspend fun createBranch(owner: String, repo: String, branch: String, fromSha: String) {
        val payload = JSONObject().put("ref", "refs/heads/$branch").put("sha", fromSha)
        postJson("$api/repos/$owner/$repo/git/refs", payload)
    }

    /** Creates the first commit in a completely empty repository. */
    suspend fun initEmptyRepo(owner: String, repo: String) {
        val readme = android.util.Base64.encodeToString("# $repo\n".toByteArray(), android.util.Base64.NO_WRAP)
        putJson(
            "$api/repos/$owner/$repo/contents/README.md",
            JSONObject().put("message", "Initial commit").put("content", readme)
        )
    }

    suspend fun getCommitTreeSha(owner: String, repo: String, commitSha: String): String =
        getJson("$api/repos/$owner/$repo/git/commits/$commitSha").getJSONObject("tree").getString("sha")

    /** Creates a blob for one file's content (base64-encoded) and returns its sha. */
    suspend fun createBlob(owner: String, repo: String, base64Content: String): String {
        val payload = JSONObject().put("content", base64Content).put("encoding", "base64")
        return postJson("$api/repos/$owner/$repo/git/blobs", payload).getString("sha")
    }

    /** A tree entry holds either inline [content] (text files) or the [sha] of an uploaded blob. */
    data class TreeEntry(val path: String, val sha: String? = null, val content: String? = null, val mode: String = "100644")

    /** Creates a tree from scratch (no base tree), so the branch contains exactly the uploaded project. */
    suspend fun createTree(owner: String, repo: String, entries: List<TreeEntry>): String {
        val treeArray = JSONArray()
        entries.forEach { entry ->
            val obj = JSONObject().put("path", entry.path).put("mode", entry.mode).put("type", "blob")
            if (entry.content != null) obj.put("content", entry.content) else obj.put("sha", entry.sha)
            treeArray.put(obj)
        }
        return postJson("$api/repos/$owner/$repo/git/trees", JSONObject().put("tree", treeArray)).getString("sha")
    }

    suspend fun createCommit(owner: String, repo: String, message: String, treeSha: String, parentSha: String): String {
        val payload = JSONObject()
            .put("message", message)
            .put("tree", treeSha)
            .put("parents", JSONArray().put(parentSha))
        return postJson("$api/repos/$owner/$repo/git/commits", payload).getString("sha")
    }

    suspend fun updateRef(owner: String, repo: String, branch: String, commitSha: String) {
        patchJson(
            "$api/repos/$owner/$repo/git/refs/heads/$branch",
            JSONObject().put("sha", commitSha).put("force", true)
        )
    }

    // ---- Actions ----

    /** Manual trigger, used only as a fallback if the push did not start a run. */
    suspend fun dispatchWorkflow(owner: String, repo: String, workflowFile: String, branch: String) {
        putOrPost("$api/repos/$owner/$repo/actions/workflows/$workflowFile/dispatches", JSONObject().put("ref", branch))
    }

    private suspend fun putOrPost(url: String, payload: JSONObject) {
        call({ builder(url).post(payload.toString().toRequestBody(jsonMedia)).build() }) { }
    }

    suspend fun listRunsForSha(owner: String, repo: String, sha: String): JSONArray =
        getJson("$api/repos/$owner/$repo/actions/runs?head_sha=$sha&per_page=10").getJSONArray("workflow_runs")

    suspend fun listRunsForBranch(owner: String, repo: String, branch: String): JSONArray =
        getJson("$api/repos/$owner/$repo/actions/runs?branch=$branch&per_page=5").getJSONArray("workflow_runs")

    suspend fun getRun(owner: String, repo: String, runId: Long): JSONObject =
        getJson("$api/repos/$owner/$repo/actions/runs/$runId")

    suspend fun listJobs(owner: String, repo: String, runId: Long): JSONArray =
        getJson("$api/repos/$owner/$repo/actions/runs/$runId/jobs").getJSONArray("jobs")

    suspend fun listArtifacts(owner: String, repo: String, runId: Long): JSONArray =
        getJson("$api/repos/$owner/$repo/actions/runs/$runId/artifacts").getJSONArray("artifacts")

    /** Plain-text log of one job (GitHub redirects to a signed URL, which OkHttp follows). */
    suspend fun getJobLog(owner: String, repo: String, jobId: Long): String =
        call({ builder("$api/repos/$owner/$repo/actions/jobs/$jobId/logs").get().build() }) { r -> r.body?.string().orEmpty() }

    /** Asks GitHub to stop a running workflow (best effort; a finished run answers 409). */
    suspend fun cancelRun(owner: String, repo: String, runId: Long) {
        try {
            call({ builder("$api/repos/$owner/$repo/actions/runs/$runId/cancel").post("".toRequestBody(jsonMedia)).build() }) { }
        } catch (e: GitHubApiException) {
            if (e.code != 409) throw e
        }
    }

    /**
     * Streams an artifact zip to [dest]. The download can be paused through [pause] (the
     * connection is closed and the partial file is kept) and continues from where it stopped
     * with an HTTP Range request. A dropped connection also continues instead of restarting.
     */
    suspend fun downloadArtifactToFile(
        archiveDownloadUrl: String,
        dest: java.io.File,
        pause: kotlinx.coroutines.flow.StateFlow<Boolean>,
        onPaused: (Boolean) -> Unit,
        onProgress: (Long, Long) -> Unit
    ) {
        var attempt = 0
        while (true) {
            if (pause.value) {
                onPaused(true)
                pause.first { !it }
                onPaused(false)
            }
            val existing = if (dest.exists()) dest.length() else 0L
            try {
                val finished = withContext(Dispatchers.IO) {
                    transferChunk(archiveDownloadUrl, dest, existing, pause, onProgress)
                }
                if (finished) return
            } catch (e: IOException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (dest.exists() && dest.length() > existing) attempt = 0
                attempt++
                if (attempt >= 4) throw GitHubApiException(0, "Download failed after 4 attempts: ${e.message}")
                delay(2_000L * attempt)
            }
        }
    }

    /** One connection. Returns true when the whole file arrived, false when it stopped because of a pause. */
    private fun CoroutineScope.transferChunk(
        url: String,
        dest: java.io.File,
        existing: Long,
        pause: kotlinx.coroutines.flow.StateFlow<Boolean>,
        onProgress: (Long, Long) -> Unit
    ): Boolean {
        val request = builder(url).get().apply { if (existing > 0) addHeader("Range", "bytes=$existing-") }.build()
        val call = http.newCall(request)
        val watcher = this.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { call.cancel() }
        try {
            return call.execute().use { resp ->
                if (resp.code == 416) {
                    // The partial file is not usable (already complete or stale): start over.
                    dest.delete()
                    throw IOException("Restarting download")
                }
                if (!resp.isSuccessful) {
                    throw GitHubApiException(resp.code, friendlyMessage(resp.code, resp.body?.string().orEmpty()))
                }
                val body = resp.body ?: throw IOException("Empty download response")
                val append = resp.code == 206 && existing > 0
                val start = if (append) existing else 0L
                val length = body.contentLength()
                val total = if (length >= 0) start + length else -1L
                var done = start
                var paused = false
                java.io.FileOutputStream(dest, append).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            if (pause.value) { paused = true; break }
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                if (paused) return@use false
                if (total >= 0 && done < total) throw IOException("Connection closed early")
                true
            }
        } finally {
            watcher?.dispose()
        }
    }
}
