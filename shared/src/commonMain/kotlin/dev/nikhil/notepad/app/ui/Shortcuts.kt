package dev.nikhil.notepad.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.text.EditorAction

/** App-wide shortcuts. Keys that edit text live in the editor module. */
internal fun shortcutFor(event: KeyEvent, state: AppState, usesCommandKey: Boolean): AppIntent? {
    if (event.type != KeyEventType.KeyDown) return null
    val shift = event.isShiftPressed
    val command = if (usesCommandKey) event.isMetaPressed else event.isCtrlPressed
    // AltGr arrives as Control plus Alt on Windows and has to keep typing characters.
    if (command && event.isAltPressed) return null
    if (state.reader != null) return readerShortcut(event.key, command, shift, state)
    if (event.isCtrlPressed && event.key == Key.Tab) return AppIntent.CycleTab(if (shift) -1 else 1)
    if (command) return commandShortcut(event.key, shift, state)
    if (event.isAltPressed) {
        return if (event.key == Key.Z && !usesCommandKey) AppIntent.ChangeSettings { it.copy(wordWrap = !it.wordWrap) } else null
    }
    return when (event.key) {
        Key.F2 -> AppIntent.Edit(if (shift) EditorAction.PreviousBookmark else EditorAction.NextBookmark)
        Key.F3 -> AppIntent.FindNext(forward = !shift)
        Key.F5 -> AppIntent.InsertDateTime
        Key.F8 -> AppIntent.PlayLastMacro()
        Key.F9 -> readAloudKey(state)
        Key.F11 -> AppIntent.ToggleDistractionFree
        Key.Escape ->
            if ((state.currentTab?.document?.carets?.size ?: 1) > 1) AppIntent.Edit(EditorAction.SingleCaret) else backIntent(state)
        else -> null
    }
}

/** What the system's back gesture closes, or null when it should leave the app. */
fun backIntent(state: AppState): AppIntent? = when {
    state.dialog is AppDialog.Comparison -> AppIntent.CloseDialog
    state.reader?.selection != null -> ReaderIntent.Select(null)
    state.reader != null -> ReaderIntent.CloseBook
    state.find.isOpen -> AppIntent.CloseFind
    state.distractionFree -> AppIntent.ToggleDistractionFree
    else -> null
}

private fun readAloudKey(state: AppState): AppIntent = if (state.speech.source == null) SpeechIntent.Start else SpeechIntent.PlayOrPause

private fun readerShortcut(key: Key, command: Boolean, shift: Boolean, state: AppState): AppIntent? = when {
    command -> when (key) {
        Key.O -> if (shift) AppIntent.ShowDialog(AppDialog.OpenWebPage()) else AppIntent.OpenFiles
        Key.B -> ReaderIntent.ToggleBookmark
        Key.F -> AppIntent.ShowDialog(AppDialog.SearchBook)
        Key.W, Key.F4 -> ReaderIntent.CloseBook
        Key.Equals, Key.Plus, Key.NumPadAdd -> pageZoom(1)
        Key.Minus, Key.NumPadSubtract -> pageZoom(-1)
        else -> null
    }
    key == Key.F9 -> readAloudKey(state)
    key == Key.Escape -> backIntent(state)
    key == Key.DirectionLeft -> ReaderIntent.TurnChapter(-1)
    key == Key.DirectionRight -> ReaderIntent.TurnChapter(1)
    else -> null
}

private fun pageZoom(step: Int) = AppIntent.ChangeSettings { it.copy(page = it.page.withFontSize(it.page.fontSize + step)) }

private fun commandShortcut(key: Key, shift: Boolean, state: AppState): AppIntent? = when (key) {
    Key.N, Key.T -> AppIntent.NewTab
    Key.O -> if (shift) AppIntent.ShowDialog(AppDialog.OpenWebPage()) else AppIntent.OpenFiles
    Key.S -> if (shift) AppIntent.SaveAs else AppIntent.Save
    Key.W, Key.F4 -> state.currentTab?.let { AppIntent.CloseTab(it.id) }
    Key.F -> if (shift) AppIntent.ShowDialog(AppDialog.SearchOpenFiles) else AppIntent.OpenFind(replace = false)
    Key.H, Key.R -> AppIntent.OpenFind(replace = true)
    Key.G -> AppIntent.ShowDialog(AppDialog.GoToLine)
    Key.Comma -> AppIntent.ShowDialog(AppDialog.Settings)
    Key.PageDown -> AppIntent.CycleTab(1)
    Key.PageUp -> AppIntent.CycleTab(-1)
    Key.Equals, Key.Plus, Key.NumPadAdd -> AppIntent.Zoom(1)
    Key.Minus, Key.NumPadSubtract -> AppIntent.Zoom(-1)
    Key.Zero, Key.NumPad0 -> AppIntent.ResetZoom
    else -> null
}

/** The list in the "Keyboard shortcuts" dialog. */
internal fun shortcutGroups(usesCommandKey: Boolean): List<Pair<String, List<Pair<String, String>>>> {
    val command = if (usesCommandKey) "Cmd" else "Ctrl"
    val word = if (usesCommandKey) "Option" else "Ctrl"
    val alt = if (usesCommandKey) "Option" else "Alt"
    val column = if (usesCommandKey) "Cmd+Option" else "Alt+Shift"
    return listOf(
        "Files and tabs" to listOf(
            "New tab" to "$command+N",
            "Open" to "$command+O",
            "Open web page" to "$command+Shift+O",
            "Save" to "$command+S",
            "Save as" to "$command+Shift+S",
            "Close tab" to "$command+W",
            "Next or previous tab" to "Ctrl+Tab, Ctrl+Shift+Tab",
        ),
        "Finding" to listOf(
            "Find" to "$command+F",
            "Replace" to "$command+H",
            "Next or previous match" to "F3, Shift+F3",
            "Search open files" to "$command+Shift+F",
            "Go to line" to "$command+G",
            "Toggle bookmark" to "$command+B",
            "Next or previous bookmark" to "F2, Shift+F2",
        ),
        "Editing" to listOf(
            "Undo, redo" to "$command+Z, $command+${if (usesCommandKey) "Shift+Z" else "Y"}",
            "Move by word" to "$word+Left, $word+Right",
            "Move line" to "$alt+Up, $alt+Down",
            "Delete line" to "$command+Shift+K",
            "Join lines" to "$command+J",
            "Toggle comment" to "$command+/",
            "Upper or lower case" to "$command+Shift+U, $command+U",
            "Insert date and time" to "F5",
            "Play last macro" to "F8",
        ),
        "Several carets" to listOf(
            "Add caret above or below" to "$column+Up, $column+Down",
            "Add or remove a caret" to "$command+Click",
            "Select a column" to "$alt+Drag",
            "Select next match" to "$command+D",
            "Select all matches" to "$command+Shift+L",
            "Back to one caret" to "Esc",
        ),
        "Books and reading aloud" to listOf(
            "Read aloud, pause" to "F9",
            "Previous or next chapter" to "Left, Right",
            "Bookmark in a book" to "$command+B",
            "Search the book" to "$command+F",
            "Close the book" to "Esc",
        ),
        "View" to listOf(
            "Zoom" to "$command+Plus, $command+Minus, $command+0",
            "Word wrap" to if (usesCommandKey) "View menu" else "Alt+Z",
            "Distraction-free" to "F11",
            "Settings" to "$command+,",
        ),
    )
}
