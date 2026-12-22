package com.zip2github.app

import android.app.Application
import android.net.Uri
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.zip2github.app.data.DeletionPreview
import com.zip2github.app.data.GitHubApiClient
import com.zip2github.app.data.UpdateStrategy
import com.zip2github.app.data.UploadConfig
import com.zip2github.app.data.UploadMode
import com.zip2github.app.ui.UploadPreflight
import com.zip2github.app.ui.UploadPreflightDialog
import com.zip2github.app.ui.theme.Zip2GitHubTheme
import com.zip2github.app.upload.UploadManager
import com.zip2github.app.upload.UploadRequest
import com.zip2github.app.upload.UploadService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Startet die echte Activity und den echten Upload-Ablauf ohne Gerät. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AppSmokeTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun tearDown() = UploadManager.clearOutcome()

    @Test
    fun signingTab_blocksScreenshotsAndSurvivesRotation() {
        fun isSecure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        assertTrue(!isSecure())
        compose.onNodeWithText("Signierung").performClick()
        compose.onNodeWithText("App-Signierung & Keystore-Tresor").assertExists()
        assertTrue(isSecure())
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("App-Signierung & Keystore-Tresor").assertExists()
        compose.onNodeWithText("ZIP Upload").performClick()
        compose.waitForIdle()
        assertTrue(!isSecure())
    }

    @Test
    fun preflightDialog_defaultsToExcludingSensitiveFiles() {
        var excluded: Boolean? = null
        compose.runOnUiThread {
            compose.activity.setContentForTest {
                UploadPreflightDialog(
                    UploadPreflight(
                        repoFullName = "o/r",
                        branch = "main",
                        isPublicTarget = true,
                        sensitivePaths = listOf(".env"),
                        deletions = DeletionPreview(listOf("alt.txt", "docs/alt.md"), isIncomplete = false),
                        secretsToOverwrite = listOf("KEYSTORE_BASE64"),
                        secretsCheckFailed = false
                    ),
                    onConfirm = { excluded = it },
                    onDismiss = {}
                )
            }
        }
        compose.onNodeWithText("2 Datei(en) werden im Repo gelöscht").assertExists()
        compose.onNodeWithText("Ohne vertrauliche Dateien hochladen").performClick()
        assertEquals(true, excluded)
    }

    @Test
    fun upload_runsThroughManagerAndStartsService() {
        val app = RuntimeEnvironment.getApplication() as Application
        val gitHub = FakeGitHub().apply { seedBranch("main", mapOf("alt" to "alt")) }
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zos ->
                for ((name, text) in listOf("App/a.txt" to "hallo", "App/.env" to "geheim")) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(text.toByteArray())
                    zos.closeEntry()
                }
            }
        }.toByteArray()
        val uri = Uri.parse("content://test/app.zip")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(zip))

        val config = UploadConfig(
            UploadMode.UPDATE_EXISTING, "o", "r", "", true, "main", "m", UpdateStrategy.REPLACE_ALL, false, "", ""
        )
        compose.runOnUiThread {
            UploadManager.start(
                app,
                GitHubApiClient(baseUrl = gitHub.url),
                UploadRequest("t", config, uri, "app.zip", true, "App", true, setOf(".env"))
            )
        }
        assertEquals(UploadService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        // Der Upload springt zwischen IO- und Main-Thread; Robolectric dreht den Main-Looper nicht selbst.
        val deadline = System.currentTimeMillis() + 20_000
        while (UploadManager.state.value.isUploading && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse(UploadManager.state.value.logs.joinToString("\n"), UploadManager.state.value.isUploading)
        assertNotNull(UploadManager.state.value.error, UploadManager.state.value.result)
        assertEquals(setOf("a.txt"), gitHub.filesOn("main").keys)
        compose.onNodeWithText("Erfolgreich auf GitHub veröffentlicht!").assertExists()
        gitHub.close()
    }

    @Test
    fun cancelMessage_saysWhatIsAlreadyOnGitHub() {
        assertTrue("keine Dateien" in UploadManager.cancelMessage(null, "main", null))
        assertTrue("o/neu" in UploadManager.cancelMessage(null, "main", "o/neu"))
        assertTrue("zu spät" in UploadManager.cancelMessage("abcdef123", "main", "o/neu"))
    }

    private fun MainActivity.setContentForTest(content: @androidx.compose.runtime.Composable () -> Unit) {
        val view = androidx.compose.ui.platform.ComposeView(this)
        view.setContent { Zip2GitHubTheme { content() } }
        setContentView(view)
    }
}
