package dev.nikhil.notepad.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import dev.nikhil.notepad.text.EditorAction

internal enum class ClipboardKey { Copy, Cut, Paste }

internal sealed interface KeyCommand {
    data class Edit(val action: EditorAction) : KeyCommand
    data class Page(val direction: Int, val extend: Boolean) : KeyCommand
    data class Scroll(val rows: Int) : KeyCommand
    data class Clipboard(val key: ClipboardKey) : KeyCommand
}

/** Maps hardware keys to editor commands. App shortcuts such as Save are handled by the app. */
internal object EditorKeys {

    fun commandFor(event: KeyEvent, metaIsCommand: Boolean): KeyCommand? {
        if (event.type != KeyEventType.KeyDown) return null
        val command = if (metaIsCommand) event.isMetaPressed else event.isCtrlPressed
        val byWord = if (metaIsCommand) event.isAltPressed else event.isCtrlPressed
        val shift = event.isShiftPressed
        val alt = event.isAltPressed
        navigation(event.key, shift, alt, command, byWord, metaIsCommand)?.let { return it }
        return if (command) shortcut(event.key, shift, alt) else null
    }

    private fun navigation(key: Key, shift: Boolean, alt: Boolean, command: Boolean, byWord: Boolean, mac: Boolean): KeyCommand? {
        fun edit(plain: EditorAction, extended: EditorAction) = KeyCommand.Edit(if (shift) extended else plain)
        return when (key) {
            Key.DirectionLeft -> when {
                mac && command -> edit(EditorAction.MoveLineStart, EditorAction.SelectLineStart)
                byWord -> edit(EditorAction.MoveWordLeft, EditorAction.SelectWordLeft)
                alt && shift -> KeyCommand.Edit(EditorAction.ColumnSelectLeft)
                else -> edit(EditorAction.MoveLeft, EditorAction.SelectLeft)
            }
            Key.DirectionRight -> when {
                mac && command -> edit(EditorAction.MoveLineEnd, EditorAction.SelectLineEnd)
                byWord -> edit(EditorAction.MoveWordRight, EditorAction.SelectWordRight)
                alt && shift -> KeyCommand.Edit(EditorAction.ColumnSelectRight)
                else -> edit(EditorAction.MoveRight, EditorAction.SelectRight)
            }
            Key.DirectionUp -> when {
                command && alt || alt && shift && !mac -> KeyCommand.Edit(EditorAction.AddCaretAbove)
                alt -> KeyCommand.Edit(EditorAction.MoveLineUp)
                command && mac -> edit(EditorAction.MoveDocumentStart, EditorAction.SelectDocumentStart)
                command -> KeyCommand.Scroll(-1)
                else -> edit(EditorAction.MoveUp, EditorAction.SelectUp)
            }
            Key.DirectionDown -> when {
                command && alt || alt && shift && !mac -> KeyCommand.Edit(EditorAction.AddCaretBelow)
                alt -> KeyCommand.Edit(EditorAction.MoveLineDown)
                command && mac -> edit(EditorAction.MoveDocumentEnd, EditorAction.SelectDocumentEnd)
                command -> KeyCommand.Scroll(1)
                else -> edit(EditorAction.MoveDown, EditorAction.SelectDown)
            }
            Key.MoveHome ->
                if (command) edit(EditorAction.MoveDocumentStart, EditorAction.SelectDocumentStart)
                else edit(EditorAction.MoveLineStart, EditorAction.SelectLineStart)
            Key.MoveEnd ->
                if (command) edit(EditorAction.MoveDocumentEnd, EditorAction.SelectDocumentEnd)
                else edit(EditorAction.MoveLineEnd, EditorAction.SelectLineEnd)
            // With Control these switch tabs, which the app handles.
            Key.PageUp -> if (command) null else KeyCommand.Page(-1, shift)
            Key.PageDown -> if (command) null else KeyCommand.Page(1, shift)
            Key.Backspace -> KeyCommand.Edit(if (byWord || command) EditorAction.DeleteWordLeft else EditorAction.DeleteLeft)
            Key.Delete -> when {
                shift && !mac -> KeyCommand.Clipboard(ClipboardKey.Cut)
                byWord -> KeyCommand.Edit(EditorAction.DeleteWordRight)
                else -> KeyCommand.Edit(EditorAction.DeleteRight)
            }
            Key.Insert -> when {
                command -> KeyCommand.Clipboard(ClipboardKey.Copy)
                shift -> KeyCommand.Clipboard(ClipboardKey.Paste)
                else -> null
            }
            Key.Tab -> if (command || alt) null else KeyCommand.Edit(if (shift) EditorAction.Outdent else EditorAction.Tab)
            Key.Enter, Key.NumPadEnter -> if (command || alt) null else KeyCommand.Edit(EditorAction.NewLine)
            else -> null
        }
    }

    private fun shortcut(key: Key, shift: Boolean, alt: Boolean): KeyCommand? {
        if (alt) return null
        val action = if (shift) {
            when (key) {
                Key.Z -> EditorAction.Redo
                Key.L -> EditorAction.SelectAllOccurrences
                Key.K -> EditorAction.DeleteLine
                Key.U -> EditorAction.UpperCase
                else -> null
            }
        } else {
            when (key) {
                Key.C -> return KeyCommand.Clipboard(ClipboardKey.Copy)
                Key.X -> return KeyCommand.Clipboard(ClipboardKey.Cut)
                Key.V -> return KeyCommand.Clipboard(ClipboardKey.Paste)
                Key.A -> EditorAction.SelectAll
                Key.Z -> EditorAction.Undo
                Key.Y -> EditorAction.Redo
                Key.D -> EditorAction.SelectNextOccurrence
                Key.L -> EditorAction.SelectLine
                Key.J -> EditorAction.JoinLines
                Key.U -> EditorAction.LowerCase
                Key.B -> EditorAction.ToggleBookmark
                Key.Slash -> EditorAction.ToggleComment
                Key.RightBracket -> EditorAction.Tab
                Key.LeftBracket -> EditorAction.Outdent
                else -> null
            }
        }
        return action?.let { KeyCommand.Edit(it) }
    }
}
