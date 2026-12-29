package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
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

    override fun compress(text: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(text.encodeToByteArray()) }
        return bytes.toByteArray()
    }

    override fun expand(bytes: ByteArray): String = GZIPInputStream(bytes.inputStream()).use { it.readBytes().decodeToString() }
}
