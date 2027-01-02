package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.data.SavedMacro
import dev.nikhil.notepad.data.SavedSession
import dev.nikhil.notepad.data.SavedTab
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.data.withOpened
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.WebBooks
import dev.nikhil.notepad.reader.WebException
import dev.nikhil.notepad.reader.webAddress
import dev.nikhil.notepad.text.Caret
import dev.nikhil.notepad.text.EditingRules
import dev.nikhil.notepad.text.Language
import dev.nikhil.notepad.text.Languages
import dev.nikhil.notepad.text.LineDiff
import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.MacroRecorder
import dev.nikhil.notepad.text.MacroStep
import dev.nikhil.notepad.text.ReplaceResult
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.SearchQuery
import dev.nikhil.notepad.text.SearchResult
import dev.nikhil.notepad.text.TextCodec
import dev.nikhil.notepad.text.TextEdit
import dev.nikhil.notepad.text.TextEncoding
import dev.nikhil.notepad.text.TextExport
import dev.nikhil.notepad.text.TextMatch
import dev.nikhil.notepad.text.TextSearch
import dev.nikhil.notepad.text.play
import dev.nikhil.notepad.translate.TranslationEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Holds the app's state and carries out every [AppIntent].
 *
 * Runs on the main thread. Slow work such as reading, searching and comparing moves to
 * [worker] with an immutable snapshot of the text, so typing is never blocked.
 */
