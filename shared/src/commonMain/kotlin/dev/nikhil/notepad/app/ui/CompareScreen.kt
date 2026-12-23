package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.text.DiffKind
import dev.nikhil.notepad.text.DiffRow
import dev.nikhil.notepad.text.Rope
import kotlinx.coroutines.launch

private class DiffColors(val added: Color, val removed: Color)

/** Two tabs side by side, or one below the other on a narrow screen. */
@Composable
internal fun CompareScreen(comparison: AppDialog.Comparison, isDark: Boolean, textStyle: TextStyle, isTouch: Boolean, onClose: () -> Unit) {
    val rows = comparison.result.rows
    val changes = remember(rows) {
        rows.indices.filter { rows[it].kind != DiffKind.Same && (it == 0 || rows[it - 1].kind == DiffKind.Same) }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val colors = if (isDark) DiffColors(Color(0xFF1F3B2A), Color(0xFF48282A)) else DiffColors(Color(0xFFDDF3E2), Color(0xFFFBE3E3))
    val buttonSize = if (isTouch) 44.dp else 34.dp
    fun show(row: Int?) {
        if (row != null) scope.launch { list.animateScrollToItem(maxOf(0, row - 2)) }
    }
    LaunchedEffect(rows) { changes.firstOrNull()?.let { list.scrollToItem(maxOf(0, it - 2)) } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(Icons.Back, "Close comparison", onClose, size = buttonSize)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    "${comparison.left.title} and ${comparison.right.title}",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val count = comparison.result.changeCount
                Text(
                    when (count) {
                        0 -> "No differences"
                        1 -> "1 difference"
                        else -> "${grouped(count)} differences"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ToolButton(
                Icons.Up,
                "Previous difference",
                { show(changes.lastOrNull { it < list.firstVisibleItemIndex + 2 }) },
                enabled = changes.isNotEmpty(),
                size = buttonSize,
            )
            ToolButton(
                Icons.Down,
                "Next difference",
                { show(changes.firstOrNull { it > list.firstVisibleItemIndex + 2 }) },
                enabled = changes.isNotEmpty(),
                size = buttonSize,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sideBySide = maxWidth >= 640.dp
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize(), list) {
                    items(rows) { row -> if (sideBySide) SideBySide(comparison, row, colors, textStyle) else Stacked(comparison, row, colors, textStyle) }
                }
            }
        }
    }
}

@Composable
private fun SideBySide(comparison: AppDialog.Comparison, row: DiffRow, colors: DiffColors, style: TextStyle) {
    val changed = row.kind != DiffKind.Same
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        val empty = MaterialTheme.colorScheme.surfaceVariant
        val plain = Color.Transparent
        val left = if (row.leftLine == null) empty else if (changed) colors.removed else plain
        val right = if (row.rightLine == null) empty else if (changed) colors.added else plain
        Side(comparison.leftText, row.leftLine, left, style, Modifier.weight(1f))
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Side(comparison.rightText, row.rightLine, right, style, Modifier.weight(1f))
    }
}

@Composable
private fun Stacked(comparison: AppDialog.Comparison, row: DiffRow, colors: DiffColors, style: TextStyle) {
    Column(Modifier.fillMaxWidth()) {
        if (row.kind == DiffKind.Same) {
            Side(comparison.leftText, row.leftLine, Color.Transparent, style, Modifier.fillMaxWidth(), " ")
        } else {
            if (row.leftLine != null) Side(comparison.leftText, row.leftLine, colors.removed, style, Modifier.fillMaxWidth(), "−")
            if (row.rightLine != null) Side(comparison.rightText, row.rightLine, colors.added, style, Modifier.fillMaxWidth(), "+")
        }
    }
}

@Composable
private fun Side(text: Rope, line: Int?, background: Color, style: TextStyle, modifier: Modifier, sign: String? = null) {
    Row(modifier.fillMaxHeight().background(background)) {
        Text(
            line?.let { (it + 1).toString() }.orEmpty(),
            Modifier.width(48.dp).padding(end = 8.dp),
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
        if (sign != null) {
            val meaning = when (sign) {
                "+" -> "Added"
                " " -> "Same"
                else -> "Removed"
            }
            Text(sign, Modifier.width(16.dp).semantics { contentDescription = meaning }, style = style)
        }
        val content = if (line == null) "" else text.substring(text.lineStart(line), minOf(text.lineEnd(line), text.lineStart(line) + MAX_LINE_SHOWN))
        Text(content, Modifier.weight(1f).padding(end = 8.dp), style = style)
    }
}

private const val MAX_LINE_SHOWN = 5_000
