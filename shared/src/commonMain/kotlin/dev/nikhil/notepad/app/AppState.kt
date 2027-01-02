package dev.nikhil.notepad.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.RecentFile
import dev.nikhil.notepad.data.SavedMacro
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.editor.EditorState
import dev.nikhil.notepad.text.DiffResult
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.EditorCommands
import dev.nikhil.notepad.text.Language
import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.SearchQuery
import dev.nikhil.notepad.text.TextDocument
import dev.nikhil.notepad.text.TextEncoding
import dev.nikhil.notepad.text.TextMatch

enum class Pane { First, Second }

/** One open document. Each pane has its own scroll position, but text and undo are shared. */
@Stable
class Tab(
    val id: String,
    title: String,
    text: Rope,
    file: FileRef? = null,
    encoding: TextEncoding = TextEncoding.Utf8,
    lineEnding: LineEnding = LineEnding.Lf,
    language: Language,
) {
    var title by mutableStateOf(title)
    var file by mutableStateOf(file)
    var encoding by mutableStateOf(encoding)
    var lineEnding by mutableStateOf(lineEnding)
    var language by mutableStateOf(language)

    /** True when the user picked the language, so a new file name does not change it. */
    var languageChosen = false

    /** Set when encoding or line endings changed, which also has to reach the file. */
    var formatChanged by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    var modifiedAt: Long? = null

    /** The synced note in this tab, if any. */
    var noteId: String? = null
    internal var captured: Captured? = null

    /** Text of the last backup, to skip writing it again. */
    var backedUp: Rope? = null

    val document = TextDocument(text)
    val commands = EditorCommands(document)
    private val views = mapOf(
        Pane.First to EditorState(document, commands, language),
        Pane.Second to EditorState(document, commands, language),
    )

    fun view(pane: Pane): EditorState = views.getValue(pane)
    fun views(): Collection<EditorState> = views.values

    /** Reads [EditorState.version], so composables that call it follow the document. */
    val isModified: Boolean
        get() {
            view(Pane.First).version
            return formatChanged || document.isModified
        }

    /** An empty tab that was never used. Opening a file takes its place. */
    val isBlank: Boolean get() = file == null && document.text.isEmpty() && !isModified
}

/** State of the find bar. */
data class FindState(
    val isOpen: Boolean = false,
    val showReplace: Boolean = false,
    val query: SearchQuery = SearchQuery(""),
    val replacement: String = "",
    val matchCount: Int = 0,
    val currentIndex: Int = -1,
    val isTruncated: Boolean = false,
    val error: String? = null,
)

data class FoundLine(val tabId: String, val tabTitle: String, val line: Int, val preview: String, val match: TextMatch, val previewMatch: IntRange)

sealed interface AppDialog {
    data object Settings : AppDialog
    data object RecentFiles : AppDialog

    /** @property error why the last try failed. */
    data class OpenWebPage(val address: String = "", val isLoading: Boolean = false, val error: String? = null) : AppDialog
    data object GoToLine : AppDialog
    data object SearchOpenFiles : AppDialog
    data object ChooseLanguage : AppDialog
    data object ChooseLineEnding : AppDialog
    data object ChooseEncoding : AppDialog
    data object ChooseCompare : AppDialog
    data object Voices : AppDialog
    data object Translate : AppDialog
    data object BookContents : AppDialog
    data object PageLook : AppDialog
    data object SearchBook : AppDialog
    data object BookNote : AppDialog
    data class EditParagraph(val block: Int) : AppDialog
    data object SyncAccount : AppDialog
    data object SyncedNotes : AppDialog
    data object Trash : AppDialog

    /** @property title of the note when it is only one. */
    data class DeleteNotes(val ids: Set<String>, val title: String? = null) : AppDialog
    data class DeleteForever(val ids: Set<String>, val title: String? = null) : AppDialog
    data object DeveloperFiles : AppDialog
    data class DeleteFile(val id: String, val name: String) : AppDialog
    data object DeleteAccount : AppDialog
    data object ChangePassphrase : AppDialog
    data object Macros : AppDialog
    data object Shortcuts : AppDialog
    data object About : AppDialog
    data object Licences : AppDialog
    data class UnsavedChanges(val tabId: String, val title: String) : AppDialog
    data class FileChangedOnDisk(val tabId: String, val title: String) : AppDialog
    data class CharactersLost(val tabId: String, val encoding: TextEncoding, val count: Int, val saveAs: Boolean) : AppDialog
    data class Comparison(val left: Tab, val right: Tab, val leftText: Rope, val rightText: Rope, val result: DiffResult) : AppDialog
}

/** A short notice at the bottom. [id] tells two equal messages apart. */
data class Notice(val id: Long, val text: String)

