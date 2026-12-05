package com.max.builder.app.runner

import android.content.Context
import com.max.builder.app.model.ApkResult
import com.max.builder.app.model.BuildPhase
import com.max.builder.app.model.BuildState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Process-wide holder of the current/last build. The foreground service writes
 * to it, the UI reads from it, and every change is saved to disk so the last
 * state is still there after the app was closed or killed.
 */
object BuildTracker {

    private val _state = MutableStateFlow(BuildState())
    val state: StateFlow<BuildState> = _state.asStateFlow()

    /** True while the user has paused the APK download; read by the download loop. */
    val pauseSignal = MutableStateFlow(false)

    private var file: File? = null
    private var lastPersist = 0L

    fun init(context: Context) {
        if (file != null) return
        file = File(context.filesDir, "build_state.json")
        _state.value = load() ?: BuildState()
    }

    fun update(transform: (BuildState) -> BuildState) {
        _state.update(transform)
        persist(force = !_state.value.isBusy)
    }

    fun log(line: String) {
        update { s -> s.copy(logLines = (s.logLines + line).takeLast(500)) }
    }

    fun progress(value: Int) {
        update { s -> if (value > s.progress) s.copy(progress = value.coerceAtMost(100)) else s }
    }

    private fun persist(force: Boolean) {
        val f = file ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastPersist < 1_000) return
        lastPersist = now
        try {
            f.writeText(toJson(_state.value).toString())
        } catch (_: Exception) {
        }
    }

    private fun load(): BuildState? = try {
        file?.takeIf { it.exists() }?.readText()?.let { fromJson(JSONObject(it)) }
    } catch (e: Exception) {
        null
    }

    private fun toJson(s: BuildState): JSONObject = JSONObject().apply {
        put("phase", s.phase.name)
        put("progress", s.progress)
        put("startedAt", s.startedAtMillis)
        put("runId", s.runId ?: JSONObject.NULL)
        put("runNumber", s.runNumber ?: JSONObject.NULL)
        put("owner", s.owner ?: JSONObject.NULL)
        put("repo", s.repo ?: JSONObject.NULL)
        put("branch", s.branch ?: JSONObject.NULL)
        put("projectName", s.projectName ?: JSONObject.NULL)
        put("error", s.errorMessage ?: JSONObject.NULL)
        put("log", JSONArray(s.logLines))
        s.resultApk?.let {
            put("apk", JSONObject().put("fileName", it.fileName).put("localPath", it.localPath).put("sizeBytes", it.sizeBytes))
        }
    }

    private fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
    private fun JSONObject.lng(key: String): Long? = if (has(key) && !isNull(key)) getLong(key) else null

    private fun fromJson(o: JSONObject): BuildState {
        val logs = o.optJSONArray("log")?.let { arr -> (0 until arr.length()).map { arr.getString(it) } } ?: emptyList()
        val apk = o.optJSONObject("apk")?.let {
            ApkResult(it.getString("fileName"), it.getString("localPath"), it.optLong("sizeBytes"))
        }
        return BuildState(
            phase = try { BuildPhase.valueOf(o.getString("phase")) } catch (e: Exception) { BuildPhase.IDLE },
            progress = o.optInt("progress"),
            startedAtMillis = o.optLong("startedAt"),
            runId = o.lng("runId"),
            runNumber = o.lng("runNumber"),
            owner = o.str("owner"),
            repo = o.str("repo"),
            branch = o.str("branch"),
            projectName = o.str("projectName"),
            errorMessage = o.str("error"),
            logLines = logs,
            resultApk = apk
        )
    }
}
