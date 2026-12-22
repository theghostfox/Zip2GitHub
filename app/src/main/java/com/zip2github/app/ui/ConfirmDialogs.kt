package com.zip2github.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private const val MAX_LISTED_PATHS = 12

@Composable
fun UploadPreflightDialog(
    preflight: UploadPreflight,
    onConfirm: (excludeSensitiveFiles: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val hasSensitive = preflight.sensitivePaths.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vor dem Upload prüfen") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Ziel: ${preflight.repoFullName}, Branch '${preflight.branch}'")

                if (hasSensitive) {
                    WarningSection(
                        title = "${preflight.sensitivePaths.size} vertrauliche Datei(en) im ZIP",
                        text = if (preflight.isPublicTarget) {
                            "Das Repository ist ÖFFENTLICH – jeder könnte diese Schlüssel oder Passwörter lesen."
                        } else {
                            "Sie enthalten typischerweise Schlüssel oder Passwörter und bleiben im Git-Verlauf."
                        },
                        items = preflight.sensitivePaths
                    )
                }
                if (preflight.deletions.paths.isNotEmpty() || preflight.deletions.isIncomplete) {
                    val prefix = if (preflight.deletions.isIncomplete) "Mindestens " else ""
                    WarningSection(
                        title = "$prefix${preflight.deletions.paths.size} Datei(en) werden im Repo gelöscht",
                        text = "Sie fehlen im ZIP. Zum Behalten als Strategie 'Zusammenführen' wählen.",
                        items = preflight.deletions.paths
                    )
                }
                if (preflight.secretsToOverwrite.isNotEmpty()) {
                    WarningSection(
                        title = "Vorhandene Signing-Secrets werden ersetzt",
                        text = SECRETS_OVERWRITE_TEXT,
                        items = preflight.secretsToOverwrite
                    )
                }
                if (preflight.secretsCheckFailed) {
                    WarningSection(
                        title = "Signing-Secrets nicht prüfbar",
                        text = "Ob im Repo schon Signing-Secrets liegen, war nicht feststellbar. " +
                            "Vorhandene würden unwiderruflich ersetzt.",
                        items = emptyList()
                    )
                }
            }
        },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasSensitive) {
                    Button(onClick = { onConfirm(true) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Ohne vertrauliche Dateien hochladen")
                    }
                    OutlinedButton(
                        onClick = { onConfirm(false) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Alles hochladen")
                    }
                } else {
                    Button(
                        onClick = { onConfirm(false) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Trotzdem hochladen")
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
            }
        }
    )
}

@Composable
fun SecretsOverwriteDialog(request: SecretsOverwriteRequest, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Signing-Secrets ersetzen?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WarningSection(
                    title = "${request.repo.fullName} hat schon Signing-Secrets",
                    text = SECRETS_OVERWRITE_TEXT,
                    items = request.existingNames
                )
                Text("Neuer Keystore: '${request.keystoreLabel}'")
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Ersetzen")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

private const val SECRETS_OVERWRITE_TEXT =
    "GitHub gibt alte Werte nie wieder heraus. Ohne Backup des bisherigen Keystores lassen sich bereits " +
        "installierte Apps danach nicht mehr aktualisieren."

@Composable
private fun WarningSection(title: String, text: String, items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.error
        )
        Text(text, style = MaterialTheme.typography.bodySmall)
        items.take(MAX_LISTED_PATHS).forEach {
            Text("• $it", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
        if (items.size > MAX_LISTED_PATHS) {
            Text("... und ${items.size - MAX_LISTED_PATHS} weitere", style = MaterialTheme.typography.labelSmall)
        }
    }
}
