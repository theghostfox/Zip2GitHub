package com.zip2github.app.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GitHubApiException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

class GitHubApiClient {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyToken(token: String): GitHubUser = withContext(Dispatchers.IO) {
        val response = executeJson(
            method = "GET",
            url = "$BASE_URL/user",
            token = token
        )
        val obj = JSONObject(response.body)
        val login = obj.getString("login")
        val name = obj.optString("name", "").takeIf { it.isNotBlank() && it != "null" } ?: login
        val htmlUrl = obj.optString("html_url", "https://github.com/$login")
        GitHubUser(login = login, displayName = name, htmlUrl = htmlUrl)
    }

    suspend fun listRepositories(token: String): List<GitHubRepo> = withContext(Dispatchers.IO) {
        val response = executeJson(
            method = "GET",
            url = "$BASE_URL/user/repos?sort=updated&per_page=100&affiliation=owner,collaborator",
            token = token
        )
        val array = JSONArray(response.body)
        val list = mutableListOf<GitHubRepo>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val ownerObj = obj.getJSONObject("owner")
            val desc = obj.optString("description", "").let { if (it == "null") "" else it }
            list.add(
                GitHubRepo(
                    name = obj.getString("name"),
                    fullName = obj.getString("full_name"),
                    owner = ownerObj.getString("login"),
                    isPrivate = obj.optBoolean("private", false),
                    defaultBranch = obj.optString("default_branch", "main"),
                    description = desc,
                    htmlUrl = obj.getString("html_url"),
                    updatedAt = obj.optString("updated_at", "")
                )
            )
        }
        list
    }

    suspend fun listBranches(token: String, owner: String, repo: String): List<GitHubBranch> =
        withContext(Dispatchers.IO) {
            try {
                val response = executeJson(
                    method = "GET",
                    url = "$BASE_URL/repos/$owner/$repo/branches?per_page=100",
                    token = token
                )
                val array = JSONArray(response.body)
                val branches = mutableListOf<GitHubBranch>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    branches.add(
                        GitHubBranch(
                            name = obj.getString("name"),
                            sha = obj.getJSONObject("commit").getString("sha")
                        )
                    )
                }
                branches
            } catch (e: GitHubApiException) {
                if (e.statusCode == 404 || e.statusCode == 409) emptyList() else throw e
            }
        }

    /**
     * Lädt alle entpackten Dateien als einen einzigen sauberen Atomic-Commit
     * über die GitHub Git Data API hoch (erstellt oder aktualisiert das Repo).
     */
    suspend fun uploadZipToGitHub(
        token: String,
        config: UploadConfig,
        stagedFiles: List<StagedFile>,
        onProgress: (UploadProgress) -> Unit
    ): UploadResult = withContext(Dispatchers.IO) {
        require(stagedFiles.isNotEmpty()) { "Keine Dateien zum Hochladen vorhanden." }

        val targetBranch = config.branch.trim().ifBlank { "main" }
        var owner = config.owner.trim()
        var repoName = config.repoName.trim()
        var repoUrl: String
        var defaultBranch: String
        var parentCommitSha: String? = null
        var baseTreeSha: String? = null
        var targetBranchExists = false

        // SCHRITT 1: Repository anlegen oder abrufen
        if (config.mode == UploadMode.CREATE_NEW) {
            onProgress(
                UploadProgress(
                    stage = "Repository wird erstellt...",
                    detail = repoName,
                    fraction = 0.05f,
                    logLine = "Erstelle neues Repository '$repoName' (${if (config.isPrivate) "Privat" else "Öffentlich"})..."
                )
            )
            val createBody = JSONObject().apply {
                put("name", repoName)
                if (config.description.isNotBlank()) put("description", config.description.trim())
                put("private", config.isPrivate)
                put("auto_init", true)
            }
            val createdResp = executeJson(
                method = "POST",
                url = "$BASE_URL/user/repos",
                token = token,
                body = createBody.toString()
            )
            val repoObj = JSONObject(createdResp.body)
            owner = repoObj.getJSONObject("owner").getString("login")
            repoName = repoObj.getString("name")
            repoUrl = repoObj.getString("html_url")
            defaultBranch = repoObj.optString("default_branch", "main")

            onProgress(
                UploadProgress(
                    stage = "Initialisiere Git-Datenbank...",
                    detail = "$owner/$repoName",
                    fraction = 0.10f,
                    logLine = "Repository erstellt: $repoUrl (Standard-Branch: $defaultBranch)"
                )
            )

            val initialSha = getBranchHeadShaWithRetry(token, owner, repoName, defaultBranch)
                ?: throw GitHubApiException(
                    500,
                    "Repository wurde erstellt, aber der initiale Branch '$defaultBranch' war nicht rechtzeitig bereit."
                )
            parentCommitSha = initialSha
            targetBranchExists = (targetBranch == defaultBranch)
        } else {
            onProgress(
                UploadProgress(
                    stage = "Prüfe bestehendes Repository...",
                    detail = "$owner/$repoName",
                    fraction = 0.05f,
                    logLine = "Lade Repository-Metadaten für $owner/$repoName..."
                )
            )
            val repoResp = executeJson(
                method = "GET",
                url = "$BASE_URL/repos/$owner/$repoName",
                token = token
            )
            val repoObj = JSONObject(repoResp.body)
            owner = repoObj.getJSONObject("owner").getString("login")
            repoName = repoObj.getString("name")
            repoUrl = repoObj.getString("html_url")
            defaultBranch = repoObj.optString("default_branch", "main")

            val existingTargetSha = getBranchHeadShaOrNull(token, owner, repoName, targetBranch)
            if (existingTargetSha != null) {
                parentCommitSha = existingTargetSha
                targetBranchExists = true
                onProgress(
                    UploadProgress(
                        stage = "Branch gefunden",
                        detail = "Branch '$targetBranch' (${existingTargetSha.take(7)})",
                        fraction = 0.10f,
                        logLine = "Bestehender Branch '$targetBranch' gefunden (HEAD: ${existingTargetSha.take(7)})."
                    )
                )
            } else {
                val defaultSha = getBranchHeadShaOrNull(token, owner, repoName, defaultBranch)
                if (defaultSha != null) {
                    parentCommitSha = defaultSha
                    targetBranchExists = false
                    onProgress(
                        UploadProgress(
                            stage = "Neuer Branch wird vorbereitet",
                            detail = "Basis: $defaultBranch -> $targetBranch",
                            fraction = 0.10f,
                            logLine = "Branch '$targetBranch' existiert noch nicht – wird von '$defaultBranch' abgezweigt."
                        )
                    )
                } else {
                    // Komplett leeres Repository (0 Commits) -> per Contents-API initialisieren
                    onProgress(
                        UploadProgress(
                            stage = "Leeres Repository wird initialisiert...",
                            detail = stagedFiles.first().repoPath,
                            fraction = 0.10f,
                            logLine = "Repository ist komplett leer – initialisiere Branch '$targetBranch' mit erster Datei..."
                        )
                    )
                    val firstFile = stagedFiles.first()
                    val firstSha = bootstrapEmptyRepo(
                        token = token,
                        owner = owner,
                        repo = repoName,
                        branch = targetBranch,
                        file = firstFile,
                        commitMessage = config.commitMessage
                    )
                    if (stagedFiles.size == 1) {
                        val (relUrl, relWarn) = maybeCreateRelease(token, owner, repoName, targetBranch, config, onProgress)
                        return@withContext UploadResult(
                            repoFullName = "$owner/$repoName",
                            repoUrl = repoUrl,
                            commitSha = firstSha,
                            commitUrl = "$repoUrl/commit/$firstSha",
                            branch = targetBranch,
                            uploadedFileCount = 1,
                            releaseUrl = relUrl,
                            releaseWarning = relWarn
                        )
                    }
                    parentCommitSha = firstSha
                    targetBranchExists = true
                }
            }

            if (config.updateStrategy == UpdateStrategy.MERGE_KEEP_EXISTING) {
                val parentSha = parentCommitSha
                if (parentSha != null) {
                    baseTreeSha = getCommitTreeSha(token, owner, repoName, parentSha)
                }
            }
        }

        // SCHRITT 2: Alle Dateien als Git-Blobs hochladen (4-fach parallel mit Rate-Limit-Schutz)
        val total = stagedFiles.size
        val completed = AtomicInteger(0)
        val semaphore = Semaphore(4)

        onProgress(
            UploadProgress(
                stage = "Lade Dateien hoch (0 / $total)...",
                detail = "Starte Blob-Upload",
                fraction = 0.12f,
                logLine = "Lade $total Dateien als Git-Blobs hoch..."
            )
        )

        val uploadedEntries: List<Pair<StagedFile, String>> = coroutineScope {
            stagedFiles.map { staged ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        ensureActive()
                        val blobSha = createBlob(token, owner, repoName, staged)
                        val done = completed.incrementAndGet()
                        val fraction = 0.12f + (done.toFloat() / total.toFloat()) * 0.68f
                        onProgress(
                            UploadProgress(
                                stage = "Lade Dateien hoch ($done / $total)...",
                                detail = staged.repoPath,
                                fraction = fraction
                            )
                        )
                        staged to blobSha
                    }
                }
            }.awaitAll()
        }

        onProgress(
            UploadProgress(
                stage = "Erstelle Git-Tree...",
                detail = "$total Dateien verknüpfen",
                fraction = 0.84f,
                logLine = "Alle $total Dateien hochgeladen. Erstelle Git-Tree..."
            )
        )

        // SCHRITT 3: Git Tree erstellen
        val treeArray = JSONArray()
        for ((staged, blobSha) in uploadedEntries) {
            treeArray.put(
                JSONObject().apply {
                    put("path", staged.repoPath)
                    put("mode", staged.gitMode)
                    put("type", "blob")
                    put("sha", blobSha)
                }
            )
        }
        val resolvedBaseTreeSha = baseTreeSha
        val treePayload = JSONObject().apply {
            if (resolvedBaseTreeSha != null) {
                put("base_tree", resolvedBaseTreeSha)
            }
            put("tree", treeArray)
        }
        val treeResp = executeJson(
            method = "POST",
            url = "$BASE_URL/repos/$owner/$repoName/git/trees",
            token = token,
            body = treePayload.toString()
        )
        val newTreeSha = JSONObject(treeResp.body).getString("sha")

        // SCHRITT 4: Commit erstellen
        onProgress(
            UploadProgress(
                stage = "Erstelle Commit...",
                detail = config.commitMessage.take(60),
                fraction = 0.90f,
                logLine = "Erstelle Commit auf Tree ${newTreeSha.take(7)}..."
            )
        )
        val resolvedParentSha = parentCommitSha
        val commitPayload = JSONObject().apply {
            put("message", config.commitMessage.trim().ifBlank { "Upload via Zip2GitHub" })
            put("tree", newTreeSha)
            if (resolvedParentSha != null) {
                put("parents", JSONArray().put(resolvedParentSha))
            }
        }
        val commitResp = executeJson(
            method = "POST",
            url = "$BASE_URL/repos/$owner/$repoName/git/commits",
            token = token,
            body = commitPayload.toString()
        )
        val newCommitSha = JSONObject(commitResp.body).getString("sha")

        // SCHRITT 5: Branch-Referenz aktualisieren oder neu anlegen
        onProgress(
            UploadProgress(
                stage = "Aktualisiere Branch '$targetBranch'...",
                detail = "Commit ${newCommitSha.take(7)}",
                fraction = 0.95f,
                logLine = "Setze Branch '$targetBranch' auf Commit ${newCommitSha.take(7)}..."
            )
        )
        if (targetBranchExists) {
            val patchPayload = JSONObject().apply {
                put("sha", newCommitSha)
                put("force", false)
            }
            executeJson(
                method = "PATCH",
                url = "$BASE_URL/repos/$owner/$repoName/git/refs/heads/$targetBranch",
                token = token,
                body = patchPayload.toString()
            )
        } else {
            val createRefPayload = JSONObject().apply {
                put("ref", "refs/heads/$targetBranch")
                put("sha", newCommitSha)
            }
            executeJson(
                method = "POST",
                url = "$BASE_URL/repos/$owner/$repoName/git/refs",
                token = token,
                body = createRefPayload.toString()
            )
        }

        // SCHRITT 6 (Optional): GitHub Release anlegen
        val (releaseUrl, releaseWarning) = maybeCreateRelease(
            token = token,
            owner = owner,
            repo = repoName,
            branch = targetBranch,
            config = config,
            onProgress = onProgress
        )

        onProgress(
            UploadProgress(
                stage = "Abgeschlossen!",
                detail = "$owner/$repoName ($targetBranch)",
                fraction = 1.0f,
                logLine = "Fertig! Commit ${newCommitSha.take(7)} erfolgreich veröffentlicht."
            )
        )

        UploadResult(
            repoFullName = "$owner/$repoName",
            repoUrl = repoUrl,
            commitSha = newCommitSha,
            commitUrl = "$repoUrl/commit/$newCommitSha",
            branch = targetBranch,
            uploadedFileCount = total,
            releaseUrl = releaseUrl,
            releaseWarning = releaseWarning
        )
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
                fraction = 0.98f,
                logLine = "Erstelle Release '$title' (Tag: $tag)..."
            )
        )
        return try {
            val payload = JSONObject().apply {
                put("tag_name", tag)
                put("target_commitish", branch)
                put("name", title)
                put("body", "Automatisch veröffentlicht über **Zip2GitHub**.")
                put("draft", false)
                put("prerelease", false)
                put("generate_release_notes", true)
            }
            val resp = executeJson(
                method = "POST",
                url = "$BASE_URL/repos/$owner/$repo/releases",
                token = token,
                body = payload.toString()
            )
            val htmlUrl = JSONObject(resp.body).optString("html_url", "")
            onProgress(
                UploadProgress(
                    stage = "Release erstellt!",
                    detail = tag,
                    fraction = 0.99f,
                    logLine = "GitHub Release erstellt: $htmlUrl"
                )
            )
            htmlUrl.takeIf { it.isNotBlank() } to null
        } catch (e: Exception) {
            val warn = "Commit war erfolgreich, aber Release '$tag' konnte nicht erstellt werden: ${e.message}"
            onProgress(
                UploadProgress(
                    stage = "Release-Hinweis",
                    detail = tag,
                    fraction = 0.99f,
                    logLine = warn
                )
            )
            null to warn
        }
    }

    private suspend fun createBlob(
        token: String,
        owner: String,
        repo: String,
        staged: StagedFile
    ): String {
        val rawBytes = staged.file.readBytes()
        val encoded = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("content", encoded)
            put("encoding", "base64")
        }
        val resp = executeJson(
            method = "POST",
            url = "$BASE_URL/repos/$owner/$repo/git/blobs",
            token = token,
            body = payload.toString()
        )
        return JSONObject(resp.body).getString("sha")
    }

    private suspend fun bootstrapEmptyRepo(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        file: StagedFile,
        commitMessage: String
    ): String {
        val encodedPath = file.repoPath.split("/").joinToString("/") { segment ->
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
        val contentBase64 = Base64.encodeToString(file.file.readBytes(), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("message", commitMessage.trim().ifBlank { "Initial commit via Zip2GitHub" })
            put("content", contentBase64)
            put("branch", branch)
        }
        val resp = executeJson(
            method = "PUT",
            url = "$BASE_URL/repos/$owner/$repo/contents/$encodedPath",
            token = token,
            body = payload.toString()
        )
        return JSONObject(resp.body).getJSONObject("commit").getString("sha")
    }

    private suspend fun getBranchHeadShaWithRetry(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        maxAttempts: Int = 6
    ): String? {
        repeat(maxAttempts) { attempt ->
            val sha = getBranchHeadShaOrNull(token, owner, repo, branch)
            if (sha != null) return sha
            delay(600L * (attempt + 1))
        }
        return null
    }

    private suspend fun getBranchHeadShaOrNull(
        token: String,
        owner: String,
        repo: String,
        branch: String
    ): String? {
        return try {
            val resp = executeJson(
                method = "GET",
                url = "$BASE_URL/repos/$owner/$repo/git/ref/heads/$branch",
                token = token
            )
            JSONObject(resp.body).getJSONObject("object").getString("sha")
        } catch (e: GitHubApiException) {
            if (e.statusCode == 404 || e.statusCode == 409) null else throw e
        }
    }

    private suspend fun getCommitTreeSha(
        token: String,
        owner: String,
        repo: String,
        commitSha: String
    ): String {
        val resp = executeJson(
            method = "GET",
            url = "$BASE_URL/repos/$owner/$repo/git/commits/$commitSha",
            token = token
        )
        return JSONObject(resp.body).getJSONObject("tree").getString("sha")
    }

    private data class HttpResult(val code: Int, val body: String)

    private suspend fun executeJson(
        method: String,
        url: String,
        token: String,
        body: String? = null,
        maxRetries: Int = 3
    ): HttpResult {
        var lastError: Exception? = null
        for (attempt in 0 until maxRetries) {
            val requestBuilder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Zip2GitHub-Android/1.0")

            val reqBody = body?.toRequestBody(jsonMediaType)
            when (method) {
                "GET" -> requestBuilder.get()
                "POST" -> requestBuilder.post(reqBody ?: "{}".toRequestBody(jsonMediaType))
                "PATCH" -> requestBuilder.patch(reqBody ?: "{}".toRequestBody(jsonMediaType))
                "PUT" -> requestBuilder.put(reqBody ?: "{}".toRequestBody(jsonMediaType))
                else -> throw IllegalArgumentException("Nicht unterstützte HTTP-Methode: $method")
            }

            var successResult: HttpResult? = null
            var retryWaitMs: Long? = null

            try {
                client.newCall(requestBuilder.build()).execute().use { resp ->
                    val respBody = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        successResult = HttpResult(resp.code, respBody)
                    } else {
                        val retryAfterSec = resp.header("Retry-After")?.toLongOrNull()
                        val isRateLimited = resp.code == 429 ||
                            (resp.code == 403 && (retryAfterSec != null || respBody.contains("rate limit", ignoreCase = true)))
                        val isTransientServerError = resp.code in listOf(500, 502, 503, 504)

                        if ((isRateLimited || isTransientServerError) && attempt < maxRetries - 1) {
                            retryWaitMs = ((retryAfterSec ?: (attempt + 1L) * 2L).coerceAtMost(15L)) * 1000L
                        } else {
                            throw GitHubApiException(
                                statusCode = resp.code,
                                message = buildFriendlyError(resp.code, respBody)
                            )
                        }
                    }
                }
            } catch (e: GitHubApiException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt < maxRetries - 1) {
                    retryWaitMs = 1000L * (attempt + 1)
                } else {
                    throw GitHubApiException(0, "Netzwerkfehler: ${e.localizedMessage ?: "Keine Verbindung zu GitHub"}")
                }
            }

            if (successResult != null) {
                return successResult!!
            }
            if (retryWaitMs != null) {
                delay(retryWaitMs!!)
            }
        }
        throw lastError ?: GitHubApiException(0, "Unbekannter Fehler bei der GitHub-Anfrage.")
    }

    private fun buildFriendlyError(code: Int, rawBody: String): String {
        val apiMessage = runCatching {
            val json = JSONObject(rawBody)
            val mainMsg = json.optString("message", "")
            val errors = json.optJSONArray("errors")
            val detail = if (errors != null && errors.length() > 0) {
                errors.optJSONObject(0)?.optString("message", "").orEmpty()
            } else {
                ""
            }
            listOf(mainMsg, detail).filter { it.isNotBlank() }.joinToString(" – ")
        }.getOrDefault("")

        return when (code) {
            401 -> "Authentifizierung fehlgeschlagen (401): Token ungültig oder abgelaufen."
            403 -> "Zugriff verweigert (403): Prüfe die Token-Berechtigungen ('repo' bzw. Contents & Administration Read/Write). ${apiMessage.ifBlank { "" }}".trim()
            404 -> "Nicht gefunden (404): Repository oder Branch existiert nicht oder kein Zugriff. ${apiMessage.ifBlank { "" }}".trim()
            409 -> "Konflikt (409): ${apiMessage.ifBlank { "Repository-Zustand erlaubt diese Aktion nicht." }}"
            422 -> "Ungültige Anfrage (422): ${apiMessage.ifBlank { "Name existiert möglicherweise schon oder Eingabe ist ungültig." }}"
            else -> "GitHub API Fehler ($code): ${apiMessage.ifBlank { rawBody.take(180) }}"
        }
    }

    companion object {
        private const val BASE_URL = "https://api.github.com"
    }
}
