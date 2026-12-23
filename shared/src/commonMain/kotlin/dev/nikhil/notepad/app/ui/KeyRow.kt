package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.text.EditorAction

/**
 * Keys that on-screen keyboards lack: Tab, arrows and the brackets used in code. "Select" makes the
 * arrows extend the selection until it is turned off.
 */
@Composable
internal fun KeyRow(send: (AppIntent) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    var selecting by remember { mutableStateOf(false) }

    @Composable
    fun key(icon: ImageVector, label: String, plain: EditorAction, extended: EditorAction) =
        ToolButton(icon, label, { send(AppIntent.Edit(if (selecting) extended else plain)) }, size = 44.dp)

    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(Icons.HideKeyboard, "Hide keyboard", { keyboard?.hide() }, size = 44.dp)
        TextKey("Tab") { send(AppIntent.Edit(EditorAction.Tab)) }
        ToggleChip("Select", "Arrows select text", selecting, { selecting = !selecting })
        key(Icons.Left, "Move left", EditorAction.MoveLeft, EditorAction.SelectLeft)
        key(Icons.Up, "Move up", EditorAction.MoveUp, EditorAction.SelectUp)
        key(Icons.Down, "Move down", EditorAction.MoveDown, EditorAction.SelectDown)
        key(Icons.Right, "Move right", EditorAction.MoveRight, EditorAction.SelectRight)
        TextKey("Home") { send(AppIntent.Edit(if (selecting) EditorAction.SelectLineStart else EditorAction.MoveLineStart)) }
        TextKey("End") { send(AppIntent.Edit(if (selecting) EditorAction.SelectLineEnd else EditorAction.MoveLineEnd)) }
        for (symbol in SYMBOLS) TextKey(symbol) { send(AppIntent.InsertText(symbol)) }
    }
}

@Composable
private fun TextKey(face: String, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(44.dp, 44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(face, style = MaterialTheme.typography.bodyLarge)
    }
}

private val SYMBOLS = listOf("{", "}", "(", ")", "[", "]", "<", ">", "\"", "'", "/", "\\", "=", ";", ":", "#", "*", "_", "-", "|", "&")
