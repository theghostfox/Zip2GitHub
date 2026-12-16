package com.zip2github.app.data

import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.engines.XSalsa20Engine
import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Reine Kotlin + BouncyCastle Implementierung von Libsodium `crypto_box_seal`
 * (X25519 + BLAKE2b-192 + HSalsa20 + XSalsa20-Poly1305) zur Verschlüsselung von
 * GitHub Actions Repository Secrets – ohne native JNI/.so-Bibliotheken.
 */
object LibsodiumSealedBox {

    private const val PUBLIC_KEY_BYTES = 32
    private const val SECRET_KEY_BYTES = 32
    private const val NONCE_BYTES = 24
    private const val MAC_BYTES = 16
    private const val SEAL_OVERHEAD_BYTES = PUBLIC_KEY_BYTES + MAC_BYTES // 48 Bytes

    private val secureRandom = SecureRandom()

    // Salsa20 Konstante "expand 32-byte k" als 4 Little-Endian UInt32-Wörter
    private const val SIGMA_0 = 0x61707865
    private const val SIGMA_1 = 0x3320646e
    private const val SIGMA_2 = 0x79622d32
    private const val SIGMA_3 = 0x6b206574

    fun sealToBase64(secretText: String, recipientPublicKeyBase64: String): String {
        val recipientPk = Base64.getDecoder().decode(recipientPublicKeyBase64.trim())
        val sealed = seal(secretText.toByteArray(StandardCharsets.UTF_8), recipientPk)
        return Base64.getEncoder().encodeToString(sealed)
    }

    fun seal(plaintext: ByteArray, recipientPublicKey: ByteArray): ByteArray {
        val ephemeralSk = ByteArray(SECRET_KEY_BYTES)
        secureRandom.nextBytes(ephemeralSk)
        return sealDeterministic(plaintext, recipientPublicKey, ephemeralSk)
    }

    internal fun sealDeterministic(
        plaintext: ByteArray,
        recipientPublicKey: ByteArray,
        ephemeralSecretKey: ByteArray
    ): ByteArray {
        require(recipientPublicKey.size == PUBLIC_KEY_BYTES) {
            "GitHub Public Key muss exakt 32 Bytes lang sein (erhalten: ${recipientPublicKey.size})."
        }
        require(ephemeralSecretKey.size == SECRET_KEY_BYTES) {
            "Ephemeral Secret Key muss exakt 32 Bytes lang sein."
        }

        val ephemeralPk = ByteArray(PUBLIC_KEY_BYTES)
        X25519.scalarMultBase(ephemeralSecretKey, 0, ephemeralPk, 0)

        val nonce = deriveSealNonce(ephemeralPk, recipientPublicKey)
        val boxed = cryptoBoxEasy(plaintext, nonce, recipientPublicKey, ephemeralSecretKey)

        val output = ByteArray(PUBLIC_KEY_BYTES + boxed.size)
        System.arraycopy(ephemeralPk, 0, output, 0, PUBLIC_KEY_BYTES)
        System.arraycopy(boxed, 0, output, PUBLIC_KEY_BYTES, boxed.size)
        return output
    }

    internal fun open(
        sealedBox: ByteArray,
        recipientPublicKey: ByteArray,
        recipientSecretKey: ByteArray
    ): ByteArray {
        require(sealedBox.size >= SEAL_OVERHEAD_BYTES) { "Sealed Box zu kurz." }
        require(recipientPublicKey.size == PUBLIC_KEY_BYTES)
        require(recipientSecretKey.size == SECRET_KEY_BYTES)

        val ephemeralPk = sealedBox.copyOfRange(0, PUBLIC_KEY_BYTES)
        val mac = sealedBox.copyOfRange(PUBLIC_KEY_BYTES, PUBLIC_KEY_BYTES + MAC_BYTES)
        val ciphertext = sealedBox.copyOfRange(PUBLIC_KEY_BYTES + MAC_BYTES, sealedBox.size)

        val nonce = deriveSealNonce(ephemeralPk, recipientPublicKey)
        val key = cryptoBoxBeforeNm(ephemeralPk, recipientSecretKey)

        val xsalsa = XSalsa20Engine()
        xsalsa.init(false, ParametersWithIV(KeyParameter(key), nonce))

        val otk = ByteArray(32)
        xsalsa.processBytes(ByteArray(32), 0, 32, otk, 0)

        val expectedMac = computePoly1305(ciphertext, otk)
        if (!MessageDigest.isEqual(expectedMac, mac)) {
            throw SecurityException("Sealed Box Poly1305 Authentifizierung fehlgeschlagen.")
        }

        val plaintext = ByteArray(ciphertext.size)
        if (ciphertext.isNotEmpty()) {
            xsalsa.processBytes(ciphertext, 0, ciphertext.size, plaintext, 0)
        }
        return plaintext
    }

