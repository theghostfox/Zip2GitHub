package com.zip2github.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zip2github.app.data.GitHubRepo
import com.zip2github.app.data.SigningKeystoreRecord
import com.zip2github.app.data.UpdateStrategy
import com.zip2github.app.data.UploadMode
import com.zip2github.app.data.UploadResult
import com.zip2github.app.data.ZipPathUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val context = LocalContext.current

    val deviceAuth = rememberDeviceAuth()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = ZIP Upload, 1 = Signierung
    var showTokenHelpDialog by remember { mutableStateOf(false) }
    var showRepoPickerDialog by remember { mutableStateOf(false) }
    var pendingSecretsPushKeystore by remember { mutableStateOf<SigningKeystoreRecord?>(null) }
    var showFilePreview by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }

    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            vm.onZipSelected(uri)
        }
    }

    val beginUpload = {
        if (state.attachSigningSecrets) {
            deviceAuth("Keystore für Upload freigeben") { vm.startUpload() }
        } else {
            vm.startUpload()
        }
    }

    // Erst nach der Antwort weitermachen, damit sich die Systemdialoge nicht überlagern. Ablehnen ist
    // in Ordnung: Der Upload läuft dann ohne sichtbare Benachrichtigung.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { beginUpload() }

    val startUpload = {
        val mayNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (mayNotify) {
            beginUpload()
        } else {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (selectedTab == 0) Icons.Rounded.FolderZip else Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Zip2GitHub",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.connectedUser != null) {
                                    "Verbunden als @${state.connectedUser!!.login}"
                                } else {
                                    "ZIP & App-Signierung direkt zu GitHub"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.connectedUser != null) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showTokenHelpDialog = true }) {
                        Icon(Icons.Rounded.HelpOutline, contentDescription = "Hilfe zum GitHub Token")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.FolderZip, contentDescription = null) },
                    label = { Text("ZIP Upload") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.VerifiedUser, contentDescription = null) },
                    label = {
                        Text(
                            if (state.savedKeystores.isEmpty()) "Signierung"
                            else "Signierung (${state.savedKeystores.size})"
                        )
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (selectedTab == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    GitHubAuthCard(
                        state = state,
                        onTokenChange = vm::onTokenInputChange,
                        onVerifyClick = { vm.verifyAndSaveToken() },
                        onLogoutClick = vm::logoutToken,
                        onToggleExpand = vm::toggleTokenCardExpanded,
                        onHelpClick = { showTokenHelpDialog = true }
                    )

                    ZipSelectionCard(
                        state = state,
                        showFilePreview = showFilePreview,
                        onToggleFilePreview = { showFilePreview = !showFilePreview },
                        onPickZip = {
                            zipPickerLauncher.launch(
                                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                            )
                        },
                        onClearZip = vm::clearZipSelection,
                        onStripRootChange = vm::onStripCommonRootChange,
                        onIgnoreGitChange = vm::onIgnoreGitDirChange
                    )

                    TargetRepoCard(
                        state = state,
                        onModeChange = vm::onUploadModeChange,
                        onNewRepoNameChange = vm::onNewRepoNameChange,
                        onNewRepoDescChange = vm::onNewRepoDescriptionChange,
                        onNewRepoPrivateChange = vm::onNewRepoPrivateChange,
                        onOpenRepoPicker = {
                            if (state.repositories.isEmpty()) vm.loadRepositories()
                            showRepoPickerDialog = true
                        },
                        onRefreshRepos = vm::loadRepositories,
                        onManualRepoChange = vm::onManualRepoFullNameChange,
                        onLoadManualBranches = {
                            val parts = state.manualRepoFullName.trim().split("/")
                            if (parts.size == 2) vm.loadBranchesFor(parts[0], parts[1])
                        },
                        onUpdateStrategyChange = vm::onUpdateStrategyChange,
                        onBranchChange = vm::onTargetBranchChange,
                        onCommitMessageChange = vm::onCommitMessageChange,
                        onAttachSigningChange = vm::onAttachSigningSecretsChange,
                        onSelectUploadKeystore = vm::onSelectUploadKeystore,
                        onOpenSigningTab = { selectedTab = 1 },
                        onCreateReleaseChange = vm::onCreateReleaseChange,
                        onReleaseTagChange = vm::onReleaseTagChange,
                        onReleaseTitleChange = vm::onReleaseTitleChange
                    )

                    val canStartUpload = !state.isUploading &&
                        !state.isCheckingUpload &&
                        state.connectedUser != null &&
                        state.zipInspection != null &&
                        state.zipInspection!!.oversizedFiles.isEmpty()

                    if (state.isUploading) {
                        UploadProgressCard(
                            state = state,
                            showLogs = showLogs,
                            onToggleLogs = { showLogs = !showLogs },
                            onCancel = vm::cancelUpload
                        )
                    } else {
                        Button(
                            onClick = { startUpload() },
                            enabled = canStartUpload,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary
                            )
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (state.isCheckingUpload) {
                                    "Prüfe Ziel-Repository..."
                                } else if (state.uploadMode == UploadMode.CREATE_NEW) {
                                    "Neues Repo erstellen & ZIP hochladen"
                                } else {
                                    "Bestehendes Repo jetzt updaten"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (state.uploadError != null) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Error,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = state.uploadError!!,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    state.uploadResult?.let { result ->
                        UploadSuccessCard(
                            result = result,
                            logs = state.logs,
                            showLogs = showLogs,
                            onToggleLogs = { showLogs = !showLogs },
                            onOpenUrl = { url -> openExternalUrl(context, url) },
                            onCopyUrl = { url -> copyToClipboard(context, "GitHub URL", url) }
                        )
                    }

                    Spacer(Modifier.height(24.dp))
                }
            } else {
                SecureScreen()
                SigningTabContent(
                    state = state,
                    deviceAuth = deviceAuth,
                    onRetryVault = vm::retryVault,
                    onStartNewVault = vm::startNewVault,
                    onGenerateKeystore = vm::generateAndSaveKeystore,
                    onImportKeystore = vm::importKeystoreFromUri,
                    onDeleteKeystore = vm::deleteKeystore,
                    onExportKeystoreBackup = vm::exportKeystoreBackupToUri,
                    onRequestPushToRepo = { ks ->
                        if (state.repositories.isEmpty()) vm.loadRepositories()
                        pendingSecretsPushKeystore = ks
                    },
                    onClearMessages = vm::clearSigningMessages,
                    onCopyText = { label, text -> copyToClipboard(context, label, text) },
                    onOpenUrl = { url -> openExternalUrl(context, url) }
                )
            }
        }
    }

    if (showTokenHelpDialog) {
        TokenHelpDialog(
            onDismiss = { showTokenHelpDialog = false },
            onOpenTokenPage = {
                openExternalUrl(
                    context,
                    "https://github.com/settings/tokens/new?scopes=repo,workflow&description=Zip2GitHub+Android"
                )
            }
        )
    }

    if (showRepoPickerDialog) {
        RepoPickerDialog(
            title = "Repository wählen",
            repos = state.repositories,
            isLoading = state.isLoadingRepos,
            error = state.repoLoadError,
            onRefresh = vm::loadRepositories,
            onSelect = { repo ->
                vm.onRepoSelected(repo)
                showRepoPickerDialog = false
            },
            onDismiss = { showRepoPickerDialog = false }
        )
    }

    pendingSecretsPushKeystore?.let { ks ->
        RepoPickerDialog(
            title = "Secrets für '${ks.label}' pushen an:",
            repos = state.repositories,
            isLoading = state.isLoadingRepos,
            error = state.repoLoadError,
            onRefresh = vm::loadRepositories,
            onSelect = { repo ->
                pendingSecretsPushKeystore = null
                vm.requestSecretsPush(ks.id, repo)
            },
            onDismiss = { pendingSecretsPushKeystore = null }
        )
    }

    state.uploadPreflight?.let { preflight ->
        UploadPreflightDialog(
            preflight = preflight,
            onConfirm = vm::confirmUpload,
            onDismiss = vm::dismissUploadPreflight
        )
    }

    state.secretsOverwriteRequest?.let { request ->
        SecretsOverwriteDialog(
            request = request,
            onConfirm = vm::confirmSecretsOverwrite,
            onDismiss = vm::dismissSecretsOverwrite
        )
    }
}