class NotepadStore(
    private val storage: AppStorage,
    private val files: DocumentFiles,
    private val scope: CoroutineScope,
    private val dateTimeText: () -> String,
    private val share: (suspend (name: String, bytes: ByteArray) -> Unit)? = null,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    bookFormats: List<BookFormat> = emptyList(),
    speech: SpeechSupport = SpeechSupport(),
    translator: TranslationEngine? = null,
    private val web: WebBooks? = null,
    sync: SyncSupport? = null,
) {
    private val mutableState = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = mutableState.asStateFlow()

    val canShare: Boolean get() = share != null

    private val reader = BookReader(mutableState, storage, bookFormats, scope, worker, ::bookSaved)
    private val aloud = ReadAloud(mutableState, speech, reader, scope, ::changeSettings, ::notify)
    private val translate = Translate(mutableState, translator, reader, scope, ::changeSettings, ::addText, ::notify)
    private val sync: Sync = Sync(mutableState, sync, storage, reader, scope, NoteTabs(), worker)
    private val developer = DeveloperMode(mutableState, this.sync, files, scope, ::notify)

    /** The sentence being read aloud. It changes too often to be part of [state]. */
    val narration: StateFlow<NarrationState> get() = aloud.narration

    private val search = TextSearch()
    private val recorder = MacroRecorder()
    private var lastMacro: List<MacroStep> = emptyList()
    private var isPlayingMacro = false
    private var autosave: Job? = null
    private var findJob: Job? = null
    private var webJob: Job? = null
    private var findOrigin = 0
    private var untitledCount = 0
    private var noticeCount = 0L

    private val current: AppState get() = state.value

    private val startup: Job = scope.launch { restore() }

    private suspend fun bookSaved(book: SavedBook) = sync.bookSaved(book)

    fun dispatch(intent: AppIntent) {
        scope.launch {
            startup.join()
            try {
                handle(intent)
            } catch (error: FileAccessException) {
                mutableState.update { it.copy(isBusy = false) }
                notify(error.message.orEmpty())
            }
        }
    }

    /** Writes the session now. Platforms call this when the app goes to the background or closes. */
    suspend fun persist() {
        startup.join()
        autosave?.cancel()
        reader.save()
        saveSession()
    }

    /** Call when the app comes to the front. */
    fun resumed() {
        scope.launch {
            startup.join()
            sync.resumed()
        }
    }

    /** Call when the app is no longer in front. */
    fun paused() = sync.paused()

    /** Call before ending the process, so that nothing is lost or cut off. */
    suspend fun shutDown() {
        persist()
        aloud.shutDown()
        sync.finish()
    }

    private suspend fun handle(intent: AppIntent) {
        when (intent) {
            AppIntent.NewTab -> addTab(newTab())
            AppIntent.OpenFiles -> files.pickToOpen().forEach { open(it) }
            is AppIntent.OpenFile -> open(intent.file)
            is AppIntent.OpenWebPage -> openWebPage(intent.address)
            is AppIntent.OpenSharedText -> openSharedText(intent.text)
            AppIntent.Save -> current.currentTab?.let { save(it) }
            AppIntent.SaveAs -> current.currentTab?.let { save(it, saveAs = true) }
            AppIntent.SaveAll -> current.tabs.filter { it.isModified && !it.isBlank }.forEach { save(it) }
            is AppIntent.ConfirmLostCharacters -> closeDialogFor(intent.tabId) { save(it, intent.saveAs, acceptLoss = true) }
            is AppIntent.OverwriteChangedFile -> closeDialogFor(intent.tabId) { save(it, acceptLoss = true, overwrite = true) }
            is AppIntent.ReloadFromDisk -> closeDialogFor(intent.tabId) { reload(it, encoding = it.encoding) }

            is AppIntent.SelectTab -> select(intent.id, intent.pane ?: current.focusedPane)
            is AppIntent.CycleTab -> cycle(intent.step)
            is AppIntent.CloseTab -> requestClose(intent.id)
            is AppIntent.CloseWithoutSaving -> closeDialogFor(intent.id) { close(it) }
            is AppIntent.SaveAndClose -> closeDialogFor(intent.id) { if (save(it)) close(it) }
            is AppIntent.FocusPane -> focus(intent.pane)
            AppIntent.ToggleSplit -> toggleSplit()

            is AppIntent.Edit -> current.currentView?.run(intent.action)
            is AppIntent.InsertText -> current.currentView?.type(intent.text)
            AppIntent.InsertDateTime -> current.currentView?.type(dateTimeText())
            is AppIntent.GoTo -> {
                current.currentView?.goTo(intent.line, intent.column)
                closeDialog()
            }

            is AppIntent.OpenFind -> openFind(intent.replace)
            AppIntent.CloseFind -> closeFind()
            is AppIntent.SetQuery -> {
                mutableState.update { it.copy(find = it.find.copy(query = intent.query)) }
                refreshMatches(jump = true)
            }
            is AppIntent.SetReplacement -> mutableState.update { it.copy(find = it.find.copy(replacement = intent.text)) }
            is AppIntent.FindNext -> findNext(intent.forward)
            AppIntent.ReplaceCurrent -> replaceCurrent()
            AppIntent.ReplaceAllMatches -> replaceAllMatches()
            is AppIntent.SearchOpenFiles -> searchOpenFiles(intent.query)
            is AppIntent.ShowFound -> {
                closeDialog()
                select(intent.found.tabId, current.focusedPane)
                current.currentView?.show(intent.found.match)
            }

            is AppIntent.SetLanguage -> current.currentTab?.let {
                it.languageChosen = true
                applyLanguage(it, intent.language)
                closeDialog()
                scheduleAutosave()
            }
            is AppIntent.SetLineEnding -> changeFormat { it.lineEnding = intent.lineEnding }
            is AppIntent.ConvertEncoding -> changeFormat { it.encoding = intent.encoding }
            is AppIntent.ReopenWithEncoding -> {
                closeDialog()
                current.currentTab?.let { reload(it, intent.encoding) }
            }

            is AppIntent.ChangeSettings -> changeSettings(intent.change)
            is AppIntent.Zoom -> changeSettings { it.withFontSize(it.fontSize + intent.steps) }
            AppIntent.ResetZoom -> changeSettings { it.withFontSize(Settings.DEFAULT_FONT_SIZE) }
            AppIntent.ToggleDistractionFree -> mutableState.update { it.copy(distractionFree = !it.distractionFree) }

            AppIntent.ToggleMacroRecording -> toggleRecording()
            is AppIntent.PlayLastMacro -> playMacro(lastMacro, intent.times)
            is AppIntent.PlayMacro -> {
                closeDialog()
                playMacro(intent.macro.toSteps(), intent.times)
            }
            is AppIntent.SaveLastMacro -> updateMacros { macros ->
                macros.filterNot { it.name == intent.name } + SavedMacro.of(intent.name, lastMacro)
            }
            is AppIntent.DeleteMacro -> updateMacros { it - intent.macro }

            is AppIntent.CompareWith -> compareWith(intent.tabId)
            AppIntent.ExportHtml -> exportHtml()
            AppIntent.Share -> shareCurrent()

            is AppIntent.ShowDialog -> mutableState.update {
                it.copy(dialog = intent.dialog, searchResults = if (intent.dialog == AppDialog.SearchOpenFiles) null else it.searchResults)
            }
            AppIntent.CloseDialog -> {
                if (current.dialog is AppDialog.OpenWebPage) webJob?.cancel()
                aloud.dialogClosed()
                translate.dialogClosed()
                sync.dialogClosed()
                developer.dialogClosed()
                closeDialog()
            }
            is AppIntent.DismissNotice -> mutableState.update { if (it.notice?.id == intent.id) it.copy(notice = null) else it }
            AppIntent.ForgetRecentFiles -> {
                mutableState.update { it.copy(recentFiles = emptyList()) }
                storage.saveRecentFiles(emptyList())
            }

            is ReaderIntent -> handle(intent)
            is SpeechIntent -> aloud.handle(intent)
            is TranslateIntent -> translate.handle(intent)
            is SyncIntent -> sync.handle(intent)
            is DeveloperIntent -> developer.handle(intent)
        }
    }

    private suspend fun handle(intent: ReaderIntent) {
        when (intent) {
            ReaderIntent.ReadTab -> current.currentTab?.let { tab ->
                aloud.stop()
                reader.open(tab, tab.document.text.toString())
                scheduleAutosave()
            }
            is ReaderIntent.GoTo -> {
                closeDialog()
                reader.goTo(intent.place)
                aloud.chapterTurned()
            }
            is ReaderIntent.TurnChapter -> {
                reader.goTo(BookPlace((current.reader ?: return).chapterIndex + intent.step))
                aloud.chapterTurned()
            }
            is ReaderIntent.Moved -> reader.moved(intent.offset, intent.isAtEnd)
            is ReaderIntent.Select -> reader.select(intent.range)
            ReaderIntent.ReadFromSelection -> readFromSelection()
            is ReaderIntent.ShowPages -> reader.showPages(intent.asPages)
            ReaderIntent.ToggleBookmark -> reader.toggleBookmark()
            is ReaderIntent.DeleteBookmark -> reader.delete(intent.bookmark)
            is ReaderIntent.Highlight -> reader.highlight(color = intent.color)
            ReaderIntent.RemoveHighlight -> reader.removeHighlight()
            is ReaderIntent.SaveNote -> {
                closeDialog()
                reader.highlight(note = intent.text)
            }
            is ReaderIntent.DeleteHighlight -> reader.delete(intent.highlight)
            ReaderIntent.EditSelection -> editSelection()
            is ReaderIntent.SaveParagraph -> {
                closeDialog()
                changeBook((current.reader ?: return).chapterIndex) { reader.setText(it, intent.block, intent.text) }
            }
            is ReaderIntent.UndoEdit -> changeBook(intent.edit.chapter) { reader.undo(intent.edit) }
            is ReaderIntent.ShowEdit -> {
                closeDialog()
                reader.show(intent.edit)
                aloud.chapterTurned()
            }
            is ReaderIntent.SearchBook -> reader.search(intent.query)
            is ReaderIntent.ShowFound -> {
                closeDialog()
                reader.goTo(intent.found.place, intent.found.end)
                aloud.chapterTurned()
            }
            ReaderIntent.ExportNotes -> current.reader?.let { book ->
                closeDialog()
                export("${fileName(book.book.title)} notes.md") { notesText(book).encodeToByteArray() }
            }
            ReaderIntent.ExportBook -> current.reader?.let { book ->
                closeDialog()
                val now = Clock.System.now().toString().substringBefore('.').removeSuffix("Z") + "Z"
                export("${fileName(book.book.title)} edited.epub") { reader.export(now) }
            }
            ReaderIntent.CloseBook -> closeBook()
        }
    }

    /** The voice reads the new words, or stops when it was paused in the old ones. */
    private suspend fun changeBook(chapter: Int, change: suspend (chapter: Int) -> Unit) {
        change(chapter)
        val source = current.speech.source as? SpeechSource.BookChapter ?: return
        if (source.chapter != chapter) return
        val isPlaying = narration.value.isPlaying
        aloud.stop()
        if (isPlaying) aloud.handle(SpeechIntent.Start)
    }

    private suspend fun editSelection() {
        val book = current.reader ?: return
        val range = book.selection ?: return
        val block = book.chapter.blockAt(range.start)
        if (book.tabId != null) return editInTab(book.tabId, book.chapter.blocks[block].text)
        if (block != book.chapter.blockAt(range.end - 1)) return notify("Select text in one paragraph to edit it.")
        mutableState.update { it.copy(dialog = AppDialog.EditParagraph(block)) }
    }

    /** A document that is read as a book is edited where it was written. */
    private suspend fun editInTab(tabId: String, paragraph: String) {
        closeBook()
        val tab = current.tab(tabId) ?: return
        select(tab.id, current.focusedPane)
        // The reader joins lines that were wrapped by hand, so any space may be a line break here.
        val words = paragraph.split(' ', '\n').filter { it.isNotEmpty() }.take(MAX_LOOKUP_WORDS)
        val text = tab.document.text.toString()
        val match = withContext(worker) { Regex(words.joinToString("\\s+") { Regex.escape(it) }).find(text) } ?: return
        current.currentView?.show(TextMatch(match.range.first, match.range.last + 1))
    }

    private suspend fun export(name: String, content: suspend () -> ByteArray?) {
        val target = files.pickToSave(name) ?: return
        mutableState.update { it.copy(isBusy = true) }
        val bytes = content()
        if (bytes != null) files.write(target, bytes)
        mutableState.update { it.copy(isBusy = false) }
        if (bytes != null) notify("Saved ${target.name}.")
    }

    private suspend fun readFromSelection() {
        val book = current.reader ?: return
        val start = book.selection?.start ?: return
        reader.select(null)
        val source = current.speech.source as? SpeechSource.BookChapter
        if (source?.bookId == book.id && source.chapter == book.chapterIndex) {
            aloud.handle(SpeechIntent.Seek(start))
            aloud.handle(SpeechIntent.Resume)
        } else {
            aloud.stop()
            reader.moved(start, isAtEnd = false)
            aloud.handle(SpeechIntent.Start)
        }
    }

    private suspend fun closeBook() {
        if (current.reader == null) return
        aloud.stop()
        reader.close()
        scheduleAutosave()
    }

    // Startup and session

    private suspend fun restore() {
        val settings = storage.loadSettings()
        mutableState.update { it.copy(settings = settings) }
        val session = storage.loadSession()
        sync.load()
        val problems = ArrayList<String>()
        val tabs = session.tabs.mapNotNull { saved ->
            // Unsaved text always comes back, even when reopening files is turned off.
            if (settings.restoreSession || saved.hasBackup) restoreTab(saved) ?: null.also { problems += saved.title } else null
        }.filter(sync::restore)
        untitledCount = tabs.count { it.file == null }
        val shown = tabs.ifEmpty { listOf(newTab()) }
        mutableState.update { state ->
            state.copy(
                isLoaded = true,
                tabs = shown,
                activeTabId = shown.firstOrNull { it.id == session.activeId }?.id ?: shown.last().id,
                recentFiles = storage.loadRecentFiles(),
                macros = storage.loadMacros(),
            )
        }
        if (settings.restoreSession) session.book?.let { restoreBook(it) }
        if (problems.isNotEmpty()) notify("Could not reopen ${problems.joinToString()}.")
    }

    /** A book that is gone is not worth a message. It is still in the list of recent files. */
    private suspend fun restoreBook(file: FileRef) {
        try {
            val bytes = try {
                files.read(file).bytes
            } catch (error: FileAccessException) {
                // Android lets the app read a file that came from another app only once.
                reader.copyOf(file.name) ?: throw error
            }
            val format = reader.formatOf(file.name, bytes)
            val tab = current.tabs.firstOrNull { it.file?.isSameFileAs(file) == true }
            if (format != null) reader.open(format, file, bytes) else if (tab != null) reader.open(tab, tab.document.text.toString())
        } catch (_: FileAccessException) {
            return
        }
    }

    private suspend fun restoreTab(saved: SavedTab): Tab? {
        val language = saved.languageId?.let { Languages.byId(it) }
        val file = saved.file
        val backup = if (saved.hasBackup) storage.loadBackup(saved.id) else null
        val tab = if (backup != null) {
            createTab(saved.id, saved.title, backup, file, saved.encoding, saved.lineEnding, language).also {
                it.document.markUnsaved()
                it.backedUp = backup
                it.modifiedAt = saved.modifiedAt
            }
        } else {
            if (file == null) return null
            val loaded = try {
                files.read(file)
            } catch (_: FileAccessException) {
                return null
            }
            val decoded = withContext(worker) { TextCodec.decode(loaded.bytes, saved.encoding) }
            createTab(saved.id, saved.title, decoded.text, file, saved.encoding, decoded.lineEnding, language).also {
                it.modifiedAt = loaded.modifiedAt
            }
        }
        tab.languageChosen = language != null
        tab.noteId = saved.noteId
        tab.document.restoreBookmarks(saved.bookmarks)
        tab.document.setCarets(listOf(Caret(saved.anchor, saved.head)))
        tab.view(Pane.First).scrollToLine(saved.topLine)
        return tab
    }

    private fun scheduleAutosave() {
        autosave?.cancel()
        autosave = scope.launch {
            delay(AUTOSAVE_DELAY_MILLIS)
            saveSession()
        }
    }

    private suspend fun saveSession() {
        sync.capture()
        sync.save()
        val tabs = current.tabs.filterNot { it.isBlank }
        val backups = HashMap<Tab, Rope>()
        val saved = tabs.map { tab ->
            val text = tab.document.text
            val needsBackup = tab.isModified || tab.file == null
            if (needsBackup && tab.backedUp !== text) backups[tab] = text
            val caret = tab.document.primary
            SavedTab(
                id = tab.id,
                title = tab.title,
                file = tab.file,
                hasBackup = needsBackup,
                encoding = tab.encoding,
                lineEnding = tab.lineEnding,
                languageId = tab.language.id.takeIf { tab.languageChosen },
                anchor = caret.anchor,
                head = caret.head,
                topLine = tab.view(Pane.First).topLine,
                bookmarks = tab.document.bookmarks,
                modifiedAt = tab.modifiedAt,
                noteId = tab.noteId,
            )
        }
        try {
            storage.saveSession(SavedSession(saved, current.activeTabId, current.reader?.file), backups.mapKeys { it.key.id })
            backups.forEach { (tab, text) -> tab.backedUp = text }
        } catch (error: okio.IOException) {
            notify("Could not back up unsaved text. ${error.message.orEmpty()}")
        }
    }

    // Tabs

    @OptIn(ExperimentalUuidApi::class)
    private fun newId() = Uuid.random().toString()

    private fun newTab(): Tab {
        untitledCount++
        val title = if (untitledCount == 1) "Untitled" else "Untitled $untitledCount"
        return createTab(newId(), title, Rope.EMPTY, null, current.settings.newFileEncoding, current.settings.newFileLineEnding, null)
    }

    /** Puts text that is not in any file yet into a new tab. */
    private fun addText(title: String, text: String) {
        val settings = current.settings
        val tab = createTab(newId(), title, Rope.of(text), null, settings.newFileEncoding, settings.newFileLineEnding, null)
        tab.document.markUnsaved()
        addTab(tab)
    }

    private fun createTab(
        id: String, title: String, text: Rope, file: FileRef?, encoding: TextEncoding, lineEnding: LineEnding, language: Language?,
    ): Tab {
        val chosen = language ?: if (text.length > MAX_HIGHLIGHT_LENGTH) Languages.PlainText else Languages.forFileName(title)
        val tab = Tab(id, title, text, file, encoding, lineEnding, chosen)
        tab.commands.rules = rulesFor(chosen, current.settings)
        tab.commands.onStep = { if (!isPlayingMacro) recorder.record(it) }
        tab.document.onUpdate { scheduleAutosave() }
        tab.document.onTextChange { if (current.find.isOpen && tab === current.currentTab) refreshMatches(jump = false) }
        return tab
    }

    private fun addTab(tab: Tab) {
        mutableState.update { state ->
            val replaced = state.currentTab?.takeIf { it.isBlank && tab.file != null }
            val tabs = if (replaced == null) state.tabs + tab else state.tabs.map { if (it === replaced) tab else it }
            fun swap(id: String?) = if (replaced != null && id == replaced.id) tab.id else id
            state.copy(tabs = tabs, activeTabId = swap(state.activeTabId), secondTabId = swap(state.secondTabId))
        }
        select(tab.id, current.focusedPane)
    }

    private fun select(id: String, pane: Pane) {
        if (current.tab(id) == null) return
        mutableState.update {
            if (pane == Pane.Second && it.isSplit) it.copy(secondTabId = id, focusedPane = pane)
            else it.copy(activeTabId = id, focusedPane = Pane.First)
        }
        afterTabSwitch()
    }

    private fun afterTabSwitch() {
        findOrigin = current.currentTab?.document?.primary?.start ?: 0
        if (current.find.isOpen) refreshMatches(jump = false)
        scheduleAutosave()
    }

    private fun cycle(step: Int) {
        val tabs = current.tabs
        val index = tabs.indexOf(current.currentTab)
        if (index >= 0) select(tabs[(index + step).mod(tabs.size)].id, current.focusedPane)
    }

    private fun focus(pane: Pane) {
        if (pane == current.focusedPane) return
        mutableState.update { it.copy(focusedPane = pane) }
        afterTabSwitch()
    }

    private fun toggleSplit() = mutableState.update { state ->
        if (state.isSplit) {
            state.copy(secondTabId = null, focusedPane = Pane.First)
        } else {
            val other = state.tabs.firstOrNull { it.id != state.activeTabId } ?: state.tab(state.activeTabId)
            state.copy(secondTabId = other?.id)
        }
    }

    private suspend fun requestClose(id: String) {
        val tab = current.tab(id) ?: return
        if (sync.close(tab)) return
        val hasText = tab.document.text.length > 0
        if (tab.isModified && (hasText || tab.file != null)) {
            mutableState.update { it.copy(dialog = AppDialog.UnsavedChanges(tab.id, tab.title)) }
        } else {
            close(tab)
        }
    }

    private fun close(tab: Tab) {
        val index = current.tabs.indexOf(tab)
        if (index < 0) return
        aloud.tabClosed(tab.id)
        val rest = (current.tabs - tab).ifEmpty {
            untitledCount = 0
            listOf(newTab())
        }
        val neighbour = rest[index.coerceAtMost(rest.lastIndex)].id
        mutableState.update { state ->
            state.copy(
                tabs = rest,
                activeTabId = if (state.activeTabId == tab.id) neighbour else state.activeTabId,
                secondTabId = if (state.secondTabId == tab.id) neighbour else state.secondTabId,
            )
        }
        afterTabSwitch()
    }

    private inner class NoteTabs : SyncHost {
        override fun openNote(id: String, note: Note, select: Boolean) {
            current.tabs.firstOrNull { it.noteId == id }?.let {
                closeDialog()
                return if (select) select(it.id, current.focusedPane) else Unit
            }
            val settings = current.settings
            val language = note.language?.let { Languages.byId(it) }
            val tab = createTab(newId(), note.title, Rope.of(note.text), null, settings.newFileEncoding, settings.newFileLineEnding, language)
            tab.languageChosen = language != null
            tab.noteId = id
            tab.document.markUnsaved()
            if (select) addTab(tab) else mutableState.update { it.copy(tabs = it.tabs + tab) }
        }

        override fun showNote(tab: Tab, note: Note) {
            tab.title = note.title
            if (tab.document.text.toString() != note.text) tab.document.replaceAll(Rope.of(note.text))
            val language = note.language?.let { Languages.byId(it) }
            tab.languageChosen = language != null
            if (language != null && language != tab.language) applyLanguage(tab, language)
        }

        override fun closeTab(tab: Tab) = close(tab)
        override fun newId() = this@NotepadStore.newId()
        override fun notify(text: String) = this@NotepadStore.notify(text)
        override suspend fun saveSession() = this@NotepadStore.saveSession()
    }

    // Files

    private suspend fun open(file: FileRef) {
        current.tabs.firstOrNull { it.file?.isSameFileAs(file) == true }?.let {
            closeDialog()
            closeBook()
            return select(it.id, current.focusedPane)
        }
        mutableState.update { it.copy(isBusy = true, dialog = null) }
        val loaded = files.read(file)
        reader.formatOf(file.name, loaded.bytes)?.let { format ->
            aloud.stop()
            reader.open(format, file, loaded.bytes)
            mutableState.update { it.copy(isBusy = false) }
            rememberRecent(file)
            return scheduleAutosave()
        }
        closeBook()
        val decoded = withContext(worker) { TextCodec.decode(loaded.bytes, defaultLineEnding = current.settings.newFileLineEnding) }
        val tab = createTab(newId(), file.name, decoded.text, file, decoded.encoding, decoded.lineEnding, null)
        tab.modifiedAt = loaded.modifiedAt
        mutableState.update { it.copy(isBusy = false) }
        addTab(tab)
        rememberRecent(file)
        when {
            decoded.looksBinary -> notify("${file.name} does not look like a text file. Saving it may damage it.")
            decoded.mixedLineEndings -> notify("${file.name} mixes line endings. Saving will use ${decoded.lineEnding.label}.")
        }
    }

    private fun openWebPage(typed: String) {
        val web = web ?: return
        fun show(isLoading: Boolean, error: String? = null) =
            mutableState.update { it.copy(dialog = AppDialog.OpenWebPage(typed, isLoading, error)) }
        val address = webAddress(typed) ?: return show(isLoading = false, "This is not a web address.")
        webJob?.cancel()
        show(isLoading = true)
        webJob = scope.launch {
            try {
                val book = web.fetch(address)
                // The address stands for the place of the file, so opening it again replaces it in the recent files.
                open(files.ownFile(book.file.toString(), book.file.name).copy(location = book.address))
                web.keepOnly(current.recentFiles.map { it.file.location } + book.address)
            } catch (error: WebException) {
                show(isLoading = false, error.message)
            } catch (error: FileAccessException) {
                mutableState.update { it.copy(isBusy = false) }
                show(isLoading = false, error.message)
            }
        }
    }

    private suspend fun openSharedText(text: String) {
        val address = if ("://" in text && text.length < MAX_SHARED_LINK) webAddress(text) else null
        if (address != null && web != null) return openWebPage(address)
        closeDialog()
        closeBook()
        if (current.currentTab?.isBlank != true) addTab(newTab())
        current.currentView?.type(text)
    }

    private suspend fun rememberRecent(file: FileRef) {
        val recent = current.recentFiles.withOpened(file, Clock.System.now().toEpochMilliseconds())
        mutableState.update { it.copy(recentFiles = recent) }
        storage.saveRecentFiles(recent)
    }

    /** Returns true when the text reached its file. Otherwise a dialog or notice explains why. */
    private suspend fun save(tab: Tab, saveAs: Boolean = false, acceptLoss: Boolean = false, overwrite: Boolean = false): Boolean {
        if (tab.isSaving) return false
        tab.isSaving = true
        try {
            val snapshot = tab.document.text
            val encoding = tab.encoding
            val lineEnding = tab.lineEnding
            val encoded = withContext(worker) { TextCodec.encode(snapshot, encoding, lineEnding) }
            if (encoded.unmappable > 0 && !acceptLoss) {
                mutableState.update { it.copy(dialog = AppDialog.CharactersLost(tab.id, encoding, encoded.unmappable, saveAs)) }
                return false
            }
            val known = tab.file
            val target = if (saveAs || known == null) {
                files.pickToSave(if (known == null) suggestedName(snapshot) else tab.title) ?: return false
            } else {
                val now = files.modifiedAt(known)
                if (!overwrite && tab.modifiedAt != null && now != null && now != tab.modifiedAt) {
                    mutableState.update { it.copy(dialog = AppDialog.FileChangedOnDisk(tab.id, tab.title)) }
                    return false
                }
                known
            }
            val saved = files.write(target, encoded.bytes)
            sync.becomesFile(tab)
            tab.file = saved.file
            tab.title = saved.file.name
            tab.modifiedAt = saved.modifiedAt
            tab.formatChanged = tab.encoding != encoding || tab.lineEnding != lineEnding
            tab.document.markSaved(snapshot)
            if (!tab.languageChosen && snapshot.length <= MAX_HIGHLIGHT_LENGTH) applyLanguage(tab, Languages.forFileName(tab.title))
            rememberRecent(saved.file)
            return true
        } finally {
            tab.isSaving = false
        }
    }

    private suspend fun reload(tab: Tab, encoding: TextEncoding) {
        val file = tab.file ?: return notify("Save the file first, then reopen it with another encoding.")
        val loaded = files.read(file)
        val decoded = withContext(worker) { TextCodec.decode(loaded.bytes, encoding) }
        tab.document.replaceAll(decoded.text)
        tab.document.markSaved()
        tab.encoding = encoding
        tab.lineEnding = decoded.lineEnding
        tab.formatChanged = false
        tab.modifiedAt = loaded.modifiedAt
        if (decoded.malformed) notify("Some characters do not fit ${encoding.label}. Another encoding may read this file better.")
    }

    private fun suggestedName(text: Rope): String {
        val firstLine = text.substring(0, minOf(text.length, 200)).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        return fileName(firstLine) + ".txt"
    }

    private fun fileName(text: String): String {
        val clean = text.map { if (it.isLetterOrDigit() || it in " -_") it else ' ' }.joinToString("")
        val name = clean.split(' ').filter { it.isNotEmpty() }.joinToString(" ").take(40).trim()
        return name.ifEmpty { "Untitled" }
    }

    private suspend fun exportHtml() {
        val tab = current.currentTab ?: return
        val snapshot = tab.document.text
        val name = tab.title.substringBeforeLast('.')
        val target = files.pickToSave("$name.html") ?: return
        val html = withContext(worker) {
            TextExport.toHtml(snapshot, tab.title, tab.language, current.settings.lineNumbers).encodeToByteArray()
        }
        files.write(target, html)
        notify("Exported ${target.name}.")
    }

    private suspend fun shareCurrent() {
        val tab = current.currentTab ?: return
        val snapshot = tab.document.text
        val bytes = withContext(worker) { TextCodec.encode(snapshot, TextEncoding.Utf8, LineEnding.Lf).bytes }
        try {
            share?.invoke(if (tab.file == null) suggestedName(snapshot) else tab.title, bytes)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            notify("Could not share the file.")
        }
    }

    // Format and settings

    private fun changeFormat(change: (Tab) -> Unit) {
        closeDialog()
        val tab = current.currentTab ?: return
        val before = tab.encoding to tab.lineEnding
        change(tab)
        if (before != tab.encoding to tab.lineEnding && !tab.isBlank) tab.formatChanged = true
        scheduleAutosave()
    }

    private fun applyLanguage(tab: Tab, language: Language) {
        tab.language = language
        tab.views().forEach { it.setLanguage(language) }
        tab.commands.rules = rulesFor(language, current.settings)
    }

    private fun rulesFor(language: Language, settings: Settings) = EditingRules(
        tabSize = settings.tabSize,
        useSpaces = settings.tabsAsSpaces,
        autoIndent = settings.autoIndent,
        lineComment = language.lineComment,
    )

    private suspend fun changeSettings(change: (Settings) -> Settings) {
        val settings = change(current.settings)
        if (settings == current.settings) return
        mutableState.update { it.copy(settings = settings) }
        current.tabs.forEach { it.commands.rules = rulesFor(it.language, settings) }
        storage.saveSettings(settings)
    }

    // Find and replace

    private fun openFind(replace: Boolean) {
        val tab = current.currentTab ?: return
        val caret = tab.document.primary
        findOrigin = caret.start
        val selected = if (caret.isCollapsed || caret.end - caret.start > 200) "" else tab.document.text.substring(caret.start, caret.end)
        mutableState.update { state ->
            val query = if (selected.isEmpty() || '\n' in selected) state.find.query else state.find.query.copy(pattern = selected)
            state.copy(find = state.find.copy(isOpen = true, showReplace = replace, query = query), distractionFree = false)
        }
        refreshMatches(jump = false)
    }

    private fun closeFind() {
        findJob?.cancel()
        mutableState.update { it.copy(find = it.find.copy(isOpen = false)) }
        clearMatches()
    }

    private fun clearMatches() = current.tabs.forEach { tab ->
        tab.views().forEach {
            it.matches = emptyList()
            it.currentMatch = null
        }
    }

    private fun refreshMatches(jump: Boolean) {
        val tab = current.currentTab ?: return
        val query = current.find.query
        findJob?.cancel()
        findJob = scope.launch {
            delay(FIND_DELAY_MILLIS)
            val text = tab.document.text
            val result = withContext(worker) { search.findAll(text.toString(), query) }
            if (tab.document.text !== text || current.currentTab !== tab) return@launch
            clearMatches()
            val matches = (result as? SearchResult.Matches)?.items.orEmpty()
            tab.views().forEach { it.matches = matches }
            mutableState.update {
                it.copy(
                    find = it.find.copy(
                        matchCount = matches.size,
                        currentIndex = -1,
                        isTruncated = (result as? SearchResult.Matches)?.truncated == true,
                        error = describe(result),
                    ),
                )
            }
            if (jump && matches.isNotEmpty()) {
                show(tab, matches, matches.indexOfFirst { it.start >= findOrigin }.coerceAtLeast(0))
            } else {
                val caret = tab.document.primary
                val index = matches.binarySearch { it.start.compareTo(caret.start) }
                if (index >= 0 && matches[index].end == caret.end) mark(matches, index)
            }
        }
    }

    private fun show(tab: Tab, matches: List<TextMatch>, index: Int) {
        current.currentView?.takeIf { it.document === tab.document }?.show(matches[index])
        mark(matches, index)
    }

    private fun mark(matches: List<TextMatch>, index: Int) {
        current.currentTab?.views()?.forEach { it.currentMatch = matches[index] }
        mutableState.update { it.copy(find = it.find.copy(currentIndex = index)) }
    }

    private suspend fun findNext(forward: Boolean) {
        if (current.find.query.pattern.isEmpty()) return openFind(current.find.showReplace)
        if (!current.find.isOpen) {
            mutableState.update { it.copy(find = it.find.copy(isOpen = true, showReplace = false)) }
            refreshMatches(jump = false)
        }
        findJob?.join()
        val tab = current.currentTab ?: return
        val matches = tab.view(Pane.First).matches
        if (matches.isEmpty()) return
        val caret = tab.document.primary
        val index = if (forward) {
            matches.indexOfFirst { it.start >= caret.end && (it.start > caret.start || it.end > caret.start) }.let { if (it < 0) 0 else it }
        } else {
            matches.indexOfLast { it.end <= caret.start && it.start < caret.start }.let { if (it < 0) matches.lastIndex else it }
        }
        findOrigin = matches[index].start
        show(tab, matches, index)
    }

    private suspend fun replaceCurrent() {
        findJob?.join()
        val tab = current.currentTab ?: return
        val find = current.find
        val caret = tab.document.primary
        val match = tab.view(Pane.First).matches.firstOrNull { it.start == caret.start && it.end == caret.end } ?: return findNext(true)
        val edits = replacements(tab, find, only = match) ?: return
        if (edits.isEmpty()) return
        tab.document.apply(edits)
        refreshMatches(jump = false)
        findNext(true)
    }

    private suspend fun replaceAllMatches() {
        val tab = current.currentTab ?: return
        val edits = replacements(tab, current.find) ?: return
        if (edits.isEmpty()) return notify("No matches to replace.")
        val before = tab.document.primary.head
        val shift = edits.takeWhile { it.end <= before }.sumOf { it.text.length - (it.end - it.start) }
        tab.document.apply(edits, caretsAfter = listOf(Caret(before + shift)), primaryAfter = 0)
        notify(if (edits.size == 1) "Replaced 1 match." else "Replaced ${edits.size} matches.")
    }

    private suspend fun replacements(tab: Tab, find: FindState, only: TextMatch? = null): List<TextEdit>? {
        val text = tab.document.text
        val result = withContext(worker) { search.replaceAll(text.toString(), find.query, find.replacement, only) }
        // The text changed while the search ran, so its positions no longer fit.
        if (tab.document.text !== text) return null
        return when (result) {
            is ReplaceResult.Done -> result.edits
            is ReplaceResult.Failed -> null.also { describe(result.reason)?.let { message -> notify("$message.") } }
        }
    }

    private suspend fun searchOpenFiles(query: SearchQuery) {
        val snapshots = current.tabs.map { it to it.document.text }
        mutableState.update { it.copy(isBusy = true) }
        val (found, problem) = withContext(worker) {
            val lines = ArrayList<FoundLine>()
            var failure: SearchResult? = null
            for ((tab, text) in snapshots) {
                val result = search.findAll(text.toString(), query, limit = MAX_FOUND_LINES)
                if (result !is SearchResult.Matches) {
                    failure = result
                    break
                }
                result.items.mapTo(lines) { foundLine(tab, text, it) }
                if (lines.size >= MAX_FOUND_LINES) break
            }
            lines.take(MAX_FOUND_LINES) to failure
        }
        mutableState.update { it.copy(isBusy = false, searchResults = found) }
        problem?.let { describe(it) }?.let { notify("$it.") }
    }

    private fun foundLine(tab: Tab, text: Rope, match: TextMatch): FoundLine {
        val line = text.lineAt(match.start)
        val lineStart = text.lineStart(line)
        val from = maxOf(lineStart, match.start - 40)
        val raw = text.substring(from, minOf(text.lineEnd(line), from + 200))
        val trimmed = raw.trimStart()
        val start = (match.start - from - (raw.length - trimmed.length)).coerceIn(0, trimmed.length)
        val end = (start + match.end - match.start).coerceIn(start, trimmed.length)
        return FoundLine(tab.id, tab.title, line + 1, trimmed, match, start until end)
    }

    // Macros and compare

    private fun toggleRecording() {
        if (recorder.isRecording) {
            lastMacro = recorder.stop()
            notify(if (lastMacro.isEmpty()) "Nothing was recorded." else "Macro recorded. Play it from Edit, Macros.")
        } else {
            recorder.start()
        }
        mutableState.update { it.copy(isRecordingMacro = recorder.isRecording, hasLastMacro = lastMacro.isNotEmpty()) }
    }

    private fun playMacro(steps: List<MacroStep>, times: Int) {
        val tab = current.currentTab ?: return
        if (steps.isEmpty() || recorder.isRecording) return
        isPlayingMacro = true
        try {
            tab.commands.play(steps, times.coerceIn(1, 10_000))
        } finally {
            isPlayingMacro = false
        }
        current.currentView?.revealCaret()
    }

    private suspend fun updateMacros(change: (List<SavedMacro>) -> List<SavedMacro>) {
        mutableState.update { it.copy(macros = change(it.macros)) }
        storage.saveMacros(current.macros)
    }

    private suspend fun compareWith(otherId: String) {
        // The other tab goes on the left, so what the current one adds reads as added.
        val left = current.tab(otherId) ?: return
        val right = current.currentTab ?: return
        val leftText = left.document.text
        val rightText = right.document.text
        mutableState.update { it.copy(isBusy = true, dialog = null) }
        val result = withContext(worker) { LineDiff.compare(leftText, rightText) }
        mutableState.update { it.copy(isBusy = false, dialog = AppDialog.Comparison(left, right, leftText, rightText, result)) }
    }

    // Dialogs and notices

    private fun closeDialog() = mutableState.update { it.copy(dialog = null) }

    private suspend fun closeDialogFor(tabId: String, action: suspend (Tab) -> Unit) {
        closeDialog()
        current.tab(tabId)?.let { action(it) }
    }

    private fun notify(text: String) = mutableState.update { it.copy(notice = Notice(++noticeCount, text)) }

    private companion object {
        const val AUTOSAVE_DELAY_MILLIS = 1_000L
        const val FIND_DELAY_MILLIS = 120L
        const val MAX_FOUND_LINES = 1_000

        /** Longer texts are worth keeping as they are, even when they have a link in them. */
        const val MAX_SHARED_LINK = 600
        const val MAX_HIGHLIGHT_LENGTH = 10_000_000
        const val MAX_LOOKUP_WORDS = 40
    }
}

/** What went wrong with a search, or null when nothing did. */
internal fun describe(result: SearchResult): String? = when (result) {
    is SearchResult.Matches -> null
    is SearchResult.InvalidPattern -> "Invalid pattern"
    SearchResult.TooComplex -> "This pattern is too slow for this file"
}
