package dev.nikhil.notepad.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
 * Items are encrypted here, with a key that the server does not have.
 *
 * Runs on one thread. Everything between two requests happens without a pause, so typing can not get lost in between.
 *
 * @param worker encrypts files, which takes a moment.
 * @param merge called when both sides changed an item and neither deleted it.
 */
class SyncEngine(
    address: String,
    private val connection: SyncConnection,
    private val crypto: SyncCrypto,
    private val storage: SyncStorage,
    worker: CoroutineDispatcher = Dispatchers.Default,
    private val merge: (item: SyncItem, remote: String) -> Merged,
) {
    private val server = SyncServer(address, connection)
    private val items = LinkedHashMap<String, SyncItem>()
    private val unsaved = LinkedHashSet<String>()
    private val saving = Mutex()
    private var cipher: SyncCipher? = null
    private var token: String? = null

    /** Only for accounts in developer mode. */
    val files = SyncFiles(server, connection, crypto, worker) { session().first to (cipher ?: throw SyncException(SyncException.Problem.Other, "Enter your passphrase first.")) }

    /** Null when nobody is signed in on this device. */
    var profile: SyncProfile? = null
        private set

    /** False while [profile] is known but its session ended. */
    val hasSession: Boolean get() = token != null

    /** False until [setPassphrase] worked once on this device. Nothing is sent before. */
    val hasKey: Boolean get() = cipher != null
    val canSync: Boolean get() = hasSession && hasKey

    /** False when the account is new, so that the user has to choose a passphrase. */
    val hasPassphrase: Boolean get() = profile?.lockedKey != null
    val hasChanges: Boolean get() = items.values.any(::canSend)

    suspend fun load() {
        profile = storage.loadProfile() ?: return
        token = storage.loadToken()
        cipher = storage.loadKey()?.let { SyncCipher(it, crypto) }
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
            val now = (profile ?: SyncProfile(answer.account, "")).copy(email = emailOf(idToken), lockedKey = answer.key, isDeveloper = answer.developer)
            storage.saveToken(answer.token)
            storage.saveProfile(now)
            token = answer.token
            profile = now
            return left
        } catch (error: IOException) {
            throw notSaved(error)
        }
    }

    /**
     * Gets the key of the account with the user's passphrase, or makes the key when the account is new.
     *
     * @return false when it is not the passphrase of this account.
     */
    suspend fun setPassphrase(passphrase: String): Boolean {
        val (session, profile) = session()
        val locked = profile.lockedKey
        val new = if (locked == null) {
            SyncCipher.create(crypto).also {
                val own = it.lock(passphrase)
                // Another device may have been faster. Then its passphrase counts.
                val key = server.setKey(session, own, null)
                keep(profile.copy(lockedKey = key))
                if (key != own) return setPassphrase(passphrase)
            }
        } else {
            SyncCipher.unlock(locked, passphrase, crypto) ?: return false
        }
        try {
            storage.saveKey(new.key)
        } catch (error: IOException) {
            throw notSaved(error)
        }
        cipher = new
        return true
    }

    /** Locks the key with another passphrase. Devices that have the key do not notice. */
    suspend fun changePassphrase(passphrase: String) {
        val (session, profile) = session()
        val own = (cipher ?: return).lock(passphrase)
        val key = server.setKey(session, own, profile.lockedKey)
        keep(profile.copy(lockedKey = key))
        // Somebody changed it on another device since the last sign-in here. This change is the later one.
        if (key != own) keep(profile.copy(lockedKey = server.setKey(session, own, key)))
    }

    /** @param code the access code, which only the server knows. */
    suspend fun turnOnDeveloper(code: String) {
        val (session, profile) = session()
        server.turnOnDeveloper(session, code)
        keep(profile.copy(isDeveloper = true))
    }

    /** The files stay on the server. */
    suspend fun turnOffDeveloper() {
        server.turnOffDeveloper(session().first)
        developerEnded()
    }

    /** The server does not take files of this account any more. */
    suspend fun developerEnded() {
        keep((profile ?: return).copy(isDeveloper = false))
    }

    private fun session(): Pair<String, SyncProfile> {
        val session = token
        val profile = profile
        if (session == null || profile == null) throw SyncException(SyncException.Problem.SignedOut, "Sign in again first.")
        return session to profile
    }

    private suspend fun keep(new: SyncProfile) {
        try {
            storage.saveProfile(new)
            profile = new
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
        cipher = null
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
                val cipher = cipher ?: return
                val before = profile ?: return
                capture()
                val sent = nextChanges(cipher)
                save()
                val answer = server.sync(session, SyncRequest(before.cursor, sent.map { it.change }))
                // The user signed out in the meantime.
                if (token != session) return
                capture()
                val updates = absorb(cipher, sent, answer)
                if (updates.isNotEmpty()) apply(updates)
                save()
                // Developer mode may have changed while the request ran.
                val after = (profile ?: before).copy(cursor = answer.cursor, lastSync = now())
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
    private fun nextChanges(cipher: SyncCipher): List<Sent> {
        val sent = ArrayList<Sent>()
        var size = 0
        for (item in items.values.filter(::canSend)) {
            val name = cipher.nameOf(item.kind, item.id)
            // The name is not readable, so the content has to say which item it is.
            val data = item.local?.let { cipher.seal(name, connection.compress("${item.id}\n$it")) }
            val length = data?.length ?: 0
            if (length > MAX_ITEM_LENGTH) {
                set(item.copy(problem = SyncItem.Problem.TooLarge))
                continue
            }
            if (sent.size == MAX_CHANGES || (sent.isNotEmpty() && size + length > MAX_REQUEST_LENGTH)) break
            set(item.copy(sent = item.local))
            sent += Sent(item, SyncChange(item.kind, name, item.version, data))
            size += length
        }
        return sent
    }

    private fun absorb(cipher: SyncCipher, sent: List<Sent>, answer: SyncAnswer): List<SyncUpdate> {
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
        if (answer.items.isEmpty()) return emptyList()
        val known = items.values.associateBy { cipher.nameOf(it.kind, it.id) }
        return answer.items.flatMap { receive(cipher, known, it) }
    }

    private fun receive(cipher: SyncCipher, known: Map<String, SyncItem>, remote: ServerItem): List<SyncUpdate> {
        val content = remote.data?.let { sealed ->
            try {
                // What does not open was not written with this account's key.
                connection.expand(cipher.open(remote.id, sealed) ?: return emptyList())
            } catch (_: IOException) {
                return emptyList()
            }
        }
        val id = content?.substringBefore('\n') ?: known[remote.id]?.id ?: return emptyList()
        if (cipher.nameOf(remote.kind, id) != remote.id) return emptyList()
        val data = content?.substringAfter('\n')
        val old = item(remote.kind, id) ?: SyncItem(remote.kind, id)
        if (remote.version <= old.version) return emptyList()
        fun update(result: String?): List<SyncUpdate> {
            set(old.copy(version = remote.version, base = data, local = result, sent = null, problem = null))
            return if (result == old.local) emptyList() else listOf(SyncUpdate(remote.kind, id, result, isNew = old.version == 0L && old.local == null))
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
