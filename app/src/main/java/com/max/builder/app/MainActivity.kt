package com.max.builder.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.max.builder.app.ui.screens.HomeScreen
import com.max.builder.app.ui.screens.SettingsScreen
import com.max.builder.app.ui.theme.AppBackground
import com.max.builder.app.ui.theme.CardBackgroundAlt
import com.max.builder.app.ui.theme.MaxApkBuilderTheme
import com.max.builder.app.ui.theme.TextPrimary
import com.max.builder.app.util.FileUtils
import com.max.builder.app.viewmodel.BuilderViewModel
import java.io.File

private enum class Screen { HOME, SETTINGS }

class MainActivity : ComponentActivity() {

    private val viewModel: BuilderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Shows the Max builder logo the instant the app is tapped (never a black screen) and
        // hides it as soon as the first complete screen is ready -- with a 1 s safety limit.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val startedAt = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            !viewModel.uiState.value.loaded && SystemClock.uptimeMillis() - startedAt < 1_000
        }
        setContent {
            MaxApkBuilderTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = AppBackground) {
                    AppRoot(viewModel)
                }
            }
        }
    }
}

private fun installApk(context: Context, path: String?) {
    val file = path?.let { File(it) }
    if (file == null || !file.exists()) {
        Toast.makeText(context, "APK file not found \u2014 build again", Toast.LENGTH_LONG).show()
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, "Allow \"Install unknown apps\" for this app, then tap Install again", Toast.LENGTH_LONG).show()
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return
    }
    context.startActivity(FileUtils.installIntent(context, file))
}

private fun shareApk(context: Context, path: String?) {
    val file = path?.let { File(it) }
    if (file == null || !file.exists()) {
        Toast.makeText(context, "APK file not found \u2014 build again", Toast.LENGTH_LONG).show()
        return
    }
    context.startActivity(FileUtils.shareIntent(context, file))
}

@Composable
private fun AppRoot(viewModel: BuilderViewModel) {
    var screen by remember { mutableStateOf(Screen.HOME) }
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    // Every status message (token verified, repository created, errors ...) is shown as a snackbar.
    LaunchedEffect(state.statusNonce) {
        val text = state.statusMessage
        if (text != null) {
            snackbarHostState.showSnackbar(
                message = text,
                duration = if (state.statusIsError) SnackbarDuration.Long else SnackbarDuration.Short
            )
        }
    }

    // Android 13+ needs a runtime permission for the build notification.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { viewModel.startBuild() }

    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importProjectZip(it) } }

    Scaffold(
        containerColor = AppBackground,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = if (state.statusIsError) com.max.builder.app.ui.theme.ErrorRed else CardBackgroundAlt,
                    contentColor = if (state.statusIsError) androidx.compose.ui.graphics.Color.White else TextPrimary
                )
            }
        }
    ) { inner ->
        val modifier = Modifier.padding(inner)
        androidx.compose.foundation.layout.Box(modifier = modifier) {
            when (screen) {
                Screen.HOME -> HomeScreen(
                    state = state,
                    onImportZip = { zipPickerLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    onBuild = {
                        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                context, android.Manifest.permission.POST_NOTIFICATIONS
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (needsPermission) {
                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.startBuild()
                        }
                    },
                    onCancel = viewModel::cancelBuild,
                    onPauseDownload = viewModel::pauseDownload,
                    onResumeDownload = viewModel::resumeDownload,
                    onInstall = { installApk(context, state.build.resultApk?.localPath) },
                    onShare = { shareApk(context, state.build.resultApk?.localPath) },
                    onOpenLocation = {
                        state.build.resultApk?.let { apk ->
                            runCatching { context.startActivity(FileUtils.openLocationIntent(context, File(apk.localPath))) }
                                .onFailure { viewModel.message("No file manager found. APKs are in Documents/Max builder", true) }
                        }
                    },
                    onOpenSettings = { screen = Screen.SETTINGS },
                    onInstallHistory = { installApk(context, it.apkLocalPath) },
                    onShareHistory = { shareApk(context, it.apkLocalPath) },
                    onCopy = { text ->
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Build error log", text))
                        viewModel.message("\u2713 Error log copied")
                    }
                )

                Screen.SETTINGS -> SettingsScreen(
                    state = state,
                    onBack = { screen = Screen.HOME },
                    onSaveToken = viewModel::saveAndVerifyToken,
                    onRemoveToken = viewModel::removeToken,
                    onRepoNameChanged = viewModel::setRepoName,
                    onUseOrCreateRepo = viewModel::useOrCreateRepo,
                    onRepoVisibilitySelected = viewModel::setRepoVisibility,
                    onOpenRepoPicker = viewModel::openRepoPicker,
                    onPickRepo = viewModel::pickRepo,
                    onDismissRepoPicker = viewModel::dismissRepoPicker,
                    onBuildTypeSelected = viewModel::setBuildType,
                    onJdkSelected = viewModel::setJdkVersion,
                    onGradleTaskOverrideChanged = viewModel::setGradleTaskOverride,
                    onCopyToDocumentsToggled = viewModel::setCopyToDocuments,
                    onClearHistory = viewModel::clearHistory
                )
            }
        }
    }
}