data class AppState(
    val isLoaded: Boolean = false,
    val tabs: List<Tab> = emptyList(),
    val activeTabId: String? = null,
    val secondTabId: String? = null,
    val focusedPane: Pane = Pane.First,
    val settings: Settings = Settings(),
    val recentFiles: List<RecentFile> = emptyList(),
    val macros: List<SavedMacro> = emptyList(),
    val isRecordingMacro: Boolean = false,
    val hasLastMacro: Boolean = false,
    val find: FindState = FindState(),
    val searchResults: List<FoundLine>? = null,
    val dialog: AppDialog? = null,
    val notice: Notice? = null,
    val distractionFree: Boolean = false,
    val isBusy: Boolean = false,
    /** The open book, which covers the editor. */
    val reader: ReaderState? = null,
    val speech: SpeechState = SpeechState(),
    val translation: TranslationState = TranslationState(),
    val sync: SyncState = SyncState(),
    val developer: DeveloperState = DeveloperState(),
) {
    val isSplit: Boolean get() = secondTabId != null

    fun tab(id: String?): Tab? = tabs.firstOrNull { it.id == id }

    /** The tab that commands act on: the one in the pane that has the focus. */
    val currentTab: Tab? get() = if (focusedPane == Pane.Second) tab(secondTabId) ?: tab(activeTabId) else tab(activeTabId)
    val currentView: EditorState? get() = currentTab?.view(if (isSplit) focusedPane else Pane.First)
}

/** Everything the user can ask for. The interface sends these to [NotepadStore.dispatch]. */
sealed interface AppIntent {
    data object NewTab : AppIntent
    data object OpenFiles : AppIntent
    data class OpenFile(val file: FileRef) : AppIntent

    /** Opens a web page, or a book file on the web, as a book. */
    data class OpenWebPage(val address: String) : AppIntent

    /** Text from another app: a link opens as a book, and anything else in a new tab. */
    data class OpenSharedText(val text: String) : AppIntent
    data object Save : AppIntent
    data object SaveAs : AppIntent
    data object SaveAll : AppIntent
    data class ConfirmLostCharacters(val tabId: String, val saveAs: Boolean) : AppIntent
    data class OverwriteChangedFile(val tabId: String) : AppIntent
    data class ReloadFromDisk(val tabId: String) : AppIntent

    data class SelectTab(val id: String, val pane: Pane? = null) : AppIntent
    data class CycleTab(val step: Int) : AppIntent
    data class CloseTab(val id: String) : AppIntent
    data class CloseWithoutSaving(val id: String) : AppIntent
    data class SaveAndClose(val id: String) : AppIntent
    data class FocusPane(val pane: Pane) : AppIntent
    data object ToggleSplit : AppIntent

    data class Edit(val action: EditorAction) : AppIntent
    data class InsertText(val text: String) : AppIntent
    data object InsertDateTime : AppIntent
    data class GoTo(val line: Int, val column: Int = 1) : AppIntent

    data class OpenFind(val replace: Boolean) : AppIntent
    data object CloseFind : AppIntent
    data class SetQuery(val query: SearchQuery) : AppIntent
    data class SetReplacement(val text: String) : AppIntent
    data class FindNext(val forward: Boolean = true) : AppIntent
    data object ReplaceCurrent : AppIntent
    data object ReplaceAllMatches : AppIntent
    data class SearchOpenFiles(val query: SearchQuery) : AppIntent
    data class ShowFound(val found: FoundLine) : AppIntent

    data class SetLanguage(val language: Language) : AppIntent
    data class SetLineEnding(val lineEnding: LineEnding) : AppIntent
    data class ConvertEncoding(val encoding: TextEncoding) : AppIntent
    data class ReopenWithEncoding(val encoding: TextEncoding) : AppIntent

    data class ChangeSettings(val change: (Settings) -> Settings) : AppIntent
    data class Zoom(val steps: Int) : AppIntent
    data object ResetZoom : AppIntent
    data object ToggleDistractionFree : AppIntent

    data object ToggleMacroRecording : AppIntent
    data class PlayLastMacro(val times: Int = 1) : AppIntent
    data class PlayMacro(val macro: SavedMacro, val times: Int = 1) : AppIntent
    data class SaveLastMacro(val name: String) : AppIntent
    data class DeleteMacro(val macro: SavedMacro) : AppIntent

    data class CompareWith(val tabId: String) : AppIntent
    data object ExportHtml : AppIntent
    data object Share : AppIntent

    data class ShowDialog(val dialog: AppDialog) : AppIntent
    data object CloseDialog : AppIntent
    data class DismissNotice(val id: Long) : AppIntent
    data object ForgetRecentFiles : AppIntent
}
