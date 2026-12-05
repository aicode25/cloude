package com.max.builder.app.model

/** A project imported from a ZIP, ready to be pushed and built. */
data class ProjectInfo(
    val name: String,
    val language: String,
    val module: String = ":app",
    val gradleVersion: String,
    val agpVersion: String,
    val fileCount: Int,
    val sizeBytes: Long,
    val rootDir: String, // local extracted path
    val hasWrapperJar: Boolean = true,
    val moduleFound: Boolean = true
)

data class RepoItem(
    val name: String,
    val isPrivate: Boolean
)

enum class BuildPhase {
    IDLE, UPLOADING, STARTING, QUEUED, RUNNING, DOWNLOADING, PAUSED, SUCCESS, FAILED, CANCELLED
}

data class BuildState(
    val phase: BuildPhase = BuildPhase.IDLE,
    val runId: Long? = null,
    val runNumber: Long? = null,
    val logLines: List<String> = emptyList(),
    val resultApk: ApkResult? = null,
    val errorMessage: String? = null,
    val progress: Int = 0,
    val startedAtMillis: Long = 0L,
    val owner: String? = null,
    val repo: String? = null,
    val branch: String? = null,
    val projectName: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L
) {
    val isBusy: Boolean
        get() = phase == BuildPhase.UPLOADING || phase == BuildPhase.STARTING || phase == BuildPhase.QUEUED ||
            phase == BuildPhase.RUNNING || phase == BuildPhase.DOWNLOADING || phase == BuildPhase.PAUSED
}

data class ApkResult(
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long
)

data class BuildHistoryItem(
    val id: String,
    val projectName: String,
    val timestampMillis: Long,
    val success: Boolean,
    val apkFileName: String?,
    val apkLocalPath: String?,
    val sizeBytes: Long,
    val log: String? = null
)
