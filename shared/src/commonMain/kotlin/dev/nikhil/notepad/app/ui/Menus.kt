package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.app.DeveloperIntent
import dev.nikhil.notepad.app.SyncIntent
import dev.nikhil.notepad.app.TranslateIntent
import dev.nikhil.notepad.text.EditorAction

internal sealed interface MenuEntry {
    data object Divider : MenuEntry

    class Item(
        val label: String,
        val shortcut: String? = null,
        val enabled: Boolean = true,
        /** Null for a plain command, otherwise whether the option is on. */
        val checked: Boolean? = null,
        val onClick: () -> Unit,
    ) : MenuEntry

    class Submenu(val label: String, val entries: List<MenuEntry>) : MenuEntry
}

/** Row height for menus: tight for a mouse, roomy for a finger. */
internal val LocalMenuRowHeight = staticCompositionLocalOf { 48.dp }

/**
 * A menu whose submenus replace its content instead of opening beside it. That works the same way
 * on a phone, where there is no room for a second panel.
 */
@Composable
internal fun PagedMenu(expanded: Boolean, onDismiss: () -> Unit, entries: () -> List<MenuEntry>) {
    DropdownMenu(expanded, onDismiss) {
        var page by remember { mutableStateOf<MenuEntry.Submenu?>(null) }
        page?.let { submenu ->
            MenuRow({ page = null }) {
                Icon(Icons.Back, "Back", Modifier.padding(end = 12.dp).size(18.dp))
                Text(submenu.label, style = MaterialTheme.typography.titleSmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        for (entry in page?.entries ?: entries()) when (entry) {
            MenuEntry.Divider -> HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            is MenuEntry.Submenu -> MenuRow({ page = entry }) {
                MenuLabel(entry.label)
                Icon(Icons.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is MenuEntry.Item -> MenuItem(entry, onDismiss)
        }
    }
}

@Composable
private fun MenuItem(entry: MenuEntry.Item, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val run = {
        onDismiss()
        entry.onClick()
    }
    val semantics = if (entry.checked == null) Modifier else Modifier.semantics {
        role = Role.Checkbox
        toggleableState = if (entry.checked) ToggleableState.On else ToggleableState.Off
    }
    MenuRow(run, semantics.alpha(if (entry.enabled) 1f else 0.4f), entry.enabled) {
        MenuLabel(entry.label)
        entry.shortcut?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        if (entry.checked == true) Icon(Icons.Check, null, Modifier.padding(start = 8.dp).size(18.dp), tint = colors.primary)
    }
}

@Composable
private fun MenuRow(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(enabled, onClick = onClick)
            .widthIn(min = 200.dp)
            .heightIn(min = LocalMenuRowHeight.current)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun RowScope.MenuLabel(text: String) =
    Text(text, Modifier.weight(1f).padding(end = 24.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2)

/** Writes shortcuts the way the platform does, and leaves them out on touch devices. */
internal class ShortcutLabels(private val usesCommandKey: Boolean, private val hidden: Boolean) {
    fun command(key: String, shift: Boolean = false): String? = when {
        hidden -> null
        usesCommandKey -> (if (shift) "⇧⌘" else "⌘") + key
        else -> (if (shift) "Ctrl+Shift+" else "Ctrl+") + key
    }

    fun plain(key: String): String? = if (hidden) null else key
}

/** Builds the content of the File, Edit and View menus from the current state. */
internal class AppMenus(
    private val state: AppState,
    private val keys: ShortcutLabels,
    private val canShare: Boolean,
    private val clipboard: ClipboardActions,
    private val onExit: (() -> Unit)?,
    private val send: (AppIntent) -> Unit,
) {
    private fun item(label: String, intent: AppIntent, shortcut: String? = null, enabled: Boolean = true) =
        MenuEntry.Item(label, shortcut, enabled) { send(intent) }

    private fun edit(label: String, action: EditorAction, shortcut: String? = null, enabled: Boolean = true) =
        item(label, AppIntent.Edit(action), shortcut, enabled)

    private fun open(label: String, dialog: AppDialog, shortcut: String? = null, enabled: Boolean = true) =
        item(label, AppIntent.ShowDialog(dialog), shortcut, enabled)

    private fun option(label: String, isOn: Boolean, shortcut: String? = null, intent: () -> AppIntent) =
        MenuEntry.Item(label, shortcut, checked = isOn) { send(intent()) }

    fun file(): List<MenuEntry> = buildList {
        val tab = state.currentTab
        add(item("New tab", AppIntent.NewTab, keys.command("N")))
        add(item("Open…", AppIntent.OpenFiles, keys.command("O")))
        add(open("Open web page…", AppDialog.OpenWebPage(), keys.command("O", shift = true)))
        add(open("Recent files…", AppDialog.RecentFiles, enabled = state.recentFiles.isNotEmpty()))
        if (state.sync.isSignedIn && state.sync.passphrase == null) add(item("Synced notes…", SyncIntent.ShowNotes))
        add(MenuEntry.Divider)
        add(item("Save", AppIntent.Save, keys.command("S")))
        add(item("Save as…", AppIntent.SaveAs, keys.command("S", shift = true)))
        add(item("Save all", AppIntent.SaveAll, enabled = state.tabs.any { it.isModified && !it.isBlank }))
        add(MenuEntry.Divider)
        if (canShare) add(item("Share…", AppIntent.Share))
        add(item("Export as HTML…", AppIntent.ExportHtml))
        add(open("Compare with…", AppDialog.ChooseCompare, enabled = state.tabs.size > 1))
        if (state.sync.isSignedIn && tab?.file != null) add(item("Copy to synced notes", SyncIntent.CopyToNotes))
        if (state.sync.isAvailable) {
            val label = when {
                !state.sync.isSignedIn -> "Sign in to sync…"
                state.sync.passphrase != null -> "Finish sync setup…"
                else -> "Sync account…"
            }
            add(MenuEntry.Divider)
            add(open(label, AppDialog.SyncAccount))
            if (state.sync.isDeveloper) add(item("Developer files…", DeveloperIntent.Show))
        }
        add(MenuEntry.Divider)
        if (tab != null) add(item("Close tab", AppIntent.CloseTab(tab.id), keys.command("W")))
        if (onExit != null) add(MenuEntry.Item("Exit") { onExit.invoke() })
    }

    fun edit(): List<MenuEntry> {
        val document = state.currentTab?.document
        val hasSelection = document?.carets?.any { !it.isCollapsed } == true
        return listOf(
            edit("Undo", EditorAction.Undo, keys.command("Z"), document?.canUndo == true),
            edit("Redo", EditorAction.Redo, keys.command("Y"), document?.canRedo == true),
            MenuEntry.Divider,
            MenuEntry.Item("Cut", keys.command("X"), onClick = clipboard::cut),
            MenuEntry.Item("Copy", keys.command("C"), onClick = clipboard::copy),
            MenuEntry.Item("Paste", keys.command("V"), onClick = clipboard::paste),
            edit("Select all", EditorAction.SelectAll, keys.command("A")),
            MenuEntry.Divider,
            item("Find…", AppIntent.OpenFind(replace = false), keys.command("F")),
            item("Replace…", AppIntent.OpenFind(replace = true), keys.command("H")),
            open("Search open files…", AppDialog.SearchOpenFiles, keys.command("F", shift = true)),
            open("Go to line…", AppDialog.GoToLine, keys.command("G")),
            MenuEntry.Divider,
            MenuEntry.Submenu("Lines", lines()),
            MenuEntry.Submenu("Selection and carets", carets(hasSelection)),
            MenuEntry.Submenu("Change case", case(hasSelection)),
            MenuEntry.Submenu("Bookmarks", bookmarks()),
            MenuEntry.Submenu("Macros", macros()),
            item("Insert date and time", AppIntent.InsertDateTime, keys.plain("F5")),
        )
    }

    private fun lines() = listOf(
        edit("Duplicate", EditorAction.DuplicateLine),
        edit("Delete", EditorAction.DeleteLine, keys.command("K", shift = true)),
        edit("Move up", EditorAction.MoveLineUp, keys.plain("Alt+Up")),
        edit("Move down", EditorAction.MoveLineDown, keys.plain("Alt+Down")),
        edit("Join", EditorAction.JoinLines, keys.command("J")),
        edit("Indent", EditorAction.Tab, keys.command("]")),
        edit("Outdent", EditorAction.Outdent, keys.command("[")),
        edit("Toggle comment", EditorAction.ToggleComment, keys.command("/"), state.currentTab?.language?.lineComment != null),
        MenuEntry.Divider,
        edit("Sort ascending", EditorAction.SortAscending),
        edit("Sort descending", EditorAction.SortDescending),
        edit("Remove duplicate lines", EditorAction.RemoveDuplicateLines),
        edit("Remove blank lines", EditorAction.RemoveBlankLines),
        edit("Trim trailing spaces", EditorAction.TrimTrailingSpaces),
    )

    private fun carets(hasSelection: Boolean) = listOf(
        edit("Select line", EditorAction.SelectLine, keys.command("L")),
        edit("Select next match", EditorAction.SelectNextOccurrence, keys.command("D")),
        edit("Select all matches", EditorAction.SelectAllOccurrences, keys.command("L", shift = true)),
        edit("Add caret above", EditorAction.AddCaretAbove, keys.plain("Alt+Shift+Up")),
        edit("Add caret below", EditorAction.AddCaretBelow, keys.plain("Alt+Shift+Down")),
        edit("Split selection into lines", EditorAction.SplitSelectionIntoLines, enabled = hasSelection),
        edit("Back to one caret", EditorAction.SingleCaret, keys.plain("Esc"), (state.currentTab?.document?.carets?.size ?: 1) > 1),
    )

    private fun case(hasSelection: Boolean) = listOf(
        edit("UPPER CASE", EditorAction.UpperCase, keys.command("U", shift = true), hasSelection),
        edit("lower case", EditorAction.LowerCase, keys.command("U"), hasSelection),
        edit("Title Case", EditorAction.TitleCase, enabled = hasSelection),
    )

    private fun bookmarks(): List<MenuEntry> {
        val any = state.currentTab?.document?.bookmarks.orEmpty().isNotEmpty()
        return listOf(
            edit("Toggle bookmark", EditorAction.ToggleBookmark, keys.command("B")),
            edit("Next bookmark", EditorAction.NextBookmark, keys.plain("F2"), any),
            edit("Previous bookmark", EditorAction.PreviousBookmark, keys.plain("Shift+F2"), any),
            edit("Clear bookmarks", EditorAction.ClearBookmarks, enabled = any),
        )
    }

    private fun macros() = listOf(
        item(if (state.isRecordingMacro) "Stop recording" else "Record macro", AppIntent.ToggleMacroRecording),
        item("Play last macro", AppIntent.PlayLastMacro(), keys.plain("F8"), state.hasLastMacro && !state.isRecordingMacro),
        open("Saved macros…", AppDialog.Macros),
    )

    fun view(): List<MenuEntry> {
        val settings = state.settings
        val hasText = state.currentTab?.document?.text?.isEmpty() == false
        return listOf(
            MenuEntry.Submenu(
                "Zoom",
                listOf(
                    item("Zoom in", AppIntent.Zoom(1), keys.command("+")),
                    item("Zoom out", AppIntent.Zoom(-1), keys.command("-")),
                    item("Reset zoom", AppIntent.ResetZoom, keys.command("0")),
                ),
            ),
            option("Word wrap", settings.wordWrap, keys.plain("Alt+Z")) {
                AppIntent.ChangeSettings { it.copy(wordWrap = !it.wordWrap) }
            },
            option("Line numbers", settings.lineNumbers) { AppIntent.ChangeSettings { it.copy(lineNumbers = !it.lineNumbers) } },
            option("Show spaces and tabs", settings.showWhitespace) {
                AppIntent.ChangeSettings { it.copy(showWhitespace = !it.showWhitespace) }
            },
            MenuEntry.Divider,
            item("Read as book", ReaderIntent.ReadTab, enabled = hasText),
            item("Read aloud", SpeechIntent.Start, keys.plain("F9"), hasText && state.speech.isAvailable),
            item("Voices…", SpeechIntent.ShowVoices, enabled = state.speech.isAvailable),
            *translate(hasText),
            MenuEntry.Divider,
            option("Toolbar", settings.toolbar) { AppIntent.ChangeSettings { it.copy(toolbar = !it.toolbar) } },
            option("Status bar", settings.statusBar) { AppIntent.ChangeSettings { it.copy(statusBar = !it.statusBar) } },
            option("Split view", state.isSplit) { AppIntent.ToggleSplit },
            option("Distraction-free", state.distractionFree, keys.plain("F11")) { AppIntent.ToggleDistractionFree },
            MenuEntry.Divider,
            open("Language…", AppDialog.ChooseLanguage),
            open("Encoding…", AppDialog.ChooseEncoding),
            open("Line endings…", AppDialog.ChooseLineEnding),
            open("Keyboard shortcuts…", AppDialog.Shortcuts),
            open("Settings…", AppDialog.Settings, keys.command(",")),
            open("About…", AppDialog.About),
        )
    }

    /** Nothing where the platform can not translate. */
    private fun translate(enabled: Boolean = true): Array<MenuEntry> =
        if (state.translation.isAvailable) arrayOf(item("Translate with Google…", TranslateIntent.Document, enabled = enabled)) else emptyArray()

    /** The short menu for a right click in the text. */
    fun context(): List<MenuEntry> = listOf(
        edit("Undo", EditorAction.Undo, keys.command("Z"), state.currentTab?.document?.canUndo == true),
        MenuEntry.Divider,
        MenuEntry.Item("Cut", keys.command("X"), onClick = clipboard::cut),
        MenuEntry.Item("Copy", keys.command("C"), onClick = clipboard::copy),
        MenuEntry.Item("Paste", keys.command("V"), onClick = clipboard::paste),
        edit("Select all", EditorAction.SelectAll, keys.command("A")),
        MenuEntry.Divider,
        edit("Select next match", EditorAction.SelectNextOccurrence, keys.command("D")),
        edit("Toggle bookmark", EditorAction.ToggleBookmark, keys.command("B")),
        item("Find…", AppIntent.OpenFind(replace = false), keys.command("F")),
        item("Read aloud", SpeechIntent.Start, keys.plain("F9"), state.speech.isAvailable),
        *translate(),
    )
}