@Composable
private fun GitHubAuthCard(
    state: MainUiState,
    onTokenChange: (String) -> Unit,
    onVerifyClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onToggleExpand: () -> Unit,
    onHelpClick: () -> Unit
) {
    var showTokenText by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (state.connectedUser != null) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (state.connectedUser != null) Icons.Rounded.CheckCircle else Icons.Rounded.Key,
                            contentDescription = null,
                            tint = if (state.connectedUser != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "1. GitHub-Verbindung",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.connectedUser?.let { "${it.displayName} (@${it.login})" }
                                ?: "Personal Access Token hinterlegen",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    imageVector = if (state.tokenCardExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null
                )
            }

            AnimatedVisibility(visible = state.tokenCardExpanded) {
                Column(modifier = Modifier.padding(top = 14.dp)) {
                    OutlinedTextField(
                        value = state.tokenInput,
                        onValueChange = onTokenChange,
                        label = { Text("GitHub Personal Access Token (PAT)") },
                        placeholder = {
                            Text(if (state.hasSavedToken) "Gespeichert – leer lassen oder ersetzen" else "ghp_... oder github_pat_...")
                        },
                        singleLine = true,
                        visualTransformation = if (showTokenText) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showTokenText = !showTokenText }) {
                                Icon(
                                    imageVector = if (showTokenText) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Token ein-/ausblenden"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (state.authError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = state.authError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onVerifyClick,
                            enabled = !state.isVerifyingToken && (state.tokenInput.isNotBlank() || state.hasSavedToken),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isVerifyingToken) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Prüfe...")
                            } else {
                                Text("Verbinden & verschlüsselt speichern")
                            }
                        }

                        if (state.hasSavedToken) {
                            IconButton(onClick = onLogoutClick) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Token löschen",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    TextButton(
                        onClick = onHelpClick,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Wie erstelle ich einen GitHub Token?")
                    }
                }
            }
        }
    }
}

