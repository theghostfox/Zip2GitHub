package com.zip2github.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface VaultCrypto {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(payload: ByteArray): ByteArray
}

/** AES-256-GCM mit einem Schlüssel, der den Android Keystore nie verlässt. Format: IV + Ciphertext. */
class AndroidKeystoreCrypto(private val keyAlias: String) : VaultCrypto {

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadKey() ?: createKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(payload: ByteArray): ByteArray {
        check(payload.size > IV_LENGTH) { "Verschlüsselte Daten sind unvollständig." }
        // Beim Lesen nie einen neuen Schlüssel erzeugen: Er könnte die Daten ohnehin nicht öffnen.
        val key = checkNotNull(loadKey()) { "Der Schlüssel im Android Keystore fehlt." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, payload, 0, IV_LENGTH))
        return cipher.doFinal(payload, IV_LENGTH, payload.size - IV_LENGTH)
    }

    private fun loadKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_LENGTH = 128
        const val IV_LENGTH = 12
    }
}
