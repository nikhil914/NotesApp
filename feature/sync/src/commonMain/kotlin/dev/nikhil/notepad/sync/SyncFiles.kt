package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString

/** @property size in bytes, as it was on the device. */
data class StoredFile(val id: String, val name: String, val size: Long, val uploadedAt: Long)

/** @property used bytes that the files of all developers take, out of [total]. */
data class StoredFiles(val files: List<StoredFile>, val used: Long, val total: Long)

/**
 * Files on the server. They are encrypted here with the key of the account, like the notes, and so are their names.
 *
 * @param access the session and the key of the moment.
 */
class SyncFiles internal constructor(
    private val server: SyncServer,
    private val connection: SyncConnection,
    private val crypto: SyncCrypto,
    private val worker: CoroutineDispatcher,
    private val access: () -> Pair<String, SyncCipher>,
) {
    suspend fun list(): StoredFiles {
        val (session, cipher) = access()
        val answer = server.files(session)
        val files = answer.files.map {
            val name = cipher.open(nameContext(it.id), it.name)?.decodeToString() ?: "File that can not be read"
            StoredFile(it.id, name, (it.bytes - SyncCipher.ADDED_SIZE).coerceAtLeast(0), it.created)
        }
        return StoredFiles(files, answer.used, answer.total)
    }

    suspend fun upload(name: String, bytes: ByteArray) {
        val (session, cipher) = access()
        if (bytes.size > MAX_SIZE) throw tooLarge(name)
        val id = crypto.random(ID_SIZE).toByteString().hex()
        val sealed = withContext(worker) { cipher.sealFile(id, bytes) }
        val sealedName = cipher.seal(nameContext(id), name.take(MAX_NAME_LENGTH).encodeToByteArray())
        val url = server.startUpload(session, UploadRequest(id, sealedName, sealed.size.toLong()))
        var isDone = false
        try {
            connection.upload(url, sealed)
            server.finishUpload(session, id)
            isDone = true
        } finally {
            if (!isDone) withContext(NonCancellable) { giveUp(session, id) }
        }
    }

    private suspend fun giveUp(session: String, id: String) {
        try {
            server.deleteFile(session, id)
        } catch (_: SyncException) {
            // The server removes it by itself after some hours.
        }
    }

    suspend fun download(id: String): ByteArray {
        val (session, cipher) = access()
        val sealed = connection.download(server.fileLink(session, id))
        return withContext(worker) { cipher.openFile(id, sealed) }
            ?: throw SyncException(SyncException.Problem.Other, "The file was encrypted with another key and can not be opened.")
    }

    suspend fun delete(id: String) = server.deleteFile(access().first, id)

    private fun nameContext(id: String) = "file-name/$id"

    companion object {
        const val MAX_SIZE = 25 * 1024 * 1024
        private const val ID_SIZE = 16

        /** Longer than any file system allows. */
        private const val MAX_NAME_LENGTH = 300

        fun tooLarge(name: String) = SyncException(SyncException.Problem.Other, "$name is too large. The limit is 25 MB.")
    }
}
