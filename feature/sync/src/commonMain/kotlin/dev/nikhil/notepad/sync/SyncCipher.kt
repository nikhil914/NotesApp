package dev.nikhil.notepad.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.io.encoding.Base64

/** The parts of encryption that come with the platform. */
interface SyncCrypto {
    fun random(size: Int): ByteArray

    /** PBKDF2 with HMAC-SHA256. It is slow on purpose, so that nobody can try many passphrases. */
    suspend fun stretch(passphrase: ByteArray, salt: ByteArray, rounds: Int): ByteArray

    /** One way to write each text, however the keyboard put it together. */
    fun normalize(text: String): String

    /** AES-256-GCM. [context] is not part of the result, but [open] needs the same. */
    fun seal(key: ByteArray, nonce: ByteArray, data: ByteArray, context: ByteArray): ByteArray

    /** Null when the key or the context is another one, or the data was changed. */
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray?
}

/** What the server keeps so that another device can get the key: [key] is locked with the passphrase. */
@Serializable
private data class LockedKey(val version: Int, val salt: String, val rounds: Int, val key: String)

/**
 * Encrypts items, so that the server can not read them.
 *
 * Every account has one random key. The server has it too, but locked with a passphrase that never leaves the devices.
 * Names of items are hidden as well, because the name of a book tells which book it is.
 */
internal class SyncCipher(val key: ByteArray, private val crypto: SyncCrypto) {
    private val contentKey = subKey("content")
    private val nameKey = subKey("names")
    private val fileKey = subKey("files")

    private fun subKey(purpose: String): ByteString = purpose.encodeUtf8().hmacSha256(key.toByteString())

    /** What the server calls an item. */
    fun nameOf(kind: String, id: String): String = "$kind/$id".encodeUtf8().hmacSha256(nameKey).hex()

    /** @param name binds the content to its item, so that the server can not exchange two of them. */
    fun seal(name: String, data: ByteArray): String = Base64.encode(seal(crypto, contentKey.toByteArray(), data, name))

    fun open(name: String, sealed: String): ByteArray? = open(crypto, contentKey.toByteArray(), sealed, name)

    fun sealFile(id: String, data: ByteArray): ByteArray = seal(crypto, fileKey.toByteArray(), data, id)

    fun openFile(id: String, sealed: ByteArray): ByteArray? = openBytes(crypto, fileKey.toByteArray(), sealed, id)

    /** @return the key as the server may have it. */
    suspend fun lock(passphrase: String): String {
        val salt = crypto.random(SALT_SIZE)
        val sealed = seal(crypto, stretch(crypto, passphrase, salt, ROUNDS), key, KEY_CONTEXT)
        return Json.encodeToString(LockedKey.serializer(), LockedKey(FORMAT, Base64.encode(salt), ROUNDS, Base64.encode(sealed)))
    }

    companion object {
        private const val FORMAT = 1
        private const val KEY_SIZE = 32
        private const val SALT_SIZE = 16
        private const val NONCE_SIZE = 12
        private const val TAG_SIZE = 16
        private const val KEY_CONTEXT = "key"

        /** By how many bytes the encrypted data is longer. */
        const val ADDED_SIZE = 1 + NONCE_SIZE + TAG_SIZE

        /** What OWASP recommends for this function. */
        private const val ROUNDS = 600_000

        /** More would keep the device busy for minutes. */
        private const val MAX_ROUNDS = 10_000_000

        fun create(crypto: SyncCrypto) = SyncCipher(crypto.random(KEY_SIZE), crypto)

        /**
         * @return null when the passphrase is wrong.
         * @throws SyncException when a newer app locked the key in a way this one does not know.
         */
        suspend fun unlock(locked: String, passphrase: String, crypto: SyncCrypto): SyncCipher? {
            val parts = try {
                Json { ignoreUnknownKeys = true }.decodeFromString(LockedKey.serializer(), locked)
            } catch (error: SerializationException) {
                throw unknownFormat(error)
            }
            if (parts.version != FORMAT || parts.rounds !in 1..MAX_ROUNDS) throw unknownFormat()
            val salt = try {
                Base64.decode(parts.salt)
            } catch (error: IllegalArgumentException) {
                throw unknownFormat(error)
            }
            return open(crypto, stretch(crypto, passphrase, salt, parts.rounds), parts.key, KEY_CONTEXT)?.let { SyncCipher(it, crypto) }
        }

        private fun unknownFormat(cause: Throwable? = null) =
            SyncException(SyncException.Problem.Other, "This version of the app can not open the synced notes. Update the app.", cause)

        private suspend fun stretch(crypto: SyncCrypto, passphrase: String, salt: ByteArray, rounds: Int) =
            crypto.stretch(crypto.normalize(passphrase.trim()).encodeToByteArray(), salt, rounds)

        private fun seal(crypto: SyncCrypto, key: ByteArray, data: ByteArray, context: String): ByteArray {
            val nonce = crypto.random(NONCE_SIZE)
            return byteArrayOf(FORMAT.toByte()) + nonce + crypto.seal(key, nonce, data, context.encodeToByteArray())
        }

        private fun open(crypto: SyncCrypto, key: ByteArray, sealed: String, context: String): ByteArray? {
            val bytes = try {
                Base64.decode(sealed)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return openBytes(crypto, key, bytes, context)
        }

        private fun openBytes(crypto: SyncCrypto, key: ByteArray, bytes: ByteArray, context: String): ByteArray? {
            if (bytes.size <= 1 + NONCE_SIZE || bytes[0] != FORMAT.toByte()) return null
            return crypto.open(key, bytes.copyOfRange(1, 1 + NONCE_SIZE), bytes.copyOfRange(1 + NONCE_SIZE, bytes.size), context.encodeToByteArray())
        }
    }
}
