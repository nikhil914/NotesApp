@file:Suppress("DEPRECATION")

package dev.nikhil.notepad.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import dev.nikhil.notepad.editor.EditorClipboard
import dev.nikhil.notepad.editor.EditorState

/*
 * The replacement, LocalClipboard, has no shared way to build a text entry yet, so this keeps to
 * the older manager. Only this file has to change when that is possible.
 */
private class SystemClipboard(private val manager: ClipboardManager) : EditorClipboard {
    override fun copy(text: String) {
        if (text.isNotEmpty()) manager.setText(AnnotatedString(text))
    }

    override fun paste(insert: (String) -> Unit) {
        manager.getText()?.text?.takeIf { it.isNotEmpty() }?.let(insert)
    }
}

@Composable
internal fun rememberEditorClipboard(): EditorClipboard {
    val manager = LocalClipboardManager.current
    return remember(manager) { SystemClipboard(manager) }
}

/** Cut, copy and paste for menus and buttons, applied to the view that has the focus. */
internal class ClipboardActions(private val clipboard: EditorClipboard, private val view: () -> EditorState?) {
    fun copy() {
        view()?.let { clipboard.copy(it.commands.copyText()) }
    }

    fun cut() {
        view()?.let {
            clipboard.copy(it.commands.cutText())
            it.revealCaret()
        }
    }

    fun paste() {
        view()?.let { clipboard.paste(it::paste) }
    }
}
