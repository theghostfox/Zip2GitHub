package com.zip2github.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zip2github.app.data.KeystoreGenerationConfig
import com.zip2github.app.data.KeystoreGenerator
import com.zip2github.app.data.SigningKeystoreRecord
import com.zip2github.app.data.ZipPathUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SigningTabContent(
    state: MainUiState,
    deviceAuth: (title: String, action: () -> Unit) -> Unit,
    onRetryVault: () -> Unit,
    onStartNewVault: () -> Unit,
    onGenerateKeystore: (KeystoreGenerationConfig) -> Unit,
    onImportKeystore: (Uri, String, String, String, String) -> Unit,
    onDeleteKeystore: (String) -> Unit,
    onExportKeystoreBackup: (String, Uri, Boolean) -> Unit,
    onRequestPushToRepo: (SigningKeystoreRecord) -> Unit,
    onClearMessages: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var confirmNewVault by remember { mutableStateOf(false) }
    // Müssen eine Bildschirmdrehung während der Dateiauswahl überleben, sonst geht das Ergebnis verloren.
    var pendingImportUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingDeleteRecord by remember { mutableStateOf<SigningKeystoreRecord?>(null) }
    var showSnippetsDialog by remember { mutableStateOf(false) }

    var pendingExportZipKeystoreId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportRawKeystoreId by rememberSaveable { mutableStateOf<String?>(null) }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            pendingImportUri = uri
        }
    }

    val exportBackupZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val ksId = pendingExportZipKeystoreId
        pendingExportZipKeystoreId = null
        if (uri != null && ksId != null) {
            onExportKeystoreBackup(ksId, uri, true)
        }
    }

    val exportRawKeystoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val ksId = pendingExportRawKeystoreId
        pendingExportRawKeystoreId = null
        if (uri != null && ksId != null) {
            onExportKeystoreBackup(ksId, uri, false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Info & Quick Actions Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "App-Signierung & Keystore-Tresor",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Erstelle PKCS#12 Release-Keystores direkt auf dem Handy & lade sie verschlüsselt in GitHub Actions Secrets hoch.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showCreateDialog = true },
                        enabled = !state.isGeneratingKeystore,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Neu erstellen")
                    }
                    OutlinedButton(
                        onClick = { importFileLauncher.launch(arrayOf("*/*")) },
                        enabled = !state.isGeneratingKeystore,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Importieren")
                    }
                }

                OutlinedButton(
                    onClick = { showSnippetsDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Gradle & GitHub Actions Signing-Snippets anzeigen")
                }
            }
        }

        // Busy indicator
        if (state.isGeneratingKeystore || state.isPushingSecrets) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = state.signingStatusMessage ?: "Verarbeite...",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Status Success Banner
        if (!state.isGeneratingKeystore && !state.isPushingSecrets && state.signingStatusMessage != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.signingStatusMessage,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        state.lastSecretsUploadResult?.let { res ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Secrets: ${res.uploadedSecretNames.joinToString(", ")}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                            TextButton(
                                onClick = { onOpenUrl(res.secretsUrl) },
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Secrets auf GitHub ansehen")
                            }
                        }
                    }
                    IconButton(onClick = onClearMessages, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Schließen", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Error Banner
        if (state.signingErrorMessage != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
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
                        text = state.signingErrorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClearMessages, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Schließen", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (state.vaultError != null) {
            VaultErrorCard(
                message = state.vaultError,
                onRetry = onRetryVault,
                onStartNewVault = { confirmNewVault = true }
            )
        }

        // Saved Keystores Vault Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Gespeicherte Keystores (${state.savedKeystores.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "AES-256-GCM",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }

        if (state.vaultError != null) {
            Unit // Der Hinweis oben erklärt den Zustand; "kein Keystore vorhanden" wäre hier falsch.
        } else if (state.savedKeystores.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Noch kein Keystore im Tresor",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Erstelle dir z.B. einen Master-Release-Keystore, exportiere das Backup-ZIP und pushe ihn dann per 1-Tap in jedes Android-Repo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            state.savedKeystores.forEach { record ->
                KeystoreVaultItemCard(
                    record = record,
                    canPushToGitHub = state.connectedUser != null && !state.isPushingSecrets,
                    onPushToRepo = { deviceAuth("Keystore für GitHub freigeben") { onRequestPushToRepo(record) } },
                    onExportBackupZip = {
                        deviceAuth("Keystore-Backup exportieren") {
                            pendingExportZipKeystoreId = record.id
                            val slug = ZipPathUtils.sanitizeFileSlug(record.label)
                            exportBackupZipLauncher.launch("$slug-signing-backup.zip")
                        }
                    },
                    onExportRawKeystore = {
                        deviceAuth("Keystore exportieren") {
                            pendingExportRawKeystoreId = record.id
                            val slug = ZipPathUtils.sanitizeFileSlug(record.label)
                            exportRawKeystoreLauncher.launch("$slug.keystore")
                        }
                    },
                    onCopyFingerprint = {
                        onCopyText("SHA-256 Fingerprint", record.sha256Fingerprint)
                    },
                    onDelete = { deviceAuth("Keystore löschen") { pendingDeleteRecord = record } }
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showCreateDialog) {
        CreateKeystoreDialog(
            defaultCommonName = state.connectedUser?.displayName ?: state.connectedUser?.login ?: "Android Developer",
            onDismiss = { showCreateDialog = false },
            onConfirm = { config ->
                showCreateDialog = false
                onGenerateKeystore(config)
            }
        )
    }

    pendingImportUri?.let { uri ->
        ImportKeystoreDialog(
            onDismiss = { pendingImportUri = null },
            onConfirm = { label, storePw, alias, keyPw ->
                val targetUri = uri
                pendingImportUri = null
                onImportKeystore(targetUri, label, storePw, alias, keyPw)
            }
        )
    }

    pendingDeleteRecord?.let { record ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRecord = null },
            title = { Text("Keystore aus Tresor löschen?") },
            text = {
                Text(
                    "Soll '${record.label}' (Alias: ${record.alias}) wirklich aus dem App-Tresor gelöscht werden?\n\n" +
                        "Stelle sicher, dass du vorher ein lokales Backup-ZIP gespeichert hast – gelöschte Keystores können nicht wiederhergestellt werden!"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteKeystore(record.id)
                        pendingDeleteRecord = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Endgültig löschen")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecord = null }) {
                    Text("Abbrechen")
                }
            }
        )
    }

    if (confirmNewVault) {
        AlertDialog(
            onDismissRequest = { confirmNewVault = false },
            title = { Text("Neuen Tresor beginnen?") },
            text = {
                Text(
                    "Der nicht lesbare Tresor wird beiseitegelegt, nicht gelöscht. Seine Keystores sind in der App " +
                        "dann nicht mehr sichtbar. Du kannst sie aus deinen Backups neu importieren."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmNewVault = false
                    onStartNewVault()
                }) { Text("Neuen Tresor beginnen") }
            },
            dismissButton = { TextButton(onClick = { confirmNewVault = false }) { Text("Abbrechen") } }
        )
    }

    if (showSnippetsDialog) {
        SigningSnippetsDialog(
            onDismiss = { showSnippetsDialog = false },
            onCopyGradle = { onCopyText("Gradle Signing Snippet", KeystoreGenerator.buildGradleSigningSnippet()) },
            onCopyWorkflow = { onCopyText("GitHub Actions Signing Snippet", KeystoreGenerator.buildWorkflowSigningSnippet()) }
        )
    }
}

