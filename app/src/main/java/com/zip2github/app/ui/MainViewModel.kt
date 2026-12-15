package com.zip2github.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zip2github.app.data.GitHubApiClient
import com.zip2github.app.data.GitHubBranch
import com.zip2github.app.data.GitHubRepo
import com.zip2github.app.data.GitHubUser
import com.zip2github.app.data.StagingExtraction
import com.zip2github.app.data.TokenStorage
import com.zip2github.app.data.UpdateStrategy
import com.zip2github.app.data.UploadConfig
import com.zip2github.app.data.UploadMode
import com.zip2github.app.data.UploadProgress
import com.zip2github.app.data.UploadResult
import com.zip2github.app.data.ZipInspectionResult
import com.zip2github.app.data.ZipPathUtils
import com.zip2github.app.data.ZipProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MainUiState(
    val tokenInput: String = "",
    val hasSavedToken: Boolean = false,
    val isVerifyingToken: Boolean = false,
    val connectedUser: GitHubUser? = null,
    val authError: String? = null,
    val tokenCardExpanded: Boolean = true,

    val isInspectingZip: Boolean = false,
    val zipInspection: ZipInspectionResult? = null,
    val zipError: String? = null,
    val stripCommonRoot: Boolean = true,
    val ignoreGitDir: Boolean = true,

    val uploadMode: UploadMode = UploadMode.CREATE_NEW,
    val newRepoName: String = "",
    val newRepoDescription: String = "",
    val newRepoPrivate: Boolean = true,

    val repositories: List<GitHubRepo> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val repoLoadError: String? = null,
    val selectedRepo: GitHubRepo? = null,
    val manualRepoFullName: String = "",
    val branches: List<GitHubBranch> = emptyList(),
    val isLoadingBranches: Boolean = false,
    val updateStrategy: UpdateStrategy = UpdateStrategy.REPLACE_ALL,

    val targetBranch: String = "main",
    val commitMessage: String = "",
    val createRelease: Boolean = false,
    val releaseTag: String = "v1.0.0",
    val releaseTitle: String = "",

    val isUploading: Boolean = false,
    val uploadProgress: UploadProgress? = null,
    val logs: List<String> = emptyList(),
    val uploadError: String? = null,
    val uploadResult: UploadResult? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val tokenStorage = TokenStorage(application)
    private val apiClient = GitHubApiClient()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var uploadJob: Job? = null
    private var lastAutoRepoName: String = ""

    init {
        val savedToken = tokenStorage.getToken()
        if (!savedToken.isNullOrBlank()) {
            _uiState.update { it.copy(tokenInput = savedToken, hasSavedToken = true) }
            verifyAndSaveToken(savedToken, silent = true)
        }
    }

    fun onTokenInputChange(value: String) {
        _uiState.update { it.copy(tokenInput = value, authError = null) }
    }

    fun toggleTokenCardExpanded() {
        _uiState.update { it.copy(tokenCardExpanded = !it.tokenCardExpanded) }
    }

    fun verifyAndSaveToken(tokenOverride: String? = null, silent: Boolean = false) {
        val token = (tokenOverride ?: _uiState.value.tokenInput).trim()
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
        val token = tokenStorage.getToken() ?: _uiState.value.tokenInput.trim()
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
        _uiState.update { it.copy(uploadMode = mode, uploadError = null) }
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
                uploadError = null
            )
        }
    }

    fun loadBranchesFor(owner: String, repo: String) {
        val token = tokenStorage.getToken() ?: _uiState.value.tokenInput.trim()
        if (token.isBlank() || owner.isBlank() || repo.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingBranches = true) }
            try {
                val list = apiClient.listBranches(token, owner.trim(), repo.trim())
                _uiState.update { it.copy(isLoadingBranches = false, branches = list) }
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

    fun cancelUpload() {
        uploadJob?.cancel()
        uploadJob = null
        _uiState.update {
            it.copy(
                isUploading = false,
                uploadError = "Upload wurde vom Benutzer abgebrochen.",
                logs = it.logs + "Upload abgebrochen."
            )
        }
    }

    fun startUpload() {
        val state = _uiState.value
        val token = tokenStorage.getToken()?.takeIf { it.isNotBlank() } ?: state.tokenInput.trim()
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
            releaseTitle = state.releaseTitle.trim()
        )

        uploadJob?.cancel()
        uploadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUploading = true,
                    uploadError = null,
                    uploadResult = null,
                    logs = listOf("Starte Vorbereitung für ${zip.displayName}..."),
                    uploadProgress = UploadProgress("Entpacke ZIP-Datei...", zip.displayName, 0.02f)
                )
            }

            var extraction: StagingExtraction? = null
            try {
                val extracted = ZipProcessor.extractToStaging(
                    context = getApplication(),
                    uri = zip.uri,
                    stripRootFolder = state.stripCommonRoot,
                    ignoreGitDir = state.ignoreGitDir,
                    rootFolderToStrip = zip.detectedRootFolder
                )
                extraction = extracted
                _uiState.update {
                    it.copy(logs = it.logs + "${extracted.files.size} Dateien sicher entpackt.")
                }

                val result = apiClient.uploadZipToGitHub(
                    token = token,
                    config = config,
                    stagedFiles = extracted.files
                ) { progress ->
                    _uiState.update { cur ->
                        cur.copy(
                            uploadProgress = progress,
                            logs = if (progress.logLine != null) cur.logs + progress.logLine else cur.logs
                        )
                    }
                }

                _uiState.update {
                    it.copy(
                        isUploading = false,
                        uploadResult = result,
                        uploadProgress = UploadProgress("Fertig!", result.repoFullName, 1.0f)
                    )
                }
                loadRepositories()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUploading = false,
                        uploadError = e.message ?: "Unbekannter Fehler beim Hochladen.",
                        logs = it.logs + "FEHLER: ${e.message ?: "Unbekannter Fehler"}"
                    )
                }
            } finally {
                extraction?.cleanup()
            }
        }
    }
}
