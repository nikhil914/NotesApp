package dev.nikhil.notepad.narrator

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class UrlHttpCaller(private val dispatcher: CoroutineDispatcher) : HttpCaller {
    override suspend fun call(url: String, headers: Map<String, String>, json: String?): HttpReply = withContext(dispatcher) {
        try {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 60_000
                headers.forEach(connection::setRequestProperty)
                if (json != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(json.encodeToByteArray()) }
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                HttpReply(status, stream?.use { it.readBytes() } ?: ByteArray(0))
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            throw SpeechException("No connection to the online voice.", error)
        }
    }
}
