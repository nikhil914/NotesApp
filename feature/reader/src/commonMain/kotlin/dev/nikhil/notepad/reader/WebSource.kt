package dev.nikhil.notepad.reader

/**
 * @property address where the answer came from in the end, after the site sent the app on.
 * @property contentType as the site gave it, such as `text/html; charset=utf-8`.
 * @property fileName the name the site gives to a download.
 */
class WebReply(val address: String, val contentType: String?, val fileName: String?, val bytes: ByteArray)

/** Fetches one address from the web. */
interface WebSource {
    /** @throws WebException when there is no usable answer, or it is longer than [limit] bytes. */
    suspend fun load(address: String, limit: Long): WebReply
}

/** The message can be shown to the user. */
class WebException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    companion object {
        fun forStatus(status: Int, host: String) = WebException(
            when (status) {
                401, 402, 403, 407, 451 -> "$host does not let the app read this page. It may need an account."
                404, 410 -> "$host has no page at this address."
                else -> "$host can not send this page right now (error $status)."
            },
        )

        fun noConnection(host: String, cause: Throwable? = null) = WebException("Could not reach $host. Check the address and your connection.", cause)

        fun tooLarge(limit: Long) = WebException("This file is larger than ${limit / (1024 * 1024)} MB, which is the limit for files from the web.")
    }
}

/** What the app tells sites about itself. Many of them refuse programs that do not look like a browser. */
internal const val BROWSER_NAME = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"

/** Leaves out newer picture types that not every device can show. */
internal const val ACCEPTED_TYPES = "text/html,application/xhtml+xml,application/epub+zip,application/pdf,image/webp,image/png,image/jpeg,*/*;q=0.5"

/** The name in a `Content-Disposition` header. */
internal fun downloadName(disposition: String?): String? {
    if (disposition == null) return null
    val encoded = Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(disposition)?.groupValues?.get(1)
    if (encoded != null) return decodePercent(encoded.trim())
    return Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(disposition)
        ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.trim()?.ifEmpty { null }
}

internal fun hostOf(address: String) = address.substringAfter("://").substringBefore('/').substringBefore('?').substringAfter('@').removePrefix("www.")

/**
 * Finds a web address in what somebody typed, pasted or shared, or returns null.
 *
 * Phones refuse connections that are not encrypted, so the result always starts with https.
 */
fun webAddress(text: String): String? {
    val clean = text.trim()
    val linked = LINK.findAll(clean).lastOrNull()?.value?.trimEnd('.', ',', ';', '!', '?', '"', '\'', '>', '”', '’')
        ?.let { if (it.endsWith(')') && '(' !in it) it.dropLast(1) else it }
    val address = linked ?: clean.takeIf { BARE.matches(it) }?.let { "https://$it" } ?: return null
    val full = address.substringAfter("://")
    val path = full.indexOfAny(charArrayOf('/', '?', '#')).takeIf { it >= 0 } ?: full.length
    // Browsers show readable letters in the path, but sites expect them escaped.
    val escaped = NOT_ASCII.replace(full.substring(path)) { part ->
        part.value.encodeToByteArray().joinToString("") { "%" + (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }
    }
    return "https://" + full.substring(0, path) + escaped
}

private val NOT_ASCII = Regex("""[^\x00-\x7F]+""")
private val LINK = Regex("""https?://[^\s<>"]+\.[^\s<>"]+""", RegexOption.IGNORE_CASE)
private val BARE = Regex("""[\p{L}\p{N}-]+(\.[\p{L}\p{N}-]+)*\.\p{L}{2,}(:\d+)?([/?#]\S*)?""")

/** The same page under its shortest address: links from newsletters and social networks carry marks of where they came from. */
internal fun lastingAddress(address: String): String {
    val base = address.substringBefore('#')
    val query = base.substringAfter('?', "").split('&').filter { it.isNotEmpty() && !TRACKING.matches(it.substringBefore('=')) }
    return base.substringBefore('?') + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
}

private val TRACKING = Regex("utm_.*|fbclid|gclid|igshid|mc_cid|mc_eid", RegexOption.IGNORE_CASE)
