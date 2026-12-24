package dev.nikhil.notepad.reader

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class UrlWebSource(private val dispatcher: CoroutineDispatcher) : WebSource {

    override suspend fun load(address: String, limit: Long): WebReply = withContext(dispatcher) {
        var next = address
        repeat(MAX_REDIRECTS) {
            ensureActive()
            val connection = try {
                URL(next).openConnection() as HttpURLConnection
            } catch (error: IOException) {
                throw WebException.noConnection(hostOf(next), error)
            }
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                // Java does not follow a site from http to https, so this is done here.
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", BROWSER_NAME)
                connection.setRequestProperty("Accept", ACCEPTED_TYPES)
                val status = connection.responseCode
                val target = connection.getHeaderField("Location")
                if (status in 300..399 && target != null) {
                    val follow = URL(URL(next), target).toString()
                    next = if (next.startsWith("https")) follow.replaceFirst("http://", "https://") else follow
                    return@repeat
                }
                if (status !in 200..299) throw WebException.forStatus(status, hostOf(next))
                val length = connection.getHeaderField("Content-Length")?.toLongOrNull() ?: 0
                if (length > limit) throw WebException.tooLarge(limit)
                val bytes = ByteArrayOutputStream(maxOf(length.toInt(), BUFFER))
                connection.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes.write(buffer, 0, count)
                        if (bytes.size() > limit) throw WebException.tooLarge(limit)
                    }
                }
                return@withContext WebReply(next, connection.contentType, downloadName(connection.getHeaderField("Content-Disposition")), bytes.toByteArray())
            } catch (error: IOException) {
                throw WebException.noConnection(hostOf(next), error)
            } finally {
                connection.disconnect()
            }
        }
        throw WebException("${hostOf(address)} keeps sending the app in circles.")
    }

    private companion object {
        const val MAX_REDIRECTS = 10
        const val BUFFER = 64 * 1024
    }
}