@Composable
private fun VaultErrorCard(message: String, onRetry: () -> Unit, onStartNewVault: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium
            )
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Erneut versuchen") }
            TextButton(onClick = onStartNewVault, modifier = Modifier.fillMaxWidth()) {
                Text("Neuen Tresor beginnen")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeystoreVaultItemCard(
    record: SigningKeystoreRecord,
    canPushToGitHub: Boolean,
    onPushToRepo: () -> Unit,
    onExportBackupZip: () -> Unit,
    onExportRawKeystore: () -> Unit,
    onCopyFingerprint: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY) }
    val validUntilStr = remember(record.validUntilEpochMs) {
        if (record.validUntilEpochMs > 0L) dateFmt.format(Date(record.validUntilEpochMs)) else "Unbekannt"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Alias: ${record.alias} • ${record.keyAlgorithm}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Gültig bis $validUntilStr • ${record.subjectDn}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Keystore löschen",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // SHA-256 Fingerprint Box
            Surface(
                onClick = onCopyFingerprint,
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SHA-256 Fingerprint (tippen zum Kopieren)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = record.sha256Fingerprint,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Kopieren",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            HorizontalDivider()

            // Primary Action: Push Secrets to GitHub Repo
            Button(
                onClick = onPushToRepo,
                enabled = canPushToGitHub,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
            ) {
                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (canPushToGitHub) {
                        "In GitHub-Repo pushen (4 Secrets)"
                    } else {
                        "Erst im Upload-Tab mit GitHub verbinden"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Backup Export Actions
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onExportBackupZip,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Backup-ZIP speichern")
                }
                OutlinedButton(
                    onClick = onExportRawKeystore,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nur .keystore")
                }
            }
        }
    }
}

