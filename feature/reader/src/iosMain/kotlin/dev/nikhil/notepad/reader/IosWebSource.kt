package dev.nikhil.notepad.reader

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.setValue
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class IosWebSource : WebSource {
    override suspend fun load(address: String, limit: Long): WebReply {
        val url = NSURL.URLWithString(address) ?: throw WebException("This is not a web address.")
        val request = NSMutableURLRequest(uRL = url)
        request.setValue(BROWSER_NAME, forHTTPHeaderField = "User-Agent")
        request.setValue(ACCEPTED_TYPES, forHTTPHeaderField = "Accept")
        return suspendCancellableCoroutine { continuation ->
            val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
                if (!continuation.isActive) return@dataTaskWithRequest
                val reply = response as? NSHTTPURLResponse
                val status = reply?.statusCode?.toInt() ?: 0
                when {
                    error != null || reply == null -> continuation.resumeWithException(WebException.noConnection(hostOf(address)))
                    status !in 200..299 -> continuation.resumeWithException(WebException.forStatus(status, hostOf(address)))
                    (data?.length?.toLong() ?: 0) > limit -> continuation.resumeWithException(WebException.tooLarge(limit))
                    else -> continuation.resume(
                        WebReply(
                            reply.URL?.absoluteString ?: address,
                            reply.header("Content-Type"),
                            downloadName(reply.header("Content-Disposition")),
                            data?.toByteArray() ?: ByteArray(0),
                        ),
                    )
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }

    private fun NSHTTPURLResponse.header(name: String): String? =
        allHeaderFields.entries.firstOrNull { (it.key as? String).equals(name, ignoreCase = true) }?.value as? String

    @OptIn(ExperimentalForeignApi::class)
    private fun NSData.toByteArray(): ByteArray {
        val bytes = ByteArray(length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return bytes
    }
}
