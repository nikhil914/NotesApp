package dev.nikhil.notepad.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.IOException

/**
 * The outcome of two devices changing the same thing.
 *
 * @property result what the item is from now on.
 * @property copy this device's version, to be kept as an item of its own.
 */
data class Merged(val result: String, val copy: SyncItem? = null)

/**
 * An item that another device changed.
 *
 * @property data null when it was deleted there.
 * @property isNew this device did not have it before.
 * @property isCopy a conflict left it, as this device's version.
 */
data class SyncUpdate(val kind: String, val id: String, val data: String?, val isNew: Boolean = false, val isCopy: Boolean = false)

/**
 * Keeps the items of this device and the server the same.
 *
 * Runs on one thread. Everything between two requests happens without a pause, so typing can not get lost in between.
 *
 * @param merge called when both sides changed an item and neither deleted it.
 */
class SyncEngine(
    address: String,
    connection: SyncConnection,
    private val storage: SyncStorage,
    private val merge: (item: SyncItem, remote: String) -> Merged,
) {
    private val server = SyncServer(address, connection)
    private val items = LinkedHashMap<String, SyncItem>()
    private val unsaved = LinkedHashSet<String>()
    private val saving = Mutex()
    private var token: String? = null

    /** Null when nobody is signed in on this device. */
    var profile: SyncProfile? = null
        private set

    /** False while [profile] is known but its session ended. */
    val hasSession: Boolean get() = token != null
    val hasChanges: Boolean get() = items.values.any(::canSend)

    suspend fun load() {
        profile = storage.loadProfile() ?: return
        token = storage.loadToken()
        storage.loadItems().associateByTo(items) { it.key }
        retryRefused()
    }

    /** There may be room in the account now. */
    fun retryRefused() {
        for (item in items.values.toList()) if (item.problem == SyncItem.Problem.AccountFull) set(item.copy(problem = null))
    }

    fun items(kind: String): List<SyncItem> = items.values.filter { it.kind == kind }

    fun item(kind: String, id: String): SyncItem? = items["$kind-$id"]

    /** Changes an item on this device, or deletes it when [data] is null. */
    fun put(kind: String, id: String, data: String?) {
        val old = item(kind, id) ?: SyncItem(kind, id)
        if (old.local != data) set(old.copy(local = data, problem = null))
    }

    /** Writes what changed. Call it before saving anything that depends on it. */
    suspend fun save() = saving.withLock {
        val keys = unsaved.toList()
        unsaved.clear()
        try {
            storage.saveItems(keys.mapNotNull(items::get))
        } catch (error: IOException) {
            unsaved += keys
            throw notSaved(error)
        }
    }

    private fun notSaved(cause: IOException) =
        SyncException(SyncException.Problem.Other, "Could not save the synced notes on this device.", cause)

    /**
     * Starts a session. The items of another account are removed from this device first.
     *
     * @return changes that never reached the other account.
     */
    suspend fun signIn(idToken: String): List<SyncItem> {
        val answer = server.signIn(idToken)
        try {
            val left = if (profile != null && profile?.account != answer.account) forget() else emptyList()
            val now = (profile ?: SyncProfile(answer.account, "")).copy(email = emailOf(idToken))
            storage.saveToken(answer.token)
            storage.saveProfile(now)
            token = answer.token
            profile = now
            return left
        } catch (error: IOException) {
            throw notSaved(error)
        }
    }

    /** @return changes that never reached the server. */
    suspend fun signOut(): List<SyncItem> {
        val old = token
        val left = forget()
        try {
            if (old != null) server.signOut(old)
        } catch (_: SyncException) {
            // The session ends by itself when nobody uses it.
        }
        return left
    }

    suspend fun deleteAccount() {
        server.deleteAccount(token ?: throw SyncException(SyncException.Problem.SignedOut, "Sign in again to delete the account."))
        forget()
    }

    private suspend fun forget(): List<SyncItem> {
        val left = items.values.filter { it.isChanged && it.local != null }
        items.clear()
        unsaved.clear()
        token = null
        profile = null
        saving.withLock { storage.clear() }
        return left
    }

    /**
     * Sends and gets changes until both sides are the same.
     *
     * @param capture has to [put] what the user changed up to now.
     * @param apply gets what other devices changed. It has to put it on screen before it pauses for anything.
     */
    suspend fun sync(now: () -> Long, capture: () -> Unit, apply: suspend (List<SyncUpdate>) -> Unit) {
        try {
            var goOn = true
            while (goOn) {
                val session = token ?: return
                val before = profile ?: return
                capture()
                val sent = nextChanges()
                save()
                val answer = server.sync(session, SyncRequest(before.cursor, sent.map { it.change }))
                // The user signed out in the meantime.
                if (token != session) return
                capture()
                val updates = absorb(sent, answer)
                if (updates.isNotEmpty()) apply(updates)
                save()
                val after = before.copy(cursor = answer.cursor, lastSync = now())
                profile = after
                storage.saveProfile(after)
                val moved = answer.results.any { it.status == SAVED } || answer.cursor > before.cursor
                goOn = moved && (answer.more || hasChanges)
            }
        } catch (error: SyncException) {
            if (error.problem == SyncException.Problem.SignedOut) {
                token = null
                storage.saveToken(null)
            }
            throw error
        } catch (error: IOException) {
            throw notSaved(error)
        }
    }

    private class Sent(val item: SyncItem, val change: SyncChange)

    private fun canSend(item: SyncItem) = item.isChanged && item.problem == null

    /** As many changes as fit into one request. */
    private fun nextChanges(): List<Sent> {
        val sent = ArrayList<Sent>()
        var size = 0
        for (item in items.values.filter(::canSend)) {
            val data = item.local?.let(server::pack)
            val length = data?.length ?: 0
            if (length > MAX_ITEM_LENGTH) {
                set(item.copy(problem = SyncItem.Problem.TooLarge))
                continue
            }
            if (sent.size == MAX_CHANGES || (sent.isNotEmpty() && size + length > MAX_REQUEST_LENGTH)) break
            set(item.copy(sent = item.local))
            sent += Sent(item, SyncChange(item.kind, item.id, item.version, data))
            size += length
        }
        return sent
    }

    private fun absorb(sent: List<Sent>, answer: SyncAnswer): List<SyncUpdate> {
        for ((change, result) in sent.zip(answer.results)) {
            val now = items[change.item.key] ?: continue
            when (result.status) {
                // The user may have gone on writing, so only the base is what was sent.
                SAVED -> set(now.copy(version = result.version, base = change.item.local, sent = null))
                "too_large" -> if (now.local == change.item.local) set(now.copy(problem = SyncItem.Problem.TooLarge))
                "full" -> if (now.local == change.item.local) set(now.copy(problem = SyncItem.Problem.AccountFull))
                // After a conflict the other version is among the items, now or in the next answer.
            }
        }
        return answer.items.flatMap(::receive)
    }

    private fun receive(remote: ServerItem): List<SyncUpdate> {
        val data = try {
            remote.data?.let(server::unpack)
        } catch (_: IOException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        val old = items["${remote.kind}-${remote.id}"] ?: SyncItem(remote.kind, remote.id)
        if (remote.version <= old.version) return emptyList()
        fun update(result: String?): List<SyncUpdate> {
            set(old.copy(version = remote.version, base = data, local = result, sent = null, problem = null))
            return if (result == old.local) emptyList() else listOf(SyncUpdate(remote.kind, remote.id, result, isNew = old.version == 0L && old.local == null))
        }
        val local = old.local
        return when {
            !old.isChanged || local == null -> update(data)
            // Someone deleted what this device changed. The change wins, and is sent again.
            data == null || local == data -> update(local)
            // The answer to an earlier request got lost. This is what it saved.
            data == old.sent -> update(local)
            else -> {
                val merged = merge(old, data)
                val copy = merged.copy?.let {
                    set(it)
                    SyncUpdate(it.kind, it.id, it.local, isCopy = true)
                }
                update(merged.result) + listOfNotNull(copy)
            }
        }
    }

    private fun set(item: SyncItem) {
        items[item.key] = item
        unsaved += item.key
    }

    private companion object {
        const val SAVED = "saved"
        const val MAX_CHANGES = 25

        /** In characters of base64, a third more than the bytes the server counts. */
        const val MAX_ITEM_LENGTH = 466_000
        const val MAX_REQUEST_LENGTH = 3_000_000
    }
}
