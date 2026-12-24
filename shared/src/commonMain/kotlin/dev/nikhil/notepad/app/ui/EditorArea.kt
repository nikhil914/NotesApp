package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.Pane
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.app.Tab
import dev.nikhil.notepad.app.TranslateIntent
import dev.nikhil.notepad.editor.EditorClipboard
import dev.nikhil.notepad.editor.EditorOptions
import dev.nikhil.notepad.editor.NotepadEditor
import dev.nikhil.notepad.text.EditorAction

/** What both panes need to show an editor. */
internal class EditorSetup(
    val options: EditorOptions,
    val clipboard: EditorClipboard,
    val actions: ClipboardActions,
    val menus: AppMenus,
    val send: (AppIntent) -> Unit,
)

/** One editor, or two with a divider that can be dragged. */
@Composable
internal fun EditorArea(state: AppState, setup: EditorSetup, isTouch: Boolean, modifier: Modifier = Modifier) {
    val first = state.tab(state.activeTabId) ?: return
    val second = state.tab(state.secondTabId)
    // A phone keeps its keyboard hidden until the text is tapped.
    val takesFocus = !isTouch && state.dialog == null && !state.find.isOpen
    if (second == null) {
        PaneEditor(first, Pane.First, takesFocus, state, setup, modifier.fillMaxSize())
        return
    }
    var share by remember { mutableFloatStateOf(0.5f) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val isWide = maxWidth >= 600.dp
        val length = with(LocalDensity.current) { (if (isWide) maxWidth else maxHeight).toPx() }
        val drag = rememberDraggableState { delta -> share = (share + delta / length).coerceIn(0.15f, 0.85f) }
        val divider = Modifier
            .draggable(drag, if (isWide) Orientation.Horizontal else Orientation.Vertical)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { contentDescription = "Resize panes" }
        val panes = @Composable { pane: Pane, size: Modifier ->
            Column(size) {
                PaneTitle(state, if (pane == Pane.First) first else second, pane, setup.send)
                val hasFocus = takesFocus && state.focusedPane == pane
                PaneEditor(if (pane == Pane.First) first else second, pane, hasFocus, state, setup, Modifier.weight(1f).fillMaxWidth())
            }
        }
        val line = MaterialTheme.colorScheme.outlineVariant
        if (isWide) {
            Row(Modifier.fillMaxSize()) {
                panes(Pane.First, Modifier.weight(share).fillMaxHeight())
                Box(divider.width(9.dp).fillMaxHeight(), Alignment.Center) { Box(Modifier.width(1.dp).fillMaxHeight().background(line)) }
                panes(Pane.Second, Modifier.weight(1f - share).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                panes(Pane.First, Modifier.weight(share).fillMaxWidth())
                Box(divider.height(16.dp).fillMaxWidth(), Alignment.Center) {
                    Box(Modifier.width(36.dp).height(4.dp).background(line, RoundedCornerShape(2.dp)))
                }
                panes(Pane.Second, Modifier.weight(1f - share).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PaneTitle(state: AppState, tab: Tab, pane: Pane, send: (AppIntent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hasFocus = state.focusedPane == pane
    Row(
        Modifier.fillMaxWidth().clickable { send(AppIntent.FocusPane(pane)) }.height(32.dp).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tab.title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = if (hasFocus) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (pane == Pane.Second) ToolButton(Icons.Close, "Close split view", { send(AppIntent.ToggleSplit) }, size = 32.dp)
    }
}

@Composable
private fun PaneEditor(tab: Tab, pane: Pane, takesFocus: Boolean, state: AppState, setup: EditorSetup, modifier: Modifier) = key(tab.id, pane) {
    LaunchedEffect(takesFocus) { if (takesFocus) tab.view(pane).requestFocus() }
    NotepadEditor(
        state = tab.view(pane),
        options = setup.options,
        clipboard = setup.clipboard,
        modifier = modifier,
        description = "Text of ${tab.title}",
        onZoom = { setup.send(AppIntent.Zoom(it)) },
        onFocused = { setup.send(AppIntent.FocusPane(pane)) },
        contextMenu = { _, dismiss -> PagedMenu(true, dismiss, setup.menus::context) },
        selectionToolbar = { TouchToolbar(tab, setup, state.speech.isAvailable, state.translation.isAvailable) },
    )
}

/** What to do with the text, above a touch selection. */
@Composable
private fun TouchToolbar(tab: Tab, setup: EditorSetup, canReadAloud: Boolean, canTranslate: Boolean) {
    val hasSelection = !tab.document.primary.isCollapsed
    Surface(
        shape = RoundedCornerShape(8.dp),
        shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (hasSelection) {
                ToolbarText("Cut", setup.actions::cut)
                ToolbarText("Copy", setup.actions::copy)
                if (canReadAloud) ToolbarText("Listen") { setup.send(SpeechIntent.Start) }
                if (canTranslate) ToolbarText("Translate") { setup.send(TranslateIntent.Document) }
            }
            ToolbarText("Paste", setup.actions::paste)
            ToolbarText("Select all") { setup.send(AppIntent.Edit(EditorAction.SelectAll)) }
        }
    }
}

@Composable
private fun ToolbarText(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}
