package com.max.builder.app.viewmodel

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.max.builder.app.data.SecureTokenStore
import com.max.builder.app.data.SettingsStore
import com.max.builder.app.runner.BuildService
import com.max.builder.app.runner.BuildTracker
import com.max.builder.app.github.GitHubApiException
import com.max.builder.app.github.GitHubClient
import com.max.builder.app.model.BuildHistoryItem
import com.max.builder.app.model.BuildPhase
import com.max.builder.app.model.BuildState
import com.max.builder.app.model.ProjectInfo
import com.max.builder.app.model.RepoItem
import com.max.builder.app.util.ZipUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class UiState(
    val project: ProjectInfo? = null,
    val build: BuildState = BuildState(),
    val githubUser: String? = null,
    val tokenPresent: Boolean = false,
    val repoName: String = "",
    val jdkVersion: String = "17",
    val buildType: String = "debug",
    val repoVisibility: String = "private",
    val isOnline: Boolean = true,
    // True once the saved settings, project and history were read, so the first frame is already complete.
    val loaded: Boolean = false,
    val gradleTaskOverride: String = "",
    val copyToDocuments: Boolean = true,
    val history: List<BuildHistoryItem> = emptyList(),
    // One-shot message shown as a snackbar; statusNonce changes on every new message so repeats show again.
    val statusMessage: String? = null,
    val statusIsError: Boolean = false,
    val statusNonce: Long = 0,
    val isVerifyingToken: Boolean = false,
    val isCreatingRepo: Boolean = false,
    val isImporting: Boolean = false,
    val repoReady: Boolean = false,
    // "My repositories" picker
    val showRepoPicker: Boolean = false,
    val isLoadingRepos: Boolean = false,
    val repos: List<RepoItem> = emptyList()
)

class BuilderViewModel(application: Application) : AndroidViewModel(application) {

