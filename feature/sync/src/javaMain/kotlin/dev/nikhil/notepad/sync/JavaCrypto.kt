package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class JavaCrypto(private val worker: CoroutineDispatcher) : SyncCrypto {
    private val random = SecureRandom()

    override fun random(size: Int) = ByteArray(size).also(random::nextBytes)

    override fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    /** The first block of PBKDF2 is all that a key of 32 bytes needs. Android has the whole function only from version 8. */
    override suspend fun stretch(passphrase: ByteArray, salt: ByteArray, rounds: Int): ByteArray = withContext(worker) {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passphrase, "HmacSHA256"))
        mac.update(salt)
        var block = mac.doFinal(byteArrayOf(0, 0, 0, 1))
        val result = block.copyOf()
        repeat(rounds - 1) {
            block = mac.doFinal(block)
            for (i in result.indices) result[i] = (result[i].toInt() xor block[i].toInt()).toByte()
        }
        result
    }

    override fun seal(key: ByteArray, nonce: ByteArray, data: ByteArray, context: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, nonce, context).doFinal(data)

    override fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray? = try {
        cipher(Cipher.DECRYPT_MODE, key, nonce, context).doFinal(sealed)
    } catch (_: GeneralSecurityException) {
        null
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, context: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        updateAAD(context)
    }

    private companion object {
        const val TAG_BITS = 128
    }
}
