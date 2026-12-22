package com.zip2github.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zip2github.app.BuildConfig
import com.zip2github.app.data.DeletionPreview
import com.zip2github.app.data.GitHubApiClient
import com.zip2github.app.data.GitHubApiException
import com.zip2github.app.data.GitHubBranch
import com.zip2github.app.data.GitHubRepo
import com.zip2github.app.data.GitHubUser
import com.zip2github.app.data.KeystoreGenerationConfig
import com.zip2github.app.data.KeystoreGenerator
import com.zip2github.app.data.KeystoreVaultStorage
import com.zip2github.app.data.SigningKeystoreRecord
import com.zip2github.app.data.SigningSecretsUploadResult
import com.zip2github.app.data.TokenStorage
import com.zip2github.app.data.UpdateStrategy
import com.zip2github.app.data.UploadConfig
import com.zip2github.app.data.UploadMode
import com.zip2github.app.data.UploadProgress
import com.zip2github.app.data.UploadResult
import com.zip2github.app.data.VaultUnreadableException
import com.zip2github.app.data.ZipInspectionResult
import com.zip2github.app.data.ZipPathUtils
import com.zip2github.app.data.ZipProcessor
import com.zip2github.app.upload.UploadManager
import com.zip2github.app.upload.UploadRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Base64

/** Folgen eines Uploads, die vor dem Start bestätigt werden müssen. */
data class UploadPreflight(
    val repoFullName: String,
    val branch: String,
    val isPublicTarget: Boolean,
    val sensitivePaths: List<String>,
    val deletions: DeletionPreview,
    val secretsToOverwrite: List<String>,
    val secretsCheckFailed: Boolean
) {
    val needsConfirmation: Boolean
        get() = sensitivePaths.isNotEmpty() || deletions.paths.isNotEmpty() || deletions.isIncomplete ||
            secretsToOverwrite.isNotEmpty() || secretsCheckFailed
}

/** Rückfrage, bevor vorhandene Signing-Secrets eines Repos unwiderruflich ersetzt werden. */
data class SecretsOverwriteRequest(
    val keystoreId: String,
    val keystoreLabel: String,
    val repo: GitHubRepo,
    val existingNames: List<String>
)

