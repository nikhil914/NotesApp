package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.ReaderState
import dev.nikhil.notepad.app.TranslateIntent
import dev.nikhil.notepad.data.HighlightColor
import dev.nikhil.notepad.text.TextMatch
import kotlin.math.roundToInt

/** One entry of the menu for selected text. */
internal class SelectionAction(val label: String, val icon: ImageVector, val run: () -> Unit)

/** What can be done with the selected text. New actions go into this list; [ReaderState.selectedText] is the text. */
private fun selectionActions(reader: ReaderState, canReadAloud: Boolean, canTranslate: Boolean, copy: () -> Unit, send: (AppIntent) -> Unit): List<SelectionAction> = listOfNotNull(
    SelectionAction("Copy", Icons.Copy, copy),
    SelectionAction(if (reader.selectedNote.isEmpty()) "Note" else "Edit note", Icons.Note) { send(AppIntent.ShowDialog(AppDialog.BookNote)) },
    SelectionAction("Edit text", Icons.Pen) { send(ReaderIntent.EditSelection) },
    if (canTranslate) SelectionAction("Translate", Icons.Translate) { send(TranslateIntent.Text(reader.selectedText)) } else null,
    if (canReadAloud) SelectionAction("Read from here", Icons.Speaker) { send(ReaderIntent.ReadFromSelection) } else null,
)

/** Floats above the selected text, or below it when there is no room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectionMenu(page: PageLayout, range: TextMatch, reader: ReaderState, canReadAloud: Boolean, canTranslate: Boolean, copy: () -> Unit, send: (AppIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.beside(page, range).padding(8.dp).widthIn(max = 400.dp).border(1.dp, colors.outlineVariant, MaterialTheme.shapes.medium),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(4.dp)) {
            HighlightRow(reader.highlightsIn(range).firstOrNull()?.color, send)
            FlowRow {
                for (action in selectionActions(reader, canReadAloud, canTranslate, copy, send)) MenuEntry(action)
            }
        }
    }
}

/** One button for each color, and one that removes the highlight that is there. */
@Composable
private fun HighlightRow(current: HighlightColor?, send: (AppIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (color in HighlightColor.entries) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { send(ReaderIntent.Highlight(color)) }.semantics {
                    contentDescription = "Highlight ${color.name.lowercase()}"
                    selected = color == current
                },
                contentAlignment = Alignment.Center,
            ) {
                val ring = if (color == current) colors.primary else colors.outline
                Box(Modifier.size(24.dp).background(color.onPage(), CircleShape).border(if (color == current) 2.dp else 1.dp, ring, CircleShape))
            }
        }
        if (current != null) ToolButton(Icons.Delete, "Remove highlight", { send(ReaderIntent.RemoveHighlight) }, size = 44.dp)
    }
}

/** The color as it looks behind the text of the current page theme. */
@Composable
internal fun HighlightColor.onPage(): Color {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (this) {
        HighlightColor.Yellow -> if (isDark) Color(0xFF6B5A12) else Color(0xFFFFE27A)
        HighlightColor.Green -> if (isDark) Color(0xFF2F5A2C) else Color(0xFFBCE6AC)
        HighlightColor.Blue -> if (isDark) Color(0xFF23507A) else Color(0xFFAFD8F7)
        HighlightColor.Pink -> if (isDark) Color(0xFF6F2F4B) else Color(0xFFF9C0D4)
    }
}

@Composable
private fun MenuEntry(action: SelectionAction) {
    Row(
        Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = action.run).heightIn(min = 44.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(action.icon, null, Modifier.size(18.dp))
        Text(action.label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Reads the place of the text while placing, so the menu follows when the page scrolls. */
private fun Modifier.beside(page: PageLayout, range: TextMatch) = layout { measurable, constraints ->
    val menu = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(menu.width, menu.height) {
        if (!page.isVisible(range)) return@layout
        val first = page.edge(range, isStart = true)
        val last = page.edge(range, isStart = false)
        val room = constraints.maxHeight - menu.height
        val above = (first?.top ?: Float.NEGATIVE_INFINITY) - menu.height
        val below = (last?.bottom ?: Float.POSITIVE_INFINITY) + SPACE_FOR_HANDLES.toPx()
        val y = when {
            above >= 0 && above <= room -> above
            below >= 0 && below <= room -> below
            else -> room / 2f
        }
        val middle = if (first != null && last != null && first.top == last.top) (first.left + last.left) / 2 else constraints.maxWidth / 2f
        val x = (middle - menu.width / 2).coerceIn(0f, maxOf(0f, (constraints.maxWidth - menu.width).toFloat()))
        menu.place(x.roundToInt(), y.roundToInt())
    }
}

private val SPACE_FOR_HANDLES = 24.dp