    internal fun cryptoBoxEasy(
        plaintext: ByteArray,
        nonce: ByteArray,
        recipientPublicKey: ByteArray,
        senderSecretKey: ByteArray
    ): ByteArray {
        require(nonce.size == NONCE_BYTES) { "Nonce muss 24 Bytes lang sein." }
        val key = cryptoBoxBeforeNm(recipientPublicKey, senderSecretKey)

        val xsalsa = XSalsa20Engine()
        xsalsa.init(true, ParametersWithIV(KeyParameter(key), nonce))

        val otk = ByteArray(32)
        xsalsa.processBytes(ByteArray(32), 0, 32, otk, 0)

        val ciphertext = ByteArray(plaintext.size)
        if (plaintext.isNotEmpty()) {
            xsalsa.processBytes(plaintext, 0, plaintext.size, ciphertext, 0)
        }

        val mac = computePoly1305(ciphertext, otk)
        val result = ByteArray(MAC_BYTES + ciphertext.size)
        System.arraycopy(mac, 0, result, 0, MAC_BYTES)
        System.arraycopy(ciphertext, 0, result, MAC_BYTES, ciphertext.size)
        return result
    }

    internal fun cryptoBoxBeforeNm(publicKey: ByteArray, secretKey: ByteArray): ByteArray {
        val sharedSecret = ByteArray(32)
        X25519.scalarMult(secretKey, 0, publicKey, 0, sharedSecret, 0)
        return hsalsa20(sharedSecret, ByteArray(16))
    }

    private fun deriveSealNonce(ephemeralPk: ByteArray, recipientPk: ByteArray): ByteArray {
        val digest = Blake2bDigest(NONCE_BYTES * 8) // 192 Bit = 24 Bytes
        digest.update(ephemeralPk, 0, ephemeralPk.size)
        digest.update(recipientPk, 0, recipientPk.size)
        val nonce = ByteArray(NONCE_BYTES)
        digest.doFinal(nonce, 0)
        return nonce
    }

    private fun computePoly1305(ciphertext: ByteArray, otk: ByteArray): ByteArray {
        val poly = Poly1305()
        poly.init(KeyParameter(otk))
        if (ciphertext.isNotEmpty()) {
            poly.update(ciphertext, 0, ciphertext.size)
        }
        val mac = ByteArray(MAC_BYTES)
        poly.doFinal(mac, 0)
        return mac
    }

    internal fun hsalsa20(key: ByteArray, input16: ByteArray): ByteArray {
        require(key.size == 32 && input16.size == 16)
        val x = IntArray(16)
        x[0] = SIGMA_0
        x[1] = loadLE32(key, 0)
        x[2] = loadLE32(key, 4)
        x[3] = loadLE32(key, 8)
        x[4] = loadLE32(key, 12)
        x[5] = SIGMA_1
        x[6] = loadLE32(input16, 0)
        x[7] = loadLE32(input16, 4)
        x[8] = loadLE32(input16, 8)
        x[9] = loadLE32(input16, 12)
        x[10] = SIGMA_2
        x[11] = loadLE32(key, 16)
        x[12] = loadLE32(key, 20)
        x[13] = loadLE32(key, 24)
        x[14] = loadLE32(key, 28)
        x[15] = SIGMA_3

        repeat(10) {
            quarterRound(x, 0, 4, 8, 12)
            quarterRound(x, 5, 9, 13, 1)
            quarterRound(x, 10, 14, 2, 6)
            quarterRound(x, 15, 3, 7, 11)

            quarterRound(x, 0, 1, 2, 3)
            quarterRound(x, 5, 6, 7, 4)
            quarterRound(x, 10, 11, 8, 9)
            quarterRound(x, 15, 12, 13, 14)
        }

        val out = ByteArray(32)
        storeLE32(x[0], out, 0)
        storeLE32(x[5], out, 4)
        storeLE32(x[10], out, 8)
        storeLE32(x[15], out, 12)
        storeLE32(x[6], out, 16)
        storeLE32(x[7], out, 20)
        storeLE32(x[8], out, 24)
        storeLE32(x[9], out, 28)
        return out
    }

    private fun quarterRound(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[b] = x[b] xor Integer.rotateLeft(x[a] + x[d], 7)
        x[c] = x[c] xor Integer.rotateLeft(x[b] + x[a], 9)
        x[d] = x[d] xor Integer.rotateLeft(x[c] + x[b], 13)
        x[a] = x[a] xor Integer.rotateLeft(x[d] + x[c], 18)
    }

    private fun loadLE32(src: ByteArray, offset: Int): Int {
        return (src[offset].toInt() and 0xFF) or
            ((src[offset + 1].toInt() and 0xFF) shl 8) or
            ((src[offset + 2].toInt() and 0xFF) shl 16) or
            ((src[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun storeLE32(value: Int, dst: ByteArray, offset: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
