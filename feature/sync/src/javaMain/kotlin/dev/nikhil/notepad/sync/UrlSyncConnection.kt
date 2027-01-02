package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class UrlSyncConnection(private val dispatcher: CoroutineDispatcher) : SyncConnection {

    override suspend fun call(method: String, url: String, token: String?, json: String?): SyncReply = withContext(dispatcher) {
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = 15_000
                connection.readTimeout = 40_000
                connection.instanceFollowRedirects = false
                if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
                if (json != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(json.encodeToByteArray()) }
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                SyncReply(status, stream?.use { it.readBytes().decodeToString() }.orEmpty())
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            throw SyncException(SyncException.Problem.Unreachable, "No connection to the sync server.", error)
        }
    }

    override suspend fun upload(url: String, bytes: ByteArray) = transfer(url) { connection ->
        connection.requestMethod = "PUT"
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(bytes.size)
        connection.setRequestProperty("Content-Type", "application/octet-stream")
        connection.outputStream.use {
            for (start in bytes.indices step CHUNK_SIZE) {
                currentCoroutineContext().ensureActive()
                it.write(bytes, start, minOf(CHUNK_SIZE, bytes.size - start))
            }
        }
        checkStatus(connection)
    }

    override suspend fun download(url: String): ByteArray = transfer(url) { connection ->
        checkStatus(connection)
        val bytes = ByteArrayOutputStream(connection.contentLength.coerceAtLeast(0))
        val chunk = ByteArray(CHUNK_SIZE)
        connection.inputStream.use {
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = it.read(chunk)
                if (count < 0) break
                bytes.write(chunk, 0, count)
            }
        }
        bytes.toByteArray()
    }

    private suspend fun <T> transfer(url: String, block: suspend (HttpURLConnection) -> T): T = withContext(dispatcher) {
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                connection.instanceFollowRedirects = false
                block(connection)
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            throw SyncException(SyncException.Problem.Unreachable, "The connection was lost. Try again.", error)
        }
    }

    private fun checkStatus(connection: HttpURLConnection) {
        val status = connection.responseCode
        if (status !in 200..299) throw SyncException(SyncException.Problem.Other, "The file storage refused the request ($status). Try again.")
    }

    override fun compress(text: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.encodeToByteArray()) }
        return bytes.toByteArray()
    }

    override fun expand(bytes: ByteArray): String = GZIPInputStream(bytes.inputStream()).use { it.readBytes().decodeToString() }

    private companion object {
        const val CHUNK_SIZE = 64 * 1024
    }
}
