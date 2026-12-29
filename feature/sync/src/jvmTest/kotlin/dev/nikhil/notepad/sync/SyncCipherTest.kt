package dev.nikhil.notepad.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SyncCipherTest {
    private val crypto = JavaCrypto(Dispatchers.Default)
    private val text = "a note".encodeToByteArray()

    @Test
    fun stretchesLikeTheJavaLibrary() = runBlocking {
        val salt = ByteArray(16) { it.toByte() }
        val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec("four words".toCharArray(), salt, 1_000, 256)).encoded
        assertContentEquals(expected, crypto.stretch("four words".encodeToByteArray(), salt, 1_000))
    }

    /** Test case 16 of the GCM specification. */
    @Test
    fun sealsLikeTheSpecification() {
        val key = "feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308".hexToByteArray()
        val data = ("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39").hexToByteArray()
        val context = "feedfacedeadbeeffeedfacedeadbeefabaddad2".hexToByteArray()
        val sealed = crypto.seal(key, "cafebabefacedbaddecaf888".hexToByteArray(), data, context)
        assertEquals("522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f66276fc6ece0f4e1768cddf8853bb2d551b", sealed.toHexString())
    }

    @Test
    fun opensOnlyTheSameItemUnchanged() {
        val cipher = SyncCipher.create(crypto)
        val name = cipher.nameOf("note", "1")
        val sealed = cipher.seal(name, text)
        assertContentEquals(text, cipher.open(name, sealed))
        assertNotEquals(sealed, cipher.seal(name, text))
        assertNull(cipher.open(cipher.nameOf("note", "2"), sealed))
        assertNull(SyncCipher.create(crypto).open(name, sealed))
        assertNull(cipher.open(name, sealed.dropLast(4)))
        assertNull(cipher.open(name, "not base64!"))
        assertNull(cipher.open(name, ""))
        assertNull(cipher.open(name, "AAAA"))
        assertEquals(64, name.length)
        assertNotEquals(name, SyncCipher.create(crypto).nameOf("note", "1"))
    }

    @Test
    fun onlyThePassphraseUnlocksTheKey() = runBlocking<Unit> {
        val cipher = SyncCipher.create(crypto)
        // "é" as one character here, and as two on the other keyboard.
        val locked = cipher.lock(" caf\u00e9 horse battery ")
        assertFalse("horse" in locked)
        val opened = assertNotNull(SyncCipher.unlock(locked, "cafe\u0301 horse battery", crypto))
        assertContentEquals(cipher.key, opened.key)
        assertNull(SyncCipher.unlock(locked, "cafe horse battery", crypto))
        assertFailsWith<SyncException> { SyncCipher.unlock("{}", "a", crypto) }
        assertFailsWith<SyncException> { SyncCipher.unlock(locked.replace("\"version\":1", "\"version\":2"), "a", crypto) }
        assertFailsWith<SyncException> { SyncCipher.unlock(locked.replace("600000", "2000000000"), "a", crypto) }
    }
}
