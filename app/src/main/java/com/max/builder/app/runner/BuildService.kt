package com.max.builder.app.runner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.max.builder.app.MainActivity
import com.max.builder.app.R
import com.max.builder.app.data.SecureTokenStore
import com.max.builder.app.data.SettingsStore
import com.max.builder.app.github.BuildOrchestrator
import com.max.builder.app.github.GitHubApiException
import com.max.builder.app.github.GitHubClient
import com.max.builder.app.model.BuildHistoryItem
import com.max.builder.app.model.BuildPhase
import com.max.builder.app.model.BuildState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Runs the whole build in a foreground service, so it keeps going when the
 * app is closed, and shows an ongoing notification with live percent and an
 * elapsed-time chronometer.
 */
class BuildService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        val s = BuildTracker.state.value
        ServiceCompat.startForeground(
            this, NOTIF_PROGRESS, progressNotification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        if (job?.isActive == true) return START_NOT_STICKY

        running = true
        val resume = intent?.action == ACTION_RESUME
        val notifier = scope.launch {
            BuildTracker.state
                .map { "${stepLabel(it)}|${it.isBusy}" }
                .distinctUntilChanged()
                .collect {
                    val current = BuildTracker.state.value
                    if (current.isBusy) {
                        val nm = getSystemService(NotificationManager::class.java)
                        nm.notify(NOTIF_PROGRESS, progressNotification(current))
                    }
                }
        }
        job = scope.launch {
            try {
                execute(resume)
            } finally {
                notifier.cancel()
                running = false
                ServiceCompat.stopForeground(this@BuildService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        running = false
        super.onDestroy()
    }

    private suspend fun execute(resume: Boolean) {
        val ctx = applicationContext
        val tokenStore = SecureTokenStore.get(ctx)
        val settings = SettingsStore(ctx)
        val token = tokenStore.getToken()
        val project = settings.project.first()
        val repo = settings.repoName.first().trim().replace(' ', '-')
        val prior = BuildTracker.state.value

        if (token == null || project == null || repo.isBlank()) {
            BuildTracker.update {
                it.copy(phase = BuildPhase.FAILED, errorMessage = "Missing token, project or repository name")
            }
            BuildTracker.log("Build failed: missing token, project or repository name")
            notifyDone(false, project?.name ?: "Project", "Missing token, project or repository name")
            return
        }

        if (resume) {
            BuildTracker.update { it.copy(phase = BuildPhase.RUNNING, errorMessage = null) }
            BuildTracker.log("Resuming build\u2026")
        } else {
            BuildTracker.update {
                BuildState(
                    phase = BuildPhase.UPLOADING,
                    startedAtMillis = System.currentTimeMillis(),
                    projectName = project.name,
                    repo = repo
                )
            }
        }

        val client = GitHubClient(token)
        try {
            val owner = tokenStore.getVerifiedUser() ?: client.verifyToken().login.also { tokenStore.saveVerifiedUser(it) }
            if (!resume && !client.repoExists(owner, repo)) {
                val makePrivate = settings.repoVisibility.first() != "public"
                BuildTracker.log("Creating ${if (makePrivate) "private" else "public"} repository $owner/$repo")
                client.createRepo(repo, makePrivate)
            }
            val result = BuildOrchestrator(ctx, client).runBuild(
                owner = owner,
                repo = repo,
                project = project,
                jdkVersion = settings.jdkVersion.first(),
                gradleTaskOverride = settings.gradleTaskOverride.first(),
                releaseBuild = settings.buildType.first() == "release",
                copyToPublicDocuments = settings.copyToDocuments.first(),
                resumeRunId = if (resume) prior.runId else null,
                onLog = { BuildTracker.log(it) },
                onProgress = { BuildTracker.progress(it) },
                onRunStarted = { branch, runId, number ->
                    BuildTracker.update { it.copy(owner = owner, repo = repo, branch = branch, runId = runId, runNumber = number, phase = BuildPhase.RUNNING) }
                }
            )
            BuildTracker.update { it.copy(phase = BuildPhase.SUCCESS, progress = 100, resultApk = result) }
            settings.addHistoryItem(
                BuildHistoryItem(
                    id = System.currentTimeMillis().toString(),
                    projectName = project.name,
                    timestampMillis = System.currentTimeMillis(),
                    success = true,
                    apkFileName = result.fileName,
                    apkLocalPath = result.localPath,
                    sizeBytes = result.sizeBytes,
                    log = BuildTracker.state.value.logLines.joinToString("\n")
                )
            )
            notifyDone(true, project.name, result.fileName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val message = when (e) {
                is GitHubApiException -> e.message.orEmpty()
                is OutOfMemoryError -> "Out of memory while handling the APK"
                else -> e.message ?: e.javaClass.simpleName
            }
            BuildTracker.log("Build failed: $message")
            BuildTracker.update { it.copy(phase = BuildPhase.FAILED, errorMessage = message) }
            settings.addHistoryItem(
                BuildHistoryItem(
                    id = System.currentTimeMillis().toString(),
                    projectName = project.name,
                    timestampMillis = System.currentTimeMillis(),
                    success = false,
                    apkFileName = null,
                    apkLocalPath = null,
                    sizeBytes = 0,
                    log = BuildTracker.state.value.logLines.joinToString("\n")
                )
            )
            notifyDone(false, project.name, message)
        }
    }

    // ---- Notifications ----

    private fun stepLabel(s: BuildState): String =
        s.logLines.lastOrNull { it.startsWith("\u25b8") }?.removePrefix("\u25b8")?.trim() ?: "Preparing"

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /**
     * A plain ongoing notification with just the step and an elapsed-time timer.
     * No download icon and no progress bar, so it never looks like a file download.
     */
    private fun progressNotification(s: BuildState): Notification {
        val started = if (s.startedAtMillis > 0) s.startedAtMillis else System.currentTimeMillis()
        return NotificationCompat.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_max)
            .setColor(0xFF6F5CF0.toInt())
            .setContentTitle("Max builder")
            .setContentText("Building \u00b7 ${stepLabel(s)}")
            .setSubText(s.projectName)
            .setUsesChronometer(true)
            .setWhen(started)
            .setShowWhen(true)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent())
            .build()
    }

    private fun notifyDone(success: Boolean, project: String, detail: String) {
        val n = NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_max)
            .setColor(if (success) 0xFF34D399.toInt() else 0xFFEF5350.toInt())
            .setContentTitle(if (success) "APK ready \u2014 $project" else "Build failed \u2014 $project")
            .setContentText(if (success) "$detail \u00b7 tap to install" else detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (success) "$detail \u00b7 tap to install" else detail))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_DONE, n)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PROGRESS, "Build progress", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Build results", NotificationManager.IMPORTANCE_DEFAULT))
    }

    companion object {
        const val ACTION_START = "com.max.builder.app.START_BUILD"
        const val ACTION_RESUME = "com.max.builder.app.RESUME_BUILD"
        private const val CH_PROGRESS = "build_progress"
        private const val CH_DONE = "build_done"
        private const val NOTIF_PROGRESS = 1001
        private const val NOTIF_DONE = 1002

        @Volatile
        @JvmField
        var running = false

        fun start(context: Context, resume: Boolean = false) {
            val intent = Intent(context, BuildService::class.java).setAction(if (resume) ACTION_RESUME else ACTION_START)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }
}
