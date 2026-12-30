package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.sync.GoogleSignIn
import dev.nikhil.notepad.sync.SyncConnection
import dev.nikhil.notepad.sync.SyncCrypto
import dev.nikhil.notepad.sync.SyncEngine
import dev.nikhil.notepad.sync.SyncException
import dev.nikhil.notepad.sync.LoggedConnection
import dev.nikhil.notepad.sync.SyncItem
import dev.nikhil.notepad.sync.SyncLog
import dev.nikhil.notepad.sync.SyncStorage
import dev.nikhil.notepad.sync.SyncUpdate
import dev.nikhil.notepad.text.Rope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock

/** What sync needs from the platform. */
class SyncSupport(
    val address: String,
    val connection: SyncConnection,
    val crypto: SyncCrypto,
    val google: GoogleSignIn,
    val storage: SyncStorage,
    val log: SyncLog,
)

/** What the user has to do before anything is synced. */
enum class PassphraseNeed { Choose, Enter }

/** @property preview the first words of the text. */
data class SyncedNote(val id: String, val title: String, val preview: String, val changedAt: Long, val isOpen: Boolean, val problem: SyncItem.Problem?)

/**
 * @property email the account in use. Null when nobody is signed in.
 * @property needsSignIn the session of the account ended.
 * @property passphrase set until the user gave the passphrase on this device.
 * @property isUnlocking the app is working on the passphrase, which takes a moment.
 * @property isSigningIn the user is choosing an account.
 * @property problem why the last try to sync failed.
 * @property lastSync when the server and this device were the same last. 0 when never.
 * @property refused number of items the server does not take.
 * @property notes filled while the list of notes is shown.
 */
data class SyncState(
    val isAvailable: Boolean = false,
    val email: String? = null,
    val needsSignIn: Boolean = false,
    val passphrase: PassphraseNeed? = null,
    val isUnlocking: Boolean = false,
    val isSigningIn: Boolean = false,
    val isRunning: Boolean = false,
    val problem: String? = null,
    val lastSync: Long = 0,
    val refused: Int = 0,
    val notes: List<SyncedNote> = emptyList(),
) {
    val isSignedIn: Boolean get() = email != null
}

sealed interface SyncIntent : AppIntent {
    data object SignIn : SyncIntent

    data object ShowLog : SyncIntent
    data object LogToNote : SyncIntent

    /** The user has read why the sign-in failed. */
    data object SignInFailureRead : SyncIntent
    data class SetPassphrase(val passphrase: String) : SyncIntent
    data class ChangePassphrase(val passphrase: String) : SyncIntent
    data object SignOut : SyncIntent
    data object DeleteAccount : SyncIntent
    data object SyncNow : SyncIntent
    data object ShowNotes : SyncIntent
    data class OpenNote(val id: String) : SyncIntent
    data class DeleteNote(val id: String) : SyncIntent

    /** Puts the text of a file into a new note. */
    data object CopyToNotes : SyncIntent
}

/** The note a tab had when it was last compared, to skip tabs without changes. */
internal class Captured(val text: Rope, val title: String, val language: String?)

/** What [Sync] does with the tabs of [NotepadStore]. */
internal interface SyncHost {
    fun openNote(id: String, note: Note, select: Boolean)
    fun showNote(tab: Tab, note: Note)
    fun closeTab(tab: Tab)
    fun newId(): String
    fun notify(text: String)

    /** Writes the tabs, after [Sync.capture] looked at them. */
    suspend fun saveSession()
}

/**
 * Keeps notes and places in books the same on all devices of an account.
 *
 * A note is a tab without a file. It stays in the account when its tab is closed.
 */