@Composable
private fun ZipSelectionCard(
    state: MainUiState,
    showFilePreview: Boolean,
    onToggleFilePreview: () -> Unit,
    onPickZip: () -> Unit,
    onClearZip: () -> Unit,
    onStripRootChange: (Boolean) -> Unit,
    onIgnoreGitChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "2. ZIP-Datei auswählen",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.zipInspection != null) {
                    IconButton(onClick = onClearZip, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Auswahl entfernen")
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (state.isInspectingZip) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Analysiere ZIP-Archiv...")
                }
            } else if (state.zipInspection == null) {
                Surface(
                    onClick = onPickZip,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 24.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderZip,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "ZIP-Datei vom Gerät laden",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Tippen, um eine .zip-Datei auszuwählen",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val zip = state.zipInspection
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderZip,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = zip.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${zip.totalFiles} Dateien • ${ZipPathUtils.formatBytes(zip.totalUncompressedBytes)} entpackt" +
                                    if (zip.skippedCount > 0) " • ${zip.skippedCount} übersprungen" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = onPickZip) {
                            Text("Ändern")
                        }
                    }
                }

                if (zip.oversizedFiles.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Warnung: ${zip.oversizedFiles.size} Datei(en) überschreiten 95 MB (z.B. ${zip.oversizedFiles.first()}).",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (zip.detectedRootFolder != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Oberordner '${zip.detectedRootFolder}/' entfernen",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Dateien landen direkt im Repo-Hauptverzeichnis",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.stripCommonRoot,
                            onCheckedChange = onStripRootChange
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = ".git-Ordner & Systemmüll ignorieren",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Überspringt .git/, __MACOSX/ und .DS_Store",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.ignoreGitDir,
                        onCheckedChange = onIgnoreGitChange
                    )
                }

                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onToggleFilePreview,
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Icon(
                        imageVector = if (showFilePreview) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (showFilePreview) "Dateivorschau ausblenden" else "Dateien anzeigen (${zip.totalFiles})")
                }

                AnimatedVisibility(visible = showFilePreview) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            val previewList = zip.entries.take(40)
                            previewList.forEach { entry ->
                                val displayPath = if (state.stripCommonRoot) {
                                    ZipPathUtils.stripRootFolder(entry.originalPath, zip.detectedRootFolder)
                                } else {
                                    entry.originalPath
                                }
                                val isExec = ZipPathUtils.detectGitFileMode(displayPath) == "100755"
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = displayPath + if (isExec) " [755]" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = ZipPathUtils.formatBytes(entry.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (zip.entries.size > 40) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "... und ${zip.entries.size - 40} weitere Dateien",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (state.zipError != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = state.zipError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetRepoCard(
    state: MainUiState,
    onModeChange: (UploadMode) -> Unit,
    onNewRepoNameChange: (String) -> Unit,
    onNewRepoDescChange: (String) -> Unit,
    onNewRepoPrivateChange: (Boolean) -> Unit,
    onOpenRepoPicker: () -> Unit,
    onRefreshRepos: () -> Unit,
    onManualRepoChange: (String) -> Unit,
    onLoadManualBranches: () -> Unit,
    onUpdateStrategyChange: (UpdateStrategy) -> Unit,
    onBranchChange: (String) -> Unit,
    onCommitMessageChange: (String) -> Unit,
    onAttachSigningChange: (Boolean) -> Unit,
    onSelectUploadKeystore: (String) -> Unit,
    onOpenSigningTab: () -> Unit,
    onCreateReleaseChange: (Boolean) -> Unit,
    onReleaseTagChange: (String) -> Unit,
    onReleaseTitleChange: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "3. Ziel auf GitHub",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeToggleButton(
                    selected = state.uploadMode == UploadMode.CREATE_NEW,
                    label = "Neues Repo",
                    icon = Icons.Rounded.Add,
                    onClick = { onModeChange(UploadMode.CREATE_NEW) },
                    modifier = Modifier.weight(1f)
                )
                ModeToggleButton(
                    selected = state.uploadMode == UploadMode.UPDATE_EXISTING,
                    label = "Repo updaten",
                    icon = Icons.Rounded.Sync,
                    onClick = { onModeChange(UploadMode.UPDATE_EXISTING) },
                    modifier = Modifier.weight(1f)
                )
            }

            if (state.uploadMode == UploadMode.CREATE_NEW) {
                OutlinedTextField(
                    value = state.newRepoName,
                    onValueChange = onNewRepoNameChange,
                    label = { Text("Repository-Name") },
                    placeholder = { Text("mein-projekt") },
                    singleLine = true,
                    supportingText = {
                        state.connectedUser?.let {
                            Text("https://github.com/${it.login}/${state.newRepoName.ifBlank { "..." }}")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = state.newRepoDescription,
                    onValueChange = onNewRepoDescChange,
                    label = { Text("Beschreibung (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = state.newRepoPrivate,
                        onClick = { onNewRepoPrivateChange(true) },
                        label = { Text("Privat") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                    FilterChip(
                        selected = !state.newRepoPrivate,
                        onClick = { onNewRepoPrivateChange(false) },
                        label = { Text("Öffentlich") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onOpenRepoPicker,
                        modifier = Modifier.weight(1f),
                        enabled = state.connectedUser != null
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.selectedRepo?.fullName ?: "Aus deinen Repos wählen (${state.repositories.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onRefreshRepos,
                        enabled = !state.isLoadingRepos && state.connectedUser != null
                    ) {
                        if (state.isLoadingRepos) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Repos aktualisieren")
                        }
                    }
                }

                OutlinedTextField(
                    value = state.manualRepoFullName,
                    onValueChange = onManualRepoChange,
                    label = { Text("Repository (besitzer/repo-name)") },
                    placeholder = { Text("dein-name/mein-repo") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = onLoadManualBranches) {
                            Icon(Icons.Rounded.AccountTree, contentDescription = "Branches laden")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Update-Strategie",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    StrategyRadioRow(
                        selected = state.updateStrategy == UpdateStrategy.REPLACE_ALL,
                        title = "Vollständig ersetzen (exakter ZIP-Spiegel)",
                        subtitle = "Alte Dateien, die nicht im ZIP sind, werden sauber gelöscht.",
                        onClick = { onUpdateStrategyChange(UpdateStrategy.REPLACE_ALL) }
                    )
                    StrategyRadioRow(
                        selected = state.updateStrategy == UpdateStrategy.MERGE_KEEP_EXISTING,
                        title = "Zusammenführen (Add & Overwrite)",
                        subtitle = "Bestehende Dateien bleiben erhalten, ZIP-Dateien werden ergänzt/überschrieben.",
                        onClick = { onUpdateStrategyChange(UpdateStrategy.MERGE_KEEP_EXISTING) }
                    )
                }
            }

            HorizontalDivider()

            OutlinedTextField(
                value = state.targetBranch,
                onValueChange = onBranchChange,
                label = { Text("Ziel-Branch") },
                placeholder = { Text("main") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.AccountTree, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )

            if (state.uploadMode == UploadMode.UPDATE_EXISTING && state.branches.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    state.branches.take(8).forEach { branch ->
                        AssistChip(
                            onClick = { onBranchChange(branch.name) },
                            label = { Text(branch.name) }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = state.commitMessage,
                onValueChange = onCommitMessageChange,
                label = { Text("Commit-Nachricht") },
                placeholder = { Text("Update aus ZIP-Archiv") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            HorizontalDivider()

            // Optional: Signing Keystore Secrets direkt beim Upload mitsetzen (VOR Branch-Push!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "App-Signierung automatisch einbinden",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Setzt alle 4 Keystore-Secrets VOR dem Push für signierte APKs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.attachSigningSecrets,
                    onCheckedChange = onAttachSigningChange
                )
            }

            AnimatedVisibility(visible = state.attachSigningSecrets) {
                if (state.savedKeystores.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Noch kein Keystore im Tresor vorhanden.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onOpenSigningTab) {
                                Text("Jetzt erstellen")
                            }
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        state.savedKeystores.forEach { ks ->
                            FilterChip(
                                selected = state.selectedUploadKeystoreId == ks.id,
                                onClick = { onSelectUploadKeystore(ks.id) },
                                label = { Text("${ks.label} (${ks.alias})") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            )
                        }
                    }
                }
            }

            // Optional: Direktes GitHub Release
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.LocalOffer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Direkt ein GitHub Release erstellen",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Legt automatisch Tag & Release an (triggert ggf. APK-Actions)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.createRelease,
                    onCheckedChange = onCreateReleaseChange
                )
            }

            AnimatedVisibility(visible = state.createRelease) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = state.releaseTag,
                        onValueChange = onReleaseTagChange,
                        label = { Text("Tag (z.B. v1.0.0)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = state.releaseTitle,
                        onValueChange = onReleaseTitleChange,
                        label = { Text("Titel (optional)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeToggleButton(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StrategyRadioRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UploadProgressCard(
    state: MainUiState,
    showLogs: Boolean,
    onToggleLogs: () -> Unit,
    onCancel: () -> Unit
) {
    val progress = state.uploadProgress
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = progress?.stage ?: "Lade hoch...",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${((progress?.fraction ?: 0f) * 100).toInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            LinearProgressIndicator(
                progress = { (progress?.fraction ?: 0f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            val detailText = progress?.detail
            if (!detailText.isNullOrBlank()) {
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onToggleLogs) {
                    Text(if (showLogs) "Log ausblenden" else "Live-Log (${state.logs.size})")
                }
                OutlinedButton(onClick = onCancel, enabled = !state.isCancellingUpload) {
                    Text(if (state.isCancellingUpload) "Wird abgebrochen..." else "Abbrechen")
                }
            }

            AnimatedVisibility(visible = showLogs) {
                LogBox(state.logs)
            }
        }
    }
}

@Composable
private fun UploadSuccessCard(
    result: UploadResult,
    logs: List<String>,
    showLogs: Boolean,
    onToggleLogs: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopyUrl: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = if (result.noChanges) {
                            "Bereits aktuell – kein neuer Commit nötig"
                        } else {
                            "Erfolgreich auf GitHub veröffentlicht!"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${result.repoFullName} • Branch '${result.branch}' • ${result.uploadedFileCount} Dateien",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Text(
                text = "Commit: ${result.commitSha.take(10)}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            if (result.signingSecretsUploaded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "4 App-Signing-Secrets erfolgreich in GitHub Actions hinterlegt.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (result.signingSecretsWarning != null) {
                Text(
                    text = result.signingSecretsWarning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (result.releaseWarning != null) {
                Text(
                    text = result.releaseWarning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onOpenUrl(result.repoUrl) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Auf GitHub öffnen")
                }
                OutlinedButton(onClick = { onCopyUrl(result.repoUrl) }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }

            if (result.releaseUrl != null) {
                OutlinedButton(
                    onClick = { onOpenUrl(result.releaseUrl) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.LocalOffer, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Erstelltes Release öffnen")
                }
            }

            TextButton(onClick = onToggleLogs) {
                Text(if (showLogs) "Protokoll ausblenden" else "Protokoll anzeigen (${logs.size})")
            }
            AnimatedVisibility(visible = showLogs) {
                LogBox(logs)
            }
        }
    }
}

@Composable
private fun LogBox(logs: List<String>) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            logs.takeLast(25).forEach { line ->
                Text(
                    text = "• $line",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun RepoPickerDialog(
    title: String,
    repos: List<GitHubRepo>,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onSelect: (GitHubRepo) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(repos, searchQuery) {
        if (searchQuery.isBlank()) repos
        else repos.filter {
            it.fullName.contains(searchQuery, ignoreCase = true) ||
                it.description.contains(searchQuery, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Aktualisieren")
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Suchen...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    error != null -> {
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                    filtered.isEmpty() -> {
                        Text(
                            "Keine Repositories gefunden.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(filtered, key = { it.fullName }) { repo ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelect(repo) }
                                        .padding(vertical = 10.dp, horizontal = 4.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (repo.isPrivate) Icons.Rounded.Lock else Icons.Rounded.Public,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = repo.fullName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (repo.description.isNotBlank()) {
                                        Text(
                                            text = repo.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "Branch: ${repo.defaultBranch}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Schließen")
            }
        }
    )
}

@Composable
private fun TokenHelpDialog(
    onDismiss: () -> Unit,
    onOpenTokenPage: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GitHub Token erstellen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("So erstellst du in 30 Sekunden deinen Personal Access Token:")
                Text("1. Tippe unten auf 'GitHub öffnen' und melde dich an.")
                Text("2. Setze die Haken bei 'repo' (Vollzugriff auf Repositories & Actions Secrets) und 'workflow' (für .github/workflows/*.yml Dateien in ZIPs).")
                Text("3. Klicke auf 'Generate token', kopiere den Token (ghp_...) und füge ihn hier ein.")
                Text(
                    text = "Sicherheit: Dein Token und deine Keystores werden lokal mit AES-256-GCM im Android Keystore verschlüsselt gespeichert. Secrets werden vor dem Upload lokal per Libsodium Sealed Box verschlüsselt.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = onOpenTokenPage) {
                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("GitHub öffnen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Schließen")
            }
        }
    )
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        Toast.makeText(context, "Link konnte nicht geöffnet werden.", Toast.LENGTH_SHORT).show()
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label kopiert", Toast.LENGTH_SHORT).show()
}
