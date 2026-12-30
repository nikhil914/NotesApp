package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookBookmark
import dev.nikhil.notepad.data.BookEdit
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.TextBook
import dev.nikhil.notepad.sync.GoogleSignIn
import dev.nikhil.notepad.sync.SyncConnection
import dev.nikhil.notepad.sync.SyncCrypto
import dev.nikhil.notepad.sync.SyncException
import dev.nikhil.notepad.sync.SyncLog
import dev.nikhil.notepad.sync.SyncReply
import dev.nikhil.notepad.sync.SyncStorage
import dev.nikhil.notepad.text.EditorAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two devices and a server that follows the rules of the real one. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncTest {

    private class Stored(val version: Long, val data: String?)

    private class FakeServer {
        val accounts = HashMap<String, HashMap<Pair<String, String>, Stored>>()
        val sessions = HashMap<String, String>()
        val keys = HashMap<String, String>()
        val bodies = ArrayList<String>()
        var requests = 0
        var maxLength = Int.MAX_VALUE
        private var count = 0L

        fun stored(account: String, kind: String) = accounts[account].orEmpty().filter { it.key.first == kind && it.value.data != null }

        fun answer(method: String, path: String, token: String?, body: String?): SyncReply {
            requests++
            body?.let(bodies::add)
            if (method == "POST" && path == "/v1/sessions") {
                val user = Json.parseToJsonElement(body!!).jsonObject.getValue("idToken").jsonPrimitive.content
                val session = "session ${++count}"
                sessions[session] = user
                accounts.getOrPut(user) { HashMap() }
                return SyncReply(200, buildJsonObject {
                    put("token", session)
                    put("account", user)
                    put("key", keys[user]?.let(::JsonPrimitive) ?: JsonNull)
                }.toString())
            }
            val user = sessions[token] ?: return SyncReply(401, """{"error":"signed_out"}""")
            if (method == "DELETE") {
                if (path == "/v1/account") {
                    accounts.remove(user)
                    keys.remove(user)
                    sessions.entries.removeAll { it.value == user }
                } else {
                    sessions.remove(token)
                }
                return SyncReply(200, "{}")
            }
            if (path == "/v1/key") {
                val request = Json.parseToJsonElement(body!!).jsonObject
                if (keys[user] == request.getValue("old").jsonPrimitive.contentOrNull) keys[user] = request.getValue("key").jsonPrimitive.content
                return SyncReply(200, buildJsonObject { put("key", keys[user]) }.toString())
            }
            return SyncReply(200, sync(accounts.getValue(user), Json.parseToJsonElement(body!!).jsonObject).toString())
        }

        private fun sync(items: HashMap<Pair<String, String>, Stored>, request: kotlinx.serialization.json.JsonObject) = buildJsonObject {
            val cursor = request.getValue("cursor").jsonPrimitive.long
            val own = HashSet<Long>()
            putJsonArray("results") {
                for (change in request.getValue("changes").jsonArray.map { it.jsonObject }) {
                    val key = change.getValue("kind").jsonPrimitive.content to change.getValue("id").jsonPrimitive.content
                    val data = change.getValue("data").jsonPrimitive.contentOrNull
                    val status = when {
                        (items[key]?.version ?: 0) != change.getValue("base").jsonPrimitive.long -> "conflict"
                        (data?.length ?: 0) > maxLength -> "too_large"
                        else -> "saved"
                    }
                    addJsonObject {
                        put("kind", key.first)
                        put("id", key.second)
                        put("status", status)
                        if (status == "saved") {
                            items[key] = Stored(++count, data)
                            own += count
                            put("version", count)
                        }
                    }
                }
            }
            val news = items.filter { it.value.version > cursor }.entries.sortedBy { it.value.version }
            val page = news.take(PAGE)
            putJsonArray("items") {
                for ((key, item) in page) if (item.version !in own) addJsonObject {
                    put("kind", key.first)
                    put("id", key.second)
                    put("version", item.version)
                    put("data", item.data?.let(::JsonPrimitive) ?: JsonNull)
                }
            }
            put("cursor", page.lastOrNull()?.value?.version ?: cursor)
            put("more", news.size > PAGE)
        }

        private companion object {
            const val PAGE = 10
        }
    }

    private class Device(val server: FakeServer) : SyncConnection, GoogleSignIn, DocumentFiles {
        val disk = FakeFileSystem()
        val log by lazy { SyncLog(disk, "/private/log.txt".toPath()) }
        var user: String? = "ann"
        var isOnline = true
        var isStuck = false
        var failure: Exception? = null
        var losesAnswers = false
        var toSave: String? = null
        var beforeAnswer: () -> Unit = {}

        override suspend fun call(method: String, url: String, token: String?, json: String?): SyncReply {
            if (!isOnline) throw SyncException(SyncException.Problem.Unreachable, "No connection to the sync server.")
            val reply = server.answer(method, url.removePrefix("https://sync.test"), token, json)
            beforeAnswer()
            if (losesAnswers) throw SyncException(SyncException.Problem.Unreachable, "No connection to the sync server.")
            return reply
        }

        override fun compress(text: String) = text.encodeToByteArray()
        override fun expand(bytes: ByteArray) = bytes.decodeToString()
        override suspend fun signIn(): String? {
            failure?.let { throw it }
            return if (isStuck) awaitCancellation() else user
        }

        override suspend fun signOut() = Unit

        override suspend fun pickToOpen() = listOf(FileRef("moby.book", "moby.book", "moby.book"))
        override suspend fun pickToSave(suggestedName: String) = toSave?.let { FileRef(it, it, it) }
        override suspend fun read(file: FileRef) = LoadedFile(BOOK.encodeToByteArray(), 1)
        override suspend fun write(file: FileRef, bytes: ByteArray) = SavedFile(file, 2)
        override suspend fun modifiedAt(file: FileRef) = 1L
    }

    /** Stands in for the real one of each platform, which has its own tests. Not safe at all. */
    private object FakeCrypto : SyncCrypto {
        override fun random(size: Int) = Random.nextBytes(size)
        override fun normalize(text: String) = text
        override suspend fun stretch(passphrase: ByteArray, salt: ByteArray, rounds: Int) = (passphrase + salt).toByteString().sha256().toByteArray()

        private fun mix(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
            val pad = (key + nonce).toByteString().sha256()
            return ByteArray(data.size) { (data[it].toInt() xor pad[it % pad.size].toInt()).toByte() }
        }

        private fun tag(key: ByteArray, data: ByteArray, context: ByteArray) = (key + data + context).toByteString().sha256().toByteArray()

        override fun seal(key: ByteArray, nonce: ByteArray, data: ByteArray, context: ByteArray) = tag(key, data, context) + mix(key, nonce, data)

        override fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray? {
            val data = mix(key, nonce, sealed.copyOfRange(32, sealed.size))
            return data.takeIf { tag(key, it, context).contentEquals(sealed.copyOf(32)) }
        }
    }

    private object Books : BookFormat {
        override fun accepts(fileName: String, bytes: ByteArray) = fileName.endsWith(".book")
        override suspend fun open(fileName: String, bytes: ByteArray): Book = TextBook("Moby", bytes.decodeToString())
        override suspend fun lastOpened(): ByteArray? = null
    }

    private val server = FakeServer()
    private val phone = Device(server)
    private val laptop = Device(server)

    private fun TestScope.start(device: Device): NotepadStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val support = SyncSupport("https://sync.test/", device, FakeCrypto, device, SyncStorage(device.disk, "/private/sync".toPath(), dispatcher), device.log)
        val store = NotepadStore(
            AppStorage(device.disk, "/app".toPath(), dispatcher), device, this, { "NOW" }, worker = dispatcher, bookFormats = listOf(Books), sync = support,
        )
        advanceUntilIdle()
        return store
    }

    private fun TestScope.send(store: NotepadStore, vararg intents: AppIntent) = intents.forEach {
        store.dispatch(it)
        advanceUntilIdle()
    }

    /** Writes in front of the text that is there. */
    private fun TestScope.type(store: NotepadStore, text: String) {
        store.state.value.currentTab!!.document.setCaret(0)
        send(store, AppIntent.InsertText(text))
    }

    private fun TestScope.signIn(store: NotepadStore) = send(store, SyncIntent.SignIn, SyncIntent.SetPassphrase(PASSPHRASE))

    /** Both directions, as after some minutes with both devices on. */
    private fun TestScope.sync(vararg stores: NotepadStore) = repeat(2) { stores.forEach { send(it, SyncIntent.SyncNow) } }

    private fun TestScope.notes(store: NotepadStore): List<SyncedNote> {
        send(store, SyncIntent.ShowNotes)
        return store.state.value.sync.notes.also { send(store, AppIntent.CloseDialog) }
    }

    private fun TestScope.openFirst(store: NotepadStore) = send(store, SyncIntent.OpenNote(notes(store).first().id))

    private val NotepadStore.texts get() = state.value.tabs.filterNot { it.isBlank }.map { it.document.text.toString() }
    private val NotepadStore.text get() = state.value.currentTab!!.document.text.toString()
    private val NotepadStore.sync get() = state.value.sync

    @Test
    fun aNoteReachesTheOtherDeviceAndComesBackChanged() = runTest {
        val a = start(phone)
        type(a, "milk")
        signIn(a)
        assertTrue(a.sync.isSignedIn)
        val b = start(laptop)
        signIn(b)
        assertEquals("1 note synced. Open them from File, Synced notes.", b.state.value.notice?.text)
        assertEquals(emptyList(), b.texts)
        openFirst(b)
        type(b, "eggs ")
        assertEquals("eggs milk", b.text)
        sync(a)
        assertEquals(listOf("eggs milk"), a.texts)
        assertEquals(1, server.stored("ann", "note").size)
        // The change of the other device can be undone.
        send(a, AppIntent.Edit(EditorAction.Undo))
        assertEquals("milk", a.text)
    }

    @Test
    fun nothingLeavesTheDeviceBeforeSignIn() = runTest {
        val a = start(phone)
        type(a, "secret")
        a.persist()
        advanceUntilIdle()
        assertEquals(0, server.requests)
        assertFalse(a.sync.isSignedIn)
    }

    @Test
    fun changesOnBothDevicesKeepBothTexts() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        val b = start(laptop)
        signIn(b)
        openFirst(b)
        phone.isOnline = false
        type(a, "phone ")
        type(b, "laptop ")
        phone.isOnline = true
        sync(a, b)
        assertEquals(listOf("laptop one", "phone one"), a.texts)
        assertEquals(setOf("laptop one", "phone one"), notes(b).map { it.preview }.toSet())
        assertEquals(setOf("Untitled", "Untitled (copy)"), notes(b).map { it.title }.toSet())
        val requests = server.requests
        sync(a, b)
        assertEquals(requests + 4, server.requests)
    }

    @Test
    fun aLostAnswerDoesNotMakeACopy() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        phone.losesAnswers = true
        type(a, "two ")
        assertEquals("No connection to the sync server.", a.sync.problem)
        phone.losesAnswers = false
        // The app was stopped and the user went on writing before the next try.
        val again = start(phone)
        type(again, "three ")
        sync(again)
        assertEquals(1, again.texts.size)
        assertEquals(1, notes(again).size)
        assertEquals(again.text, notes(again).single().preview)
        assertNull(again.sync.problem)
    }

    @Test
    fun textTypedWhileARequestRunsIsKept() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        val b = start(laptop)
        signIn(b)
        openFirst(b)
        type(b, "laptop ")
        phone.beforeAnswer = {
            phone.beforeAnswer = {}
            a.state.value.currentTab!!.document.replace(0, 0, "typing ")
        }
        sync(a, b)
        assertEquals(setOf("laptop one", "typing one"), a.texts.toSet())
        assertEquals(setOf("laptop one", "typing one"), notes(b).map { it.preview }.toSet())
    }

    @Test
    fun closedNotesStayAndEmptyOnesGo() = runTest {
        val a = start(phone)
        type(a, "keep")
        signIn(a)
        send(a, AppIntent.CloseTab(a.state.value.activeTabId!!))
        assertNull(a.state.value.dialog)
        assertEquals(emptyList(), a.texts)
        assertEquals(listOf("keep"), notes(a).map { it.preview })
        openFirst(a)
        send(a, AppIntent.Edit(EditorAction.SelectAll), AppIntent.Edit(EditorAction.DeleteLeft))
        send(a, AppIntent.CloseTab(a.state.value.activeTabId!!))
        sync(a)
        assertEquals(emptyList(), notes(a))
        assertEquals(0, server.stored("ann", "note").size)
    }

    @Test
    fun aDeletedNoteClosesOnTheOtherDeviceUnlessItChangedThere() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        val b = start(laptop)
        signIn(b)
        openFirst(b)
        send(a, SyncIntent.DeleteNote(notes(a).single().id))
        sync(a, b)
        assertEquals(emptyList(), b.texts)
        assertEquals("“Untitled” was deleted on another device.", b.state.value.notice?.text)

        type(b, "two")
        sync(b, a)
        laptop.isOnline = false
        type(b, "more ")
        send(a, SyncIntent.DeleteNote(notes(a).single().id))
        laptop.isOnline = true
        sync(b, a)
        assertEquals(listOf("more two"), notes(a).map { it.preview })
        assertEquals(listOf("more two"), b.texts)
    }

    @Test
    fun aSavedNoteBecomesAFileAndTheNoteStays() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        phone.toSave = "one.txt"
        send(a, AppIntent.Save)
        type(a, "only in the file ")
        sync(a)
        assertEquals(listOf("one"), notes(a).map { it.preview })
        send(a, SyncIntent.CopyToNotes)
        sync(a)
        assertEquals(2, notes(a).size)
        assertNull(a.state.value.currentTab?.file)
    }

    @Test
    fun aChangeThatArrivedBeforeACrashIsInTheTabAfterwards() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        val session = phone.disk.read("/app/session.json".toPath()) { readUtf8() }
        val b = start(laptop)
        signIn(b)
        openFirst(b)
        type(b, "new ")
        val backups = phone.disk.list("/app/backups".toPath()).associateWith { phone.disk.read(it) { readUtf8() } }
        sync(a)
        // As if the app had stopped before it saved its tabs.
        phone.disk.write("/app/session.json".toPath()) { writeUtf8(session) }
        backups.forEach { (path, text) -> phone.disk.write(path) { writeUtf8(text) } }
        val again = start(phone)
        assertEquals(listOf("new one"), again.texts)
        sync(again)
        assertEquals(1, notes(again).size)
    }

    @Test
    fun signingOutKeepsOpenAndUnsentNotes() = runTest {
        val a = start(phone)
        type(a, "open")
        signIn(a)
        send(a, AppIntent.NewTab)
        type(a, "closed and sent")
        send(a, AppIntent.CloseTab(a.state.value.activeTabId!!))
        phone.isOnline = false
        send(a, AppIntent.NewTab)
        type(a, "closed and not sent")
        send(a, AppIntent.CloseTab(a.state.value.activeTabId!!))
        send(a, SyncIntent.SignOut)
        assertFalse(a.sync.isSignedIn)
        assertEquals(listOf("open", "closed and not sent"), a.texts)
        assertFalse(phone.disk.exists("/private/sync".toPath()))
        assertEquals(listOf("open", "closed and not sent"), start(phone).texts)
        assertEquals(2, server.stored("ann", "note").size)
    }

    @Test
    fun anEndedSessionKeepsEverythingUntilTheNextSignIn() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        server.sessions.clear()
        type(a, "two ")
        assertTrue(a.sync.needsSignIn)
        assertTrue(a.sync.isSignedIn)
        val again = start(phone)
        assertTrue(again.sync.needsSignIn)
        signIn(again)
        assertFalse(again.sync.needsSignIn)
        assertEquals(1, server.stored("ann", "note").size)
        assertEquals(listOf("two one"), again.texts)
    }

    @Test
    fun anotherAccountDoesNotGetClosedNotesOfTheFirst() = runTest {
        val a = start(phone)
        type(a, "ann's closed note")
        signIn(a)
        send(a, AppIntent.CloseTab(a.state.value.activeTabId!!))
        server.sessions.clear()
        sync(a)
        phone.user = "bob"
        signIn(a)
        sync(a)
        assertEquals(emptyList(), notes(a))
        assertEquals(0, server.stored("bob", "note").size)
        assertEquals(1, server.stored("ann", "note").size)
    }

    @Test
    fun deletingTheAccountEmptiesTheServer() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        send(a, SyncIntent.DeleteAccount)
        assertEquals(emptySet(), server.accounts.keys.toSet())
        assertFalse(a.sync.isSignedIn)
        assertEquals(listOf("one"), a.texts)
    }

    @Test
    fun aCancelledSignInChangesNothing() = runTest {
        val a = start(phone)
        phone.user = null
        send(a, SyncIntent.SignIn)
        assertFalse(a.sync.isSignedIn)
        assertFalse(a.sync.isSigningIn)
        assertEquals("The sign-in was not finished. Try again.", a.sync.problem)
        assertEquals(AppDialog.SignInFailed("The sign-in was not finished. Try again."), a.state.value.dialog)
        assertEquals(a.state.value.dialog, start(phone).state.value.dialog)
        phone.user = "ann"
        send(a, SyncIntent.SignIn)
        assertTrue(a.sync.isSignedIn)
        assertNull(a.sync.problem)
        assertNull(start(phone).state.value.dialog)
    }

    @Test
    fun aSignInThatTheEndOfTheAppCutOffIsExplained() = runTest {
        phone.isStuck = true
        val ended = start(phone)
        send(ended, SyncIntent.SignIn)
        val a = start(phone)
        assertTrue(a.state.value.dialog is AppDialog.SignInFailed)
        send(a, SyncIntent.SignInFailureRead)
        assertEquals(AppDialog.SyncAccount, a.state.value.dialog)
        assertNull(start(phone).state.value.dialog)
        send(ended, AppIntent.CloseDialog)
    }

    @Test
    fun aSignInTheLibraryCancelsIsExplained() = runTest {
        phone.failure = CancellationException("gone")
        val a = start(phone)
        send(a, SyncIntent.SignIn)
        assertTrue(a.state.value.dialog is AppDialog.SignInFailed)
        phone.failure = IllegalStateException("broken")
        send(a, SyncIntent.SignIn)
        assertTrue("broken" in assertNotNull(a.sync.problem))
    }

    @Test
    fun theLogTellsEveryStepButNoSecrets() = runTest {
        val a = start(phone)
        type(a, "my private words")
        phone.failure = IllegalStateException("for ann@example.com with eyJhbGci.eyJzdWIi.c2ln")
        send(a, SyncIntent.SignIn)
        phone.failure = null
        signIn(a)
        send(a, SyncIntent.ShowLog)
        val log = (a.state.value.dialog as AppDialog.SyncLog).text
        for (step in listOf("Sign-in started", "IllegalStateException: for <email> with <token>", "v1/sessions", "Passphrase, new: true, accepted: true", "v1/sync")) {
            assertTrue(step in log, "$step is missing in $log")
        }
        for (secret in listOf("example.com", "eyJ", PASSPHRASE, "private words")) assertFalse(secret in log, secret)
        send(a, SyncIntent.LogToNote)
        assertTrue(a.state.value.currentTab!!.document.text.toString().contains("Sign-in started"))
    }

    @Test
    fun refusedNotesStayOnTheDeviceWithoutEndlessTries() = runTest {
        server.maxLength = 500
        val a = start(phone)
        type(a, "x".repeat(1_000))
        signIn(a)
        assertEquals(1, a.sync.refused)
        assertTrue(server.requests < 5)
        assertEquals(0, server.stored("ann", "note").size)
        send(a, AppIntent.Edit(EditorAction.SelectAll), AppIntent.InsertText("short"))
        assertEquals(0, a.sync.refused)
        assertEquals(1, server.stored("ann", "note").size)
    }

    @Test
    fun aNoteThatGrowsTooLongIsNotCutBack() = runTest {
        val a = start(phone)
        type(a, "short")
        signIn(a)
        type(a, "x".repeat(3_000_001))
        sync(a)
        assertEquals(1, a.sync.refused)
        assertEquals(3_000_006, start(phone).text.length)
        assertEquals(listOf("short"), notes(a).map { it.preview })
    }

    @Test
    fun manyNotesComeInPages() = runTest {
        val a = start(phone)
        signIn(a)
        repeat(60) {
            send(a, AppIntent.NewTab)
            type(a, "note $it")
        }
        val b = start(laptop)
        signIn(b)
        assertEquals((0 until 60).map { "note $it" }.toSet(), notes(b).map { it.preview }.toSet())
    }

    @Test
    fun aBookGoesOnWhereTheOtherDeviceStopped() = runTest {
        val a = start(phone)
        signIn(a)
        send(a, AppIntent.OpenFiles, ReaderIntent.GoTo(BookPlace(0, 30)), ReaderIntent.ToggleBookmark)
        send(a, ReaderIntent.CloseBook)
        sync(a)
        val b = start(laptop)
        signIn(b)
        send(b, AppIntent.OpenFiles)
        val reader = assertNotNull(b.state.value.reader)
        assertEquals(30, reader.offset)
        assertEquals(1, reader.bookmarks.size)

        // Now with the book open on this side.
        send(a, AppIntent.OpenFiles, ReaderIntent.GoTo(BookPlace(0, 60)), ReaderIntent.SaveParagraph(0, "Call me Ann."))
        sync(a, b)
        val moved = b.state.value.reader!!
        assertEquals("Call me Ann.", moved.chapter.blocks.first().text)
        assertEquals(a.state.value.reader!!.offset, moved.offset)
        assertTrue(moved.jump > reader.jump)
    }

    @Test
    fun booksReadOnBothDevicesBeforeSignInAreMerged() = runTest {
        val a = start(phone)
        val b = start(laptop)
        send(a, AppIntent.OpenFiles, ReaderIntent.GoTo(BookPlace(0, 60)), ReaderIntent.ToggleBookmark)
        send(b, AppIntent.OpenFiles, ReaderIntent.GoTo(BookPlace(0, 5)), ReaderIntent.ToggleBookmark)
        signIn(a)
        send(a, ReaderIntent.CloseBook)
        sync(a)
        signIn(b)
        sync(b, a)
        assertEquals(60, b.state.value.reader!!.offset)
        assertEquals(2, b.state.value.reader!!.bookmarks.size)
        send(a, AppIntent.OpenFiles)
        assertEquals(2, a.state.value.reader!!.bookmarks.size)
    }

    @Test
    fun theServerSeesNoTextTitleOrBook() = runTest {
        val a = start(phone)
        type(a, "my secret diary")
        signIn(a)
        send(a, AppIntent.OpenFiles)
        val bookId = a.state.value.reader!!.id
        send(a, ReaderIntent.CloseBook)
        sync(a)
        assertEquals(1, server.stored("ann", "note").size)
        assertEquals(1, server.stored("ann", "book").size)
        val noteId = a.state.value.tabs.first().noteId!!
        for (secret in listOf("secret", "Untitled", "Moby", bookId, noteId, PASSPHRASE)) {
            assertTrue(server.bodies.none { secret in it || Base64.encode(secret.encodeToByteArray()).trimEnd('=').dropLast(1) in it }, secret)
        }
        val item = server.stored("ann", "note").values.single().data!!
        assertFalse("secret" in Base64.decode(item).decodeToString())
    }

    @Test
    fun nothingIsSentBeforeThePassphraseIsRight() = runTest {
        val a = start(phone)
        type(a, "one")
        send(a, SyncIntent.SignIn)
        assertEquals(PassphraseNeed.Choose, a.sync.passphrase)
        send(a, SyncIntent.SyncNow)
        assertEquals(0, server.stored("ann", "note").size)
        send(a, SyncIntent.SetPassphrase(PASSPHRASE))
        assertNull(a.sync.passphrase)
        assertEquals(1, server.stored("ann", "note").size)

        val b = start(laptop)
        type(b, "two")
        send(b, SyncIntent.SignIn)
        assertEquals(PassphraseNeed.Enter, b.sync.passphrase)
        send(b, SyncIntent.SetPassphrase("a wrong passphrase"))
        assertEquals("This is not the passphrase of your account.", b.sync.problem)
        assertEquals(1, server.stored("ann", "note").size)
        // The question comes back after a restart.
        val again = start(laptop)
        assertEquals(PassphraseNeed.Enter, again.sync.passphrase)
        send(again, SyncIntent.SetPassphrase(PASSPHRASE))
        assertEquals(setOf("one", "two"), notes(again).map { it.preview }.toSet())
        // But not once it was right.
        assertNull(start(laptop).sync.passphrase)
    }

    @Test
    fun twoNewDevicesAtOnceAgreeOnOnePassphrase() = runTest {
        val a = start(phone)
        val b = start(laptop)
        send(a, SyncIntent.SignIn)
        send(b, SyncIntent.SignIn)
        assertEquals(PassphraseNeed.Choose, b.sync.passphrase)
        send(a, SyncIntent.SetPassphrase(PASSPHRASE))
        send(b, SyncIntent.SetPassphrase("something else entirely"))
        assertEquals(PassphraseNeed.Enter, b.sync.passphrase)
        send(b, SyncIntent.SetPassphrase(PASSPHRASE))
        assertNull(b.sync.passphrase)
    }

    @Test
    fun aDeviceThatSyncsCanChangeAForgottenPassphrase() = runTest {
        val a = start(phone)
        type(a, "one")
        signIn(a)
        val b = start(laptop)
        signIn(b)
        send(a, SyncIntent.ChangePassphrase("first new passphrase"))
        // This one does not know about the first change yet.
        send(b, SyncIntent.ChangePassphrase("second new passphrase"))
        type(a, "still ")
        sync(a, b)
        assertEquals(listOf("still one"), notes(b).map { it.preview })
        val c = start(Device(server))
        send(c, SyncIntent.SignIn, SyncIntent.SetPassphrase(PASSPHRASE))
        assertEquals(PassphraseNeed.Enter, c.sync.passphrase)
        send(c, SyncIntent.SetPassphrase("second new passphrase"))
        assertEquals(listOf("still one"), notes(c).map { it.preview })
    }

    @Test
    fun bookChangesOfBothSidesComeTogether() {
        fun mark(offset: Int) = BookBookmark(BookPlace(0, offset))
        val base = SavedBook("b", place = BookPlace(1, 0), bookmarks = listOf(mark(1), mark(2)))
        val local = base.copy(place = BookPlace(1, 5), bookmarks = listOf(mark(2), mark(3)), edits = listOf(BookEdit(0, 1, "a", "local")))
        val remote = base.copy(place = BookPlace(2, 0), bookmarks = listOf(mark(1), mark(2), mark(4)), edits = listOf(BookEdit(0, 1, "a", "remote")))
        val merged = SyncedData.merge(base, local, remote)
        assertEquals(BookPlace(2, 0), merged.place)
        assertEquals(listOf(mark(2), mark(3), mark(4)), merged.bookmarks)
        assertEquals(listOf("local"), merged.edits.map { it.text })
        // Going back in a book counts when only one side moved.
        assertEquals(BookPlace(0, 0), SyncedData.merge(base, base, base.copy(place = BookPlace(0, 0))).place)
    }

    private companion object {
        const val PASSPHRASE = "four words are enough"
        val BOOK = (1..10).joinToString("\n\n") { "Paragraph $it of the whale story." }
    }
}
