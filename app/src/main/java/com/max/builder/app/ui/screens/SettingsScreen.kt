package com.max.builder.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.max.builder.app.ui.components.*
import com.max.builder.app.ui.theme.*
import com.max.builder.app.viewmodel.UiState

@Composable
fun SettingsScreen(
    state: UiState,
    onBack: () -> Unit,
    onSaveToken: (String) -> Unit,
    onRemoveToken: () -> Unit,
    onRepoNameChanged: (String) -> Unit,
    onUseOrCreateRepo: () -> Unit,
    onRepoVisibilitySelected: (String) -> Unit,
    onOpenRepoPicker: () -> Unit,
    onPickRepo: (String) -> Unit,
    onDismissRepoPicker: () -> Unit,
    onBuildTypeSelected: (String) -> Unit,
    onJdkSelected: (String) -> Unit,
    onGradleTaskOverrideChanged: (String) -> Unit,
    onCopyToDocumentsToggled: (Boolean) -> Unit,
    onClearHistory: () -> Unit
) {
    var tokenInput by remember { mutableStateOf("") }
    var repoInput by remember(state.repoName) { mutableStateOf(state.repoName) }
    var gradleTaskInput by remember(state.gradleTaskOverride) { mutableStateOf(state.gradleTaskOverride) }

    if (state.showRepoPicker) {
        RepoPickerDialog(state, onPickRepo, onDismissRepoPicker)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
                }
                Spacer(Modifier.width(4.dp))
                Text("Settings", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            }
        }

        item {
            SectionCard {
                Text("GitHub", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Builds run on GitHub Actions, so you need internet and a one-time setup. Create a classic Personal Access Token with the \"repo\" and \"workflow\" scopes (GitHub \u203a Settings \u203a Developer settings \u203a Tokens). The token is stored encrypted with the Android Keystore and is never logged.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(if (state.tokenPresent) "Token saved \u2014 paste a new one to replace" else "ghp_xxxxxxxxxxxxxxxxxxxx")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton(
                        text = if (state.isVerifyingToken) "Verifying\u2026" else "Save & verify",
                        enabled = (tokenInput.isNotBlank() || state.tokenPresent) && !state.isVerifyingToken,
                        onClick = { onSaveToken(tokenInput); tokenInput = "" }
                    )
                    if (state.tokenPresent) {
                        SecondaryButton("Remove token", onClick = onRemoveToken)
                    }
                }
                if (state.githubUser != null) {
                    Spacer(Modifier.height(12.dp))
                    Text("\u2713 Verified \u00b7 GitHub user: @${state.githubUser}", color = SuccessGreen, fontSize = 14.sp)
                }
            }
        }

        item {
            SectionCard {
                Text("Build repository", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "The repository that receives your project for each build. It is created automatically if it does not exist \u2014 as a private or a public repository, as you choose below. Each build puts the project files and a README at the root of the repository, so use a repository that is only for builds.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it; onRepoNameChanged(it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Repository name") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
                Spacer(Modifier.height(14.dp))
                Text("Visibility of a new repository", color = TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    JdkChip("Private", state.repoVisibility != "public") { onRepoVisibilitySelected("private") }
                    JdkChip("Public", state.repoVisibility == "public") { onRepoVisibilitySelected("public") }
                }
                if (state.repoVisibility == "public") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Public: anyone on the internet can see the project's source code. An existing repository keeps its current visibility.",
                        color = Color(0xFFFFB74D),
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton(
                        text = if (state.isCreatingRepo) "Working\u2026" else "Use / Create",
                        enabled = repoInput.isNotBlank() && state.tokenPresent && !state.isCreatingRepo,
                        onClick = onUseOrCreateRepo
                    )
                    SecondaryButton(
                        "My repositories",
                        enabled = state.tokenPresent,
                        onClick = onOpenRepoPicker
                    )
                }
            }
        }

        item {
            SectionCard {
                Text("Build configuration", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text("JDK version on the build server", color = TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("11", "17", "21").forEach { jdk ->
                        JdkChip(
                            label = "JDK $jdk",
                            selected = state.jdkVersion == jdk,
                            onClick = { onJdkSelected(jdk) }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("Build type", color = TextSecondary, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    JdkChip("Debug", state.buildType == "debug") { onBuildTypeSelected("debug") }
                    JdkChip("Release", state.buildType == "release") { onBuildTypeSelected("release") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (state.buildType == "release")
                        "Release: the APK is signed automatically and published in the Releases section of your GitHub repository."
                    else
                        "Debug: a quick test build. Pick Release to get a signed APK published in your repository's Releases section.",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = gradleTaskInput,
                    onValueChange = { gradleTaskInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Gradle task override (empty = auto)") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                TextLinkButton("Save task") { onGradleTaskOverrideChanged(gradleTaskInput) }
            }
        }

        item {
            SectionCard {
                Text("Download location", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "APKs are saved in:\n/storage/emulated/0/Android/data/com.max.builder.app/files/Documents/Max builder",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Also copy to Documents/Max builder (Android 10+)",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.copyToDocuments,
                        onCheckedChange = onCopyToDocumentsToggled,
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentPurple)
                    )
                }
            }
        }

        item {
            SectionCard {
                Text("History", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Clear build history", onClick = onClearHistory)
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun JdkChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val containerColor = if (selected) AccentPurple else CardBackground
    val contentColor = if (selected) Color(0xFF17102E) else AccentPurple
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        border = if (!selected) androidx.compose.foundation.BorderStroke(1.dp, OutlineGray) else null
    ) {
        Box(modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(label, color = contentColor, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun RepoPickerDialog(state: UiState, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBackground,
        title = {
            Text(
                if (state.isLoadingRepos) "My repositories" else "My repositories (${state.repos.size})",
                color = TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            when {
                state.isLoadingRepos -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = AccentPurple, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Loading\u2026", color = TextSecondary)
                }
                state.repos.isEmpty() -> Text("No repositories found. Type a name and tap Use / Create.", color = TextSecondary)
                else -> LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(state.repos) { repo ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(repo.name) }
                                .padding(vertical = 10.dp)
                        ) {
                            Text(
                                repo.name,
                                color = if (repo.name == state.repoName) AccentPurple else TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp
                            )
                            Text(if (repo.isPrivate) "Private" else "Public", color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = AccentPurple) } }
    )
}
