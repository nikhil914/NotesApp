package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.TextBook
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.translate.TranslationEngine
import dev.nikhil.notepad.translate.TranslationException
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TranslateTest {

    private class Engine(vararg installed: String) : TranslationEngine {
        private val onDevice = (installed.toList() + "en").toMutableSet()
        var isOnline = true
        var language: String? = "en"
        /** Shorter texts do not tell their language. */
        var clearFrom = 0
        /** When set, a translation waits for it. */
        var gate: CompletableDeferred<Unit>? = null
        val translated = ArrayList<String>()

        override val languages = listOf("en", "hi", "fr")
        override val deviceLanguage = "en"
        override val credit = "Credit"
        override val privacyNote = ""
        override val megabytesPerLanguage = 30
        override suspend fun identify(text: String) = language.takeIf { text.length >= clearFrom }
        override suspend fun installed(): Set<String> = onDevice.toSet()
        override suspend fun install(language: String) {
            if (!isOnline) throw TranslationException("No connection.")
            onDevice += language
        }
        override suspend fun remove(language: String) {
            onDevice -= language
        }
        override suspend fun translate(text: String, from: String, to: String): String {
            gate?.await()
            translated += text
            return "$to:$text"
        }
    }

    private object Story : BookFormat, DocumentFiles {
        private const val FILLER = "Some words that fill the page"
        override fun accepts(fileName: String, bytes: ByteArray) = fileName.endsWith(".epub")
        override suspend fun open(fileName: String, bytes: ByteArray): Book =
            TextBook("Story", "Chapter 1\n\n${"$FILLER\n\n".repeat(30)}Chapter 2\n\n${"$FILLER here\n\n".repeat(30)}The end", "en-GB")
        override suspend fun pickToOpen() = listOf(FileRef("story.epub", "story.epub", "story.epub"))
        override suspend fun pickToSave(suggestedName: String): FileRef? = null
        override suspend fun read(file: FileRef) = LoadedFile(ByteArray(1), 1)
        override suspend fun write(file: FileRef, bytes: ByteArray) = SavedFile(file, 2)
        override suspend fun modifiedAt(file: FileRef): Long = 1
    }

    private fun TestScope.store(engine: TranslationEngine?): NotepadStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storage = AppStorage(FakeFileSystem(), "/app".toPath(), dispatcher)
        val store = NotepadStore(storage, Story, this, { "" }, worker = dispatcher, bookFormats = listOf(Story), translator = engine)
        advanceUntilIdle()
        return store
    }

    private fun TestScope.send(store: NotepadStore, vararg intents: AppIntent) = intents.forEach {
        store.dispatch(it)
        advanceUntilIdle()
    }

    private val NotepadStore.translation get() = state.value.translation
    private val NotepadStore.text get() = state.value.currentTab!!.document.text.toString()

    @Test
    fun aDocumentIsTranslatedAfterTheDownloadAndReplacedInOneStep() = runTest {
        val store = store(Engine())
        send(store, AppIntent.InsertText("Milk\n\n- eggs"), TranslateIntent.Document)
        assertEquals(TranslationPhase.NeedsLanguages, store.translation.phase)
        send(store, TranslateIntent.SetTo("hi"))
        assertEquals(TranslationPhase.NeedsDownload(listOf("hi")), store.translation.phase)
        send(store, TranslateIntent.Download)
        assertEquals("hi:Milk\n\n- hi:eggs", store.translation.passage?.result)
        assertEquals("Milk\n\n- eggs", store.text)
        send(store, TranslateIntent.Replace)
        assertNull(store.state.value.dialog)
        assertEquals("hi:Milk\n\n- hi:eggs", store.text)
        send(store, AppIntent.Edit(EditorAction.Undo))
        assertEquals("Milk\n\n- eggs", store.text)
    }

    @Test
    fun onlyTheSelectionIsTranslatedAndTheLastLanguageIsKept() = runTest {
        val store = store(Engine("hi", "fr"))
        send(store, AppIntent.InsertText("one\ntwo"), AppIntent.Edit(EditorAction.SelectLine), TranslateIntent.Document, TranslateIntent.SetTo("fr"))
        assertEquals("two", store.translation.passage?.text)
        send(store, TranslateIntent.Replace)
        assertEquals("one\nfr:two", store.text)
        send(store, TranslateIntent.Text("three"))
        assertEquals("fr:three", store.translation.passage?.result)
        send(store, TranslateIntent.OpenInTab)
        assertEquals("Translation (French)", store.state.value.currentTab?.title)
        assertEquals("fr:three", store.text)
        assertTrue(store.state.value.currentTab!!.isModified)
    }

    @Test
    fun aTextThatChangedInTheMeantimeIsNotReplaced() = runTest {
        val store = store(Engine("hi"))
        send(store, AppIntent.InsertText("one"), TranslateIntent.Document, TranslateIntent.SetTo("hi"), AppIntent.InsertText(" more"), TranslateIntent.Replace)
        assertEquals("one more", store.text)
        assertNotNull(store.state.value.notice)
    }

    @Test
    fun aFailedDownloadIsExplainedAndCanBeRepeated() = runTest {
        val engine = Engine().apply { isOnline = false }
        val store = store(engine)
        send(store, TranslateIntent.Text("one"), TranslateIntent.SetTo("hi"), TranslateIntent.Download)
        assertEquals(TranslationPhase.Failed("No connection."), store.translation.phase)
        engine.isOnline = true
        send(store, TranslateIntent.Retry, TranslateIntent.Download)
        assertEquals("hi:one", store.translation.passage?.result)
    }

    @Test
    fun theTextAroundASingleWordTellsItsLanguage() = runTest {
        val store = store(Engine("hi").apply { clearFrom = 10 })
        send(store, AppIntent.InsertText("some more words\ntrain"), AppIntent.Edit(EditorAction.SelectLine), TranslateIntent.Document)
        assertEquals("train", store.translation.passage?.text)
        assertEquals("en", store.translation.from)
        send(store, AppIntent.CloseDialog, AppIntent.OpenFiles, TranslateIntent.Text("words"))
        assertEquals("en", store.translation.from)
        send(store, AppIntent.CloseDialog, ReaderIntent.CloseBook)
    }

    @Test
    fun anUnknownLanguageHasToBeChosen() = runTest {
        val store = store(Engine("hi").apply { language = null })
        send(store, TranslateIntent.Text("one"))
        assertEquals(TranslationPhase.NeedsLanguages, store.translation.phase)
        send(store, TranslateIntent.SetFrom("hi"))
        assertEquals("en:one", store.translation.passage?.result)
    }

    @Test
    fun aBookIsTranslatedFromThePlaceOfTheReaderOnAndFollowsTheChapter() = runTest {
        val engine = Engine("hi")
        val store = store(engine)
        send(store, AppIntent.OpenFiles, TranslateIntent.Book, TranslateIntent.SetTo("hi"))
        assertEquals("en", store.translation.from)
        assertEquals(TranslationPhase.Ready, store.translation.phase)
        val chapter = store.state.value.reader!!.chapter
        engine.gate = CompletableDeferred()
        send(store, ReaderIntent.Moved(chapter.starts[10], isAtEnd = false), TranslateIntent.StartBook)
        assertNull(store.state.value.dialog)
        assertFalse(assertNotNull(store.translation.page).isComplete)
        engine.gate!!.complete(Unit)
        advanceUntilIdle()
        val page = assertNotNull(store.translation.page)
        assertTrue(page.isComplete)
        assertEquals(chapter.blocks.size, page.blocks.size)
        assertEquals(chapter.blocks[10].text, engine.translated.first())

        send(store, ReaderIntent.TurnChapter(1))
        val next = assertNotNull(store.translation.page)
        assertTrue(next.chapter === store.state.value.reader?.chapter && next.isComplete)
        send(store, ReaderIntent.CloseBook)
        assertNull(store.translation.page)
    }

    @Test
    fun theOriginalComesBack() = runTest {
        val store = store(Engine("hi"))
        send(store, AppIntent.OpenFiles, TranslateIntent.Book, TranslateIntent.SetTo("hi"), TranslateIntent.StartBook, TranslateIntent.Book, TranslateIntent.StopBook)
        assertNull(store.translation.page)
        send(store, ReaderIntent.CloseBook)
    }

    @Test
    fun withoutAnEngineNothingIsOffered() = runTest {
        val store = store(null)
        assertFalse(store.translation.isAvailable)
        send(store, TranslateIntent.Text("one"))
        assertNull(store.state.value.dialog)
    }
}
