package com.zip2github.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Der Tresor existiert, lässt sich aber nicht lesen. Er darf dann keinesfalls überschrieben werden. */
class VaultUnreadableException(cause: Throwable) : IOException(
    "Der Keystore-Tresor konnte nicht entschlüsselt werden (${cause.message ?: cause.javaClass.simpleName}). " +
        "Es wurde nichts verändert.",
    cause
)

class KeystoreVaultStorage(
    private val vaultFile: File,
    private val crypto: VaultCrypto
) {
    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, VAULT_FILENAME),
        AndroidKeystoreCrypto(KEY_ALIAS)
    )

    /** @throws VaultUnreadableException wenn ein vorhandener Tresor nicht gelesen werden kann. */
    @Synchronized
    fun listAll(): List<SigningKeystoreRecord> {
        if (!vaultFile.exists()) return emptyList()
        return try {
            readRecords()
        } catch (_: Exception) {
            // Der Android Keystore meldet gelegentlich vorübergehende Fehler – einmal wiederholen.
            try {
                readRecords()
            } catch (e: Exception) {
                throw VaultUnreadableException(e)
            }
        }
    }

    @Synchronized
    fun save(record: SigningKeystoreRecord): List<SigningKeystoreRecord> {
        val updated = listOf(record) + listAll().filterNot { it.id == record.id }
        writeAll(updated)
        return updated
    }

    @Synchronized
    fun delete(id: String): List<SigningKeystoreRecord> {
        val updated = listAll().filterNot { it.id == id }
        writeAll(updated)
        return updated
    }

    /** Legt einen unlesbaren Tresor beiseite, damit ein neuer beginnen kann. Löscht nichts. */
    @Synchronized
    fun setAsideUnreadableVault() {
        if (!vaultFile.exists()) return
        val target = File(vaultFile.parentFile, "${vaultFile.name}.unreadable-${System.currentTimeMillis()}")
        Files.move(vaultFile.toPath(), target.toPath())
    }

    private fun readRecords(): List<SigningKeystoreRecord> =
        parseRecords(String(crypto.decrypt(vaultFile.readBytes()), StandardCharsets.UTF_8))

    private fun writeAll(records: List<SigningKeystoreRecord>) {
        val payload = crypto.encrypt(serializeRecords(records).toByteArray(StandardCharsets.UTF_8))
        val tmpFile = File(vaultFile.parentFile, "${vaultFile.name}.tmp")
        FileOutputStream(tmpFile).use { out ->
            out.write(payload)
            out.fd.sync()
        }
        Files.move(tmpFile.toPath(), vaultFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun serializeRecords(records: List<SigningKeystoreRecord>): String {
        val array = JSONArray()
        for (r in records) {
            array.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("label", r.label)
                    put("alias", r.alias)
                    put("storePassword", r.storePassword)
                    put("keyPassword", r.keyPassword)
                    put("keystoreBase64", r.keystoreBase64)
                    put("sha256Fingerprint", r.sha256Fingerprint)
                    put("sha1Fingerprint", r.sha1Fingerprint)
                    put("subjectDn", r.subjectDn)
                    put("keyAlgorithm", r.keyAlgorithm)
                    put("createdAtEpochMs", r.createdAtEpochMs)
                    put("validUntilEpochMs", r.validUntilEpochMs)
                }
            )
        }
        return array.toString()
    }

    private fun parseRecords(json: String): List<SigningKeystoreRecord> {
        val array = JSONArray(json)
        val list = mutableListOf<SigningKeystoreRecord>()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            list.add(
                SigningKeystoreRecord(
                    id = o.getString("id"),
                    label = o.getString("label"),
                    alias = o.getString("alias"),
                    storePassword = o.getString("storePassword"),
                    keyPassword = o.getString("keyPassword"),
                    keystoreBase64 = o.getString("keystoreBase64"),
                    sha256Fingerprint = o.getString("sha256Fingerprint"),
                    sha1Fingerprint = o.optString("sha1Fingerprint", ""),
                    subjectDn = o.optString("subjectDn", ""),
                    keyAlgorithm = o.optString("keyAlgorithm", "RSA-4096 (PKCS#12)"),
                    createdAtEpochMs = o.optLong("createdAtEpochMs", 0L),
                    validUntilEpochMs = o.optLong("validUntilEpochMs", 0L)
                )
            )
        }
        return list
    }

    private companion object {
        const val KEY_ALIAS = "zip2github_vault_aes_key_v1"
        const val VAULT_FILENAME = "keystore_vault_v1.enc"
    }
}