internal class Sync(
    private val state: MutableStateFlow<AppState>,
    private val support: SyncSupport?,
    private val storage: AppStorage,
    private val reader: BookReader,
    private val scope: CoroutineScope,
    private val host: SyncHost,
) {
    private val engine = support?.let {
        SyncEngine(it.address, LoggedConnection(it.connection, it.log), it.crypto, it.storage) { item, remote -> SyncedData.merge(item, remote, host::newId) }
    }

    /** One thing at a time talks to the server. */
    private val lock = Mutex()
    private var running: Job? = null
    private var timer: Job? = null
    private var polling: Job? = null
    private var signingIn: Job? = null
    private var lastTry = 0L

    private val tabs: List<Tab> get() = state.value.tabs
    private val isSignedIn: Boolean get() = engine?.profile != null

    suspend fun load() {
        val engine = engine ?: return
        engine.load()
        show()
        log("Loaded. Signed in: ${engine.profile != null}, session: ${engine.hasSession}, key: ${engine.hasKey}")
        val failure = storage.loadSignInProblem() ?: return
        if (failure.isEmpty()) {
            log("The app ended in the middle of the last sign-in")
            support?.log?.addRecent()
        }
        if (engine.profile == null) signInFailed(failure.ifEmpty { "NoteRead was closed before the sign-in was finished. Try again." })
        else storage.saveSignInProblem(null)
    }

    private fun show(change: (SyncState) -> SyncState = { it }) {
        val engine = engine ?: return
        val items = engine.items(SyncedData.NOTE) + engine.items(SyncedData.BOOK)
        state.update { now ->
            now.copy(
                sync = change(now.sync).copy(
                    isAvailable = true,
                    email = engine.profile?.email,
                    needsSignIn = engine.profile != null && !engine.hasSession,
                    passphrase = when {
                        !engine.hasSession || engine.hasKey -> null
                        engine.hasPassphrase -> PassphraseNeed.Enter
                        else -> PassphraseNeed.Choose
                    },
                    lastSync = engine.profile?.lastSync ?: 0,
                    refused = items.count { it.problem != null } + tabs.count(::isTooLong),
                    notes = if (now.dialog == AppDialog.SyncedNotes) notes(engine) else emptyList(),
                ),
            )
        }
    }

    private fun notes(engine: SyncEngine): List<SyncedNote> = engine.items(SyncedData.NOTE).mapNotNull { item ->
        val note = SyncedData.note(item.local) ?: return@mapNotNull null
        val preview = note.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(PREVIEW_LENGTH)
        SyncedNote(item.id, note.title, preview, note.changedAt, tabs.any { it.noteId == item.id }, item.problem)
    }.sortedByDescending { it.changedAt }

    suspend fun handle(intent: SyncIntent) {
        val engine = engine ?: return
        when (intent) {
            SyncIntent.SignIn -> {
                state.update { if (it.dialog is AppDialog.SignInFailed) it.copy(dialog = AppDialog.SyncAccount) else it }
                signIn()
            }
            SyncIntent.ShowLog -> state.update { it.copy(dialog = AppDialog.SyncLog(support?.log?.read().orEmpty())) }
            SyncIntent.LogToNote -> {
                host.openNote(host.newId(), Note("Sign-in log", support?.log?.read().orEmpty(), null), select = true)
                state.update { it.copy(dialog = null) }
            }
            SyncIntent.SignInFailureRead -> {
                state.update { it.copy(dialog = AppDialog.SyncAccount) }
                storage.saveSignInProblem(null)
            }
            is SyncIntent.SetPassphrase -> unlock { setPassphrase(intent.passphrase) }
            is SyncIntent.ChangePassphrase -> changePassphrase(intent.passphrase)
            SyncIntent.SignOut -> signOut()
            SyncIntent.DeleteAccount -> deleteAccount()
            SyncIntent.SyncNow -> {
                engine.retryRefused()
                start()
            }
            SyncIntent.ShowNotes -> {
                capture()
                state.update { it.copy(dialog = AppDialog.SyncedNotes) }
                show()
                start()
            }
            is SyncIntent.OpenNote -> {
                state.update { it.copy(dialog = null) }
                val note = SyncedData.note(engine.item(SyncedData.NOTE, intent.id)?.local) ?: return
                host.openNote(intent.id, note, select = true)
            }
            is SyncIntent.DeleteNote -> {
                engine.put(SyncedData.NOTE, intent.id, null)
                tabs.firstOrNull { it.noteId == intent.id }?.let(host::closeTab)
                state.update { it.copy(dialog = AppDialog.SyncedNotes) }
                show()
                host.saveSession()
            }
            SyncIntent.CopyToNotes -> state.value.currentTab?.let { tab ->
                val note = Note(tab.title, tab.document.text.toString(), tab.language.id)
                host.openNote(host.newId(), note, select = true)
                host.notify("Copied to a new note. Changes to it do not reach ${tab.title}.")
            }
        }
    }

    // Tabs

    private fun isTooLong(tab: Tab) = isSignedIn && tab.file == null && tab.document.text.length > MAX_NOTE_LENGTH

    /** Looks for notes that changed. It has to run before the tabs are saved, so that a note is never behind its tab. */
    fun capture() {
        val engine = engine ?: return
        if (!isSignedIn) return
        for (tab in tabs) if (tab.file == null) capture(engine, tab)
    }

    private fun capture(engine: SyncEngine, tab: Tab) {
        val text = tab.document.text
        val language = tab.language.id.takeIf { tab.languageChosen }
        val before = tab.captured
        if (before != null && before.text === text && before.title == tab.title && before.language == language) return
        // What is too long goes on as an ordinary tab, and the note keeps its last text.
        if (isTooLong(tab)) return detach(tab)
        if (tab.noteId == null && text.isBlank()) return
        val id = tab.noteId ?: tab.id.takeIf { engine.item(SyncedData.NOTE, it) == null } ?: host.newId()
        tab.noteId = id
        tab.captured = Captured(text, tab.title, language)
        val note = Note(tab.title, text.toString(), language, Clock.System.now().toEpochMilliseconds())
        if (!note.sameContentAs(SyncedData.note(engine.item(SyncedData.NOTE, id)?.local))) engine.put(SyncedData.NOTE, id, SyncedData.write(note))
    }

    private fun Rope.isBlank() = length < MAX_BLANK_LENGTH && toString().isBlank()

    /** Writes what [capture] found, and sends it soon. */
    suspend fun save() {
        val engine = engine ?: return
        try {
            engine.save()
        } catch (error: SyncException) {
            host.notify(error.message.orEmpty())
        }
        if (engine.canSync && engine.hasChanges) startSoon()
    }

    /** Brings a tab from the last session up to date. Returns false when its note is gone. */
    fun restore(tab: Tab): Boolean {
        val id = tab.noteId ?: return true
        val item = engine?.item(SyncedData.NOTE, id)
        if (item == null) {
            tab.noteId = null
            return true
        }
        val data = item.local ?: return false
        val note = SyncedData.note(data) ?: return true
        if (note.text != tab.document.text.toString() || note.title != tab.title) host.showNote(tab, note)
        return true
    }

    /** Closes the tab of a note without a question, because the note stays. Returns false for other tabs. */
    suspend fun close(tab: Tab): Boolean {
        val engine = engine ?: return false
        if (!isSignedIn || tab.file != null || isTooLong(tab)) return false
        capture(engine, tab)
        val id = tab.noteId ?: return false
        if (tab.document.text.isBlank()) {
            engine.put(SyncedData.NOTE, id, null)
        } else {
            host.notify("“${tab.title}” stays in File, Synced notes.")
        }
        host.closeTab(tab)
        host.saveSession()
        return true
    }

    /** The tab goes on as a file. What it had until now stays in the account. */
    fun becomesFile(tab: Tab) {
        engine?.let { if (isSignedIn && tab.file == null) capture(it, tab) }
        detach(tab)
    }

    private fun detach(tab: Tab) {
        tab.noteId = null
        tab.captured = null
    }

    // Books

    /** @param book was just saved on this device. */
    suspend fun bookSaved(book: SavedBook) {
        val engine = engine ?: return
        if (!isSignedIn) return
        engine.put(SyncedData.BOOK, book.id, SyncedData.write(book))
        save()
    }

    // Changes from other devices

    private suspend fun apply(updates: List<SyncUpdate>) {
        var added = 0
        for (update in updates) if (update.kind == SyncedData.NOTE) {
            val note = SyncedData.note(update.data)
            val tab = tabs.firstOrNull { it.noteId == update.id }
            when {
                update.isCopy && note != null -> {
                    host.openNote(update.id, note, select = false)
                    host.notify("This note was changed on two devices. Your version is now “${note.title}”.")
                }
                tab != null && note != null -> host.showNote(tab, note)
                tab != null && update.data == null -> {
                    host.closeTab(tab)
                    host.notify("“${tab.title}” was deleted on another device.")
                }
                update.isNew && note != null -> added++
            }
        }
        if (added > 0) host.notify("${if (added == 1) "1 note" else "$added notes"} synced. Open them from File, Synced notes.")
        for (update in updates) if (update.kind == SyncedData.BOOK) applyBook(update)
    }

    private suspend fun applyBook(update: SyncUpdate) {
        val remote = SyncedData.book(update.data) ?: return
        if (reader.adopt(remote, isNew = update.isNew)) return
        val local = storage.loadBook(update.id)
        // A book that was read on both devices before they met.
        val book = if (update.isNew && local != null) SyncedData.merge(null, local, remote) else remote.copy(asPages = local?.asPages)
        storage.saveBook(book)
        engine?.put(SyncedData.BOOK, book.id, SyncedData.write(book))
    }

    // Running

    private fun startSoon() {
        timer?.cancel()
        timer = scope.launch {
            delay(CHANGE_DELAY_MILLIS)
            start()
        }
    }

    private fun start() {
        val engine = engine ?: return
        if (!engine.canSync || running?.isActive == true) return
        timer?.cancel()
        running = scope.launch { lock.withLock { run(engine) } }
    }

    private suspend fun run(engine: SyncEngine) {
        lastTry = Clock.System.now().toEpochMilliseconds()
        show { it.copy(isRunning = true) }
        val problem = try {
            engine.sync({ Clock.System.now().toEpochMilliseconds() }, ::capture, ::apply)
            null
        } catch (error: SyncException) {
            support?.log?.add("Sync failed", error)
            if (error.problem == SyncException.Problem.SignedOut) host.notify(error.message.orEmpty())
            error.message
        } finally {
            show { it.copy(isRunning = false) }
        }
        show { it.copy(problem = problem) }
    }

    /** The app is on screen. */
    fun resumed() {
        if (engine == null) return
        polling?.cancel()
        polling = scope.launch {
            while (true) {
                if (Clock.System.now().toEpochMilliseconds() - lastTry > SHORT_BREAK_MILLIS) start()
                delay(POLL_MILLIS)
            }
        }
    }

    /** The app is out of sight, and may be stopped any time. */
    fun paused() {
        polling?.cancel()
        if (engine?.hasChanges == true) start()
    }

    /** Sends the last changes, unless the connection is too slow for that. */
    suspend fun finish() {
        paused()
        withTimeoutOrNull(FINISH_MILLIS) { running?.join() }
    }

    // Account

    private fun signIn() {
        val support = support ?: return
        val engine = engine ?: return
        if (signingIn?.isActive == true) return
        signingIn = scope.launch {
            show { it.copy(isSigningIn = true, problem = null) }
            var problem: String? = null
            try {
                // Stays on the disk when Android ends the app behind Google's window.
                storage.saveSignInProblem("")
                log("--- Sign-in started ---")
                support.log.addAbout()
                val token = support.google.signIn()
                log(if (token == null) "No account, and no reason" else "Got an account, asking the server")
                if (token == null) {
                    problem = "The sign-in was not finished. Try again."
                } else {
                    lock.withLock {
                        val before = engine.profile?.account
                        capture()
                        val left = engine.signIn(token)
                        if (engine.profile?.account != before) reopen(left)
                    }
                    log("The server accepted the account. Passphrase set before: ${engine.hasPassphrase}")
                    host.saveSession()
                    start()
                }
            } catch (error: CancellationException) {
                support.log.add("The sign-in was cut off, stopped by the user: ${!currentCoroutineContext().isActive}", error)
                // Also what a cancelled call of a library throws, while nobody stopped this sign-in.
                currentCoroutineContext().ensureActive()
                problem = "The sign-in was cut off. $error"
            } catch (error: SyncException) {
                support.log.add("The sign-in failed", error)
                problem = error.message
            } catch (error: Exception) {
                support.log.add("The sign-in failed in a way the app does not know", error)
                problem = "The sign-in did not work. $error"
            } finally {
                show { it.copy(isSigningIn = false, problem = problem) }
            }
            if (problem == null) storage.saveSignInProblem(null) else signInFailed(problem)
        }
    }

    private suspend fun signInFailed(reason: String) {
        state.update { it.copy(dialog = AppDialog.SignInFailed(reason)) }
        storage.saveSignInProblem(reason)
        support?.log?.addRecent()
    }

    private fun log(text: String) {
        support?.log?.add(text)
    }

    private suspend fun unlock(action: suspend SyncEngine.() -> Boolean): Boolean {
        val engine = engine ?: return false
        if (state.value.sync.isUnlocking) return false
        val wasNew = !engine.hasPassphrase
        show { it.copy(isUnlocking = true, problem = null) }
        var problem: String? = null
        try {
            val isRight = lock.withLock { engine.action() }
            log("Passphrase, new: $wasNew, accepted: $isRight")
            if (!isRight) problem = if (wasNew) "Another device just chose a passphrase for this account. Enter that one." else "This is not the passphrase of your account."
        } catch (error: SyncException) {
            support?.log?.add("Passphrase failed", error)
            problem = error.message
        } finally {
            show { it.copy(isUnlocking = false, problem = problem) }
        }
        if (problem == null) start()
        return problem == null
    }

    private suspend fun changePassphrase(passphrase: String) {
        val isDone = unlock {
            changePassphrase(passphrase)
            true
        }
        if (!isDone) return
        state.update { it.copy(dialog = AppDialog.SyncAccount) }
        host.notify("The passphrase was changed. Use the new one on your next device.")
    }

    /** Stops waiting for an account. */
    fun dialogClosed() {
        if (signingIn?.isActive == true) {
            log("The sync window was closed during the sign-in")
            signingIn?.cancel()
            host.notify("The sign-in was stopped.")
            scope.launch { storage.saveSignInProblem(null) }
        }
        state.update { if (it.sync.notes.isEmpty()) it else it.copy(sync = it.sync.copy(notes = emptyList())) }
    }

    private suspend fun signOut() {
        val engine = engine ?: return
        state.update { it.copy(dialog = null) }
        withTimeoutOrNull(FINISH_MILLIS) { lock.withLock { if (engine.canSync) run(engine) } }
        lock.withLock {
            capture()
            reopen(engine.signOut())
        }
        support?.google?.signOut()
        host.saveSession()
        show { it.copy(problem = null) }
        host.notify("Signed out. Open notes stay on this device.")
    }

    private suspend fun deleteAccount() {
        val engine = engine ?: return
        try {
            lock.withLock { engine.deleteAccount() }
        } catch (error: SyncException) {
            return show { it.copy(problem = error.message) }
        }
        state.update { it.copy(dialog = null) }
        tabs.forEach(::detach)
        support?.google?.signOut()
        host.saveSession()
        show { it.copy(problem = null) }
        host.notify("Your account and everything in it was deleted.")
    }

    /** The account is gone from this device. Texts that never reached it open in tabs, so that they are not lost. */
    private fun reopen(left: List<SyncItem>) {
        val open = tabs.mapNotNull { it.noteId }.toSet()
        tabs.forEach(::detach)
        for (item in left) {
            if (item.kind != SyncedData.NOTE || item.id in open) continue
            val note = SyncedData.note(item.local) ?: continue
            host.openNote(item.id, note, select = false)
        }
        tabs.forEach(::detach)
    }

    private companion object {
        const val CHANGE_DELAY_MILLIS = 4_000L
        const val POLL_MILLIS = 2 * 60_000L

        /** Switching windows back and forth is no reason to ask the server each time. */
        const val SHORT_BREAK_MILLIS = 20_000L
        const val FINISH_MILLIS = 5_000L
        const val PREVIEW_LENGTH = 100

        /** In characters. The server decides about shorter ones by their compressed size. */
        const val MAX_NOTE_LENGTH = 3_000_000
        const val MAX_BLANK_LENGTH = 10_000
    }
}
