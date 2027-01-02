package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * One thing that is synced, as text the server does not look into.
 *
 * @property version number of the last change on the server that this device knows. 0 when the server never had it.
 * @property base the content of that version. Null when it is deleted.
 * @property local the content now. Null when it is deleted.
 * @property sent the content of the last request, while its answer is missing.
 * @property problem why the server does not take [local].
 */
@Serializable
data class SyncItem(
    val kind: String,
    val id: String,
    val version: Long = 0,
    val base: String? = null,
    val local: String? = null,
    val sent: String? = null,
    val problem: Problem? = null,
) {
    enum class Problem { TooLarge, AccountFull }

    val isChanged: Boolean get() = local != base
    internal val key: String get() = "$kind-$id"
}

/**
 * @property lockedKey the key of the account as the server has it. Null when it has none yet.
 * @property isDeveloper the account may keep files on the server.
 * @property cursor number of the last change this device has seen.
 */
@Serializable
data class SyncProfile(val account: String, val email: String, val lockedKey: String? = null, val cursor: Long = 0, val lastSync: Long = 0, val isDeveloper: Boolean = false)

/** Keeps what is synced on the device, one file for each item. Keep [folder] out of backups, because of the token and the key. */
class SyncStorage(private val fileSystem: FileSystem, private val folder: Path, private val dispatcher: CoroutineDispatcher) {
    private val json = Json { ignoreUnknownKeys = true }
    private val items = folder / "items"
    private val token = folder / "session"
    private val key = folder / "key"
    private val profile = folder / "account.json"

    internal suspend fun loadItems(): List<SyncItem> = withContext(dispatcher) {
        fileSystem.listOrNull(items).orEmpty().filter { it.name.endsWith(".json") }.mapNotNull { read(it, SyncItem.serializer()) }
    }

    internal suspend fun saveItems(changed: List<SyncItem>) = withContext(dispatcher) {
        for (item in changed) replace(items / "${item.key}.json", json.encodeToString(SyncItem.serializer(), item))
    }

    internal suspend fun loadProfile(): SyncProfile? = withContext(dispatcher) { read(profile, SyncProfile.serializer()) }

    internal suspend fun saveProfile(value: SyncProfile) = withContext(dispatcher) {
        replace(profile, json.encodeToString(SyncProfile.serializer(), value))
    }

    internal suspend fun loadToken(): String? = load(token)

    internal suspend fun saveToken(value: String?) = withContext(dispatcher) { replace(token, value.orEmpty()) }

    internal suspend fun loadKey(): ByteArray? = load(key)?.decodeHex()?.toByteArray()

    internal suspend fun saveKey(value: ByteArray) = withContext(dispatcher) { replace(key, value.toByteString().hex()) }

    private suspend fun load(path: Path): String? = withContext(dispatcher) {
        try {
            fileSystem.read(path) { readUtf8() }.ifEmpty { null }
        } catch (_: IOException) {
            null
        }
    }

    internal suspend fun clear() = withContext(dispatcher) {
        try {
            // Without the account the rest is not read again, even when it can not be deleted.
            fileSystem.delete(profile)
            fileSystem.deleteRecursively(folder)
        } catch (_: IOException) {
            // The next sign-in writes over it.
        }
    }

    private fun <T> read(path: Path, serializer: KSerializer<T>): T? = try {
        json.decodeFromString(serializer, fileSystem.read(path) { readUtf8() })
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    /** A crash in the middle leaves the previous version. */
    private fun replace(path: Path, text: String) {
        val parent = path.parent!!
        fileSystem.createDirectories(parent)
        val temporary = parent / "${path.name}.tmp"
        fileSystem.write(temporary) { writeUtf8(text) }
        fileSystem.atomicMove(temporary, path)
    }
}
