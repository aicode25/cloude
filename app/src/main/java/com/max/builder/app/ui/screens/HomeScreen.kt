package com.max.builder.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.max.builder.app.model.BuildHistoryItem
import com.max.builder.app.model.BuildPhase
import com.max.builder.app.model.BuildState
import com.max.builder.app.model.ProjectInfo
import com.max.builder.app.ui.components.*
import com.max.builder.app.ui.theme.*
import com.max.builder.app.util.FileUtils
import com.max.builder.app.viewmodel.UiState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    state: UiState,
    onImportZip: () -> Unit,
    onBuild: () -> Unit,
    onCancel: () -> Unit,
    onPauseDownload: () -> Unit,
    onResumeDownload: () -> Unit,
    onInstall: () -> Unit,
    onShare: () -> Unit,
    onOpenLocation: () -> Unit,
    onOpenSettings: () -> Unit,
    onInstallHistory: (BuildHistoryItem) -> Unit,
    onShareHistory: (BuildHistoryItem) -> Unit,
    onCopy: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Max builder", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = TextPrimary)
                }
            }
        }

        if (!state.isOnline) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF3A2A12), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        "Offline \u2014 you can browse your projects and history. Building needs an internet connection.",
                        color = Color(0xFFFFB74D),
                        fontSize = 13.sp
                    )
                }
            }
        }

        item {
            ProjectCard(
                project = state.project,
                isImporting = state.isImporting,
                locked = state.build.isBusy,
                onImportZip = onImportZip
            )
        }

        item { BuildStatusCard(
                build = state.build,
                hasProject = state.project != null,
                onBuild = onBuild,
                onCancel = onCancel,
                onPauseDownload = onPauseDownload,
                onResumeDownload = onResumeDownload
            ) }

        if (state.build.phase == BuildPhase.SUCCESS && state.build.resultApk != null) {
            item {
                ApkReadyCard(
                    fileName = state.build.resultApk.fileName,
                    sizeBytes = state.build.resultApk.sizeBytes,
                    onInstall = onInstall,
                    onShare = onShare,
                    onOpenLocation = onOpenLocation,
                    onBuildAgain = onBuild
                )
            }
        }

        if (state.build.logLines.isNotEmpty()) {
            item {
                val failed = state.build.phase == BuildPhase.FAILED && state.build.errorMessage != null
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Build log", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        // The copy button only exists when something went wrong.
                        if (failed) {
                            TextLinkButton("Copy error") {
                                onCopy("Build failed: ${state.build.errorMessage}\n\n" + state.build.logLines.joinToString("\n"))
                            }
                        }
                    }
                    if (failed) {
                        Spacer(Modifier.height(8.dp))
                        ErrorBlock(state.build.errorMessage.orEmpty())
                    }
                    Spacer(Modifier.height(12.dp))
                    // Drawing hundreds of log lines as one giant text block slows the first frame, so show the latest ones.
                    val shown = state.build.logLines.takeLast(150)
                    if (state.build.logLines.size > shown.size) {
                        Text("\u2026 ${state.build.logLines.size - shown.size} earlier lines hidden", color = TextSecondary, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                    }
                    MonoLogBlock(shown.joinToString("\n"))
                }
            }
        }

        if (state.history.isNotEmpty()) {
            item {
                Text("Build History", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            items(state.history) { item ->
                HistoryCard(
                    item,
                    onInstallFromHistory = { onInstallHistory(item) },
                    onShareFromHistory = { onShareHistory(item) },
                    onCopy = onCopy
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ProjectCard(project: ProjectInfo?, isImporting: Boolean, locked: Boolean, onImportZip: () -> Unit) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Project", color = TextSecondary, fontSize = 14.sp)
            when {
                isImporting -> Text("Importing\u2026", color = AccentPurple, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                project != null -> Text("\u2713 Imported", color = SuccessGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                else -> Text("Not imported", color = TextSecondary, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (isImporting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AccentPurple, trackColor = OutlineGray)
            Spacer(Modifier.height(8.dp))
        }
        if (project != null) {
            Text(project.name, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text("${project.language} \u00b7 module ${project.module}", color = TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text("Gradle ${project.gradleVersion} \u00b7 AGP ${project.agpVersion}", color = TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text("${project.fileCount} files \u00b7 ${FileUtils.formatSize(project.sizeBytes)}", color = TextSecondary, fontSize = 14.sp)
            if (!project.hasWrapperJar) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "No gradle-wrapper.jar in the project: the build will use Gradle ${project.gradleVersion} installed on GitHub.",
                    color = Color(0xFF4DA3FF),
                    fontSize = 13.sp
                )
            }
            if (!project.moduleFound) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "No application module detected \u2014 the default assemble task will be used.",
                    color = Color(0xFF4DA3FF),
                    fontSize = 13.sp
                )
            }
        } else if (!isImporting) {
            Text("No project imported yet", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("Import an Android project exported as a ZIP file", color = TextSecondary, fontSize = 14.sp)
        }
        Spacer(Modifier.height(16.dp))
        PrimaryButton(
            if (project != null) "Import another ZIP" else "Import Project ZIP",
            enabled = !isImporting && !locked,
            onClick = onImportZip
        )
    }
}

@Composable
private fun elapsedText(startedAt: Long, active: Boolean): String {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active, startedAt) {
        while (active) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val secs = ((now - startedAt) / 1000).coerceAtLeast(0)
    return "%d:%02d".format(secs / 60, secs % 60)
}

@Composable
private fun BuildStatusCard(
    build: BuildState,
    hasProject: Boolean,
    onBuild: () -> Unit,
    onCancel: () -> Unit,
    onPauseDownload: () -> Unit,
    onResumeDownload: () -> Unit
) {
    val phase = build.phase
    val busy = build.isBusy
    SectionCard {
        val (dotColor, label, subtitle) = when (phase) {
            BuildPhase.IDLE -> Triple(TextSecondary, "Ready", "")
            BuildPhase.SUCCESS -> Triple(SuccessGreen, "APK Ready", "Build completed")
            BuildPhase.FAILED -> Triple(ErrorRed, "Build Failed", "Check the build log below")
            BuildPhase.CANCELLED -> Triple(TextSecondary, "Build cancelled", "The build was stopped")
            BuildPhase.PAUSED -> Triple(Color(0xFFFFB74D), "Download paused", "Tap Resume to continue the download")
            BuildPhase.DOWNLOADING -> Triple(AccentPurple, "Downloading APK", "Running on GitHub Actions")
            else -> Triple(AccentPurple, "Building\u2026", "Running on GitHub Actions")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(dotColor)
                Spacer(Modifier.width(8.dp))
                Text(label, color = dotColor, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            if (busy) Text("${build.progress}%", color = AccentPurple, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
        }
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = TextSecondary, fontSize = 14.sp)
        }
        Spacer(Modifier.height(16.dp))

        if (busy) {
            LinearProgressIndicator(
                progress = { build.progress / 100f },
                modifier = Modifier.fillMaxWidth(),
                color = AccentPurple,
                trackColor = OutlineGray
            )
            Spacer(Modifier.height(10.dp))
            val step = build.logLines.lastOrNull { it.startsWith("\u25b8") }?.removePrefix("\u25b8")?.trim() ?: "Preparing"
            Text(
                "Elapsed ${elapsedText(build.startedAtMillis, true)} \u00b7 $step",
                color = TextSecondary,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(4.dp))
            if ((phase == BuildPhase.DOWNLOADING || phase == BuildPhase.PAUSED) && build.totalBytes > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "${FileUtils.formatSize(build.downloadedBytes)} of ${FileUtils.formatSize(build.totalBytes)}",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(4.dp))
            Text("You can leave the app \u2014 the build keeps running.", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))
            when (phase) {
                // While the APK downloads, Pause takes the place of Cancel; once paused there are Resume and Cancel.
                BuildPhase.DOWNLOADING -> SecondaryButton("Pause Download", modifier = Modifier.fillMaxWidth(), onClick = onPauseDownload)
                BuildPhase.PAUSED -> {
                    PrimaryButton("Resume Download", onClick = onResumeDownload)
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("Cancel Build", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
                }
                else -> SecondaryButton("Cancel Build", modifier = Modifier.fillMaxWidth(), onClick = onCancel)
            }
        } else {
            PrimaryButton(
                text = if (phase == BuildPhase.IDLE) "Build APK" else "Build again",
                enabled = hasProject,
                onClick = onBuild
            )
        }
    }
}

@Composable
private fun ApkReadyCard(
    fileName: String,
    sizeBytes: Long,
    onInstall: () -> Unit,
    onShare: () -> Unit,
    onOpenLocation: () -> Unit,
    onBuildAgain: () -> Unit
) {
    SectionCard {
        Text("APK Ready", color = SuccessGreen, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Spacer(Modifier.height(10.dp))
        Text(fileName, color = TextPrimary, fontSize = 15.sp)
        Spacer(Modifier.height(6.dp))
        Text(FileUtils.formatSize(sizeBytes), color = TextSecondary, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Install APK", onClick = onInstall)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Share APK", modifier = Modifier.weight(1f), onClick = onShare)
            SecondaryButton("Open Location", modifier = Modifier.weight(1f), onClick = onOpenLocation)
        }
        Spacer(Modifier.height(8.dp))
        TextLinkButton("Build Again", onClick = onBuildAgain)
    }
}

@Composable
private fun HistoryCard(
    item: BuildHistoryItem,
    onInstallFromHistory: () -> Unit,
    onShareFromHistory: () -> Unit,
    onCopy: (String) -> Unit
) {
    var showLog by remember { mutableStateOf(false) }
    SectionCard(modifier = Modifier.clickable(enabled = item.log != null) { showLog = !showLog }) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(item.projectName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(
                if (item.success) "Success" else "Failed",
                color = if (item.success) SuccessGreen else ErrorRed,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(item.timestampMillis)),
            color = TextSecondary,
            fontSize = 13.sp
        )
        if (item.apkFileName != null) {
            Spacer(Modifier.height(6.dp))
            Text(item.apkFileName, color = TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(2.dp))
            Text("\u00b7 ${FileUtils.formatSize(item.sizeBytes)}", color = TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TextLinkButton("Install", onInstallFromHistory)
                TextLinkButton("Share", onShareFromHistory)
            }
        }
        if (item.log != null) {
            Spacer(Modifier.height(8.dp))
            Text(if (showLog) "Hide log" else "Tap to see build log", color = AccentPurple, fontSize = 13.sp)
            if (showLog) {
                Spacer(Modifier.height(8.dp))
                MonoLogBlock(item.log)
                if (!item.success) {
                    Spacer(Modifier.height(4.dp))
                    TextLinkButton("Copy error log") { onCopy(item.log) }
                }
            }
        }
    }
}

@Composable
private fun ErrorBlock(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(ErrorRed.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Text(message, color = ErrorRed, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
