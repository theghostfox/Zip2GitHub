package com.zip2github.app

import com.zip2github.app.data.LibsodiumSealedBox
import org.bouncycastle.math.ec.rfc7748.X25519
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64

class LibsodiumSealedBoxTest {

    @Test
    fun cryptoBoxEasy_matchesOfficialNaClTestVector() {
        val aliceSk = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bobPk = hexToBytes("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val nonce = hexToBytes("69696ee955b62b73cd62bda875fc73d68219e0036b7a0b37")
        val msg = hexToBytes(
            "be075fc53c81f2d5cf141316ebeb0c7b5228c52a4c62cbd44b66849b64244ffce5ecbaaf33bd751a1ac728d45e6c61296cdc3c01233561f41db66cce314adb310e3be8250c46f06dceea3a7fa1348057e2f6556ad6b1318a024a838f21af1fde048977eb48f59ffd4924ca1c60902e52f0a089bc76897040e082f937763848645e0705"
        )
        val expected = hexToBytes(
            "f3ffc7703f9400e52a7dfb4b3d3305d98e993b9f48681273c29650ba32fc76ce48332ea7164d96a4476fb8c531a1186ac0dfc17c98dce87b4da7f011ec48c97271d2c20f9b928fe2270d6fb863d51738b48eeee314a7cc8ab932164548e526ae90224368517acfeabd6bb3732bc0e9da99832b61ca01b6de56244a9e88d5f9b37973f622a43d14a6599b1f654cb45a74e355a5"
        )

        val actual = LibsodiumSealedBox.cryptoBoxEasy(msg, nonce, bobPk, aliceSk)
        assertArrayEquals(expected, actual)
    }

    @Test
    fun sealDeterministic_matchesReferenceSealedBoxVector() {
        val ephSk = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bobPk = hexToBytes("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val bobSk = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val plaintext = "MySuperSecretKeystorePassword123!".toByteArray(StandardCharsets.UTF_8)

        val expectedSealed = hexToBytes(
            "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6ad0b891f85872609d28f913ffd5c01c22ea7effb3989d7102b505391f99304c321c2c3104d91678b78a49ddef6290663754"
        )

        val sealed = LibsodiumSealedBox.sealDeterministic(plaintext, bobPk, ephSk)
        assertArrayEquals(expectedSealed, sealed)

        val opened = LibsodiumSealedBox.open(sealed, bobPk, bobSk)
        assertArrayEquals(plaintext, opened)
    }

    @Test
    fun sealToBase64_roundtripWithLargeKeystorePayload() {
        val random = SecureRandom()
        val recipientSk = ByteArray(32).also { random.nextBytes(it) }
        val recipientPk = ByteArray(32)
        X25519.scalarMultBase(recipientSk, 0, recipientPk, 0)
        val recipientPkB64 = Base64.getEncoder().encodeToString(recipientPk)

        val largeSecret = "MIIK".repeat(1200) // ~4.8 KB Base64 Keystore-Größe
        val sealedB64 = LibsodiumSealedBox.sealToBase64(largeSecret, recipientPkB64)
        val sealedBytes = Base64.getDecoder().decode(sealedB64)
        assertEquals(largeSecret.length + 48, sealedBytes.size)

        val decrypted = String(
            LibsodiumSealedBox.open(sealedBytes, recipientPk, recipientSk),
            StandardCharsets.UTF_8
        )
        assertEquals(largeSecret, decrypted)
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
