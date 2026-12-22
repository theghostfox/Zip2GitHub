package com.zip2github.app

import com.zip2github.app.data.KeystoreVaultStorage
import com.zip2github.app.data.SigningKeystoreRecord
import com.zip2github.app.data.VaultCrypto
import com.zip2github.app.data.VaultUnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeystoreVaultStorageTest {

    private class FakeCrypto : VaultCrypto {
        var failures = 0
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(payload: ByteArray): ByteArray {
            if (failures > 0) {
                failures--
                throw IllegalStateException("Keystore nicht verfügbar")
            }
            return payload.reversedArray()
        }
    }

    @get:Rule
    val tmp = TemporaryFolder()

    private val crypto = FakeCrypto()
    private lateinit var file: File
    private lateinit var vault: KeystoreVaultStorage

    @Before
    fun setUp() {
        file = File(tmp.root, "vault.enc")
        vault = KeystoreVaultStorage(file, crypto)
    }

    private fun record(id: String) = SigningKeystoreRecord(id, "L$id", "a", "p", "k", "AAAA", "", "", "", "", 1, 2)

    @Test
    fun saveAndDelete_roundtrip() {
        vault.save(record("1"))
        vault.save(record("2"))
        assertEquals(listOf(record("2"), record("1")), vault.listAll())
        vault.delete("2")
        assertEquals(listOf(record("1")), vault.listAll())
    }

    @Test
    fun unreadableVault_isNeverOverwritten() {
        vault.save(record("1"))
        val before = file.readBytes()
        crypto.failures = Int.MAX_VALUE
        assertThrows(VaultUnreadableException::class.java) { vault.listAll() }
        assertThrows(VaultUnreadableException::class.java) { vault.save(record("2")) }
        assertThrows(VaultUnreadableException::class.java) { vault.delete("1") }
        assertArrayEquals(before, file.readBytes())
        crypto.failures = 0
        assertEquals(listOf(record("1")), vault.listAll())
    }

    @Test
    fun singleTransientFailure_isRetried() {
        vault.save(record("1"))
        crypto.failures = 1
        assertEquals(listOf(record("1")), vault.listAll())
    }

    @Test
    fun setAside_keepsOldFileAndStartsEmpty() {
        vault.save(record("1"))
        val before = file.readBytes()
        vault.setAsideUnreadableVault()
        assertEquals(emptyList<SigningKeystoreRecord>(), vault.listAll())
        assertArrayEquals(before, tmp.root.listFiles()!!.single().readBytes())
    }
}
