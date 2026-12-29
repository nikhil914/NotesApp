package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.Desktop
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.io.encoding.Base64

/**
 * Signs in with the user's own browser. Google sends the browser back to an address on this computer, where the app
 * waits for it. See https://developers.google.com/identity/protocols/oauth2/native-app.
 */
class BrowserSignIn(
    private val config: SyncConfig,
    private val dispatcher: CoroutineDispatcher,
    private val signInPage: String = "https://accounts.google.com/o/oauth2/v2/auth",
    private val tokenAddress: String = "https://oauth2.googleapis.com/token",
    private val openBrowser: (String) -> Unit = ::browse,
) : GoogleSignIn {

    override suspend fun signIn(): String? {
        val verifier = randomText()
        val state = randomText()
        val socket = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val back = "http://127.0.0.1:${socket.localPort}"
        socket.use {
            openBrowser(
                "$signInPage?" + form(
                    "client_id" to config.desktopClientId,
                    "redirect_uri" to back,
                    "response_type" to "code",
                    "scope" to "openid email",
                    "code_challenge" to url64(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray())),
                    "code_challenge_method" to "S256",
                    "state" to state,
                    "prompt" to "select_account",
                ),
            )
            val code = withTimeoutOrNull(WAIT_MILLIS) { waitForCode(socket, state) } ?: return null
            return runInterruptible(dispatcher) { exchange(code, verifier, back) }
        }
    }

    /** The app keeps no Google session, only the one of its own server. */
    override suspend fun signOut() = Unit

    /** A blocked accept does not notice an interrupt, but it ends when the socket is closed. */
    private suspend fun waitForCode(socket: ServerSocket, state: String): String? {
        socket.soTimeout = 500
        while (true) {
            val answer = runInterruptible(dispatcher) { nextAnswer(socket, state) }
            if (answer != null) return answer.code
        }
    }

    private class Answer(val code: String?)

    private fun nextAnswer(socket: ServerSocket, state: String): Answer? {
        val client = try {
            socket.accept()
        } catch (_: java.net.SocketTimeoutException) {
            return null
        } catch (error: SocketException) {
            throw SyncException(SyncException.Problem.Other, "Could not wait for the browser.", error)
        }
        try {
            client.use {
                it.soTimeout = 5_000
                val request = it.getInputStream().bufferedReader().readLine().orEmpty()
                val query = request.substringAfter("GET /?", "").substringBefore(' ')
                val values = query.split('&').filter { "=" in it }.associate { pair ->
                    pair.substringBefore('=') to URLDecoder.decode(pair.substringAfter('='), "UTF-8")
                }
                // Browsers also ask for an icon, and anything else on this computer could call here.
                val isOurs = values["state"] == state
                val text = if (!isOurs) "Not found." else if (values["code"] != null) "You are signed in. Go back to NoteRead." else "You are not signed in. Go back to NoteRead."
                val page = "<!doctype html><meta charset=utf-8><title>NoteRead</title><body style=\"font:18px system-ui;margin:3em\">$text".encodeToByteArray()
                val head = "HTTP/1.1 ${if (isOurs) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n"
                it.getOutputStream().run {
                    write(head.encodeToByteArray() + page)
                    flush()
                }
                return if (isOurs) Answer(values["code"]) else null
            }
        } catch (_: IOException) {
            return null
        }
    }

    private fun exchange(code: String, verifier: String, back: String): String {
        val fields = listOf(
            "client_id" to config.desktopClientId,
            "client_secret" to config.desktopClientSecret,
            "code" to code,
            "code_verifier" to verifier,
            "grant_type" to "authorization_code",
            "redirect_uri" to back,
        ).filter { it.second.isNotEmpty() }
        try {
            val connection = URL(tokenAddress).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.doOutput = true
                connection.outputStream.use { it.write(form(*fields.toTypedArray()).encodeToByteArray()) }
                if (connection.responseCode != 200) throw SyncException(SyncException.Problem.Other, "Google did not finish the sign-in. Try again.")
                val answer = connection.inputStream.use { it.readBytes().decodeToString() }
                return Json.parseToJsonElement(answer).jsonObject.getValue("id_token").jsonPrimitive.content
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            throw SyncException(SyncException.Problem.Unreachable, "No connection to Google.", error)
        }
    }

    private fun form(vararg fields: Pair<String, String>) = fields.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

    private fun randomText() = url64(ByteArray(32).also(SecureRandom()::nextBytes))

    private fun url64(bytes: ByteArray) = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)

    private companion object {
        const val WAIT_MILLIS = 5 * 60_000L
    }
}

private fun browse(address: String) {
    try {
        Desktop.getDesktop().browse(URI(address))
    } catch (error: Exception) {
        throw SyncException(SyncException.Problem.Other, "Could not open the browser.", error)
    }
}
