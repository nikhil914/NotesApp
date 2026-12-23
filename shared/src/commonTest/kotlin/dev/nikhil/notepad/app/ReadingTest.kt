package dev.nikhil.notepad.app

import dev.nikhil.notepad.app.ui.backIntent
import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.narrator.PlaybackStatus
import dev.nikhil.notepad.narrator.SpeechProvider
import dev.nikhil.notepad.narrator.SpeechRequest
import dev.nikhil.notepad.narrator.Voice
import dev.nikhil.notepad.narrator.VoiceGroup
import dev.nikhil.notepad.narrator.VoicePack
import dev.nikhil.notepad.narrator.VoicePackState
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.Chapter
import dev.nikhil.notepad.reader.ChapterInfo
import dev.nikhil.notepad.reader.OriginalPage
import dev.nikhil.notepad.reader.TextBook
import dev.nikhil.notepad.text.EditorAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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

/** Books and reading aloud, as the store connects them. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingTest {

    private class OneFile(private val name: String, private val text: String) : DocumentFiles {
        override suspend fun pickToOpen() = listOf(FileRef(name, name, name))
        override suspend fun pickToSave(suggestedName: String): FileRef? = null
        var isReadable = true
        override suspend fun read(file: FileRef) =
            if (isReadable) LoadedFile(text.encodeToByteArray(), 1) else throw FileAccessException("Could not open $name.")
        override suspend fun write(file: FileRef, bytes: ByteArray) = SavedFile(file, 2)
        override suspend fun modifiedAt(file: FileRef): Long = 1
    }

    private class FakeFormat : BookFormat {
        private var copy: ByteArray? = null
        override suspend fun lastOpened() = copy
        override fun accepts(fileName: String, bytes: ByteArray) = fileName.endsWith(".epub")
        override suspend fun open(fileName: String, bytes: ByteArray): Book {
            copy = bytes
            return TextBook("Story", bytes.decodeToString(), "en")
        }
    }

    /** Finishes a sentence only when the test says so. */
    private class Speaker(override val group: VoiceGroup, private val pack: VoicePack? = null) : SpeechProvider {
        override val id = group.name
        val spoken = ArrayList<String>()
        private var sentence = CompletableDeferred<Unit>()
        override suspend fun voices() =
            if (pack == null || pack.state.value == VoicePackState.Ready) listOf(Voice("v1", "One"), Voice("v2", "Two")) else emptyList()
        override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) {
            spoken += request.text
            sentence = CompletableDeferred()
            sentence.await()
        }
        fun finishSentence() = sentence.complete(Unit)
    }

    private class FakePack : VoicePack {
        override val state = MutableStateFlow<VoicePackState>(VoicePackState.Missing)
        override val downloadMegabytes = 1
        override suspend fun install() {
            state.value = VoicePackState.Ready
        }
        override suspend fun remove() {
            state.value = VoicePackState.Missing
        }
    }

    private val format = FakeFormat()
    private val disk = FakeFileSystem()
    private val filler = "Some words that fill the page. ".repeat(20)
    private val story = "Chapter 1\n\n$filler\n\nChapter 2\n\n$filler\n\nThe very last words."

    private fun TestScope.store(files: DocumentFiles, speech: SpeechSupport = SpeechSupport(), format: BookFormat = this@ReadingTest.format): NotepadStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = NotepadStore(
            AppStorage(disk, "/app".toPath(), dispatcher), files, this, { "NOW" }, worker = dispatcher, bookFormats = listOf(format), speech = speech,
        )
        advanceUntilIdle()
        return store
    }

    private fun TestScope.send(store: NotepadStore, vararg intents: AppIntent) = intents.forEach {
        store.dispatch(it)
        advanceUntilIdle()
    }

    private val NotepadStore.reader get() = state.value.reader

    @Test
    fun booksOpenInTheReaderAndOtherFilesInTheEditor() = runTest {
        val store = store(OneFile("story.epub", story))
        send(store, AppIntent.OpenFiles)
        assertEquals("Story", store.reader?.book?.title)
        assertEquals(listOf("Untitled"), store.state.value.tabs.map { it.title })
        assertEquals("story.epub", store.state.value.recentFiles.single().file.name)
        send(store, AppIntent.OpenFile(FileRef("notes.txt", "notes.txt")))
        assertNull(store.reader)
        assertEquals("notes.txt", store.state.value.currentTab?.title)
    }

    @Test
    fun aBookOpensWhereItWasLeftAlsoAfterARestart() = runTest {
        val files = OneFile("story.epub", story)
        val first = store(files)
        send(first, AppIntent.OpenFiles, ReaderIntent.TurnChapter(1), ReaderIntent.Moved(40, isAtEnd = false), ReaderIntent.ToggleBookmark)
        first.persist()
        val second = store(files)
        val reader = assertNotNull(second.reader)
        assertEquals(1 to 40, reader.chapterIndex to reader.offset)
        assertEquals(BookPlace(1, 40), reader.bookmarks.single().place)
        send(second, ReaderIntent.ToggleBookmark, ReaderIntent.CloseBook)
        second.persist()
        val third = store(files)
        assertNull(third.reader)
        send(third, AppIntent.OpenFiles)
        assertEquals(40, third.reader?.offset)
        assertTrue(third.reader!!.bookmarks.isEmpty())
    }

    @Test
    fun aBookComesBackEvenWhenItsFileCanNotBeReadAgain() = runTest {
        val files = OneFile("story.epub", story)
        val first = store(files)
        send(first, AppIntent.OpenFiles, ReaderIntent.TurnChapter(1))
        first.persist()
        files.isReadable = false
        assertEquals(1, store(files).reader?.chapterIndex)
    }

    @Test
    fun thePlaceAndBookmarksAreSavedWithoutLeavingTheApp() = runTest {
        val files = OneFile("story.epub", story)
        send(store(files), AppIntent.OpenFiles, ReaderIntent.Moved(30, isAtEnd = false), ReaderIntent.ToggleBookmark)
        val reader = assertNotNull(store(files).reader)
        assertEquals(30, reader.offset)
        assertEquals(1, reader.bookmarks.size)
    }

    /** Chapters are cut at "#" and pages at "|". An empty chapter is a scan. */
    private class PrintedBook(text: String) : Book {
        private val parts = text.split('#')
        override val title = "Printed"
        override val authors = emptyList<String>()
        override val language: String? = null
        override val chapters = parts.map { ChapterInfo("Part") }
        override suspend fun chapter(index: Int): Chapter {
            val text = parts[index]
            val blocks = if (text.isEmpty()) List(2) { Block.Image("p$it", null, Block.Image.PAGE) } else text.split('|').map { Block.Paragraph(it) }
            val starts = Chapter(blocks).starts
            return Chapter(blocks, blocks.indices.map { OriginalPage(it + 1, "p$it", starts[it], 1.4f) })
        }
    }

    private fun printed(text: String) = object : BookFormat {
        override fun accepts(fileName: String, bytes: ByteArray) = true
        override suspend fun open(fileName: String, bytes: ByteArray): Book = PrintedBook(text)
    }

    @Test
    fun theChoiceOfOriginalPagesIsRemembered() = runTest {
        val files = OneFile("printed.pdf", "file")
        val first = store(files, format = printed("One.|Two."))
        send(first, AppIntent.OpenFiles)
        assertEquals(false, assertNotNull(first.reader).asPages)
        send(first, ReaderIntent.ShowPages(true), ReaderIntent.Moved(6, isAtEnd = true))
        assertEquals(2, first.reader?.page)
        first.persist()
        assertEquals(true, assertNotNull(store(files, format = printed("One.|Two.")).reader).asPages)
    }

    @Test
    fun aPictureOnTheCoverDoesNotMakeABookAScan() = runTest {
        val store = store(OneFile("printed.pdf", "file"), format = printed("#One.|Two."))
        send(store, AppIntent.OpenFiles)
        assertEquals(false, store.reader?.asPages)
    }

    @Test
    fun scannedBooksOpenAsPagesAndAreNotReadAloud() = runTest {
        val speaker = Speaker(VoiceGroup.Device)
        val store = store(OneFile("scan.pdf", "file"), SpeechSupport(listOf(speaker)), printed(""))
        send(store, AppIntent.OpenFiles)
        assertEquals(true, store.reader?.asPages)
        send(store, SpeechIntent.Start)
        assertEquals(emptyList(), speaker.spoken)
        assertNotNull(store.state.value.notice)
    }

    @Test
    fun narrationGoesOnWithTheNextChapterAndTakesThePageAlong() = runTest {
        val speaker = Speaker(VoiceGroup.Device)
        val store = store(OneFile("story.epub", story), SpeechSupport(listOf(speaker)))
        send(store, AppIntent.OpenFiles, SpeechIntent.Start)
        assertEquals("Chapter 1", speaker.spoken.single())
        while (store.reader?.chapterIndex == 0) {
            speaker.finishSentence()
            advanceUntilIdle()
        }
        assertEquals("Chapter 2", speaker.spoken.last())
        assertEquals(SpeechSource.BookChapter("Story", store.reader!!.id, 1), store.state.value.speech.source)
        while (store.narration.value.isActive) {
            speaker.finishSentence()
            advanceUntilIdle()
        }
        assertEquals("The very last words.", speaker.spoken.last())
        assertEquals("The very last words.", store.reader!!.run { chapter.plainText.substring(offset) })
        assertNull(store.state.value.speech.source)
    }

    @Test
    fun turningTheChapterMovesTheVoice() = runTest {
        val speaker = Speaker(VoiceGroup.Device)
        val store = store(OneFile("story.epub", story), SpeechSupport(listOf(speaker)))
        send(store, AppIntent.OpenFiles, SpeechIntent.Start, ReaderIntent.TurnChapter(1))
        assertEquals("Chapter 2", speaker.spoken.last())
        send(store, ReaderIntent.CloseBook)
        assertEquals(PlaybackStatus.Idle, store.narration.value.status)
    }

    @Test
    fun readsTheSelectionOrFromTheCaretAndMarksTheSentence() = runTest {
        val speaker = Speaker(VoiceGroup.Device)
        val store = store(OneFile("a.txt", "First one. Second one."), SpeechSupport(listOf(speaker)))
        send(store, AppIntent.OpenFiles)
        val document = store.state.value.currentTab!!.document
        document.select(12, 12)
        send(store, SpeechIntent.Start)
        assertEquals("Second one.", speaker.spoken.last())
        assertEquals(11, store.state.value.currentView?.spoken?.start)
        send(store, AppIntent.InsertText("x"))
        assertNull(store.state.value.currentView?.spoken)
        send(store, SpeechIntent.Stop, AppIntent.Edit(EditorAction.Undo))
        document.select(0, 5)
        send(store, SpeechIntent.Start)
        assertEquals("First", speaker.spoken.last())
        send(store, SpeechIntent.Stop)
    }

    @Test
    fun offersNaturalVoicesBeforeThePlainOnesAndStartsAfterTheDownload() = runTest {
        val pack = FakePack()
        val natural = Speaker(VoiceGroup.Natural, pack)
        val device = Speaker(VoiceGroup.Device)
        val support = SpeechSupport(listOf(natural, device), pack)
        val store = store(OneFile("a.txt", "Hello there."), support)
        send(store, AppIntent.OpenFiles, SpeechIntent.Start)
        assertEquals(AppDialog.Voices, store.state.value.dialog)
        send(store, SpeechIntent.DownloadVoices)
        assertNull(store.state.value.dialog)
        assertEquals("Hello there.", natural.spoken.single())
        assertEquals("v1", store.narration.value.voice?.id)

        send(store, SpeechIntent.ChooseVoice(device.id, Voice("v2", "Two")), SpeechIntent.SetRate(1.5f), SpeechIntent.Stop)
        store.persist()
        val again = store(OneFile("a.txt", "Hello there."), support)
        send(again, SpeechIntent.Start)
        assertEquals("v2" to 1.5f, again.narration.value.run { voice?.id to rate })
        send(again, SpeechIntent.Stop)
    }

    @Test
    fun aTextFileCanBeReadAsABook() = runTest {
        val store = store(OneFile("story.txt", story))
        send(store, AppIntent.OpenFiles, ReaderIntent.ReadTab)
        assertEquals(listOf("Chapter 1", "Chapter 2"), assertNotNull(store.reader).book.chapters.map { it.title })
        assertIs<ReaderIntent.CloseBook>(backIntent(store.state.value))
    }
}