@Composable
private fun CreateKeystoreDialog(
    defaultCommonName: String,
    onDismiss: () -> Unit,
    onConfirm: (KeystoreGenerationConfig) -> Unit
) {
    var label by remember { mutableStateOf("Mein Release-Keystore") }
    var alias by remember { mutableStateOf("release-key") }
    var password by remember { mutableStateOf(KeystoreGenerator.generateStrongPassword(24)) }
    var showPassword by remember { mutableStateOf(false) }
    var commonName by remember { mutableStateOf(defaultCommonName) }
    var organization by remember { mutableStateOf("") }
    var countryCode by remember { mutableStateOf("DE") }
    var keySizeBits by remember { mutableIntStateOf(4096) }
    var validityYears by remember { mutableStateOf("30") }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Neuen Release-Keystore erstellen") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Bezeichnung im Tresor") },
                    placeholder = { Text("z.B. Master-Keystore") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("KEY_ALIAS") },
                    placeholder = { Text("release-key") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Keystore- & Key-Passwort") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { password = KeystoreGenerator.generateStrongPassword(24) }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Neues starkes Passwort")
                            }
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Anzeigen"
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = commonName,
                    onValueChange = { commonName = it },
                    label = { Text("Zertifikat-Name (CN)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = organization,
                        onValueChange = { organization = it },
                        label = { Text("Organisation (opt.)") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = countryCode,
                        onValueChange = { if (it.length <= 2) countryCode = it.uppercase(Locale.US) },
                        label = { Text("Land") },
                        singleLine = true,
                        modifier = Modifier.weight(0.6f)
                    )
                }

                OutlinedTextField(
                    value = validityYears,
                    onValueChange = { validityYears = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("Gültigkeit (Jahre, empfohlen: 30)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = keySizeBits == 4096,
                        onClick = { keySizeBits = 4096 },
                        label = { Text("RSA 4096 (Empfohlen)") }
                    )
                    FilterChip(
                        selected = keySizeBits == 2048,
                        onClick = { keySizeBits = 2048 },
                        label = { Text("RSA 2048") }
                    )
                }

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val years = validityYears.toIntOrNull() ?: 30
                    when {
                        alias.trim().isBlank() -> validationError = "Bitte einen Alias angeben."
                        password.trim().length < 6 -> validationError = "Passwort muss mindestens 6 Zeichen haben."
                        commonName.trim().isBlank() -> validationError = "Bitte einen Zertifikat-Namen (CN) angeben."
                        years !in 1..100 -> validationError = "Gültigkeit muss zwischen 1 und 100 Jahren liegen."
                        else -> onConfirm(
                            KeystoreGenerationConfig(
                                label = label.trim().ifBlank { alias.trim() },
                                alias = alias.trim(),
                                password = password.trim(),
                                commonName = commonName.trim(),
                                organization = organization.trim(),
                                countryCode = countryCode.trim().ifBlank { "DE" },
                                validityYears = years,
                                keySizeBits = keySizeBits
                            )
                        )
                    }
                }
            ) {
                Text("Keystore erzeugen")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}

@Composable
private fun ImportKeystoreDialog(
    onDismiss: () -> Unit,
    onConfirm: (label: String, storePassword: String, alias: String, keyPassword: String) -> Unit
) {
    var label by remember { mutableStateOf("Importierter Keystore") }
    var storePassword by remember { mutableStateOf("") }
    var alias by remember { mutableStateOf("") }
    var keyPassword by remember { mutableStateOf("") }
    var showPasswords by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bestehenden Keystore importieren") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Gib das Passwort der gewählten .keystore / .p12-Datei an, damit sie geprüft und verschlüsselt im Tresor gespeichert wird.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Bezeichnung im Tresor") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = storePassword,
                    onValueChange = { storePassword = it },
                    label = { Text("KEYSTORE_PASSWORD") },
                    singleLine = true,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPasswords = !showPasswords }) {
                            Icon(
                                imageVector = if (showPasswords) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Anzeigen"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("KEY_ALIAS (optional, sonst automatisch)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = keyPassword,
                    onValueChange = { keyPassword = it },
                    label = { Text("KEY_PASSWORD (leer = wie Store-Passwort)") },
                    singleLine = true,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(label.trim(), storePassword, alias.trim(), keyPassword) },
                enabled = storePassword.isNotBlank()
            ) {
                Text("Prüfen & Importieren")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen")
            }
        }
    )
}

@Composable
private fun SigningSnippetsDialog(
    onDismiss: () -> Unit,
    onCopyGradle: () -> Unit,
    onCopyWorkflow: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Einbindung in Android-Repos") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Zip2GitHub lädt diese 4 GitHub Actions Secrets hoch:\n• KEYSTORE_BASE64\n• KEYSTORE_PASSWORD\n• KEY_ALIAS\n• KEY_PASSWORD",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "1. app/build.gradle.kts:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = KeystoreGenerator.buildGradleSigningSnippet(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                OutlinedButton(onClick = onCopyGradle, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Gradle-Snippet kopieren")
                }

                Text(
                    text = "2. .github/workflows/android-build.yml:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = KeystoreGenerator.buildWorkflowSigningSnippet(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                OutlinedButton(onClick = onCopyWorkflow, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Workflow-Snippet kopieren")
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
