package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.reader.EpubFormat
import dev.nikhil.notepad.reader.WebBooks
import dev.nikhil.notepad.reader.WebException
import dev.nikhil.notepad.reader.WebReply
import dev.nikhil.notepad.reader.WebSource
import dev.nikhil.notepad.reader.WorkFolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WebPageTest {

    private val disk = FakeFileSystem()

    private inner class DiskFiles : DocumentFiles {
        override suspend fun pickToOpen() = emptyList<FileRef>()
        override suspend fun pickToSave(suggestedName: String): FileRef? = null
        override suspend fun read(file: FileRef) = LoadedFile(disk.read(file.token.toPath()) { readByteArray() }, 1)
        override suspend fun write(file: FileRef, bytes: ByteArray) = SavedFile(file, 1)
        override suspend fun modifiedAt(file: FileRef): Long = 1
    }

    private class Site : WebSource {
        val asked = ArrayList<String>()
        var words = "one"
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun load(address: String, limit: Long): WebReply {
            asked += address
            gate?.await()
            if ("gone" in address) throw WebException("No page here.")
            val text = "<p>" + "The boat went out, as it did every day, and nobody asked why. ".repeat(12) + "</p>"
            return WebReply(address, "text/html", null, "<html><title>Boats $words</title><body>$text$text<p>$words</p></body></html>".encodeToByteArray())
        }
    }

    private val site = Site()

    private fun TestScope.store(): NotepadStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val formats = listOf(EpubFormat(disk, WorkFolder(disk, "/app/open".toPath()), dispatcher))
        val store = NotepadStore(
            AppStorage(disk, "/app".toPath(), dispatcher), DiskFiles(), this, { "NOW" }, worker = dispatcher, bookFormats = formats,
            web = WebBooks(site, disk, "/app/web".toPath(), formats, dispatcher),
        )
        advanceUntilIdle()
        return store
    }

    private fun TestScope.send(store: NotepadStore, vararg intents: AppIntent) = intents.forEach {
        store.dispatch(it)
        advanceUntilIdle()
    }

    @Test
    fun aPageOpensAsABookAndComesBackWithoutAConnection() = runTest {
        val first = store()
        send(first, AppIntent.OpenWebPage("example.com/boats"))
        val reader = assertNotNull(first.state.value.reader)
        assertEquals("Boats one", reader.book.title)
        assertNull(first.state.value.dialog)
        assertEquals("https://example.com/boats", first.state.value.recentFiles.single().file.location)
        first.persist()
        site.asked.clear()
        assertEquals("Boats one", store().state.value.reader?.book?.title)
        assertTrue(site.asked.isEmpty())
    }

    @Test
    fun aPageThatChangedKeepsItsPlaceAndBookmarks() = runTest {
        val store = store()
        send(store, AppIntent.OpenWebPage("example.com/boats"), ReaderIntent.Moved(30, isAtEnd = false), ReaderIntent.ToggleBookmark, ReaderIntent.CloseBook)
        site.words = "two"
        send(store, AppIntent.OpenWebPage("https://example.com/boats?utm_source=mail"))
        val reader = assertNotNull(store.state.value.reader)
        assertEquals("Boats two", reader.book.title)
        assertEquals(30 to 1, reader.offset to reader.bookmarks.size)
        assertEquals(1, store.state.value.recentFiles.size)
        assertEquals(1, disk.list("/app/web".toPath()).size)
    }

    @Test
    fun aFailureStaysInTheDialogUntilTheNextTry() = runTest {
        val store = store()
        send(store, AppIntent.OpenWebPage("not an address"))
        assertNotNull(assertIs<AppDialog.OpenWebPage>(store.state.value.dialog).error)
        assertTrue(site.asked.isEmpty())
        send(store, AppIntent.OpenWebPage("example.com/gone"))
        assertEquals(AppDialog.OpenWebPage("example.com/gone", isLoading = false, error = "No page here."), store.state.value.dialog)
        send(store, AppIntent.OpenWebPage("example.com/boats"))
        assertNotNull(store.state.value.reader)
    }

    @Test
    fun closingTheDialogStopsThePage() = runTest {
        val store = store()
        site.gate = CompletableDeferred()
        send(store, AppIntent.OpenWebPage("example.com/boats"))
        assertEquals(true, assertIs<AppDialog.OpenWebPage>(store.state.value.dialog).isLoading)
        send(store, AppIntent.CloseDialog)
        site.gate?.complete(Unit)
        advanceUntilIdle()
        assertNull(store.state.value.dialog)
        assertNull(store.state.value.reader)
    }

    @Test
    fun sharedLinksOpenAsBooksAndOtherTextInATab() = runTest {
        val store = store()
        send(store, AppIntent.OpenSharedText("Boats - https://example.com/boats"))
        assertNotNull(store.state.value.reader)
        send(store, AppIntent.OpenSharedText("Milk, eggs"))
        assertNull(store.state.value.reader)
        assertEquals("Milk, eggs", store.state.value.currentTab?.document?.text.toString())
        assertEquals(1, store.state.value.tabs.size)
    }
}
