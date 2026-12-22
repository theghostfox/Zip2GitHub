package com.zip2github.app

import com.zip2github.app.data.KeystoreGenerationConfig
import com.zip2github.app.data.KeystoreGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.zip.ZipInputStream

class KeystoreGeneratorTest {

    @Test
    fun generate_producesValidJdkCompatiblePkcs12KeystoreAndBackupZip() {
        val pw = KeystoreGenerator.generateStrongPassword(20)
        assertEquals(20, pw.length)

        val record = KeystoreGenerator.generate(
            KeystoreGenerationConfig(
                label = "Test Release Key",
                alias = "release-key",
                password = pw,
                commonName = "Zip2GitHub Test",
                organization = "Dev",
                countryCode = "DE",
                validityYears = 25,
                keySizeBits = 2048
            )
        )

        assertEquals("release-key", record.alias)
        assertEquals(pw, record.storePassword)
        assertEquals(pw, record.keyPassword)
        assertTrue(record.sha256Fingerprint.split(":").size == 32)
        assertTrue(record.sha1Fingerprint.split(":").size == 20)

        // Wichtigster Kompatibilitätstest: Standard JDK 17 PKCS12 Loader (wie Gradle/apksigner!)
        val rawBytes = Base64.getDecoder().decode(record.keystoreBase64)
        val jdkKs = KeyStore.getInstance("PKCS12")
        jdkKs.load(ByteArrayInputStream(rawBytes), pw.toCharArray())

        val privateKey = jdkKs.getKey("release-key", pw.toCharArray())
        assertNotNull(privateKey)
        assertEquals("RSA", privateKey.algorithm)

        val cert = jdkKs.getCertificate("release-key") as? X509Certificate
        assertNotNull(cert)
        assertTrue(cert!!.subjectX500Principal.name.contains("Zip2GitHub Test"))

        // Import-Roundtrip testen
        val imported = KeystoreGenerator.inspectAndImport(
            keystoreBytes = rawBytes,
            label = "Re-Imported",
            storePassword = pw,
            aliasHint = null,
            keyPassword = null
        )
        assertEquals(record.sha256Fingerprint, imported.sha256Fingerprint)
        assertEquals("release-key", imported.alias)

        // Backup-ZIP testen
        val backupZip = KeystoreGenerator.buildBackupZipBytes(record)
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(backupZip)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entryNames.add(entry.name)
                entry = zis.nextEntry
            }
        }
        assertTrue(entryNames.any { it.endsWith(".keystore") })
        assertTrue("ZUGANGSDATEN.txt" in entryNames)
        assertTrue("build.gradle.kts-signing-snippet.txt" in entryNames)
        assertTrue("github-actions-signing-snippet.yml" in entryNames)
    }

    @Test
    fun gradleSnippet_neverFallsBackToDebugKey() {
        assertTrue("getByName(\"debug\")" !in KeystoreGenerator.buildGradleSigningSnippet())
    }
}
