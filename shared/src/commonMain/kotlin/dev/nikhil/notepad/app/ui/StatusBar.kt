package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.Pane
import dev.nikhil.notepad.app.Tab
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.TextStatistics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Caret position, counts and file format. Most parts open the dialog that changes them. */
@Composable
internal fun StatusBar(state: AppState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val tab = state.currentTab ?: return
    val height = if (isTouch) 40.dp else 28.dp
    fun open(dialog: AppDialog): () -> Unit = { send(AppIntent.ShowDialog(dialog)) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth
        Row(
            Modifier.horizontalScroll(rememberScrollState()).widthIn(min = available).height(height).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Part(position(tab), "Go to line", open(AppDialog.GoToLine))
            Part(counts(tab))
            Spacer(Modifier.weight(1f))
            Part(tab.lineEnding.label, "Change line endings", open(AppDialog.ChooseLineEnding))
            Part(tab.encoding.label, "Change encoding", open(AppDialog.ChooseEncoding))
            Part(tab.language.label, "Change language", open(AppDialog.ChooseLanguage))
            Part("${state.settings.fontSize * 100 / Settings.DEFAULT_FONT_SIZE}%", "Reset zoom") { send(AppIntent.ResetZoom) }
        }
    }
}

private fun position(tab: Tab): String {
    // Reading the version makes this follow the caret.
    tab.view(Pane.First).version
    val document = tab.document
    val carets = document.carets.size
    if (carets > 1) return "$carets carets"
    val head = document.primary.head
    return "Ln ${document.text.lineAt(head) + 1}, Col ${tab.commands.columnOf(head) + 1}"
}

private class Counted(val text: Rope, val total: TextStatistics)

@Composable
private fun counts(tab: Tab): String {
    tab.view(Pane.First).version
    val text = tab.document.text
    val selected = tab.document.carets.sumOf { it.end - it.start }
    val counted by produceState<Counted?>(null, text) {
        delay(COUNT_DELAY_MILLIS)
        value = Counted(text, withContext(Dispatchers.Default) { TextStatistics.of(text) })
    }
    if (selected > 0) return "${grouped(selected)} of ${grouped(text.length)} selected"
    val total = counted?.total ?: return "${grouped(text.length)} characters"
    val words = if (total.words == 1) "1 word" else "${grouped(total.words)} words"
    val characters = if (total.characters == 1) "1 character" else "${grouped(total.characters)} characters"
    return "$characters, $words"
}

internal fun grouped(number: Int): String =
    number.toString().reversed().chunked(3).joinToString(",").reversed()

@Composable
private fun Part(text: String, action: String? = null, onClick: (() -> Unit)? = null) {
    Box(
        Modifier
            .height(40.dp)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = action, onClick = onClick))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

private const val COUNT_DELAY_MILLIS = 250L
