package dev.nikhil.notepad.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class SyncException(val problem: Problem, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Problem {
        /** No connection, or a server that is busy. Trying again later helps. */
        Unreachable,

        /** The session ended, or the account was deleted. */
        SignedOut,
        Other,
    }
}

class SyncReply(val status: Int, val body: String)

/** What the platform adds to talk to the server. */
interface SyncConnection {
    /** @throws SyncException when there is no answer. */
    suspend fun call(method: String, url: String, token: String?, json: String?): SyncReply
    fun compress(text: String): ByteArray
    fun expand(bytes: ByteArray): String
}

@Serializable
internal data class SignInRequest(val idToken: String)

@Serializable
internal data class SignInAnswer(val token: String, val account: String, val key: String? = null)

@Serializable
internal data class KeyRequest(val key: String, val old: String?)

@Serializable
internal data class KeyAnswer(val key: String)

@Serializable
internal data class SyncChange(val kind: String, val id: String, val base: Long, val data: String?)

@Serializable
internal data class SyncRequest(val cursor: Long, val changes: List<SyncChange>)

@Serializable
internal data class ChangeResult(val kind: String, val id: String, val status: String, val version: Long = 0)

@Serializable
internal data class ServerItem(val kind: String, val id: String, val version: Long, val data: String?)

@Serializable
internal data class SyncAnswer(val results: List<ChangeResult>, val items: List<ServerItem>, val cursor: Long, val more: Boolean)

/** The requests of `server/amplify/sync/api.ts`. */
internal class SyncServer(address: String, private val connection: SyncConnection) {
    private val address = address.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun signIn(idToken: String): SignInAnswer =
        read(call("POST", "/v1/sessions", null, json.encodeToString(SignInRequest.serializer(), SignInRequest(idToken))), SignInAnswer.serializer())

    suspend fun signOut(token: String) {
        call("DELETE", "/v1/sessions", token)
    }

    suspend fun deleteAccount(token: String) {
        call("DELETE", "/v1/account", token)
    }

    suspend fun sync(token: String, request: SyncRequest): SyncAnswer =
        read(call("POST", "/v1/sync", token, json.encodeToString(SyncRequest.serializer(), request)), SyncAnswer.serializer())

    /** @return the locked key of the account from now on. It is another one when [old] was out of date. */
    suspend fun setKey(token: String, key: String, old: String?): String =
        read(call("PUT", "/v1/key", token, json.encodeToString(KeyRequest.serializer(), KeyRequest(key, old))), KeyAnswer.serializer()).key

    private suspend fun call(method: String, path: String, token: String?, body: String? = null): SyncReply {
        val reply = connection.call(method, address + path, token, body)
        when (reply.status) {
            in 200..299 -> return reply
            401 -> throw if (path == "/v1/sessions" && method == "POST") {
                SyncException(SyncException.Problem.Other, "The server did not accept this Google account. Try again.")
            } else {
                SyncException(SyncException.Problem.SignedOut, "You were signed out. Sign in again to go on syncing.")
            }
            429, in 500..599 -> throw SyncException(SyncException.Problem.Unreachable, "The sync server is busy. The app tries again later.")
            else -> throw SyncException(SyncException.Problem.Other, "The sync server refused the request (${reply.status}). An update of the app may help.")
        }
    }

    private fun <T> read(reply: SyncReply, serializer: kotlinx.serialization.KSerializer<T>): T = try {
        json.decodeFromString(serializer, reply.body)
    } catch (error: SerializationException) {
        throw SyncException(SyncException.Problem.Unreachable, "The sync server sent something else than expected.", error)
    }
}
