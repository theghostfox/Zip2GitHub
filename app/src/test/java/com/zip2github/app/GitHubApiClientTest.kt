package com.zip2github.app

import com.zip2github.app.data.GitHubApiClient
import com.zip2github.app.data.GitHubApiException
import com.zip2github.app.data.SigningKeystoreRecord
import com.zip2github.app.data.StagedFile
import com.zip2github.app.data.UpdateStrategy
import com.zip2github.app.data.UploadConfig
import com.zip2github.app.data.UploadMode
import com.zip2github.app.data.UploadProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class GitHubApiClientTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val gitHub = FakeGitHub()
    private val sleeps = CopyOnWriteArrayList<Long>()
    private val client = GitHubApiClient(baseUrl = gitHub.url, sleep = { sleeps.add(it) })
    private val progress = CopyOnWriteArrayList<UploadProgress>()

    @After
    fun tearDown() = gitHub.close()

    private fun staged(path: String, bytes: ByteArray, mode: String = "100644"): StagedFile {
        val file = tmp.newFile().apply { writeBytes(bytes) }
        return StagedFile(path, file, bytes.size.toLong(), mode)
    }

    private fun staged(path: String, text: String) = staged(path, text.toByteArray())

    private fun config(
        mode: UploadMode = UploadMode.UPDATE_EXISTING,
        strategy: UpdateStrategy = UpdateStrategy.REPLACE_ALL,
        branch: String = "main",
        release: Boolean = false,
        keystore: SigningKeystoreRecord? = null
    ) = UploadConfig(mode, "o", "r", "", true, branch, "msg", strategy, release, "v1", "", keystore)

    private val keystore = SigningKeystoreRecord("1", "l", "a", "pw", "pw", "AAAA", "", "", "", "", 0, 0)

    private suspend fun upload(config: UploadConfig, vararg files: StagedFile) =
        client.uploadZipToGitHub("t", config, files.toList()) { progress.add(it) }

    @Test
    fun replaceAll_transfersEveryByteAndRemovesMissingFiles() = runBlocking {
        gitHub.seedBranch("main", mapOf("alt.txt" to "weg", "bleibt.txt" to "gleich"))
        val binary = Random(1).nextBytes(200_001)
        val bom = "\uFEFFmit BOM".toByteArray()
        val latin1 = byteArrayOf('f'.code.toByte(), 0xFC.toByte(), 'r'.code.toByte())

        upload(
            config(),
            staged("bleibt.txt", "gleich"),
            staged("umlaut/größe.txt", "Zeile 1\r\nÄÖÜ \"quote\" \\ 😀\u2028\n"),
            staged("bild.png", binary),
            staged("bom.txt", bom),
            staged("latin1.txt", latin1),
            staged("leer.txt", "")
        )

        val files = gitHub.filesOn("main")
        assertEquals(
            setOf("bleibt.txt", "umlaut/größe.txt", "bild.png", "bom.txt", "latin1.txt", "leer.txt"),
            files.keys
        )
        assertEquals("Zeile 1\r\nÄÖÜ \"quote\" \\ 😀\u2028\n", String(files.getValue("umlaut/größe.txt")))
        assertArrayEquals(binary, files["bild.png"])
        assertArrayEquals(bom, files["bom.txt"])
        assertArrayEquals(latin1, files["latin1.txt"])
        assertEquals(0, files.getValue("leer.txt").size)
        assertEquals("nur nicht als Text übertragbare Dateien einzeln", 4, gitHub.count("POST /repos/o/r/git/blobs"))
    }

    @Test
    fun manyTextFiles_needOnlyAHandfulOfWriteRequests() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "a"))
        val files = (1..2500).map { staged("src/File$it.kt", "class File$it") }
        client.uploadZipToGitHub("t", config(), files) {}
        assertEquals(2500, gitHub.filesOn("main").size)
        assertEquals(0, gitHub.count("POST /repos/o/r/git/blobs"))
        assertEquals(3, gitHub.count("POST /repos/o/r/git/trees"))
    }

    @Test
    fun merge_keepsExistingFiles() = runBlocking {
        gitHub.seedBranch("main", mapOf("alt.txt" to "alt", "b.txt" to "1"))
        upload(config(strategy = UpdateStrategy.MERGE_KEEP_EXISTING), staged("b.txt", "2"))
        assertEquals(mapOf("alt.txt" to "alt", "b.txt" to "2"), gitHub.filesOn("main").mapValues { String(it.value) })
    }

    @Test
    fun identicalContent_createsNoCommit() = runBlocking {
        gitHub.seedBranch("main", mapOf("a.txt" to "x"))
        val before = gitHub.branches["main"]
        val result = upload(config(), staged("a.txt", "x"))
        assertTrue(result.noChanges)
        assertEquals(before, gitHub.branches["main"])
        assertEquals(before, result.commitSha)
        assertEquals(0, gitHub.count("POST /repos/o/r/git/commits"))
    }

    @Test
    fun hashInBranchName_doesNotTouchOtherBranch() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "main"))
        gitHub.seedBranch("feature", mapOf("a" to "feature"))
        gitHub.seedBranch("feature#1", mapOf("a" to "eins"))
        upload(config(branch = "feature#1"), staged("a", "neu"))
        assertEquals("neu", String(gitHub.filesOn("feature#1").getValue("a")))
        assertEquals("feature", String(gitHub.filesOn("feature").getValue("a")))
    }

    @Test
    fun missingBranch_isCreatedFromDefault() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "main"))
        upload(config(branch = "neu/x"), staged("a", "neu"))
        assertEquals("neu", String(gitHub.filesOn("neu/x").getValue("a")))
        assertEquals("main", String(gitHub.filesOn("main").getValue("a")))
    }

    @Test
    fun emptyRepository_isInitializedCompletely() = runBlocking {
        val result = upload(config(), staged("gross.txt", "viel Inhalt"), staged("ü #1.txt", "x"))
        assertEquals(setOf("gross.txt", "ü #1.txt"), gitHub.filesOn("main").keys)
        assertFalse(result.noChanges)
    }

    @Test
    fun newRepository_usesRequestedBranchAsDefault() = runBlocking {
        upload(config(mode = UploadMode.CREATE_NEW, branch = "develop"), staged("a.txt", "x"))
        assertEquals(setOf("develop"), gitHub.branches.keys)
        assertEquals(setOf("a.txt"), gitHub.filesOn("develop").keys)
        assertEquals("o/r", progress.firstNotNullOf { it.createdRepoFullName })
    }

    @Test
    fun newRepository_isNotRequestedTwiceAfterServerError() = runBlocking {
        gitHub.intercept = { m, p -> if (m == "POST" && p == "/user/repos") MockResponse().setResponseCode(502) else null }
        runCatching { upload(config(mode = UploadMode.CREATE_NEW), staged("a", "x")) }
        assertEquals(1, gitHub.count("POST /user/repos"))
    }

    @Test(timeout = 20_000)
    fun cancelBeforeBranchUpdate_publishesNothing() {
        for (ks in listOf(null, keystore)) {
            cancelDuring("POST", "/git/trees", config(release = true, keystore = ks))
            assertEquals(0, gitHub.count("PATCH"))
            assertEquals(0, gitHub.count("POST /repos/o/r/releases"))
            assertTrue(progress.none { it.publishedCommitSha != null })
        }
    }

    @Test(timeout = 20_000)
    fun cancelDuringSecretsUpload_publishesNothing() {
        cancelDuring("PUT", "/actions/secrets/KEYSTORE_PASSWORD", config(release = true, keystore = keystore))
        assertEquals(0, gitHub.count("PATCH"))
    }

    @Test(timeout = 20_000)
    fun cancelDuringBranchUpdate_reportsPublishedCommitButCreatesNoRelease() {
        cancelDuring("PATCH", "/git/refs/heads/main", config(release = true))
        assertEquals(gitHub.branches["main"], progress.firstNotNullOf { it.publishedCommitSha })
        assertEquals(0, gitHub.count("POST /repos/o/r/releases"))
    }

    private fun cancelDuring(method: String, pathSuffix: String, config: UploadConfig) = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "alt"))
        val reached = CountDownLatch(1)
        gitHub.intercept = { m, p ->
            if (m == method && p.endsWith(pathSuffix)) {
                reached.countDown()
                Thread.sleep(400)
            }
            null
        }
        val file = staged("a", "neu")
        val job = launch(Dispatchers.Default) { upload(config, file) }
        withContext(Dispatchers.IO) { assertTrue(reached.await(10, TimeUnit.SECONDS)) }
        job.cancelAndJoin()
        Thread.sleep(600) // Ein fälschlich weiterlaufender Upload hätte jetzt den nächsten Schritt erreicht.
        gitHub.intercept = { _, _ -> null }
    }

    @Test
    fun rateLimit_waitsAsLongAsGitHubAsksThenSucceeds() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "alt"))
        var remaining = 2
        gitHub.intercept = { m, p ->
            if (m == "POST" && p.endsWith("/git/trees") && remaining-- > 0) {
                MockResponse().setResponseCode(403).setHeader("Retry-After", "60")
                    .setBody("""{"message":"You have exceeded a secondary rate limit"}""")
            } else {
                null
            }
        }
        upload(config(), staged("a", "neu"))
        assertEquals(listOf(60_000L, 60_000L), sleeps.toList())
        assertEquals("neu", String(gitHub.filesOn("main").getValue("a")))
        assertTrue(progress.any { it.logLine?.contains("warte 60 Sekunden") == true })
    }

    @Test
    fun rateLimit_thatIsTooLong_isNotBlamedOnTheToken() = runBlocking {
        gitHub.intercept = { _, _ -> MockResponse().setResponseCode(403).setHeader("Retry-After", "3000") }
        try {
            client.verifyToken("t")
            fail("Fehler erwartet")
        } catch (e: GitHubApiException) {
            assertTrue(e.message, e.message.contains("Rate-Limit") && e.message.contains("50 Minute"))
        }
    }

    @Test
    fun corruptedTransfer_isNotPublished() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "alt"))
        val before = gitHub.branches["main"]
        gitHub.intercept = { _, p ->
            if (p.endsWith("/git/blobs")) MockResponse().setBody("""{"sha":"deadbeef"}""") else null
        }
        val error = runCatching { upload(config(), staged("b.bin", byteArrayOf(0, 1, 2))) }.exceptionOrNull()
        assertTrue(error is GitHubApiException)
        assertEquals(before, gitHub.branches["main"])
    }

    @Test
    fun preflight_findsDeletionsAndExistingSecrets() = runBlocking {
        gitHub.seedBranch("main", mapOf("a" to "1", "b/c" to "2"))
        gitHub.secrets.addAll(listOf("KEY_ALIAS", "ANDERES"))
        assertEquals(listOf("b/c"), client.previewDeletions("t", "o", "r", "main", setOf("a", "neu")).paths)
        assertEquals(emptyList<String>(), client.previewDeletions("t", "o", "r", "neu", setOf("a")).paths)
        assertEquals(listOf("KEY_ALIAS"), client.findExistingSigningSecrets("t", "o", "r"))
    }

    @Test
    fun listRepositories_readsAllPagesAndSkipsReadOnlyRepos() = runBlocking {
        val repos = client.listRepositories("t")
        assertEquals(105, repos.size)
        assertTrue(repos.none { it.name == "archiv" || it.name == "nurlesen" })
    }
}
