package com.zip2github.app

import com.zip2github.app.data.ZipPathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZipPathUtilsTest {

    @Test
    fun sanitizeRepoName_cleansSpacesAndZipExtension() {
        assertEquals("Mein-Projekt-v2", ZipPathUtils.sanitizeRepoName("Mein Projekt v2.zip"))
        assertEquals("Zip2GitHub", ZipPathUtils.sanitizeRepoName("  Zip2GitHub.ZIP  "))
        assertEquals("mein-projekt", ZipPathUtils.sanitizeRepoName("!!!.zip"))
    }

    @Test
    fun normalizeZipEntryPath_blocksZipSlip() {
        assertNull(ZipPathUtils.normalizeZipEntryPath("../../etc/passwd"))
        assertNull(ZipPathUtils.normalizeZipEntryPath("folder/../secret.txt"))
        assertNull(ZipPathUtils.normalizeZipEntryPath("dir/"))
        assertEquals("app/src/Main.kt", ZipPathUtils.normalizeZipEntryPath("/app\\src\\Main.kt"))
    }

    @Test
    fun detectCommonRootFolder_findsSingleWrapperFolder() {
        val wrapped = listOf("MyApp/README.md", "MyApp/app/build.gradle.kts", "MyApp/.gitignore")
        assertEquals("MyApp", ZipPathUtils.detectCommonRootFolder(wrapped))
        assertEquals("app/build.gradle.kts", ZipPathUtils.stripRootFolder("MyApp/app/build.gradle.kts", "MyApp"))

        val flat = listOf("README.md", "app/build.gradle.kts")
        assertNull(ZipPathUtils.detectCommonRootFolder(flat))
    }

    @Test
    fun shouldIgnorePath_filtersJunkAndOptionalGit() {
        assertTrue(ZipPathUtils.shouldIgnorePath("__MACOSX/MyApp/._README.md", true))
        assertTrue(ZipPathUtils.shouldIgnorePath("MyApp/.DS_Store", true))
        assertTrue(ZipPathUtils.shouldIgnorePath("MyApp/.git/HEAD", true))
        assertFalse(ZipPathUtils.shouldIgnorePath("MyApp/.git/HEAD", false))
        assertFalse(ZipPathUtils.shouldIgnorePath(".github/workflows/android-build.yml", true))
    }

    @Test
    fun detectGitFileMode_marksScriptsExecutable() {
        assertEquals("100755", ZipPathUtils.detectGitFileMode("gradlew"))
        assertEquals("100755", ZipPathUtils.detectGitFileMode("scripts/release.sh"))
        assertEquals("100644", ZipPathUtils.detectGitFileMode("README.md"))
    }

    @Test
    fun isValidBranchName_followsGitRules() {
        for (ok in listOf("main", "feature/x", "feature#1", "v1.0", "größe")) {
            assertTrue(ok, ZipPathUtils.isValidBranchName(ok))
        }
        val invalid = listOf(
            "", "@", "-x", "a..b", "a b", "a~b", "a^b", "a:b", "a?b", "a*b", "a[b", "a\\b", "a@{b", "/a", "a/",
            "a//b", ".a", "a/.b", "a.lock", "a.lock/b", "a.", "a\tb"
        )
        for (bad in invalid) assertFalse(bad, ZipPathUtils.isValidBranchName(bad))
    }

    @Test
    fun isSensitivePath_flagsSecretsButNotTemplates() {
        for (path in listOf(".env", "app/.env.production", "key/Release.JKS", "a.keystore", "local.properties", "ZUGANGSDATEN.txt", "id_rsa", "server.pem")) {
            assertTrue(path, ZipPathUtils.isSensitivePath(path))
        }
        for (path in listOf(".env.example", "app/debug.keystore", "README.md", "Keystore.kt", "monkey.txt", "gradle.properties")) {
            assertFalse(path, ZipPathUtils.isSensitivePath(path))
        }
    }
}
