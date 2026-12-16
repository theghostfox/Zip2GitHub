package com.zip2github.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class KeystoreVaultStorage(context: Context) {

    private val vaultFile = File(context.applicationContext.filesDir, VAULT_FILENAME)

    @Synchronized
    fun listAll(): List<SigningKeystoreRecord> {
        if (!vaultFile.exists()) return emptyList()
        return runCatching {
            val raw = vaultFile.readBytes()
            if (raw.size <= IV_LENGTH) return emptyList()
            val iv = raw.copyOfRange(0, IV_LENGTH)
            val cipherText = raw.copyOfRange(IV_LENGTH, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH, iv))
            val plainJson = String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
            parseRecords(plainJson)
        }.getOrElse {
            emptyList()
        }
    }

    @Synchronized
    fun save(record: SigningKeystoreRecord): List<SigningKeystoreRecord> {
        val current = listAll().filterNot { it.id == record.id }.toMutableList()
        current.add(0, record)
        writeAll(current)
        return current
    }

    @Synchronized
    fun delete(id: String): List<SigningKeystoreRecord> {
        val updated = listAll().filterNot { it.id == id }
        writeAll(updated)
        return updated
    }

    private fun writeAll(records: List<SigningKeystoreRecord>) {
        val json = serializeRecords(records).toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(json)

        val payload = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(encrypted, 0, payload, iv.size, encrypted.size)

        val tmpFile = File(vaultFile.parentFile, "$VAULT_FILENAME.tmp")
        tmpFile.writeBytes(payload)
        if (!tmpFile.renameTo(vaultFile)) {
            vaultFile.writeBytes(payload)
            runCatching { tmpFile.delete() }
        }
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

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "zip2github_vault_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
        private const val IV_LENGTH = 12
        private const val VAULT_FILENAME = "keystore_vault_v1.enc"
    }
}
