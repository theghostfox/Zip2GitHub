package com.zip2github.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GitHubApiClient(
    private val baseUrl: String = "https://api.github.com",
    userAgent: String = "Zip2GitHub-Android",
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    private val http = GitHubHttp(userAgent, sleep)
    private val blobStartLock = Mutex()
    private var lastBlobStartMs = 0L

    suspend fun verifyToken(token: String): GitHubUser = withContext(Dispatchers.IO) {
        val obj = JSONObject(request("GET", "/user", token).body)
        val login = obj.getString("login")
        val name = obj.optString("name", "").takeIf { it.isNotBlank() && it != "null" } ?: login
        val htmlUrl = obj.optString("html_url", "https://github.com/$login")
        GitHubUser(login = login, displayName = name, htmlUrl = htmlUrl)
    }

    /** Alle beschreibbaren Repos, auch aus Organisationen; archivierte sind nicht beschreibbar. */
    suspend fun listRepositories(token: String): List<GitHubRepo> = withContext(Dispatchers.IO) {
        fetchAllPages(
            token,
            "/user/repos?sort=updated&affiliation=owner,collaborator,organization_member"
        ).filter { obj ->
            !obj.optBoolean("archived", false) &&
                obj.optJSONObject("permissions")?.optBoolean("push", true) != false
        }.map { obj ->
            GitHubRepo(
                name = obj.getString("name"),
                fullName = obj.getString("full_name"),
                owner = obj.getJSONObject("owner").getString("login"),
                isPrivate = obj.optBoolean("private", false),
                defaultBranch = obj.optString("default_branch", "main"),
                description = obj.optString("description", "").let { if (it == "null") "" else it },
                htmlUrl = obj.getString("html_url"),
                updatedAt = obj.optString("updated_at", "")
            )
        }.distinctBy { it.fullName }
    }

    suspend fun listBranches(token: String, owner: String, repo: String): List<GitHubBranch> =
        withContext(Dispatchers.IO) {
            try {
                fetchAllPages(token, "/repos/$owner/$repo/branches?").map { obj ->
                    GitHubBranch(
                        name = obj.getString("name"),
                        sha = obj.getJSONObject("commit").getString("sha")
                    )
                }
            } catch (e: GitHubApiException) {
                if (e.statusCode == 404 || e.statusCode == 409) emptyList() else throw e
            }
        }

    private suspend fun fetchAllPages(token: String, pathWithQuery: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        for (page in 1..MAX_PAGES) {
            val separator = if (pathWithQuery.endsWith("?")) "" else "&"
            val array = JSONArray(
                request("GET", "$pathWithQuery${separator}per_page=$PAGE_SIZE&page=$page", token).body
            )
            for (i in 0 until array.length()) result.add(array.getJSONObject(i))
            if (array.length() < PAGE_SIZE) break
        }
        return result
    }

    // ---------------------------------------------------------------------
    // Prüfungen vor dem Upload
    // ---------------------------------------------------------------------

    /** Namen der vier Signing-Secrets, die im Repo schon existieren und überschrieben würden. */
    suspend fun findExistingSigningSecrets(token: String, owner: String, repo: String): List<String> =
        withContext(Dispatchers.IO) {
            val json = JSONObject(request("GET", "/repos/$owner/$repo/actions/secrets?per_page=100", token).body)
            val secrets = json.optJSONArray("secrets") ?: JSONArray()
            val names = (0 until secrets.length()).map { secrets.getJSONObject(it).getString("name") }
            SIGNING_SECRET_NAMES.filter { it in names }
        }

    /** Dateien, die beim vollständigen Ersetzen aus dem bestehenden Ziel-Branch verschwinden. */
    suspend fun previewDeletions(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        newPaths: Set<String>
    ): DeletionPreview = withContext(Dispatchers.IO) {
        // Existenz des Repos zuerst prüfen: Ein Tippfehler sähe sonst wie ein leerer Branch aus.
        request("GET", "/repos/$owner/$repo", token)
        val headSha = getBranchHeadShaOrNull(token, owner, repo, branch)
            ?: return@withContext DeletionPreview(emptyList(), isIncomplete = false)
        val snapshot = getTreeSnapshot(token, owner, repo, getCommitTreeSha(token, owner, repo, headSha))
        DeletionPreview(
            paths = snapshot.entries.keys.filter { it !in newPaths }.sorted(),
            isIncomplete = snapshot.truncated
        )
    }

    // ---------------------------------------------------------------------
    // Signing-Secrets
    // ---------------------------------------------------------------------

    suspend fun uploadSigningSecrets(
        token: String,
        owner: String,
        repo: String,
        keystore: SigningKeystoreRecord,
        onStep: ((String) -> Unit)? = null
    ): SigningSecretsUploadResult = withContext(Dispatchers.IO) {
        onStep?.invoke("Hole GitHub Actions Public Key für $owner/$repo...")
        val publicKey = getActionsPublicKeyWithRetry(token, owner, repo)

        val values = listOf(keystore.keystoreBase64, keystore.storePassword, keystore.alias, keystore.keyPassword)
        for ((name, value) in SIGNING_SECRET_NAMES.zip(values)) {
            ensureActive()
            onStep?.invoke("Verschlüssele & lade Secret '$name' hoch...")
            val payload = JSONObject()
                .put("encrypted_value", LibsodiumSealedBox.sealToBase64(value, publicKey.keyBase64))
                .put("key_id", publicKey.keyId)
            request("PUT", "/repos/$owner/$repo/actions/secrets/$name", token, payload)
        }

        val repoUrl = "https://github.com/$owner/$repo"
        SigningSecretsUploadResult(
            repoFullName = "$owner/$repo",
            repoUrl = repoUrl,
            secretsUrl = "$repoUrl/settings/secrets/actions",
            keystoreLabel = keystore.label,
            uploadedSecretNames = SIGNING_SECRET_NAMES
        )
    }

    private suspend fun getActionsPublicKeyWithRetry(
        token: String,
        owner: String,
        repo: String,
        maxAttempts: Int = 5
    ): GitHubActionsPublicKey {
        var attempt = 0
        while (true) {
            try {
                val obj = JSONObject(request("GET", "/repos/$owner/$repo/actions/secrets/public-key", token).body)
                return GitHubActionsPublicKey(keyId = obj.getString("key_id"), keyBase64 = obj.getString("key"))
            } catch (e: GitHubApiException) {
                attempt++
                if (e.statusCode != 404 || attempt >= maxAttempts) throw e
                sleep(800L * attempt)
            }
        }
    }

    // ---------------------------------------------------------------------
    // Upload
    // ---------------------------------------------------------------------

    suspend fun uploadZipToGitHub(
        token: String,
        config: UploadConfig,
        stagedFiles: List<StagedFile>,
        onProgress: (UploadProgress) -> Unit
    ): UploadResult = withContext(Dispatchers.IO) {
        require(stagedFiles.isNotEmpty()) { "Keine Dateien zum Hochladen vorhanden." }
        val lastProgress = AtomicReference<UploadProgress?>(null)
        val report: (UploadProgress) -> Unit = {
            lastProgress.set(it)
            onProgress(it)
        }
        withRateLimitNotice(
            onWait = { text ->
                val last = lastProgress.get()
                onProgress(
                    UploadProgress(last?.stage ?: "Warte auf GitHub...", text, last?.fraction ?: 0f, logLine = text)
                )
            }
        ) {
            runUpload(token, config, stagedFiles, report)
        }
    }

    private class UploadTarget(
        val owner: String,
        val repo: String,
        val repoUrl: String,
        val parentCommitSha: String,
        val branchExists: Boolean,
        /** true, wenn dieser Upload den Branch schon angelegt hat (leeres Repository). */
        val bootstrapped: Boolean = false,
        val signing: SigningOutcome? = null
    )

    private class SigningOutcome(val uploaded: Boolean, val warning: String?)

    private suspend fun runUpload(
        token: String,
        config: UploadConfig,
        stagedFiles: List<StagedFile>,
        onProgress: (UploadProgress) -> Unit
    ): UploadResult {
        val branch = config.branch.trim().ifBlank { "main" }
        val target = if (config.mode == UploadMode.CREATE_NEW) {
            createRepository(token, config, branch, onProgress)
        } else {
            resolveExistingRepository(token, config, branch, stagedFiles, onProgress)
        }
        val owner = target.owner
        val repo = target.repo

        val parentTreeSha = getCommitTreeSha(token, owner, repo, target.parentCommitSha)
        val parentTree = getTreeSnapshot(token, owner, repo, parentTreeSha)
        val keepExisting = config.mode == UploadMode.UPDATE_EXISTING &&
            config.updateStrategy == UpdateStrategy.MERGE_KEEP_EXISTING

        val newTreeSha = uploadTree(
            token = token,
            owner = owner,
            repo = repo,
            stagedFiles = stagedFiles,
            knownShas = parentTree.entries.values.toSet(),
            baseTreeSha = parentTreeSha.takeIf { keepExisting },
            onProgress = onProgress
        )
        val contentChanged = newTreeSha != parentTreeSha

        val commitSha = if (contentChanged) {
            onProgress(
                UploadProgress(
                    stage = "Erstelle Commit...",
                    detail = config.commitMessage.take(60),
                    fraction = 0.86f,
                    logLine = "Erstelle Commit auf Tree ${newTreeSha.take(7)}..."
                )
            )
            val payload = JSONObject()
                .put("message", config.commitMessage.trim().ifBlank { "Upload via Zip2GitHub" })
                .put("tree", newTreeSha)
                .put("parents", JSONArray().put(target.parentCommitSha))
            JSONObject(request("POST", "/repos/$owner/$repo/git/commits", token, payload).body).getString("sha")
        } else {
            onProgress(
                UploadProgress(
                    stage = "Keine Änderungen",
                    detail = "Inhalt ist identisch",
                    fraction = 0.86f,
                    logLine = "Der Inhalt ist identisch mit dem letzten Stand – es wird kein leerer Commit erzeugt."
                )
            )
            target.parentCommitSha
        }

        // Signing-Secrets VOR dem Branch-Update hochladen, damit ausgelöste Workflows sie schon haben.
        val signing = target.signing ?: config.signingKeystore?.let {
            tryUploadSigningSecrets(token, owner, repo, it, onProgress)
        }

        if (contentChanged || !target.branchExists) {
            updateBranch(token, owner, repo, branch, commitSha, target.branchExists, onProgress)
        }

        val (releaseUrl, releaseWarning) = maybeCreateRelease(token, owner, repo, branch, config, onProgress)

        val noChanges = !contentChanged && !target.bootstrapped
        onProgress(
            UploadProgress(
                stage = "Abgeschlossen!",
                detail = "$owner/$repo ($branch)",
                fraction = 1.0f,
                logLine = if (noChanges) {
                    "Fertig! '$branch' war bereits aktuell (${commitSha.take(7)})."
                } else {
                    "Fertig! Commit ${commitSha.take(7)} erfolgreich veröffentlicht."
                }
            )
        )
        return UploadResult(
            repoFullName = "$owner/$repo",
            repoUrl = target.repoUrl,
            commitSha = commitSha,
            commitUrl = "${target.repoUrl}/commit/$commitSha",
            branch = branch,
            uploadedFileCount = stagedFiles.size,
            releaseUrl = releaseUrl,
            releaseWarning = releaseWarning,
            signingSecretsUploaded = signing?.uploaded == true,
            signingSecretsWarning = signing?.warning,
            noChanges = noChanges
        )
    }

    private suspend fun createRepository(
        token: String,
        config: UploadConfig,
        branch: String,
        onProgress: (UploadProgress) -> Unit
    ): UploadTarget {
        val requestedName = config.repoName.trim()
        onProgress(
            UploadProgress(
                stage = "Repository wird erstellt...",
                detail = requestedName,
                fraction = 0.05f,
                logLine = "Erstelle neues Repository '$requestedName' (${if (config.isPrivate) "Privat" else "Öffentlich"})..."
            )
        )
        val payload = JSONObject()
            .put("name", requestedName)
            .put("private", config.isPrivate)
            .put("auto_init", true)
        if (config.description.isNotBlank()) payload.put("description", config.description.trim())
        val created = JSONObject(request("POST", "/user/repos", token, payload, retryOnNetworkError = false).body)
        val owner = created.getJSONObject("owner").getString("login")
        val repo = created.getString("name")
        val repoUrl = created.getString("html_url")
        val defaultBranch = created.optString("default_branch", "main")
        onProgress(
            UploadProgress(
                stage = "Initialisiere Git-Datenbank...",
                detail = "$owner/$repo",
                fraction = 0.10f,
                logLine = "Repository erstellt: $repoUrl (Standard-Branch: $defaultBranch)",
                createdRepoFullName = "$owner/$repo"
            )
        )

        val initialSha = getBranchHeadShaWithRetry(token, owner, repo, defaultBranch)
            ?: throw GitHubApiException(
                500,
                "Repository wurde erstellt, aber der initiale Branch '$defaultBranch' war nicht rechtzeitig bereit."
            )
        if (branch == defaultBranch) {
            return UploadTarget(owner, repo, repoUrl, initialSha, branchExists = true)
        }

        // Der Code soll im Standard-Branch landen, nicht neben einem fast leeren '$defaultBranch'.
        val renamed = try {
            request(
                "POST",
                "/repos/$owner/$repo/branches/${encodePath(defaultBranch)}/rename",
                token,
                JSONObject().put("new_name", branch),
                retryOnNetworkError = false
            )
            getBranchHeadShaWithRetry(token, owner, repo, branch) != null
        } catch (e: GitHubApiException) {
            false
        }
        onProgress(
            UploadProgress(
                stage = "Initialisiere Git-Datenbank...",
                detail = "$owner/$repo",
                fraction = 0.11f,
                logLine = if (renamed) {
                    "Standard-Branch von '$defaultBranch' in '$branch' umbenannt."
                } else {
                    "Hinweis: '$branch' wird angelegt, Standard-Branch bleibt '$defaultBranch'."
                }
            )
        )
        return UploadTarget(owner, repo, repoUrl, initialSha, branchExists = renamed)
    }

    private suspend fun resolveExistingRepository(
        token: String,
        config: UploadConfig,
        branch: String,
        stagedFiles: List<StagedFile>,
        onProgress: (UploadProgress) -> Unit
    ): UploadTarget {
        val requested = "${config.owner.trim()}/${config.repoName.trim()}"
        onProgress(
            UploadProgress(
                stage = "Prüfe bestehendes Repository...",
                detail = requested,
                fraction = 0.05f,
                logLine = "Lade Repository-Metadaten für $requested..."
            )
        )
        val repoObj = JSONObject(request("GET", "/repos/$requested", token).body)
        val owner = repoObj.getJSONObject("owner").getString("login")
        val repo = repoObj.getString("name")
        val repoUrl = repoObj.getString("html_url")
        val defaultBranch = repoObj.optString("default_branch", "main")

        getBranchHeadShaOrNull(token, owner, repo, branch)?.let { sha ->
            onProgress(
                UploadProgress(
                    stage = "Branch gefunden",
                    detail = "Branch '$branch' (${sha.take(7)})",
                    fraction = 0.10f,
                    logLine = "Bestehender Branch '$branch' gefunden (HEAD: ${sha.take(7)})."
                )
            )
            return UploadTarget(owner, repo, repoUrl, sha, branchExists = true)
        }
        getBranchHeadShaOrNull(token, owner, repo, defaultBranch)?.let { sha ->
            onProgress(
                UploadProgress(
                    stage = "Neuer Branch wird vorbereitet",
                    detail = "Basis: $defaultBranch -> $branch",
                    fraction = 0.10f,
                    logLine = "Branch '$branch' existiert noch nicht – wird von '$defaultBranch' abgezweigt."
                )
            )
            return UploadTarget(owner, repo, repoUrl, sha, branchExists = false)
        }

        // Komplett leeres Repo: Die Git Data API braucht mindestens einen Commit.
        val signing = config.signingKeystore?.let { tryUploadSigningSecrets(token, owner, repo, it, onProgress) }
        val firstFile = stagedFiles.filterNot { it.repoPath.startsWith(".github/") }
            .ifEmpty { stagedFiles }
            .minBy { it.sizeBytes }
        onProgress(
            UploadProgress(
                stage = "Leeres Repository wird initialisiert...",
                detail = firstFile.repoPath,
                fraction = 0.11f,
                logLine = "Repository ist komplett leer – initialisiere Branch '$branch' mit erster Datei..."
            )
        )
        val body = Base64FileJsonBody(
            firstFile.file,
            mapOf("message" to config.commitMessage.trim().ifBlank { "Initial commit via Zip2GitHub" }, "branch" to branch)
        )
        val sha = withContext(NonCancellable) {
            val response = http.execute(
                "PUT", "$baseUrl/repos/$owner/$repo/contents/${encodePath(firstFile.repoPath)}", token, body
            )
            JSONObject(response.body).getJSONObject("commit").getString("sha").also {
                onProgress(
                    UploadProgress("Repository initialisiert", firstFile.repoPath, 0.12f, publishedCommitSha = it)
                )
            }
        }
        return UploadTarget(owner, repo, repoUrl, sha, branchExists = true, bootstrapped = true, signing = signing)
    }

    /**
     * Legt den neuen Git-Tree an und braucht dafür möglichst wenige Requests: Unveränderte Dateien
     * werden nur referenziert, Textdateien gesammelt im Tree mitgeschickt, nur der Rest wird
     * einzeln als Blob hochgeladen.
     */
    private suspend fun uploadTree(
        token: String,
        owner: String,
        repo: String,
        stagedFiles: List<StagedFile>,
        knownShas: Set<String>,
        baseTreeSha: String?,
        onProgress: (UploadProgress) -> Unit
    ): String {
        val total = stagedFiles.size
        onProgress(
            UploadProgress(
                stage = "Vergleiche $total Dateien...",
                detail = "Berechne Git-Prüfsummen",
                fraction = 0.12f,
                logLine = "Vergleiche $total Dateien mit dem Stand auf GitHub..."
            )
        )
        val shas = HashMap<String, String>(total)
        val inlinePaths = HashSet<String>()
        val blobUploads = LinkedHashMap<String, StagedFile>()
        for (staged in stagedFiles) {
            currentCoroutineContext().ensureActive()
            val sha = GitBlobs.sha1(staged.file)
            shas[staged.repoPath] = sha
            when {
                sha in knownShas -> Unit
                GitBlobs.inlineTextOrNull(staged.file) != null -> inlinePaths.add(staged.repoPath)
                else -> blobUploads.putIfAbsent(sha, staged)
            }
        }
        onProgress(
            UploadProgress(
                stage = "Lade Dateien hoch...",
                detail = "${inlinePaths.size} Text, ${blobUploads.size} Binär",
                fraction = 0.15f,
                logLine = "${total - inlinePaths.size - blobUploads.size} Dateien unverändert, " +
                    "${inlinePaths.size} Textdateien gesammelt, ${blobUploads.size} einzeln hochzuladen."
            )
        )

        uploadBlobs(token, owner, repo, blobUploads, onProgress)

        val chunks = chunkForTree(stagedFiles, inlinePaths)
        var treeSha = baseTreeSha
        chunks.forEachIndexed { index, chunk ->
            onProgress(
                UploadProgress(
                    stage = "Erstelle Git-Tree (${index + 1} / ${chunks.size})...",
                    detail = "${chunk.size} Dateien",
                    fraction = 0.65f + 0.18f * index / chunks.size,
                    logLine = "Übertrage Dateipaket ${index + 1} von ${chunks.size} (${chunk.size} Dateien)..."
                )
            )
            val entries = JSONArray()
            for (staged in chunk) {
                val entry = JSONObject()
                    .put("path", staged.repoPath)
                    .put("mode", staged.gitMode)
                    .put("type", "blob")
                if (staged.repoPath in inlinePaths) {
                    entry.put("content", checkNotNull(GitBlobs.inlineTextOrNull(staged.file)))
                } else {
                    entry.put("sha", shas.getValue(staged.repoPath))
                }
                entries.put(entry)
            }
            val payload = JSONObject().put("tree", entries)
            treeSha?.let { payload.put("base_tree", it) }
            treeSha = JSONObject(request("POST", "/repos/$owner/$repo/git/trees", token, payload).body).getString("sha")
        }
        val finalSha = checkNotNull(treeSha)

        // Vor dem Veröffentlichen sicherstellen, dass GitHub jede Datei byte-genau übernommen hat.
        val created = getTreeSnapshot(token, owner, repo, finalSha)
        val damaged = stagedFiles.firstOrNull { staged ->
            val actual = created.entries[staged.repoPath]
            if (actual == null) !created.truncated else actual != shas.getValue(staged.repoPath)
        }
        if (damaged != null) {
            throw GitHubApiException(
                0,
                "Prüfsumme von '${damaged.repoPath}' stimmt nach der Übertragung nicht. Es wurde nichts veröffentlicht."
            )
        }
        return finalSha
    }

    private fun chunkForTree(files: List<StagedFile>, inlinePaths: Set<String>): List<List<StagedFile>> {
        val chunks = mutableListOf<MutableList<StagedFile>>()
        var chunkBytes = 0L
        for (file in files) {
            val bytes = if (file.repoPath in inlinePaths) file.sizeBytes else 0L
            val current = chunks.lastOrNull()
            if (current == null || current.size >= MAX_TREE_CHUNK_ENTRIES || chunkBytes + bytes > MAX_TREE_CHUNK_BYTES) {
                chunks.add(mutableListOf(file))
                chunkBytes = bytes
            } else {
                current.add(file)
                chunkBytes += bytes
            }
        }
        return chunks
    }

    private suspend fun uploadBlobs(
        token: String,
        owner: String,
        repo: String,
        blobs: Map<String, StagedFile>,
        onProgress: (UploadProgress) -> Unit
    ) {
        val completed = AtomicInteger(0)
        val semaphore = Semaphore(MAX_PARALLEL_BLOBS)
        coroutineScope {
            blobs.map { (expectedSha, staged) ->
                async {
                    semaphore.withPermit {
                        paceBlobStart()
                        val body = Base64FileJsonBody(staged.file, mapOf("encoding" to "base64"))
                        val response = http.execute("POST", "$baseUrl/repos/$owner/$repo/git/blobs", token, body)
                        val actualSha = JSONObject(response.body).getString("sha")
                        if (actualSha != expectedSha) {
                            throw GitHubApiException(
                                0,
                                "Prüfsumme von '${staged.repoPath}' stimmt nach dem Upload nicht. Es wurde nichts veröffentlicht."
                            )
                        }
                        val done = completed.incrementAndGet()
                        onProgress(
                            UploadProgress(
                                stage = "Lade Binärdateien hoch ($done / ${blobs.size})...",
                                detail = staged.repoPath,
                                fraction = 0.15f + 0.50f * done / blobs.size
                            )
                        )
                    }
                }
            }.awaitAll()
        }
    }

    /** GitHub erlaubt rund 80 schreibende Requests pro Minute – Blobs daher gleichmäßig starten. */
    private suspend fun paceBlobStart() = blobStartLock.withLock {
        val wait = lastBlobStartMs + BLOB_START_INTERVAL_MS - System.currentTimeMillis()
        if (wait > 0) sleep(wait)
        lastBlobStartMs = System.currentTimeMillis()
    }

    private suspend fun updateBranch(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        commitSha: String,
        branchExists: Boolean,
        onProgress: (UploadProgress) -> Unit
    ) {
        onProgress(
            UploadProgress(
                stage = "Aktualisiere Branch '$branch'...",
                detail = "Commit ${commitSha.take(7)}",
                fraction = 0.94f,
                logLine = "Setze Branch '$branch' auf Commit ${commitSha.take(7)}..."
            )
        )
        currentCoroutineContext().ensureActive()
        // Ab hier nicht mehr abbrechbar: Sonst wäre unklar, ob der Commit veröffentlicht wurde.
        withContext(NonCancellable) {
            if (branchExists) {
                request(
                    "PATCH",
                    "/repos/$owner/$repo/git/refs/heads/${encodePath(branch)}",
                    token,
                    JSONObject().put("sha", commitSha).put("force", false)
                )
            } else {
                request(
                    "POST",
                    "/repos/$owner/$repo/git/refs",
                    token,
                    JSONObject().put("ref", "refs/heads/$branch").put("sha", commitSha)
                )
            }
            onProgress(
                UploadProgress(
                    stage = "Branch aktualisiert",
                    detail = "Commit ${commitSha.take(7)}",
                    fraction = 0.96f,
                    publishedCommitSha = commitSha
                )
            )
        }
    }

    private suspend fun tryUploadSigningSecrets(
        token: String,
        owner: String,
        repo: String,
        keystore: SigningKeystoreRecord,
        onProgress: (UploadProgress) -> Unit
    ): SigningOutcome {
        return try {
            uploadSigningSecrets(token, owner, repo, keystore) { stepText ->
                onProgress(
                    UploadProgress("Setze App-Signierung (Secrets)...", stepText, 0.90f, logLine = stepText)
                )
            }
            onProgress(
                UploadProgress(
                    stage = "Signing Secrets gesetzt",
                    detail = "Keystore '${keystore.label}' eingebunden",
                    fraction = 0.92f,
                    logLine = "Alle 4 Signing-Secrets (${SIGNING_SECRET_NAMES.joinToString()}) gespeichert."
                )
            )
            SigningOutcome(uploaded = true, warning = null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val warn = "Signing-Secrets konnten nicht hochgeladen werden: ${e.message}"
            onProgress(UploadProgress("Hinweis zu Signing-Secrets", keystore.label, 0.92f, logLine = warn))
            SigningOutcome(uploaded = false, warning = warn)
        }
    }

    private suspend fun maybeCreateRelease(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        config: UploadConfig,
        onProgress: (UploadProgress) -> Unit
    ): Pair<String?, String?> {
        if (!config.createRelease || config.releaseTag.isBlank()) return null to null
        val tag = config.releaseTag.trim()
        val title = config.releaseTitle.trim().ifBlank { tag }
        onProgress(
            UploadProgress(
                stage = "Erstelle GitHub Release '$tag'...",
                detail = title,
                fraction = 0.97f,
                logLine = "Erstelle Release '$title' (Tag: $tag)..."
            )
        )
        return try {
            val payload = JSONObject()
                .put("tag_name", tag)
                .put("target_commitish", branch)
                .put("name", title)
                .put("body", "Automatisch veröffentlicht über **Zip2GitHub**.")
                .put("draft", false)
                .put("prerelease", false)
                .put("generate_release_notes", true)
            val response = request("POST", "/repos/$owner/$repo/releases", token, payload, retryOnNetworkError = false)
            val htmlUrl = JSONObject(response.body).optString("html_url", "")
            onProgress(
                UploadProgress("Release erstellt!", tag, 0.99f, logLine = "GitHub Release erstellt: $htmlUrl")
            )
            htmlUrl.takeIf { it.isNotBlank() } to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val warn = "Dateien sind auf GitHub, aber Release '$tag' konnte nicht erstellt werden: ${e.message}"
            onProgress(UploadProgress("Release-Hinweis", tag, 0.99f, logLine = warn))
            null to warn
        }
    }

    // ---------------------------------------------------------------------
    // Git-Hilfsaufrufe
    // ---------------------------------------------------------------------

    private suspend fun getBranchHeadShaWithRetry(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        maxAttempts: Int = 6
    ): String? {
        repeat(maxAttempts) { attempt ->
            getBranchHeadShaOrNull(token, owner, repo, branch)?.let { return it }
            sleep(600L * (attempt + 1))
        }
        return null
    }

    private suspend fun getBranchHeadShaOrNull(token: String, owner: String, repo: String, branch: String): String? {
        return try {
            val response = request("GET", "/repos/$owner/$repo/git/ref/heads/${encodePath(branch)}", token)
            JSONObject(response.body).getJSONObject("object").getString("sha")
        } catch (e: GitHubApiException) {
            if (e.statusCode == 404 || e.statusCode == 409) null else throw e
        }
    }

    private suspend fun getCommitTreeSha(token: String, owner: String, repo: String, commitSha: String): String =
        JSONObject(request("GET", "/repos/$owner/$repo/git/commits/$commitSha", token).body)
            .getJSONObject("tree").getString("sha")

    private class TreeSnapshot(val entries: Map<String, String>, val truncated: Boolean)

    private suspend fun getTreeSnapshot(token: String, owner: String, repo: String, treeSha: String): TreeSnapshot {
        val json = JSONObject(request("GET", "/repos/$owner/$repo/git/trees/$treeSha?recursive=1", token).body)
        val array = json.optJSONArray("tree") ?: JSONArray()
        val entries = LinkedHashMap<String, String>(array.length())
        for (i in 0 until array.length()) {
            val entry = array.getJSONObject(i)
            if (entry.optString("type") != "tree") entries[entry.getString("path")] = entry.getString("sha")
        }
        return TreeSnapshot(entries, json.optBoolean("truncated", false))
    }

    private suspend fun request(
        method: String,
        path: String,
        token: String,
        json: JSONObject? = null,
        retryOnNetworkError: Boolean = true
    ): HttpResult {
        val body: RequestBody? = json?.toString()?.toRequestBody(JSON_MEDIA_TYPE)
        return http.execute(method, baseUrl + path, token, body, retryOnNetworkError)
    }

    companion object {
        val SIGNING_SECRET_NAMES = listOf("KEYSTORE_BASE64", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")

        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 20
        private const val MAX_PARALLEL_BLOBS = 4
        private const val BLOB_START_INTERVAL_MS = 750L
        private const val MAX_TREE_CHUNK_ENTRIES = 1000
        private const val MAX_TREE_CHUNK_BYTES = 2L * 1024L * 1024L

        /** Kodiert jedes Segment einzeln, damit z. B. '#' im Branch-Namen die URL nicht abschneidet. */
        internal fun encodePath(path: String): String = path.split("/").joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
    }
}
