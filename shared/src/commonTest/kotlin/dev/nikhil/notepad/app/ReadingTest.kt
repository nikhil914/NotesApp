package dev.nikhil.notepad.app

import dev.nikhil.notepad.app.ui.backIntent
import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.HighlightColor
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
import dev.nikhil.notepad.text.SearchQuery
import dev.nikhil.notepad.text.TextMatch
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

    private fun ReaderState.rangeOf(words: String): TextMatch = chapter.plainText.indexOf(words).let { TextMatch(it, it + words.length) }

    private fun TestScope.select(store: NotepadStore, words: String) = send(store, ReaderIntent.Select(store.reader!!.rangeOf(words)))

    @Test
    fun highlightsJoinKeepTheirNotesAndComeBack() = runTest {
        val files = OneFile("story.epub", "One two three four.")
        val first = store(files)
        send(first, AppIntent.OpenFiles)
        select(first, "One two")
        assertEquals("One two", first.reader?.selectedText)
        send(first, ReaderIntent.Highlight(HighlightColor.Green))
        assertNull(first.reader?.selection)
        select(first, "two three")
        send(first, ReaderIntent.SaveNote(" Counting. "))
        val joined = first.reader!!.highlights.single()
        assertEquals(listOf("One two three", "Counting.", HighlightColor.Green), listOf(joined.text, joined.note, joined.color))
        select(first, "two")
        assertEquals("Counting.", first.reader?.selectedNote)
        send(first, ReaderIntent.Highlight(HighlightColor.Pink))
        first.persist()
        val second = store(files)
        assertEquals(joined.copy(color = HighlightColor.Pink), second.reader?.highlights?.single())
        assertEquals("# Story\n\n## Story\n\n> One two three\n\nCounting.\n", notesText(second.reader!!))
        select(second, "three")
        send(second, ReaderIntent.RemoveHighlight)
        assertTrue(second.reader!!.highlights.isEmpty())
    }

    @Test
    fun theBackGestureClosesTheSelectionBeforeTheBook() = runTest {
        val store = store(OneFile("story.epub", story))
        send(store, AppIntent.OpenFiles, ReaderIntent.Select(TextMatch(2, 9_000_000)))
        assertEquals(store.reader!!.chapter.plainText.length, store.reader?.selection?.end)
        send(store, backIntent(store.state.value)!!)
        assertNull(store.reader?.selection)
        send(store, ReaderIntent.Select(TextMatch(3, 5)), ReaderIntent.TurnChapter(1))
        assertNull(store.reader?.selection)
        send(store, backIntent(store.state.value)!!)
        assertNull(store.reader)
    }

    @Test
    fun editsMoveEverythingAlongAndLeaveTheFileAlone() = runTest {
        val files = OneFile("story.epub", "The furst line.\n\nThe second line.")
        val first = store(files)
        send(first, AppIntent.OpenFiles)
        select(first, "line.")
        send(first, ReaderIntent.Highlight(HighlightColor.Blue))
        select(first, "second")
        send(first, ReaderIntent.Highlight(HighlightColor.Yellow))
        send(first, ReaderIntent.Moved(first.reader!!.rangeOf("second").start, isAtEnd = false), ReaderIntent.ToggleBookmark)
        select(first, "furst")
        send(first, ReaderIntent.EditSelection)
        assertEquals(AppDialog.EditParagraph(0), first.state.value.dialog)
        send(first, ReaderIntent.SaveParagraph(0, "The very first line."))
        first.persist()

        val second = store(files)
        val reader = second.reader!!
        assertEquals("The very first line.\n\nThe second line.", reader.chapter.plainText)
        assertEquals(listOf("line.", "second"), reader.highlights.map { reader.chapter.plainText.substring(it.place.offset, it.end) })
        assertEquals(reader.rangeOf("second").start, reader.bookmarks.single().place.offset)
        assertEquals(reader.rangeOf("second").start, reader.offset)
        assertEquals("The furst line.", reader.editOf(0)?.original)

        send(second, ReaderIntent.UndoEdit(reader.edits.single()))
        assertEquals("The furst line.\n\nThe second line.", second.reader?.chapter?.plainText)
        assertEquals(emptyList(), second.reader?.edits)
        assertEquals(listOf("line.", "second"), second.reader!!.highlights.map { it.text })

        send(second, ReaderIntent.SaveParagraph(0, ""))
        assertEquals("The second line.", second.reader?.chapter?.plainText)
        assertEquals(listOf("second"), second.reader!!.highlights.map { it.text })
    }

    @Test
    fun editingSeveralParagraphsAtOnceIsRefused() = runTest {
        val store = store(OneFile("story.epub", "One.\n\nTwo."))
        send(store, AppIntent.OpenFiles, ReaderIntent.Select(TextMatch(0, 9)), ReaderIntent.EditSelection)
        assertNull(store.state.value.dialog)
        assertNotNull(store.state.value.notice)
    }

    @Test
    fun aDocumentReadAsABookIsEditedInTheEditor() = runTest {
        val wrapped = "This line was wrapped by hand at about here,\nand it goes on in the next one of the file."
        val store = store(OneFile("a.txt", "Start.\n\n$wrapped\n\nEnd."))
        send(store, AppIntent.OpenFiles, ReaderIntent.ReadTab)
        select(store, "goes on")
        send(store, ReaderIntent.EditSelection)
        assertNull(store.reader)
        val document = store.state.value.currentTab!!.document
        assertEquals(wrapped, document.primary.let { document.text.substring(it.start, it.end) })
    }

    @Test
    fun searchLooksThroughAllChaptersAndShowsTheMatch() = runTest {
        val store = store(OneFile("story.epub", story))
        send(store, AppIntent.OpenFiles, ReaderIntent.SearchBook(SearchQuery("LAST words")))
        val search = store.reader!!.search
        assertTrue(search.isDone)
        val found = search.found.single()
        assertEquals("last words", found.preview.substring(found.previewMatch))
        send(store, ReaderIntent.ShowFound(found))
        assertEquals(1 to "last words", store.reader!!.run { chapterIndex to selectedText })
        send(store, ReaderIntent.SearchBook(SearchQuery("(", regex = true)))
        assertEquals("Invalid pattern", store.reader?.search?.problem)
        send(store, ReaderIntent.SearchBook(SearchQuery("words")))
        assertEquals(41, store.reader?.search?.found?.size)
    }

    @Test
    fun readsAloudFromTheSelection() = runTest {
        val speaker = Speaker(VoiceGroup.Device)
        val store = store(OneFile("story.epub", "First one. Second one. Third one."), SpeechSupport(listOf(speaker)))
        send(store, AppIntent.OpenFiles)
        select(store, "Second")
        send(store, ReaderIntent.ReadFromSelection)
        assertEquals("Second one.", speaker.spoken.last())
        select(store, "Third")
        send(store, ReaderIntent.ReadFromSelection)
        assertEquals("Third one.", speaker.spoken.last())
        send(store, ReaderIntent.SaveParagraph(0, "New words. Third one."))
        assertEquals("New words.", speaker.spoken.last())
        send(store, SpeechIntent.Stop)
    }

    @Test
    fun savesNotesAndTheEditedBookAsFiles() = runTest {
        val saved = HashMap<String, ByteArray>()
        val source = OneFile("story.epub", "Teh end.")
        val files = object : DocumentFiles by source {
            override suspend fun pickToSave(suggestedName: String) = FileRef(suggestedName, suggestedName, suggestedName)
            override suspend fun write(file: FileRef, bytes: ByteArray) = SavedFile(file, 2).also { saved[file.name] = bytes }
        }
        val store = store(files)
        send(store, AppIntent.OpenFiles, ReaderIntent.SaveParagraph(0, "The end."), ReaderIntent.ToggleBookmark, ReaderIntent.ExportNotes, ReaderIntent.ExportBook)
        assertEquals(setOf("Story notes.md", "Story edited.epub"), saved.keys)
        assertTrue("Bookmark: The end." in saved.getValue("Story notes.md").decodeToString())
        assertTrue("<p>The end.</p>" in saved.getValue("Story edited.epub").decodeToString())
    }
}
