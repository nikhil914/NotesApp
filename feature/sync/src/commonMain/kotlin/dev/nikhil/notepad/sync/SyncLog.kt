package dev.nikhil.notepad.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/**
 * The steps of signing in and syncing, for finding out why they fail on a device nobody else can reach.
 *
 * Every line is written at once, so the log still tells what came before a crash. It never leaves the device by
 * itself. Users paste it into messages, so addresses and anything that gives access are taken out of every line.
 */
class SyncLog(
    private val fileSystem: FileSystem,
    private val file: Path,
    private val platform: Platform = object : Platform {},
) {
    interface Platform {
        /** The app, the device, and what Google knows the app by. */
        fun about(): String = ""

        /** What the system noted about the app lately. Can take a moment. */
        suspend fun recent(): String = ""
    }

    init {
        attempt {
            val text = fileSystem.read(file) { readUtf8() }
            if (text.length > MAX_LENGTH) fileSystem.write(file) { writeUtf8(text.takeLast(MAX_LENGTH / 2).substringAfter('\n')) }
        }
        add("--- The app started ---")
    }

    fun add(text: String) = attempt {
        file.parent?.let(fileSystem::createDirectories)
        fileSystem.appendingSink(file).use { sink ->
            val line = "${Clock.System.now()} ${withoutSecrets(text)}\n".encodeToByteArray()
            sink.write(okio.Buffer().write(line), line.size.toLong())
        }
    }

    fun add(text: String, error: Throwable) = add("$text\n${error.stackTraceToString().take(MAX_ERROR)}")

    fun addAbout() = add(platform.about())

    suspend fun addRecent() = add(platform.recent())

    fun read(): String = try {
        fileSystem.read(file) { readUtf8() }.takeLast(MAX_LENGTH)
    } catch (_: IOException) {
        ""
    }

    private fun attempt(action: () -> Unit) = try {
        action()
    } catch (_: IOException) {
        // Signing in matters more than its log.
    }

    companion object {
        private const val MAX_LENGTH = 60_000
        private const val MAX_ERROR = 6_000
        private val EMAIL = Regex("""[\w.+%-]+@[\w-]+(\.[\w-]+)+""")
        private val TOKEN = Regex("""eyJ[\w-]+(\.[\w-]+)*|GOCSPX-[\w-]+|ya29\.[\w-]+|Bearer \S+""")

        fun withoutSecrets(text: String): String = text.replace(TOKEN, "<token>").replace(EMAIL, "<email>")

        /** Who made an ID token and for whom, without the account. */
        fun describeToken(idToken: String): String = try {
            val claims = Json.parseToJsonElement(
                Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(idToken.split('.')[1]).decodeToString(),
            ).jsonObject
            listOf("iss", "aud", "azp", "iat", "exp").joinToString { "$it=${(claims[it] as? JsonPrimitive)?.content}" }
        } catch (error: IllegalArgumentException) {
            "unreadable token"
        } catch (_: IndexOutOfBoundsException) {
            "unreadable token"
        }
    }
}

/** Notes every request and what came of it. */
class LoggedConnection(private val connection: SyncConnection, private val log: SyncLog) : SyncConnection by connection {
    override suspend fun call(method: String, url: String, token: String?, json: String?): SyncReply {
        val what = "Server: $method ${url.substringAfter("://").substringAfter('/')}"
        try {
            val reply = connection.call(method, url, token, json)
            // Good answers have keys and notes in them. The others are a short reason.
            log.add("$what, sent ${json?.length ?: 0}, status ${reply.status}, got ${reply.body.length}" + if (reply.status in 200..299) "" else ": ${reply.body.take(300)}")
            return reply
        } catch (error: SyncException) {
            log.add("$what failed", error)
            throw error
        }
    }
}