data class MainUiState(
    // Auth
    val tokenInput: String = "",
    val hasSavedToken: Boolean = false,
    val isVerifyingToken: Boolean = false,
    val connectedUser: GitHubUser? = null,
    val authError: String? = null,
    val tokenCardExpanded: Boolean = true,

    // ZIP
    val isInspectingZip: Boolean = false,
    val zipInspection: ZipInspectionResult? = null,
    val zipError: String? = null,
    val stripCommonRoot: Boolean = true,
    val ignoreGitDir: Boolean = true,

    // Target Repo
    val uploadMode: UploadMode = UploadMode.CREATE_NEW,
    val newRepoName: String = "",
    val newRepoDescription: String = "",
    val newRepoPrivate: Boolean = true,

    // Existing Repo
    val repositories: List<GitHubRepo> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val repoLoadError: String? = null,
    val selectedRepo: GitHubRepo? = null,
    val manualRepoFullName: String = "",
    val branches: List<GitHubBranch> = emptyList(),
    val isLoadingBranches: Boolean = false,
    val updateStrategy: UpdateStrategy = UpdateStrategy.REPLACE_ALL,

    // Common Upload Options
    val targetBranch: String = "main",
    val commitMessage: String = "",
    val createRelease: Boolean = false,
    val releaseTag: String = "v1.0.0",
    val releaseTitle: String = "",

    // Signing Integration during ZIP Upload
    val attachSigningSecrets: Boolean = false,
    val selectedUploadKeystoreId: String? = null,

    // Upload Execution
    val isCheckingUpload: Boolean = false,
    val uploadPreflight: UploadPreflight? = null,
    val isUploading: Boolean = false,
    val isCancellingUpload: Boolean = false,
    val uploadProgress: UploadProgress? = null,
    val logs: List<String> = emptyList(),
    val uploadError: String? = null,
    val uploadResult: UploadResult? = null,

    // Signing Keystore Vault & Standalone Secrets Push
    val savedKeystores: List<SigningKeystoreRecord> = emptyList(),
    val vaultError: String? = null,
    val secretsOverwriteRequest: SecretsOverwriteRequest? = null,
    val isGeneratingKeystore: Boolean = false,
    val isPushingSecrets: Boolean = false,
    val signingStatusMessage: String? = null,
    val signingErrorMessage: String? = null,
    val lastSecretsUploadResult: SigningSecretsUploadResult? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val tokenStorage = TokenStorage(application)
    private val vaultStorage = KeystoreVaultStorage(application)
    private val apiClient = GitHubApiClient(userAgent = "Zip2GitHub-Android/${BuildConfig.VERSION_NAME}")

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var branchesJob: Job? = null
    private var pendingUpload: UploadRequest? = null
    private var lastAutoRepoName: String = ""

    init {
        loadVaultKeystores()
        observeUploads()
        if (tokenStorage.hasToken()) {
            val savedToken = tokenStorage.getToken()
            if (savedToken.isNullOrBlank()) {
                _uiState.update {
                    it.copy(authError = "Der gespeicherte Token konnte nicht entschlüsselt werden. Bitte gib ihn neu ein.")
                }
            } else {
                _uiState.update { it.copy(hasSavedToken = true) }
                verifyAndSaveToken(savedToken, silent = true)
            }
        }
    }

    private fun observeUploads() {
        viewModelScope.launch {
            var wasUploading = false
            UploadManager.state.collect { run ->
                _uiState.update {
                    it.copy(
                        isUploading = run.isUploading,
                        isCancellingUpload = run.isCancelling,
                        uploadProgress = run.progress,
                        logs = run.logs,
                        uploadError = run.error,
                        uploadResult = run.result
                    )
                }
                if (!run.isUploading && run.error != null && run.createdRepoFullName != null) {
                    switchToCreatedRepo(run.createdRepoFullName, run.createdRepoBranch ?: "main")
                }
                if (wasUploading && !run.isUploading) loadRepositories()
                wasUploading = run.isUploading
            }
        }
    }

    /** Ein zweiter Versuch mit "Neues Repo" würde am schon vergebenen Namen scheitern. */
    private fun switchToCreatedRepo(fullName: String, branch: String) {
        _uiState.update {
            it.copy(
                uploadMode = UploadMode.UPDATE_EXISTING,
                updateStrategy = UpdateStrategy.REPLACE_ALL,
                manualRepoFullName = fullName,
                selectedRepo = null,
                targetBranch = branch,
                branches = emptyList()
            )
        }
    }

    private fun currentToken(): String =
        tokenStorage.getToken()?.takeIf { it.isNotBlank() } ?: _uiState.value.tokenInput.trim()

    private fun loadVaultKeystores() {
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { vaultStorage.listAll() }
                _uiState.update { cur ->
                    val validSelected = cur.selectedUploadKeystoreId
                        ?.takeIf { id -> loaded.any { it.id == id } }
                        ?: loaded.firstOrNull()?.id
                    cur.copy(savedKeystores = loaded, selectedUploadKeystoreId = validSelected, vaultError = null)
                }
            } catch (e: VaultUnreadableException) {
                _uiState.update { it.copy(vaultError = e.message) }
            }
        }
    }

    fun retryVault() = loadVaultKeystores()

    fun startNewVault() {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { vaultStorage.setAsideUnreadableVault() }
                loadVaultKeystores()
            } catch (e: IOException) {
                _uiState.update { it.copy(vaultError = "Neuer Tresor konnte nicht angelegt werden: ${e.message}") }
            }
        }
    }

    fun onTokenInputChange(value: String) {
        _uiState.update { it.copy(tokenInput = value, authError = null) }
    }

    fun toggleTokenCardExpanded() {
        _uiState.update { it.copy(tokenCardExpanded = !it.tokenCardExpanded) }
    }

    fun verifyAndSaveToken(tokenOverride: String? = null, silent: Boolean = false) {
        val token = (tokenOverride ?: _uiState.value.tokenInput.ifBlank { tokenStorage.getToken().orEmpty() }).trim()
        if (token.isBlank()) {
            _uiState.update { it.copy(authError = "Bitte gib zuerst einen GitHub Personal Access Token ein.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingToken = true, authError = null) }
            try {
                val user = apiClient.verifyToken(token)
                tokenStorage.saveToken(token)
                _uiState.update {
                    it.copy(
                        isVerifyingToken = false,
                        hasSavedToken = true,
                        connectedUser = user,
                        // Gespeicherter Token bleibt verborgen und lässt sich nicht mehr einblenden.
                        tokenInput = "",
                        authError = null,
                        tokenCardExpanded = false
                    )
                }
                loadRepositories()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isVerifyingToken = false,
                        connectedUser = null,
                        authError = if (silent) {
                            "Gespeicherter Token konnte nicht verifiziert werden: ${e.message}"
                        } else {
                            e.message
                        },
                        tokenCardExpanded = true
                    )
                }
            }
        }
    }

    fun logoutToken() {
        tokenStorage.clearToken()
        _uiState.update {
            it.copy(
                tokenInput = "",
                hasSavedToken = false,
                connectedUser = null,
                authError = null,
                tokenCardExpanded = true,
                repositories = emptyList(),
                selectedRepo = null,
                branches = emptyList()
            )
        }
    }

    fun loadRepositories() {
        val token = currentToken()
        if (token.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingRepos = true, repoLoadError = null) }
            try {
                val repos = apiClient.listRepositories(token)
                _uiState.update { it.copy(isLoadingRepos = false, repositories = repos) }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingRepos = false, repoLoadError = e.message) }
            }
        }
    }

    fun onZipSelected(uri: Uri) {
        UploadManager.clearOutcome()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isInspectingZip = true,
                    zipError = null,
                    uploadResult = null,
                    uploadError = null
                )
            }
            try {
                val ignoreGit = _uiState.value.ignoreGitDir
                val inspection = ZipProcessor.inspectZip(getApplication(), uri, ignoreGit)
                val suggestedRepoName = ZipPathUtils.sanitizeRepoName(
                    inspection.detectedRootFolder ?: inspection.displayName
                )
                val defaultCommitMsg = "Upload from ZIP: ${inspection.displayName}"
                _uiState.update { state ->
                    val shouldUpdateName = state.newRepoName.isBlank() || state.newRepoName == lastAutoRepoName
                    lastAutoRepoName = suggestedRepoName
                    state.copy(
                        isInspectingZip = false,
                        zipInspection = inspection,
                        newRepoName = if (shouldUpdateName) suggestedRepoName else state.newRepoName,
                        commitMessage = defaultCommitMsg
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isInspectingZip = false,
                        zipInspection = null,
                        zipError = e.message ?: "ZIP konnte nicht gelesen werden."
                    )
                }
            }
        }
    }

    fun clearZipSelection() {
        UploadManager.clearOutcome()
        _uiState.update {
            it.copy(
                zipInspection = null,
                zipError = null,
                uploadResult = null,
                uploadError = null
            )
        }
    }

    fun onStripCommonRootChange(enabled: Boolean) {
        _uiState.update { it.copy(stripCommonRoot = enabled) }
    }

    fun onIgnoreGitDirChange(enabled: Boolean) {
        _uiState.update { it.copy(ignoreGitDir = enabled) }
        val currentUri = _uiState.value.zipInspection?.uri
        if (currentUri != null) {
            onZipSelected(currentUri)
        }
    }

    fun onUploadModeChange(mode: UploadMode) {
        _uiState.update {
            if (it.uploadMode == mode) return@update it
            // Der Branch des einen Modus passt nicht zum anderen (z. B. 'master' eines alten Repos).
            val branch = if (mode == UploadMode.CREATE_NEW) "main" else it.selectedRepo?.defaultBranch ?: "main"
            it.copy(uploadMode = mode, targetBranch = branch, uploadError = null)
        }
        if (mode == UploadMode.UPDATE_EXISTING && _uiState.value.repositories.isEmpty() && _uiState.value.connectedUser != null) {
            loadRepositories()
        }
    }

    fun onNewRepoNameChange(value: String) {
        _uiState.update { it.copy(newRepoName = value, uploadError = null) }
    }

    fun onNewRepoDescriptionChange(value: String) {
        _uiState.update { it.copy(newRepoDescription = value) }
    }

    fun onNewRepoPrivateChange(isPrivate: Boolean) {
        _uiState.update { it.copy(newRepoPrivate = isPrivate) }
    }

    fun onRepoSelected(repo: GitHubRepo) {
        _uiState.update {
            it.copy(
                selectedRepo = repo,
                manualRepoFullName = repo.fullName,
                targetBranch = repo.defaultBranch,
                uploadError = null
            )
        }
        loadBranchesFor(repo.owner, repo.name)
    }

    fun onManualRepoFullNameChange(value: String) {
        val matched = _uiState.value.repositories.firstOrNull {
            it.fullName.equals(value.trim(), ignoreCase = true)
        }
        _uiState.update {
            it.copy(
                manualRepoFullName = value,
                selectedRepo = matched,
                targetBranch = matched?.defaultBranch ?: it.targetBranch,
                branches = emptyList(),
                uploadError = null
            )
        }
        if (matched != null) loadBranchesFor(matched.owner, matched.name) else branchesJob?.cancel()
    }

    fun loadBranchesFor(owner: String, repo: String) {
        val token = currentToken()
        if (token.isBlank() || owner.isBlank() || repo.isBlank()) return
        // Antworten für ein zuvor gewähltes Repo dürfen die neue Liste nicht überschreiben.
        branchesJob?.cancel()
        branchesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingBranches = true, branches = emptyList()) }
            try {
                val list = apiClient.listBranches(token, owner.trim(), repo.trim())
                _uiState.update { it.copy(isLoadingBranches = false, branches = list) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoadingBranches = false) }
            }
        }
    }

    fun onUpdateStrategyChange(strategy: UpdateStrategy) {
        _uiState.update { it.copy(updateStrategy = strategy) }
    }

    fun onTargetBranchChange(branch: String) {
        _uiState.update { it.copy(targetBranch = branch, uploadError = null) }
    }

    fun onCommitMessageChange(message: String) {
        _uiState.update { it.copy(commitMessage = message) }
    }

    fun onCreateReleaseChange(enabled: Boolean) {
        _uiState.update { it.copy(createRelease = enabled) }
    }

    fun onReleaseTagChange(tag: String) {
        _uiState.update { it.copy(releaseTag = tag) }
    }

    fun onReleaseTitleChange(title: String) {
        _uiState.update { it.copy(releaseTitle = title) }
    }

    fun onAttachSigningSecretsChange(enabled: Boolean) {
        _uiState.update { cur ->
            val fallbackId = cur.selectedUploadKeystoreId ?: cur.savedKeystores.firstOrNull()?.id
            cur.copy(
                attachSigningSecrets = enabled,
                selectedUploadKeystoreId = fallbackId
            )
        }
    }

    fun onSelectUploadKeystore(id: String) {
        _uiState.update { it.copy(selectedUploadKeystoreId = id) }
    }

    // ---------------------------------------------------------------------
    // Keystore-Generator, Tresor, Backup-Export & Standalone Secrets Upload
    // ---------------------------------------------------------------------

    fun clearSigningMessages() {
        _uiState.update {
            it.copy(
                signingStatusMessage = null,
                signingErrorMessage = null
            )
        }
    }

    fun generateAndSaveKeystore(config: KeystoreGenerationConfig) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGeneratingKeystore = true,
                    signingErrorMessage = null,
                    signingStatusMessage = "Erzeuge ${config.keySizeBits}-Bit RSA-Keystore..."
                )
            }
            try {
                val created = withContext(Dispatchers.Default) {
                    KeystoreGenerator.generate(config)
                }
                val updatedList = withContext(Dispatchers.IO) {
                    vaultStorage.save(created)
                }
                _uiState.update {
                    it.copy(
                        isGeneratingKeystore = false,
                        savedKeystores = updatedList,
                        selectedUploadKeystoreId = created.id,
                        signingStatusMessage = "Keystore '${created.label}' erfolgreich erstellt & verschlüsselt im Tresor gespeichert! Bitte jetzt lokal ein Backup exportieren."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isGeneratingKeystore = false,
                        signingStatusMessage = null,
                        signingErrorMessage = "Keystore konnte nicht erstellt werden: ${e.message}"
                    )
                }
            }
        }
    }

    fun importKeystoreFromUri(
        uri: Uri,
        label: String,
        storePassword: String,
        aliasHint: String,
        keyPassword: String
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGeneratingKeystore = true,
                    signingErrorMessage = null,
                    signingStatusMessage = "Prüfe & importiere Keystore..."
                )
            }
            try {
                val bytes = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Keystore-Datei konnte nicht gelesen werden.")
                }
                val imported = withContext(Dispatchers.Default) {
                    KeystoreGenerator.inspectAndImport(
                        keystoreBytes = bytes,
                        label = label,
                        storePassword = storePassword,
                        aliasHint = aliasHint.takeIf { it.isNotBlank() },
                        keyPassword = keyPassword.takeIf { it.isNotBlank() }
                    )
                }
                val updatedList = withContext(Dispatchers.IO) {
                    vaultStorage.save(imported)
                }
                _uiState.update {
                    it.copy(
                        isGeneratingKeystore = false,
                        savedKeystores = updatedList,
                        selectedUploadKeystoreId = imported.id,
                        signingStatusMessage = "Keystore '${imported.label}' (Alias: ${imported.alias}) erfolgreich importiert!"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isGeneratingKeystore = false,
                        signingStatusMessage = null,
                        signingErrorMessage = e.message ?: "Import fehlgeschlagen."
                    )
                }
            }
        }
    }

    fun deleteKeystore(id: String) {
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) { vaultStorage.delete(id) }
                _uiState.update { cur ->
                    cur.copy(
                        savedKeystores = updated,
                        selectedUploadKeystoreId = cur.selectedUploadKeystoreId.takeIf { it != id }
                            ?: updated.firstOrNull()?.id,
                        attachSigningSecrets = cur.attachSigningSecrets && updated.isNotEmpty(),
                        signingStatusMessage = "Keystore aus dem App-Tresor entfernt."
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(signingErrorMessage = "Keystore konnte nicht gelöscht werden: ${e.message}") }
            }
        }
    }

    fun exportKeystoreBackupToUri(keystoreId: String, targetUri: Uri, asZipBundle: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    signingErrorMessage = null,
                    signingStatusMessage = "Exportiere Backup..."
                )
            }
            try {
                // Direkt aus dem Tresor: Nach einem Prozess-Neustart ist die Liste im UI-State noch leer.
                val record = withContext(Dispatchers.IO) { vaultStorage.listAll() }
                    .firstOrNull { it.id == keystoreId }
                    ?: throw IllegalStateException("Keystore ist nicht mehr im Tresor.")
                val bytes = withContext(Dispatchers.Default) {
                    if (asZipBundle) {
                        KeystoreGenerator.buildBackupZipBytes(record)
                    } else {
                        Base64.getDecoder().decode(record.keystoreBase64)
                    }
                }
                withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openOutputStream(targetUri, "wt")?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IllegalStateException("Ziel-Datei konnte nicht zum Schreiben geöffnet werden.")
                    // Ein Backup, das nur scheinbar existiert, ist schlimmer als eine Fehlermeldung.
                    val written = resolver.openInputStream(targetUri)?.use { it.readBytes() }
                    check(written != null && written.contentEquals(bytes)) {
                        "Die gespeicherte Datei ist unvollständig. Bitte einen anderen Speicherort wählen."
                    }
                }
                val kind = if (asZipBundle) "Backup-ZIP (Keystore + Passwörter + Snippets)" else "Keystore-Datei (.keystore)"
                _uiState.update {
                    it.copy(signingStatusMessage = "$kind für '${record.label}' erfolgreich lokal gespeichert!")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        signingStatusMessage = null,
                        signingErrorMessage = "Backup-Export fehlgeschlagen, es gibt KEIN gültiges Backup: ${e.message}"
                    )
                }
            }
        }
    }

    /** Prüft zuerst auf vorhandene Secrets: GitHub gibt überschriebene Werte nie wieder heraus. */
    fun requestSecretsPush(keystoreId: String, repo: GitHubRepo) {
        val token = currentToken()
        if (token.isBlank() || _uiState.value.connectedUser == null) {
            _uiState.update { it.copy(signingErrorMessage = "Bitte verbinde zuerst deinen GitHub-Account im Upload-Tab.") }
            return
        }
        val record = _uiState.value.savedKeystores.firstOrNull { it.id == keystoreId } ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPushingSecrets = true,
                    signingErrorMessage = null,
                    lastSecretsUploadResult = null,
                    signingStatusMessage = "Prüfe vorhandene Secrets in ${repo.fullName}..."
                )
            }
            try {
                val existing = apiClient.findExistingSigningSecrets(token, repo.owner, repo.name)
                if (existing.isEmpty()) {
                    pushSecrets(token, record, repo)
                } else {
                    _uiState.update {
                        it.copy(
                            isPushingSecrets = false,
                            signingStatusMessage = null,
                            secretsOverwriteRequest = SecretsOverwriteRequest(record.id, record.label, repo, existing)
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isPushingSecrets = false,
                        signingStatusMessage = null,
                        signingErrorMessage = "Vorhandene Secrets in ${repo.fullName} konnten nicht geprüft werden, " +
                            "es wurde nichts geändert: ${e.message}"
                    )
                }
            }
        }
    }

    fun dismissSecretsOverwrite() {
        _uiState.update { it.copy(secretsOverwriteRequest = null) }
    }

    fun confirmSecretsOverwrite() {
        val request = _uiState.value.secretsOverwriteRequest ?: return
        dismissSecretsOverwrite()
        val record = _uiState.value.savedKeystores.firstOrNull { it.id == request.keystoreId } ?: return
        val token = currentToken()
        viewModelScope.launch { pushSecrets(token, record, request.repo) }
    }

    private suspend fun pushSecrets(token: String, record: SigningKeystoreRecord, repo: GitHubRepo) {
        _uiState.update {
            it.copy(
                isPushingSecrets = true,
                signingErrorMessage = null,
                signingStatusMessage = "Verbinde mit ${repo.fullName}..."
            )
        }
        try {
            val result = apiClient.uploadSigningSecrets(
                token = token,
                owner = repo.owner,
                repo = repo.name,
                keystore = record
            ) { step ->
                _uiState.update { it.copy(signingStatusMessage = step) }
            }
            _uiState.update {
                it.copy(
                    isPushingSecrets = false,
                    lastSecretsUploadResult = result,
                    signingStatusMessage = "Alle 4 Signing-Secrets wurden erfolgreich in ${repo.fullName} eingetragen!"
                )
            }
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isPushingSecrets = false,
                    signingStatusMessage = null,
                    signingErrorMessage = "Secrets-Upload nach ${repo.fullName} fehlgeschlagen: ${e.message}"
                )
            }
        }
    }

    // ---------------------------------------------------------------------
    // ZIP Upload Execution
    // ---------------------------------------------------------------------

    fun cancelUpload() = UploadManager.cancel()

    /** Prüft Eingaben und Folgen; startet direkt oder fragt über [MainUiState.uploadPreflight] nach. */
    fun startUpload() {
        val state = _uiState.value
        if (state.isUploading || state.isCheckingUpload) return
        val token = currentToken()
        if (token.isBlank() || state.connectedUser == null) {
            _uiState.update { it.copy(uploadError = "Bitte verbinde zuerst deinen GitHub-Account mit einem gültigen Token.") }
            return
        }
        val zip = state.zipInspection
        if (zip == null) {
            _uiState.update { it.copy(uploadError = "Bitte wähle zuerst eine ZIP-Datei aus.") }
            return
        }
        if (zip.oversizedFiles.isNotEmpty()) {
            _uiState.update {
                it.copy(uploadError = "Datei überschreitet das GitHub-Limit (95 MB): ${zip.oversizedFiles.first()}")
            }
            return
        }

        val branch = state.targetBranch.trim().ifBlank { "main" }
        if (!ZipPathUtils.isValidBranchName(branch)) {
            _uiState.update { it.copy(uploadError = "Ungültiger Branch-Name: '$branch'") }
            return
        }

        val owner: String
        val repoName: String
        if (state.uploadMode == UploadMode.CREATE_NEW) {
            owner = state.connectedUser.login
            repoName = state.newRepoName.trim()
            if (!ZipPathUtils.isValidRepoName(repoName)) {
                _uiState.update {
                    it.copy(uploadError = "Ungültiger Repository-Name. Erlaubt sind Buchstaben, Zahlen, '.', '_' und '-'.")
                }
                return
            }
        } else {
            val parts = state.manualRepoFullName.trim().split("/")
            if (parts.size != 2 || parts[0].isBlank() || !ZipPathUtils.isValidRepoName(parts[1])) {
                _uiState.update {
                    it.copy(uploadError = "Bitte wähle ein Repository aus oder gib es im Format 'besitzer/repo-name' an.")
                }
                return
            }
            owner = parts[0].trim()
            repoName = parts[1].trim()
        }

        val signingKeystore = if (state.attachSigningSecrets) {
            state.savedKeystores.firstOrNull { it.id == state.selectedUploadKeystoreId }
                ?: run {
                    _uiState.update {
                        it.copy(uploadError = "Bitte wähle einen Keystore aus oder erstelle zuerst einen im Tab 'Signierung'.")
                    }
                    return
                }
        } else {
            null
        }

        val config = UploadConfig(
            mode = state.uploadMode,
            owner = owner,
            repoName = repoName,
            description = state.newRepoDescription.trim(),
            isPrivate = state.newRepoPrivate,
            branch = branch,
            commitMessage = state.commitMessage.trim().ifBlank { "Upload from ZIP: ${zip.displayName}" },
            updateStrategy = state.updateStrategy,
            createRelease = state.createRelease,
            releaseTag = state.releaseTag.trim(),
            releaseTitle = state.releaseTitle.trim(),
            signingKeystore = signingKeystore
        )

        val rootFolder = zip.detectedRootFolder.takeIf { state.stripCommonRoot }
        val repoPaths = zip.entries.mapTo(LinkedHashSet()) {
            ZipPathUtils.stripRootFolder(it.originalPath, rootFolder)
        }
        val request = UploadRequest(
            token = token,
            config = config,
            zipUri = zip.uri,
            zipDisplayName = zip.displayName,
            stripRootFolder = state.stripCommonRoot,
            rootFolder = zip.detectedRootFolder,
            ignoreGitDir = state.ignoreGitDir,
            excludedRepoPaths = emptySet()
        )
        val isPublic = if (config.mode == UploadMode.CREATE_NEW) {
            !config.isPrivate
        } else {
            state.repositories.firstOrNull { it.fullName.equals("$owner/$repoName", ignoreCase = true) }
                ?.isPrivate == false
        }
        checkAndLaunch(request, repoPaths, isPublic)
    }

    private fun checkAndLaunch(request: UploadRequest, repoPaths: Set<String>, isPublic: Boolean) {
        val config = request.config
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpload = true, uploadError = null) }
            try {
                val updatesExisting = config.mode == UploadMode.UPDATE_EXISTING
                val deletions = if (updatesExisting && config.updateStrategy == UpdateStrategy.REPLACE_ALL) {
                    apiClient.previewDeletions(request.token, config.owner, config.repoName, config.branch, repoPaths)
                } else {
                    DeletionPreview(emptyList(), isIncomplete = false)
                }
                var secretsCheckFailed = false
                val existingSecrets = if (updatesExisting && config.signingKeystore != null) {
                    try {
                        apiClient.findExistingSigningSecrets(request.token, config.owner, config.repoName)
                    } catch (e: GitHubApiException) {
                        secretsCheckFailed = true
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                val preflight = UploadPreflight(
                    repoFullName = "${config.owner}/${config.repoName}",
                    branch = config.branch,
                    isPublicTarget = isPublic,
                    sensitivePaths = repoPaths.filter { ZipPathUtils.isSensitivePath(it) },
                    deletions = deletions,
                    secretsToOverwrite = existingSecrets,
                    secretsCheckFailed = secretsCheckFailed
                )
                if (preflight.needsConfirmation) {
                    pendingUpload = request
                    _uiState.update { it.copy(isCheckingUpload = false, uploadPreflight = preflight) }
                } else {
                    _uiState.update { it.copy(isCheckingUpload = false) }
                    UploadManager.start(getApplication(), apiClient, request)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isCheckingUpload = false, uploadError = e.message ?: "Prüfung vor dem Upload fehlgeschlagen.")
                }
            }
        }
    }

    fun dismissUploadPreflight() {
        pendingUpload = null
        _uiState.update { it.copy(uploadPreflight = null) }
    }

    fun confirmUpload(excludeSensitiveFiles: Boolean) {
        val request = pendingUpload ?: return
        val preflight = _uiState.value.uploadPreflight ?: return
        dismissUploadPreflight()
        val excluded = if (excludeSensitiveFiles) preflight.sensitivePaths.toSet() else emptySet()
        UploadManager.start(getApplication(), apiClient, request.withExcluded(excluded))
    }
}
