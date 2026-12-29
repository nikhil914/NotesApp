package dev.nikhil.notepad.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BrowserSignInTest {
    private val config = SyncConfig("https://sync.test", "web", "desktop-id", "")

    private fun fields(query: String) = query.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private suspend fun get(address: String): Int = withContext(Dispatchers.IO) { (URL(address).openConnection() as HttpURLConnection).responseCode }

    /** Answers one request the way Google's token address does. */
    private class TokenServer(private val status: String, private val answer: String) {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val address = "http://127.0.0.1:${socket.localPort}/token"
        val body = CompletableDeferred<String>()

        init {
            thread(isDaemon = true) {
                socket.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    val length = generateSequence(reader::readLine).takeWhile { it.isNotEmpty() }
                        .first { it.startsWith("Content-Length", ignoreCase = true) }.substringAfter(':').trim().toInt()
                    generateSequence(reader::readLine).first { it.isEmpty() }
                    body.complete(String(CharArray(length) { reader.read().toChar() }))
                    client.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${answer.length}\r\nConnection: close\r\n\r\n$answer".encodeToByteArray())
                }
            }
        }
    }

    @Test
    fun exchangesTheCodeOfTheBrowser() = runBlocking {
        val google = TokenServer("200 OK", """{"id_token":"the.id.token"}""")
        val opened = CompletableDeferred<String>()
        val signIn = BrowserSignIn(config, Dispatchers.IO, "https://google.test/auth", google.address) { opened.complete(it) }
        withTimeout(20_000) {
            val token = async { signIn.signIn() }
            val asked = fields(opened.await().substringAfter('?'))
            assertEquals("desktop-id", asked["client_id"])
            val back = asked.getValue("redirect_uri")
            // Nothing but the browser that has our state gets through.
            assertEquals(404, get("$back/favicon.ico"))
            assertEquals(404, get("$back/?code=evil&state=wrong"))
            assertEquals(200, get("$back/?state=${asked["state"]}&code=good%2Fcode"))
            assertEquals("the.id.token", token.await())
            val sent = fields(google.body.await())
            assertEquals("good/code", sent["code"])
            assertEquals(back, sent["redirect_uri"])
            val hash = MessageDigest.getInstance("SHA-256").digest(sent.getValue("code_verifier").encodeToByteArray())
            assertEquals(asked["code_challenge"], Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(hash))
        }
    }

    @Test
    fun aRefusalIsNoError() = runBlocking {
        val opened = CompletableDeferred<String>()
        val signIn = BrowserSignIn(config, Dispatchers.IO) { opened.complete(it) }
        withTimeout(20_000) {
            val token = async { signIn.signIn() }
            val asked = fields(opened.await().substringAfter('?'))
            get("${asked["redirect_uri"]}/?error=access_denied&state=${asked["state"]}")
            assertNull(token.await())
        }
    }

    @Test
    fun aFailedExchangeHasAMessage() = runBlocking<Unit> {
        val google = TokenServer("400 Bad Request", "{}")
        val opened = CompletableDeferred<String>()
        val signIn = BrowserSignIn(config, Dispatchers.IO, tokenAddress = google.address) { opened.complete(it) }
        withTimeout(20_000) {
            val token = async { runCatching { signIn.signIn() } }
            val asked = fields(opened.await().substringAfter('?'))
            get("${asked["redirect_uri"]}/?code=a&state=${asked["state"]}")
            assertFailsWith<SyncException> { token.await().getOrThrow() }
        }
    }

    @Test
    fun cancellingStopsWaiting() = runBlocking {
        val opened = CompletableDeferred<String>()
        val signIn = BrowserSignIn(config, Dispatchers.IO) { opened.complete(it) }
        withTimeout(5_000) {
            val job = launch { signIn.signIn() }
            opened.await()
            job.cancelAndJoin()
        }
    }

    @Test
    fun readsTheAddressOfAToken() {
        val claims = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode("""{"sub":"1","email":"ann@example.com"}""".encodeToByteArray())
        assertEquals("ann@example.com", emailOf("head.$claims.sign"))
        assertEquals("", emailOf("nonsense"))
    }

    @Test
    fun compressionKeepsTheText() {
        val connection = UrlSyncConnection(Dispatchers.IO)
        val text = "नमस्ते 👋 ".repeat(1000)
        val bytes = connection.compress(text)
        assertEquals(text, connection.expand(bytes))
        assertEquals(true, bytes.size < text.length)
    }
}
