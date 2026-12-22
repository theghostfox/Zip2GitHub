package com.zip2github.app.upload

import android.content.Context
import android.net.Uri
import com.zip2github.app.data.GitHubApiClient
import com.zip2github.app.data.StagingExtraction
import com.zip2github.app.data.UploadConfig
import com.zip2github.app.data.UploadProgress
import com.zip2github.app.data.UploadResult
import com.zip2github.app.data.ZipProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class UploadRequest(
    val token: String,
    val config: UploadConfig,
    val zipUri: Uri,
    val zipDisplayName: String,
    val stripRootFolder: Boolean,
    val rootFolder: String?,
    val ignoreGitDir: Boolean,
    val excludedRepoPaths: Set<String>
) {
    fun withExcluded(paths: Set<String>) = UploadRequest(
        token, config, zipUri, zipDisplayName, stripRootFolder, rootFolder, ignoreGitDir, paths
    )
}

data class UploadRunState(
    val isUploading: Boolean = false,
    val isCancelling: Boolean = false,
    val progress: UploadProgress? = null,
    val logs: List<String> = emptyList(),
    val error: String? = null,
    val result: UploadResult? = null,
    /** Neu angelegtes Repository, auch wenn der Upload danach scheitert oder abgebrochen wird. */
    val createdRepoFullName: String? = null,
    val createdRepoBranch: String? = null
)

/** Führt Uploads unabhängig vom Bildschirm aus; [UploadService] hält den Prozess dabei am Leben. */
object UploadManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UploadRunState())
    val state: StateFlow<UploadRunState> = _state.asStateFlow()

    private var job: Job? = null

    fun start(context: Context, apiClient: GitHubApiClient, request: UploadRequest) {
        if (_state.value.isUploading) return
        val appContext = context.applicationContext
        _state.value = UploadRunState(
            isUploading = true,
            progress = UploadProgress("Entpacke ZIP-Datei...", request.zipDisplayName, 0.02f),
            logs = listOf("Starte Vorbereitung für ${request.zipDisplayName}...")
        )
        UploadService.start(appContext)
        job = scope.launch { run(appContext, apiClient, request) }
    }

    /** Der Abbruch gilt erst als erledigt, wenn der laufende Schritt wirklich beendet ist. */
    fun cancel() {
        if (!_state.value.isUploading) return
        _state.update { it.copy(isCancelling = true, logs = it.logs + "Abbruch angefordert...") }
        job?.cancel()
    }

    fun clearOutcome() {
        if (!_state.value.isUploading) _state.value = UploadRunState()
    }

    private suspend fun run(context: Context, apiClient: GitHubApiClient, request: UploadRequest) {
        var extraction: StagingExtraction? = null
        var publishedSha: String? = null
        try {
            val extracted = ZipProcessor.extractToStaging(
                context = context,
                uri = request.zipUri,
                stripRootFolder = request.stripRootFolder,
                ignoreGitDir = request.ignoreGitDir,
                rootFolderToStrip = request.rootFolder,
                excludedRepoPaths = request.excludedRepoPaths
            )
            extraction = extracted
            _state.update { it.copy(logs = it.logs + "${extracted.files.size} Dateien sicher entpackt.") }

            val result = apiClient.uploadZipToGitHub(request.token, request.config, extracted.files) { progress ->
                progress.publishedCommitSha?.let { publishedSha = it }
                _state.update { cur ->
                    cur.copy(
                        progress = progress,
                        logs = if (progress.logLine != null) cur.logs + progress.logLine else cur.logs,
                        createdRepoFullName = progress.createdRepoFullName ?: cur.createdRepoFullName,
                        createdRepoBranch = request.config.branch
                    )
                }
            }
            _state.update {
                it.copy(
                    isUploading = false,
                    isCancelling = false,
                    result = result,
                    progress = UploadProgress("Fertig!", result.repoFullName, 1.0f)
                )
            }
        } catch (_: CancellationException) {
            finishWithError(cancelMessage(publishedSha, request.config.branch, _state.value.createdRepoFullName))
        } catch (e: Exception) {
            finishWithError(e.message ?: "Unbekannter Fehler beim Hochladen.")
        } catch (_: OutOfMemoryError) {
            finishWithError("Zu wenig Arbeitsspeicher für diese ZIP-Datei.")
        } finally {
            extraction?.cleanup()
        }
    }

    private fun finishWithError(message: String) {
        _state.update { cur ->
            val hint = cur.createdRepoFullName?.takeIf { it !in message }
                ?.let { " Das Repository $it wurde bereits angelegt – ein neuer Versuch aktualisiert es." }
                .orEmpty()
            cur.copy(
                isUploading = false,
                isCancelling = false,
                error = message + hint,
                logs = cur.logs + "BEENDET: $message"
            )
        }
    }

    internal fun cancelMessage(publishedSha: String?, branch: String, createdRepo: String?): String = when {
        publishedSha != null ->
            "Abbruch kam zu spät: Commit ${publishedSha.take(7)} wurde bereits auf '$branch' veröffentlicht."
        createdRepo != null ->
            "Upload abgebrochen. Das leere Repository $createdRepo wurde bereits angelegt – " +
                "ein neuer Versuch aktualisiert es."
        else -> "Upload abgebrochen. Es wurden keine Dateien veröffentlicht."
    }
}
