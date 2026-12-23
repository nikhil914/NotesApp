package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.Tab
import dev.nikhil.notepad.text.EditorAction

@Composable
internal fun TabStrip(state: AppState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 6.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) {
            for (tab in state.tabs) {
                TabLabel(
                    tab,
                    isActive = tab === state.currentTab,
                    isTouch = isTouch,
                    onSelect = { send(AppIntent.SelectTab(tab.id)) },
                    onClose = { send(AppIntent.CloseTab(tab.id)) },
                )
            }
        }
        ToolButton(Icons.Add, "New tab", { send(AppIntent.NewTab) }, Modifier.padding(horizontal = 4.dp), size = if (isTouch) 44.dp else 34.dp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabLabel(tab: Tab, isActive: Boolean, isTouch: Boolean, onSelect: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val intoView = remember { BringIntoViewRequester() }
    LaunchedEffect(isActive) { if (isActive) intoView.bringIntoView() }
    val modified = tab.isModified && !tab.isBlank
    Row(
        Modifier
            .bringIntoViewRequester(intoView)
            .height(if (isTouch) 44.dp else 34.dp)
            .widthIn(min = 96.dp, max = 220.dp)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .background(if (isActive) colors.surface else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onSelect)
            .semantics { if (modified) stateDescription = "Not saved" }
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tab.title,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isActive) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (modified) Box(Modifier.padding(start = 8.dp).size(7.dp).background(colors.primary, CircleShape))
        ToolButton(
            Icons.Close,
            "Close ${tab.title}",
            onClose,
            Modifier.padding(horizontal = 2.dp),
            size = if (isTouch) 40.dp else 28.dp,
            tint = colors.onSurfaceVariant,
        )
    }
}

@Composable
internal fun MenuBar(state: AppState, menus: AppMenus, isTouch: Boolean, send: (AppIntent) -> Unit) {
    // Reading the version keeps the undo buttons in step with the text.
    state.currentView?.version
    val document = state.currentTab?.document
    val buttonSize = if (isTouch) 44.dp else 34.dp
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        MenuButton("File", isTouch, menus::file)
        MenuButton("Edit", isTouch, menus::edit)
        MenuButton("View", isTouch, menus::view)
        Spacer(Modifier.weight(1f))
        if (state.isRecordingMacro) {
            ToolButton(Icons.Stop, "Stop recording", { send(AppIntent.ToggleMacroRecording) }, size = buttonSize, tint = MaterialTheme.colorScheme.error)
        }
        ToolButton(Icons.Undo, "Undo", { send(AppIntent.Edit(EditorAction.Undo)) }, enabled = document?.canUndo == true, size = buttonSize)
        ToolButton(Icons.Redo, "Redo", { send(AppIntent.Edit(EditorAction.Redo)) }, enabled = document?.canRedo == true, size = buttonSize)
        ToolButton(
            Icons.Search,
            "Find",
            { send(if (state.find.isOpen) AppIntent.CloseFind else AppIntent.OpenFind(replace = false)) },
            size = buttonSize,
        )
    }
}

@Composable
private fun MenuButton(label: String, isTouch: Boolean, entries: () -> List<MenuEntry>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier
                .height(if (isTouch) 44.dp else 32.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.DropdownList) { expanded = true }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
        PagedMenu(expanded, { expanded = false }, entries)
    }
}

/** Optional row of buttons for people who prefer them over menus. */
@Composable
internal fun Toolbar(state: AppState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val size = if (isTouch) 44.dp else 34.dp
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp)) {
        ToolButton(Icons.File, "New tab", { send(AppIntent.NewTab) }, size = size)
        ToolButton(Icons.Open, "Open", { send(AppIntent.OpenFiles) }, size = size)
        ToolButton(Icons.Save, "Save", { send(AppIntent.Save) }, size = size)
        Spacer(Modifier.size(12.dp))
        ToolButton(Icons.Split, "Split view", { send(AppIntent.ToggleSplit) }, size = size)
        if (state.isRecordingMacro) {
            ToolButton(Icons.Stop, "Stop recording", { send(AppIntent.ToggleMacroRecording) }, size = size)
        } else {
            ToolButton(Icons.Record, "Record macro", { send(AppIntent.ToggleMacroRecording) }, size = size)
        }
        ToolButton(Icons.Play, "Play last macro", { send(AppIntent.PlayLastMacro()) }, enabled = state.hasLastMacro && !state.isRecordingMacro, size = size)
        Spacer(Modifier.size(12.dp))
        ToolButton(Icons.Settings, "Settings", { send(AppIntent.ShowDialog(AppDialog.Settings)) }, size = size)
    }
}
