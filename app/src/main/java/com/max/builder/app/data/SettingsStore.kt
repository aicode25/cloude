package com.max.builder.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import com.max.builder.app.model.BuildHistoryItem
import com.max.builder.app.model.ProjectInfo

private val Context.dataStore by preferencesDataStore(name = "max_apk_builder_settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val REPO_NAME = stringPreferencesKey("repo_name")
        val JDK_VERSION = stringPreferencesKey("jdk_version") // "11" | "17" | "21"
        val GRADLE_TASK = stringPreferencesKey("gradle_task_override")
        val PROJECT_JSON = stringPreferencesKey("project_json")
        val BUILD_TYPE = stringPreferencesKey("build_type") // "debug" | "release"
        val REPO_VISIBILITY = stringPreferencesKey("repo_visibility") // "private" | "public"
        val COPY_TO_DOCUMENTS = booleanPreferencesKey("copy_to_documents")
        val HISTORY_JSON = stringPreferencesKey("build_history_json")
    }

    val repoName: Flow<String> = context.dataStore.data.map { it[Keys.REPO_NAME] ?: "" }
    val jdkVersion: Flow<String> = context.dataStore.data.map { it[Keys.JDK_VERSION] ?: "17" }
    val gradleTaskOverride: Flow<String> = context.dataStore.data.map { it[Keys.GRADLE_TASK] ?: "" }
    val buildType: Flow<String> = context.dataStore.data.map { it[Keys.BUILD_TYPE] ?: "debug" }
    val repoVisibility: Flow<String> = context.dataStore.data.map { it[Keys.REPO_VISIBILITY] ?: "private" }
    val copyToDocuments: Flow<Boolean> = context.dataStore.data.map { it[Keys.COPY_TO_DOCUMENTS] ?: true }

    suspend fun setRepoName(value: String) {
        context.dataStore.edit { it[Keys.REPO_NAME] = value }
    }

    suspend fun setJdkVersion(value: String) {
        context.dataStore.edit { it[Keys.JDK_VERSION] = value }
    }

    suspend fun setGradleTaskOverride(value: String) {
        context.dataStore.edit { it[Keys.GRADLE_TASK] = value }
    }

    val project: Flow<ProjectInfo?> = context.dataStore.data.map { prefs ->
        prefs[Keys.PROJECT_JSON]?.let { json ->
            try {
                val o = JSONObject(json)
                ProjectInfo(
                    name = o.getString("name"),
                    language = o.getString("language"),
                    module = o.optString("module", ":app"),
                    gradleVersion = o.optString("gradleVersion", "unknown"),
                    agpVersion = o.optString("agpVersion", "unknown"),
                    fileCount = o.optInt("fileCount"),
                    sizeBytes = o.optLong("sizeBytes"),
                    rootDir = o.getString("rootDir"),
                    hasWrapperJar = o.optBoolean("hasWrapperJar", true),
                    moduleFound = o.optBoolean("moduleFound", true)
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    suspend fun setProject(p: ProjectInfo?) {
        val json: String? = if (p == null) null else JSONObject()
            .put("name", p.name).put("language", p.language).put("module", p.module)
            .put("gradleVersion", p.gradleVersion).put("agpVersion", p.agpVersion)
            .put("fileCount", p.fileCount).put("sizeBytes", p.sizeBytes).put("rootDir", p.rootDir)
            .put("hasWrapperJar", p.hasWrapperJar).put("moduleFound", p.moduleFound).toString()
        context.dataStore.edit { prefs ->
            if (json == null) {
                prefs.remove(Keys.PROJECT_JSON)
            } else {
                prefs[Keys.PROJECT_JSON] = json
            }
        }
    }

    suspend fun setRepoVisibility(value: String) {
        context.dataStore.edit { it[Keys.REPO_VISIBILITY] = value }
    }

    suspend fun setBuildType(value: String) {
        context.dataStore.edit { it[Keys.BUILD_TYPE] = value }
    }

    suspend fun setCopyToDocuments(value: Boolean) {
        context.dataStore.edit { it[Keys.COPY_TO_DOCUMENTS] = value }
    }

    val history: Flow<List<BuildHistoryItem>> = context.dataStore.data.map { prefs ->
        parseHistory(prefs[Keys.HISTORY_JSON] ?: "[]")
    }

    suspend fun addHistoryItem(item: BuildHistoryItem) {
        val current = history.first().toMutableList()
        current.add(0, item)
        val trimmed = current.take(50)
        context.dataStore.edit { it[Keys.HISTORY_JSON] = serializeHistory(trimmed) }
    }

    suspend fun clearHistory() {
        context.dataStore.edit { it[Keys.HISTORY_JSON] = "[]" }
    }

    private fun serializeHistory(items: List<BuildHistoryItem>): String {
        val arr = JSONArray()
        items.forEach { item ->
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("projectName", item.projectName)
            obj.put("timestampMillis", item.timestampMillis)
            obj.put("success", item.success)
            obj.put("apkFileName", item.apkFileName)
            obj.put("apkLocalPath", item.apkLocalPath)
            obj.put("sizeBytes", item.sizeBytes)
            obj.put("log", item.log?.takeLast(8000) ?: "")
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun parseHistory(json: String): List<BuildHistoryItem> {
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                BuildHistoryItem(
                    id = obj.getString("id"),
                    projectName = obj.getString("projectName"),
                    timestampMillis = obj.getLong("timestampMillis"),
                    success = obj.getBoolean("success"),
                    apkFileName = obj.optString("apkFileName").takeIf { it.isNotBlank() },
                    apkLocalPath = obj.optString("apkLocalPath").takeIf { it.isNotBlank() },
                    sizeBytes = obj.optLong("sizeBytes", 0L),
                    log = obj.optString("log").takeIf { it.isNotBlank() }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
