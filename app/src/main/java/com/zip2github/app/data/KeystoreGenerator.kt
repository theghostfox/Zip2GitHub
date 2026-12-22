package com.zip2github.app.data

import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object KeystoreGenerator {

    private val bcProvider by lazy { BouncyCastleProvider() }
    private val secureRandom = SecureRandom()

    private const val PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789-_@#+=!"

    fun generateStrongPassword(length: Int = 24): String {
        val sb = StringBuilder(length)
        repeat(length) {
            val idx = secureRandom.nextInt(PASSWORD_ALPHABET.length)
            sb.append(PASSWORD_ALPHABET[idx])
        }
        return sb.toString()
    }

    fun generate(config: KeystoreGenerationConfig): SigningKeystoreRecord {
        val alias = config.alias.trim()
        val password = config.password.trim()
        val cn = config.commonName.trim()
        require(alias.isNotBlank()) { "Key-Alias darf nicht leer sein." }
        require(password.length >= 6) { "Keystore-Passwort muss mindestens 6 Zeichen lang sein." }
        require(cn.isNotBlank()) { "Name / Common Name (CN) darf nicht leer sein." }
        require(config.keySizeBits in listOf(2048, 4096)) { "Nur RSA 2048 oder 4096 Bit unterstützt." }
        require(config.validityYears in 1..100) { "Gültigkeit muss zwischen 1 und 100 Jahren liegen." }

        val keyPairGen = KeyPairGenerator.getInstance("RSA", bcProvider)
        keyPairGen.initialize(config.keySizeBits, secureRandom)
        val keyPair = keyPairGen.generateKeyPair()

        val dnBuilder = X500NameBuilder(BCStyle.INSTANCE)
        dnBuilder.addRDN(BCStyle.CN, cn)
        if (config.organizationalUnit.isNotBlank()) {
            dnBuilder.addRDN(BCStyle.OU, config.organizationalUnit.trim())
        }
        if (config.organization.isNotBlank()) {
            dnBuilder.addRDN(BCStyle.O, config.organization.trim())
        }
        val cc = config.countryCode.trim().uppercase(Locale.US)
        if (cc.length == 2) {
            dnBuilder.addRDN(BCStyle.C, cc)
        }
        val subjectDn = dnBuilder.build()

        val now = Date()
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            time = now
            add(Calendar.YEAR, config.validityYears)
        }
        val validUntil = calendar.time
        val serialNumber = BigInteger(128, secureRandom).abs().max(BigInteger.ONE)

        val certBuilder = JcaX509v3CertificateBuilder(
            subjectDn,
            serialNumber,
            now,
            validUntil,
            subjectDn,
            keyPair.public
        )
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(bcProvider)
            .build(keyPair.private)
        val certHolder = certBuilder.build(contentSigner)
        val certificate: X509Certificate = JcaX509CertificateConverter()
            .setProvider(bcProvider)
            .getCertificate(certHolder)

        val ks = KeyStore.getInstance("PKCS12", bcProvider)
        ks.load(null, null)
        ks.setKeyEntry(alias, keyPair.private, password.toCharArray(), arrayOf(certificate))

        val baos = ByteArrayOutputStream()
        ks.store(baos, password.toCharArray())
        val keystoreBytes = baos.toByteArray()

        return SigningKeystoreRecord(
            id = UUID.randomUUID().toString(),
            label = config.label.trim().ifBlank { alias },
            alias = alias,
            storePassword = password,
            keyPassword = password,
            keystoreBase64 = Base64.getEncoder().encodeToString(keystoreBytes),
            sha256Fingerprint = computeFingerprint(certificate, "SHA-256"),
            sha1Fingerprint = computeFingerprint(certificate, "SHA-1"),
            subjectDn = subjectDn.toString(),
            keyAlgorithm = "RSA-${config.keySizeBits} (PKCS#12)",
            createdAtEpochMs = now.time,
            validUntilEpochMs = validUntil.time
        )
    }

    fun inspectAndImport(
        keystoreBytes: ByteArray,
        label: String,
        storePassword: String,
        aliasHint: String?,
        keyPassword: String?
    ): SigningKeystoreRecord {
        require(keystoreBytes.isNotEmpty()) { "Keystore-Datei ist leer." }
        require(storePassword.isNotBlank()) { "Bitte Store-Passwort angeben." }

        val effectiveKeyPassword = keyPassword?.takeIf { it.isNotBlank() } ?: storePassword
        val loadedKs = loadKeyStoreAuto(keystoreBytes, storePassword)

        val aliases = loadedKs.aliases().toList()
        if (aliases.isEmpty()) {
            throw IllegalArgumentException("Der Keystore enthält keine Schlüssel-Einträge.")
        }

        val targetAlias = if (!aliasHint.isNullOrBlank()) {
            aliases.firstOrNull { it.equals(aliasHint.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException("Alias '$aliasHint' nicht gefunden. Vorhandene Aliase: ${aliases.joinToString(", ")}")
        } else {
            aliases.firstOrNull { loadedKs.isKeyEntry(it) } ?: aliases.first()
        }

        val key = try {
            loadedKs.getKey(targetAlias, effectiveKeyPassword.toCharArray())
        } catch (e: Exception) {
            throw IllegalArgumentException("Key-Passwort für Alias '$targetAlias' ist falsch: ${e.message}")
        } ?: throw IllegalArgumentException("Kein Private Key unter Alias '$targetAlias' gefunden.")

        val cert = loadedKs.getCertificate(targetAlias) as? X509Certificate
            ?: throw IllegalArgumentException("Kein X.509-Zertifikat unter Alias '$targetAlias' gefunden.")

        val keyAlgo = "${key.algorithm} (${loadedKs.type})"
        return SigningKeystoreRecord(
            id = UUID.randomUUID().toString(),
            label = label.trim().ifBlank { targetAlias },
            alias = targetAlias,
            storePassword = storePassword,
            keyPassword = effectiveKeyPassword,
            keystoreBase64 = Base64.getEncoder().encodeToString(keystoreBytes),
            sha256Fingerprint = computeFingerprint(cert, "SHA-256"),
            sha1Fingerprint = computeFingerprint(cert, "SHA-1"),
            subjectDn = cert.subjectX500Principal.name,
            keyAlgorithm = keyAlgo,
            createdAtEpochMs = cert.notBefore.time,
            validUntilEpochMs = cert.notAfter.time
        )
    }

    private fun loadKeyStoreAuto(bytes: ByteArray, storePassword: String): KeyStore {
        val attempts = listOf(
            { KeyStore.getInstance("PKCS12", bcProvider) },
            { KeyStore.getInstance("PKCS12") },
            { KeyStore.getInstance("JKS") }
        )
        var lastError: Exception? = null
        for (factory in attempts) {
            try {
                val ks = factory()
                ks.load(ByteArrayInputStream(bytes), storePassword.toCharArray())
                return ks
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalArgumentException(
            "Keystore konnte nicht geöffnet werden (Passwort falsch oder nicht unterstütztes JKS-Format auf Android – bitte PKCS#12/.p12 verwenden). Detail: ${lastError?.message}"
        )
    }

    fun buildBackupZipBytes(record: SigningKeystoreRecord): ByteArray {
        val slug = ZipPathUtils.sanitizeFileSlug(record.label)
        val rawKeystore = Base64.getDecoder().decode(record.keystoreBase64)
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        val credentialsText = buildString {
            appendLine("====================================================")
            appendLine("  Zip2GitHub - Android Signing Keystore Backup")
            appendLine("====================================================")
            appendLine()
            appendLine("WICHTIG: Bewahre diese Datei und den Keystore sicher auf!")
            appendLine("GitHub Actions Secrets sind write-only und können nicht")
            appendLine("wieder heruntergeladen werden. Ohne diesen Keystore")
            appendLine("können spätere App-Updates nicht über bestehende")
            appendLine("Installationen drüberinstalliert werden.")
            appendLine()
            appendLine("Bezeichnung:        ${record.label}")
            appendLine("Keystore-Datei:     $slug.keystore")
            appendLine("Algorithmus:        ${record.keyAlgorithm}")
            appendLine("Subject (DN):       ${record.subjectDn}")
            appendLine("Erstellt am:        ${dateFmt.format(Date(record.createdAtEpochMs))}")
            appendLine("Gültig bis:         ${dateFmt.format(Date(record.validUntilEpochMs))}")
            appendLine()
            appendLine("--- ZUGANGSDATEN / GITHUB ACTIONS SECRETS ---")
            appendLine("KEY_ALIAS:          ${record.alias}")
            appendLine("KEYSTORE_PASSWORD:  ${record.storePassword}")
            appendLine("KEY_PASSWORD:       ${record.keyPassword}")
            appendLine()
            appendLine("--- ZERTIFIKAT-FINGERPRINTS ---")
            appendLine("SHA-256:            ${record.sha256Fingerprint}")
            appendLine("SHA-1:              ${record.sha1Fingerprint}")
        }

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            putZipBytes(zos, "$slug.keystore", rawKeystore)
            putZipBytes(zos, "ZUGANGSDATEN.txt", credentialsText.toByteArray(StandardCharsets.UTF_8))
            putZipBytes(zos, "build.gradle.kts-signing-snippet.txt", buildGradleSigningSnippet().toByteArray(StandardCharsets.UTF_8))
            putZipBytes(zos, "github-actions-signing-snippet.yml", buildWorkflowSigningSnippet().toByteArray(StandardCharsets.UTF_8))
        }
        return baos.toByteArray()
    }

    private fun putZipBytes(zos: ZipOutputStream, name: String, data: ByteArray) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
    }

    fun buildGradleSigningSnippet(): String = """
// In app/build.gradle.kts (oberhalb von android { ... }):
val releaseStoreFile = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }?.let { file(it) }
val releaseStorePassword = System.getenv("KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("KEY_ALIAS")
val releaseKeyPassword = System.getenv("KEY_PASSWORD")
val hasCustomReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.exists() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

// Innerhalb von android { ... }:
signingConfigs {
    if (hasCustomReleaseSigning) {
        create("release") {
            storeFile = releaseStoreFile
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }
}
buildTypes {
    release {
        // Ohne Keystore bleibt die APK unsigniert. Bewusst KEIN Debug-Key als Ersatz: Der ist auf
        // GitHub-Runnern bei jedem Build neu, Updates ließen sich dann nicht installieren.
        signingConfig = signingConfigs.findByName("release")
    }
}
    """.trimIndent()

    fun buildWorkflowSigningSnippet(): String = """
# In .github/workflows/android-build.yml vor dem Gradle-Build-Schritt:
- name: Decode Release Keystore
  env:
    KEYSTORE_BASE64: ${'$'}{{ secrets.KEYSTORE_BASE64 }}
  run: |
    if [ -n "${'$'}KEYSTORE_BASE64" ]; then
      echo "${'$'}KEYSTORE_BASE64" | base64 --decode > "${'$'}{{ runner.temp }}/release.keystore"
      echo "KEYSTORE_FILE=${'$'}{{ runner.temp }}/release.keystore" >> "${'$'}GITHUB_ENV"
    else
      echo "::error::Secret KEYSTORE_BASE64 fehlt - Release kann nicht signiert werden."
      exit 1
    fi

- name: Build Signed Release APK
  env:
    KEYSTORE_PASSWORD: ${'$'}{{ secrets.KEYSTORE_PASSWORD }}
    KEY_ALIAS: ${'$'}{{ secrets.KEY_ALIAS }}
    KEY_PASSWORD: ${'$'}{{ secrets.KEY_PASSWORD }}
  run: |
    chmod +x ./gradlew
    ./gradlew assembleRelease --no-daemon
    """.trimIndent()

    private fun computeFingerprint(cert: X509Certificate, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(cert.encoded)
        return digest.joinToString(":") { b -> "%02X".format(b) }
    }
}
