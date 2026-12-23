package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.SearchQuery
import dev.nikhil.notepad.text.TextEncoding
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
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NotepadStoreTest {

    private class FakeFiles : DocumentFiles {
        val contents = HashMap<String, ByteArray>()
        val times = HashMap<String, Long>()
        var toOpen = emptyList<String>()
        var toSave: String? = null
        var suggested: String? = null
        var failWrites = false
        private var clock = 0L

        fun put(name: String, text: String) = put(name, text.encodeToByteArray())
        fun put(name: String, bytes: ByteArray) {
            contents[name] = bytes
            times[name] = ++clock
        }

        fun ref(name: String) = FileRef(name, name, name)

        override suspend fun pickToOpen() = toOpen.map(::ref)
        override suspend fun pickToSave(suggestedName: String) = toSave.also { suggested = suggestedName }?.let(::ref)
        override suspend fun read(file: FileRef) =
            LoadedFile(contents[file.token] ?: throw FileAccessException("Could not open ${file.name}."), times[file.token])
        override suspend fun write(file: FileRef, bytes: ByteArray): SavedFile {
            if (failWrites) throw FileAccessException("Could not save ${file.name}.")
            put(file.token, bytes)
            return SavedFile(file, times[file.token])
        }
        override suspend fun modifiedAt(file: FileRef) = times[file.token]
    }

    private val disk = FakeFileSystem()
    private val files = FakeFiles()

    private fun TestScope.store(): NotepadStore {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = NotepadStore(AppStorage(disk, "/app".toPath(), dispatcher), files, this, { "NOW" }, worker = dispatcher)
        advanceUntilIdle()
        return store
    }

    private fun TestScope.send(store: NotepadStore, vararg intents: AppIntent) = intents.forEach {
        store.dispatch(it)
        advanceUntilIdle()
    }

    private val NotepadStore.tab get() = state.value.currentTab!!
    private val NotepadStore.text get() = tab.document.text.toString()

    @Test
    fun startsWithOneBlankTabAndReplacesItWhenOpening() = runTest {
        files.put("a.kt", "val a = 1\r\n")
        files.toOpen = listOf("a.kt")
        val store = store()
        assertEquals(listOf("Untitled"), store.state.value.tabs.map { it.title })
        send(store, AppIntent.OpenFiles)
        assertEquals(listOf("a.kt"), store.state.value.tabs.map { it.title })
        assertEquals("kotlin", store.tab.language.id)
        assertFalse(store.tab.isModified)
        send(store, AppIntent.OpenFiles)
        assertEquals(1, store.state.value.tabs.size)
        assertEquals("a.kt", store.state.value.recentFiles.single().file.name)
    }

    @Test
    fun savesWithTheOriginalLineEndings() = runTest {
        files.put("a.txt", "one\r\ntwo")
        files.toOpen = listOf("a.txt")
        val store = store()
        send(store, AppIntent.OpenFiles, AppIntent.InsertText("zero\n"))
        assertTrue(store.tab.isModified)
        send(store, AppIntent.Save)
        assertEquals("zero\r\none\r\ntwo", files.contents["a.txt"]!!.decodeToString())
        assertFalse(store.tab.isModified)
    }

    @Test
    fun suggestsANameFromTheFirstLine() = runTest {
        files.toSave = "list.txt"
        val store = store()
        send(store, AppIntent.InsertText("Shopping: milk/eggs\nbread"), AppIntent.Save)
        assertEquals("Shopping milk eggs.txt", files.suggested)
        assertEquals("list.txt", store.tab.title)
    }

    @Test
    fun unsavedTextComesBackAfterRestart() = runTest {
        files.put("a.txt", "saved")
        files.toOpen = listOf("a.txt")
        val first = store()
        send(first, AppIntent.InsertText("draft"), AppIntent.OpenFiles, AppIntent.InsertText("more "))
        send(first, AppIntent.Edit(EditorAction.ToggleBookmark))

        val second = store()
        val tabs = second.state.value.tabs
        assertEquals(listOf("draft", "more saved"), tabs.map { it.document.text.toString() })
        assertTrue(tabs.all { it.isModified })
        assertEquals("a.txt", second.tab.title)
        assertEquals(listOf(0), second.tab.document.bookmarks)
        assertEquals(5, second.tab.document.primary.head)
        send(second, AppIntent.Save)
        assertEquals("more saved", files.contents["a.txt"]!!.decodeToString())
    }

    @Test
    fun missingFilesAreReportedOnRestart() = runTest {
        files.put("a.txt", "x")
        files.toOpen = listOf("a.txt")
        send(store(), AppIntent.OpenFiles)
        files.contents.clear()
        val store = store()
        assertEquals("Could not reopen a.txt.", store.state.value.notice?.text)
        assertEquals("Untitled", store.tab.title)
    }

    @Test
    fun asksBeforeOverwritingAFileThatChanged() = runTest {
        files.put("a.txt", "old")
        files.toOpen = listOf("a.txt")
        val store = store()
        send(store, AppIntent.OpenFiles, AppIntent.InsertText("my "))
        files.put("a.txt", "theirs")
        send(store, AppIntent.Save)
        val dialog = assertIs<AppDialog.FileChangedOnDisk>(store.state.value.dialog)
        assertEquals("theirs", files.contents["a.txt"]!!.decodeToString())
        send(store, AppIntent.OverwriteChangedFile(dialog.tabId))
        assertEquals("my old", files.contents["a.txt"]!!.decodeToString())
    }

    @Test
    fun warnsWhenTheEncodingLosesCharacters() = runTest {
        files.toSave = "a.txt"
        val store = store()
        send(store, AppIntent.InsertText("日本"), AppIntent.ConvertEncoding(TextEncoding.Windows1252), AppIntent.Save)
        val dialog = assertIs<AppDialog.CharactersLost>(store.state.value.dialog)
        assertEquals(2, dialog.count)
        assertNull(files.contents["a.txt"])
        send(store, AppIntent.ConfirmLostCharacters(dialog.tabId, dialog.saveAs))
        assertEquals("??", files.contents["a.txt"]!!.decodeToString())
    }

    @Test
    fun failedSavesKeepTheTextUnsaved() = runTest {
        files.put("a.txt", "x")
        files.toOpen = listOf("a.txt")
        files.failWrites = true
        val store = store()
        send(store, AppIntent.OpenFiles, AppIntent.InsertText("y"), AppIntent.Save)
        assertTrue(store.tab.isModified)
        assertEquals("Could not save a.txt.", store.state.value.notice?.text)
        files.failWrites = false
        send(store, AppIntent.Save)
        assertFalse(store.tab.isModified)
    }

    @Test
    fun closingAsksOnlyWhenTextWouldBeLost() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("a"))
        val id = store.tab.id
        send(store, AppIntent.CloseTab(id))
        assertIs<AppDialog.UnsavedChanges>(store.state.value.dialog)
        send(store, AppIntent.CloseWithoutSaving(id))
        assertNull(store.state.value.tab(id))
        assertEquals(1, store.state.value.tabs.size)
        send(store, AppIntent.CloseTab(store.tab.id))
        assertNull(store.state.value.dialog)
    }

    @Test
    fun findsAndReplaces() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("cat Cat dog cat"), AppIntent.Edit(EditorAction.MoveDocumentStart))
        send(store, AppIntent.OpenFind(replace = true), AppIntent.SetQuery(SearchQuery("cat")))
        assertEquals(3, store.state.value.find.matchCount)
        assertEquals(0, store.state.value.find.currentIndex)
        send(store, AppIntent.FindNext(), AppIntent.FindNext(), AppIntent.FindNext())
        assertEquals(0, store.state.value.find.currentIndex)
        send(store, AppIntent.FindNext(forward = false))
        assertEquals(2, store.state.value.find.currentIndex)
        send(store, AppIntent.FindNext(), AppIntent.SetReplacement("cow"), AppIntent.ReplaceCurrent)
        assertEquals("cow Cat dog cat", store.text)
        assertEquals(2, store.state.value.find.matchCount)
        assertEquals(0, store.state.value.find.currentIndex)
        send(store, AppIntent.ReplaceAllMatches)
        assertEquals("cow cow dog cow", store.text)
        send(store, AppIntent.Edit(EditorAction.Undo))
        assertEquals("cow Cat dog cat", store.text)
    }

    @Test
    fun searchesEveryOpenTab() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("one\n  two one"), AppIntent.NewTab, AppIntent.InsertText("one"))
        send(store, AppIntent.SearchOpenFiles(SearchQuery("one")))
        val found = store.state.value.searchResults!!
        assertEquals(listOf(1, 2, 1), found.map { it.line })
        assertEquals("two one", found[1].preview)
        assertEquals("one", found[1].preview.substring(found[1].previewMatch))
        send(store, AppIntent.ShowFound(found[1]))
        assertEquals(found[1].tabId, store.tab.id)
        assertEquals(found[1].match.start, store.tab.document.primary.start)
    }

    @Test
    fun recordsAndReplaysMacros() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("a\nb\nc"), AppIntent.Edit(EditorAction.MoveDocumentStart), AppIntent.ToggleMacroRecording)
        send(store, AppIntent.InsertText("* "), AppIntent.Edit(EditorAction.MoveDown), AppIntent.Edit(EditorAction.MoveLineStart))
        send(store, AppIntent.ToggleMacroRecording, AppIntent.PlayLastMacro(), AppIntent.SaveLastMacro("bullets"))
        assertEquals("* a\n* b\nc", store.text)
        send(store, AppIntent.PlayMacro(store.state.value.macros.single()))
        assertEquals("* a\n* b\n* c", store.text)
        assertEquals("bullets", store().state.value.macros.single().name)
    }

    @Test
    fun splitViewSharesTextButNotTheTab() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("a"), AppIntent.NewTab, AppIntent.ToggleSplit)
        val state = store.state.value
        assertTrue(state.isSplit)
        assertEquals("a", state.tab(state.secondTabId)!!.document.text.toString())
        send(store, AppIntent.FocusPane(Pane.Second), AppIntent.InsertText("b"))
        assertEquals("ab", store.text)
        send(store, AppIntent.ToggleSplit)
        assertEquals("", store.text)
    }

    @Test
    fun settingsSurviveARestart() = runTest {
        send(store(), AppIntent.Zoom(3), AppIntent.ChangeSettings { it.copy(wordWrap = false) })
        assertEquals(Settings(fontSize = 18, wordWrap = false), store().state.value.settings)
    }

    @Test
    fun comparesTwoTabs() = runTest {
        val store = store()
        send(store, AppIntent.InsertText("a\nb"))
        val other = store.tab.id
        send(store, AppIntent.NewTab, AppIntent.InsertText("a\nc"), AppIntent.CompareWith(other))
        assertEquals(1, assertIs<AppDialog.Comparison>(store.state.value.dialog).result.changeCount)
    }
}