    private val tokenStore = SecureTokenStore.get(application)
    private val settingsStore = SettingsStore(application)
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)

    // Starts with plain defaults, so the home screen can draw immediately (online or offline).
    // The token details come from the encrypted store a moment later, on a background thread.
    private val _uiState = MutableStateFlow(UiState(isOnline = currentlyOnline()))
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private fun currentlyOnline(): Boolean = try {
        val net = connectivity?.activeNetwork
        net != null && connectivity.getNetworkCapabilities(net)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        true
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _uiState.update { it.copy(isOnline = true) }
            resumeIfInterrupted()
        }

        override fun onLost(network: Network) {
            _uiState.update { it.copy(isOnline = currentlyOnline()) }
        }
    }

    // Must be declared before init{}: collectors started there may set them right away.
    @Volatile private var historyReady = false
    @Volatile private var projectReady = false

    init {
        // Token info (Keystore) is read off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            val user = runCatching { tokenStore.getVerifiedUser() }.getOrNull()
            val present = runCatching { tokenStore.getToken() != null }.getOrDefault(false)
            _uiState.update { it.copy(githubUser = user, tokenPresent = present) }
        }
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.repoVisibility.collect { v -> _uiState.update { it.copy(repoVisibility = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.repoName.collect { v -> _uiState.update { it.copy(repoName = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.jdkVersion.collect { v -> _uiState.update { it.copy(jdkVersion = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.buildType.collect { v -> _uiState.update { it.copy(buildType = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.gradleTaskOverride.collect { v -> _uiState.update { it.copy(gradleTaskOverride = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.copyToDocuments.collect { v -> _uiState.update { it.copy(copyToDocuments = v) } } }
        viewModelScope.launch(Dispatchers.Default) { settingsStore.history.collect { v -> _uiState.update { it.copy(history = v) }; historyReady = true; markLoadedIfReady() } }
        // The imported project survives leaving or killing the app.
        viewModelScope.launch(Dispatchers.Default) {
            settingsStore.project.collect { p ->
                val valid = p?.takeIf { File(it.rootDir).exists() }
                _uiState.update { it.copy(project = valid) }
                projectReady = true
                markLoadedIfReady()
            }
        }
        // The build itself runs in BuildService; the screen just mirrors the tracker.
        viewModelScope.launch { BuildTracker.state.collect { b -> _uiState.update { it.copy(build = b) } } }

        // The app was closed while a build was running and the service is gone: follow the run on GitHub again.
        // Offline, this waits until the connection is back (see networkCallback).
        if (_uiState.value.isOnline) resumeIfInterrupted()
    }

    /** The first frame is drawn once the project and history are in, so nothing "pops in" after the splash. */
    private fun markLoadedIfReady() {
        if (historyReady && projectReady) _uiState.update { it.copy(loaded = true) }
    }

    private fun resumeIfInterrupted() {
        val last = BuildTracker.state.value
        if (!last.isBusy || BuildService.running) return
        // A paused download stays paused until the user taps Resume.
        if (last.phase == BuildPhase.PAUSED) return
        if (last.runId != null && last.owner != null) {
            runCatching { BuildService.start(getApplication(), resume = true) }
        } else {
            BuildTracker.log("Build was interrupted before it reached GitHub \u2014 tap Build again")
            BuildTracker.update { it.copy(phase = BuildPhase.FAILED, errorMessage = "Build was interrupted") }
        }
    }

    override fun onCleared() {
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }

    private fun notify(text: String, error: Boolean = false) {
        _uiState.update { it.copy(statusMessage = text, statusIsError = error, statusNonce = it.statusNonce + 1) }
    }

    private fun describe(e: Exception): String =
        if (e is GitHubApiException) e.message.orEmpty() else (e.message ?: e.javaClass.simpleName)

    // ---- Token ----

    /** Verifies [input]; if it is blank the already-saved token is verified again. */
    fun saveAndVerifyToken(input: String) {
        val token = input.trim().ifBlank { tokenStore.getToken().orEmpty() }
        if (token.isBlank()) {
            notify("Paste a GitHub token first", error = true)
            return
        }
        _uiState.update { it.copy(isVerifyingToken = true) }
        viewModelScope.launch {
            try {
                val info = GitHubClient(token).verifyToken()
                tokenStore.saveToken(token)
                tokenStore.saveVerifiedUser(info.login)
                _uiState.update { it.copy(githubUser = info.login, tokenPresent = true, isVerifyingToken = false) }
                val missing = info.scopes?.let { scopes -> listOf("repo", "workflow").filter { it !in scopes } }.orEmpty()
                if (missing.isNotEmpty()) {
                    notify("Token saved, but it is missing the ${missing.joinToString(" and ")} scope \u2014 builds will fail", error = true)
                } else {
                    notify("\u2713 Token verified \u2014 signed in as @${info.login}")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isVerifyingToken = false) }
                notify("Could not verify token: ${describe(e)}", error = true)
            }
        }
    }

    fun removeToken() {
        tokenStore.clearToken()
        _uiState.update { it.copy(githubUser = null, tokenPresent = false, repoReady = false, repos = emptyList()) }
        notify("Token removed")
    }

    // ---- Repository ----

    fun setRepoName(name: String) {
        viewModelScope.launch { settingsStore.setRepoName(name) }
    }

    /** Resolves the GitHub login for the saved token, verifying it again if the login was never stored. */
    private suspend fun ownerFor(client: GitHubClient): String =
        tokenStore.getVerifiedUser() ?: client.verifyToken().login.also {
            tokenStore.saveVerifiedUser(it)
            _uiState.update { s -> s.copy(githubUser = it) }
        }

    fun useOrCreateRepo() {
        val token = tokenStore.getToken()
        if (token == null) {
            notify("Save & verify a GitHub token first", error = true)
            return
        }
        val repo = _uiState.value.repoName.trim().replace(' ', '-')
        if (repo.isBlank()) {
            notify("Type a repository name first", error = true)
            return
        }
        if (!Regex("^[A-Za-z0-9._-]{1,100}$").matches(repo)) {
            notify("Repository names can only contain letters, numbers, '-', '_' and '.'", error = true)
            return
        }

        _uiState.update { it.copy(isCreatingRepo = true) }
        viewModelScope.launch {
            try {
                val client = GitHubClient(token)
                val owner = ownerFor(client)
                val existing = client.repoInfoOrNull(owner, repo)
                val wantPrivate = _uiState.value.repoVisibility != "public"
                if (existing == null) client.createRepo(repo, wantPrivate)
                settingsStore.setRepoName(repo)
                _uiState.update { it.copy(isCreatingRepo = false, repoReady = true) }
                notify(
                    if (existing != null) {
                        val kind = if (existing.optBoolean("private")) "private" else "public"
                        "\u2713 Using existing $kind repository $owner/$repo"
                    } else {
                        "\u2713 Created ${if (wantPrivate) "private" else "public"} repository $owner/$repo"
                    }
                )
            } catch (e: Exception) {
                _uiState.update { it.copy(isCreatingRepo = false) }
                notify("Repository error: ${describe(e)}", error = true)
            }
        }
    }

    fun openRepoPicker() {
        val token = tokenStore.getToken()
        if (token == null) {
            notify("Save & verify a GitHub token first", error = true)
            return
        }
        _uiState.update { it.copy(showRepoPicker = true, isLoadingRepos = true) }
        viewModelScope.launch {
            try {
                val repos = GitHubClient(token).listRepos()
                _uiState.update { it.copy(repos = repos, isLoadingRepos = false) }
                notify("Found ${repos.size} ${if (repos.size == 1) "repository" else "repositories"}")
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingRepos = false, showRepoPicker = false) }
                notify("Could not load repositories: ${describe(e)}", error = true)
            }
        }
    }

    fun setRepoVisibility(visibility: String) {
        viewModelScope.launch { settingsStore.setRepoVisibility(visibility) }
        notify(
            if (visibility == "public") "New repositories will be public \u2014 anyone can see the source code"
            else "New repositories will be private"
        )
    }

    fun dismissRepoPicker() {
        _uiState.update { it.copy(showRepoPicker = false) }
    }

    fun pickRepo(name: String) {
        viewModelScope.launch { settingsStore.setRepoName(name) }
        _uiState.update { it.copy(showRepoPicker = false, repoReady = true) }
        notify("\u2713 Selected repository $name")
    }

    // ---- Build configuration ----

    fun setJdkVersion(version: String) {
        viewModelScope.launch { settingsStore.setJdkVersion(version) }
        notify("JDK $version selected")
    }

    fun setBuildType(type: String) {
        viewModelScope.launch { settingsStore.setBuildType(type) }
        notify(if (type == "release") "Release build (APK is signed automatically)" else "Debug build")
    }

    fun setGradleTaskOverride(task: String) {
        viewModelScope.launch { settingsStore.setGradleTaskOverride(task.trim()) }
        notify(if (task.isBlank()) "Gradle task: auto" else "\u2713 Gradle task saved: ${task.trim()}")
    }

    fun setCopyToDocuments(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setCopyToDocuments(enabled) }
    }

    fun clearHistory() {
        viewModelScope.launch { settingsStore.clearHistory() }
        notify("Build history cleared")
    }

    // ---- Project import ----

    fun importProjectZip(uri: Uri) {
        if (BuildTracker.state.value.isBusy) {
            notify("A build is running \u2014 wait until it finishes", error = true)
            return
        }
        _uiState.update { it.copy(isImporting = true) }
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) {
                    val destDir = File(getApplication<Application>().filesDir, "imported_project")
                    ZipUtils.extractProjectZip(getApplication(), uri, destDir)
                }
                settingsStore.setProject(info)
                BuildTracker.update { BuildState() }
                _uiState.update { it.copy(isImporting = false) }
                notify("\u2713 Project imported: ${info.name} (${info.fileCount} files)")
            } catch (e: Exception) {
                _uiState.update { it.copy(isImporting = false) }
                notify("Import failed: ${describe(e)}", error = true)
            }
        }
    }

    // ---- Build ----

    fun startBuild() {
        val state = _uiState.value
        if (BuildService.running || state.build.isBusy) {
            notify("A build is already running")
            return
        }
        if (!state.isOnline) {
            notify("No internet connection \u2014 builds run on GitHub, so connect and try again", error = true)
            return
        }
        if (tokenStore.getToken() == null) {
            notify("Add and verify a GitHub token in Settings first", error = true)
            return
        }
        if (state.project == null) {
            notify("Import a project ZIP first", error = true)
            return
        }
        if (state.repoName.isBlank()) {
            notify("Set a build repository name in Settings first", error = true)
            return
        }
        BuildTracker.update {
            BuildState(
                phase = BuildPhase.UPLOADING,
                startedAtMillis = System.currentTimeMillis(),
                projectName = state.project.name
            )
        }
        BuildService.start(getApplication())
        notify("Build started \u2014 it keeps running in the background")
    }

    fun cancelBuild() {
        BuildService.cancel(getApplication())
        notify("Build cancelled")
    }

    fun pauseDownload() = BuildService.pauseDownload(getApplication())

    fun resumeDownload() {
        if (!_uiState.value.isOnline) {
            notify("No internet connection \u2014 connect to resume the download", error = true)
            return
        }
        BuildService.resumeDownload(getApplication())
    }

    fun message(text: String, error: Boolean = false) = notify(text, error)
}
