package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.FoundLine
import dev.nikhil.notepad.app.DeveloperIntent
import dev.nikhil.notepad.app.SyncIntent
import dev.nikhil.notepad.app.TRASH_DAYS
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.SavedMacro
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.text.Languages
import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.TextEncoding

/** Shows the dialog the state asks for. The comparison is a full screen and is shown elsewhere. */
@Composable
internal fun AppDialogs(state: AppState, narration: StateFlow<NarrationState>, usesCommandKey: Boolean, version: String?, send: (AppIntent) -> Unit) {
    val close = { send(AppIntent.CloseDialog) }
    when (val dialog = state.dialog) {
        null, is AppDialog.Comparison -> Unit
        AppDialog.Settings -> SettingsDialog(state.settings, close, send)
        AppDialog.Shortcuts -> ShortcutsDialog(usesCommandKey, close)
        AppDialog.About -> AboutDialog(version, close, send)
        AppDialog.Licences -> LicencesDialog(close)
        AppDialog.GoToLine -> GoToLineDialog(state, close, send)
        AppDialog.RecentFiles -> RecentFilesDialog(state, close, send)
        is AppDialog.OpenWebPage -> WebPageDialog(dialog, close, send)
        AppDialog.SearchOpenFiles -> SearchDialog(state, close, send)
        AppDialog.Voices -> VoicesDialog(state.speech, narration, close, send)
        AppDialog.Translate -> TranslateDialog(state, close, send)
        AppDialog.BookContents -> state.reader?.let { ContentsDialog(it, close, send) }
        AppDialog.PageLook -> PageLookDialog(state.settings.page, close, send)
        AppDialog.SearchBook -> state.reader?.let { SearchBookDialog(it, close, send) }
        AppDialog.BookNote -> state.reader?.let { NoteDialog(it, close, send) }
        is AppDialog.EditParagraph -> state.reader?.let { EditParagraphDialog(it, dialog.block, close, send) }
        AppDialog.Macros -> MacrosDialog(state, close, send)
        AppDialog.SyncAccount -> SyncAccountDialog(state.sync, close, send)
        AppDialog.SyncedNotes -> SyncedNotesDialog(state.sync, close, send)
        AppDialog.Trash -> TrashDialog(state.sync, close, send)
        is AppDialog.DeleteNotes -> Question(
            title = "Delete ${nameOf(dialog.ids, dialog.title)}?",
            text = if (dialog.ids.size == 1) {
                "The note is deleted from the server and from all your devices. You can bring it back from the trash for $TRASH_DAYS days."
            } else {
                "The notes are deleted from the server and from all your devices. You can bring them back from the trash for $TRASH_DAYS days."
            },
            confirm = "Delete" to { send(SyncIntent.DeleteNotes(dialog.ids)) },
            onDismiss = { send(SyncIntent.ShowNotes) },
        )
        is AppDialog.DeleteForever -> Question(
            title = "Delete ${nameOf(dialog.ids, dialog.title)} forever?",
            text = "The text is removed from the server and from all your devices. This can not be undone.",
            confirm = "Delete forever" to { send(SyncIntent.DeleteForever(dialog.ids)) },
            onDismiss = { send(SyncIntent.ShowTrash) },
        )
        AppDialog.DeveloperFiles -> DeveloperFilesDialog(state.sync, state.developer, close, send)
        is AppDialog.DeleteFile -> Question(
            title = "Delete “${dialog.name}”?",
            text = "The file is removed from the server. This can not be undone.",
            confirm = "Delete" to { send(DeveloperIntent.Delete(dialog.id)) },
            onDismiss = { send(DeveloperIntent.Show) },
        )
        AppDialog.ChangePassphrase -> ChangePassphraseDialog(state.sync, send)
        AppDialog.DeleteAccount -> Question(
            title = "Delete your sync account?",
            text = "Everything in it is deleted from the server. Notes that are not open in a tab are deleted from this device too. This can not be undone.",
            confirm = "Delete account" to { send(SyncIntent.DeleteAccount) },
            onDismiss = { send(AppIntent.ShowDialog(AppDialog.SyncAccount)) },
        )
        AppDialog.ChooseLanguage -> ChoiceDialog("Language", close) {
            for (language in Languages.all) {
                Choice(language.label, isChosen = language == state.currentTab?.language) { send(AppIntent.SetLanguage(language)) }
            }
        }
        AppDialog.ChooseLineEnding -> ChoiceDialog("Line endings", close) {
            for (ending in LineEnding.entries) {
                Choice(ending.label, isChosen = ending == state.currentTab?.lineEnding) { send(AppIntent.SetLineEnding(ending)) }
            }
        }
        AppDialog.ChooseEncoding -> EncodingDialog(state, close, send)
        AppDialog.ChooseCompare -> ChoiceDialog("Compare “${state.currentTab?.title.orEmpty()}” with", close) {
            for (tab in state.tabs) if (tab !== state.currentTab) Choice(tab.title) { send(AppIntent.CompareWith(tab.id)) }
        }
        is AppDialog.UnsavedChanges -> Question(
            title = "Save changes to ${dialog.title}?",
            text = "Your changes are lost if you do not save them.",
            confirm = "Save" to { send(AppIntent.SaveAndClose(dialog.tabId)) },
            other = "Don't save" to { send(AppIntent.CloseWithoutSaving(dialog.tabId)) },
            onDismiss = close,
        )
        is AppDialog.FileChangedOnDisk -> Question(
            title = "${dialog.title} changed on disk",
            text = "Another app changed this file after you opened it. Reloading drops your changes. Overwriting drops the other app's.",
            confirm = "Overwrite" to { send(AppIntent.OverwriteChangedFile(dialog.tabId)) },
            other = "Reload" to { send(AppIntent.ReloadFromDisk(dialog.tabId)) },
            onDismiss = close,
        )
        is AppDialog.CharactersLost -> Question(
            title = "Some characters do not fit ${dialog.encoding.label}",
            text = "Saving now turns ${grouped(dialog.count)} of them into question marks. UTF-8 keeps every character.",
            confirm = "Use UTF-8" to {
                send(AppIntent.ConvertEncoding(TextEncoding.Utf8))
                send(if (dialog.saveAs) AppIntent.SaveAs else AppIntent.Save)
            },
            other = "Save anyway" to { send(AppIntent.ConfirmLostCharacters(dialog.tabId, dialog.saveAs)) },
            onDismiss = close,
        )
    }
}

private fun nameOf(ids: Set<String>, title: String?) = if (title != null) "“$title”" else if (ids.size == 1) "1 note" else "${ids.size} notes"

/** The frame every dialog shares. */
@Composable
internal fun DialogFrame(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable () -> Unit = { TextButton(onDismiss) { Text("Close") } },
    properties: DialogProperties = DialogProperties(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismiss, properties) {
        Surface(Modifier.safeDrawingPadding().padding(vertical = 24.dp).widthIn(max = 480.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
                Text(
                    title,
                    Modifier.padding(horizontal = 24.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Column(Modifier.weight(1f, fill = false).padding(top = 12.dp), content = content)
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.End) {
                    buttons()
                }
            }
        }
    }
}

@Composable
private fun Question(
    title: String,
    text: String,
    confirm: Pair<String, () -> Unit>,
    other: Pair<String, () -> Unit>? = null,
    onDismiss: () -> Unit,
) {
    DialogFrame(
        title,
        onDismiss,
        buttons = {
            TextButton(onDismiss) { Text("Cancel") }
            if (other != null) TextButton(other.second) { Text(other.first) }
            Button(confirm.second, Modifier.padding(start = 4.dp)) { Text(confirm.first) }
        },
    ) {
        Text(text, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChoiceDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DialogFrame(title, onDismiss, buttons = { TextButton(onDismiss) { Text("Cancel") } }) {
        Column(Modifier.verticalScroll(rememberScrollState()), content = content)
    }
}

@Composable
internal fun Choice(label: String, isChosen: Boolean = false, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isChosen) Icon(Icons.Check, "Current", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun EncodingDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val tab = state.currentTab ?: return
    var reopen by remember { mutableStateOf(false) }
    ChoiceDialog("Encoding", close) {
        Row(Modifier.padding(horizontal = 16.dp)) {
            ToggleChip("Save with", "Save with another encoding", !reopen, { reopen = false })
            if (tab.file != null) ToggleChip("Reopen with", "Read the file again with another encoding", reopen, { reopen = true })
        }
        if (reopen && tab.isModified) {
            Text(
                "Reopening replaces your unsaved changes. Undo brings them back.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        for (encoding in TextEncoding.entries) {
            Choice(encoding.label, isChosen = encoding == tab.encoding) {
                send(if (reopen) AppIntent.ReopenWithEncoding(encoding) else AppIntent.ConvertEncoding(encoding))
            }
        }
    }
}

@Composable
private fun GoToLineDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val document = state.currentTab?.document ?: return
    var input by remember { mutableStateOf("") }
    val numbers = input.split(':', ',').map { it.trim().toIntOrNull() }
    val line = numbers.firstOrNull()
    val go = { if (line != null) send(AppIntent.GoTo(line.coerceIn(1, document.text.lineCount), numbers.getOrNull(1) ?: 1)) }
    DialogFrame(
        "Go to line",
        close,
        buttons = {
            TextButton(close) { Text("Cancel") }
            Button(go, enabled = line != null) { Text("Go") }
        },
    ) {
        SlimTextField(
            input,
            { input = it },
            "Line from 1 to ${grouped(document.text.lineCount)}, or line:column",
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Go,
            onImeAction = go,
            focusOnShow = true,
        )
    }
}

@Composable
private fun RecentFilesDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    DialogFrame(
        "Recent files",
        close,
        buttons = {
            TextButton({ send(AppIntent.ForgetRecentFiles) }, enabled = state.recentFiles.isNotEmpty()) { Text("Clear list") }
            TextButton(close) { Text("Close") }
        },
    ) {
        if (state.recentFiles.isEmpty()) Hint("Files you open or save appear here.")
        LazyColumn {
            items(state.recentFiles) { recent ->
                Choice(recent.file.name, detail = placeOf(recent.file)) { send(AppIntent.OpenFile(recent.file)) }
            }
        }
    }
}

/** Web pages show their address. Android's own addresses mean nothing to people. */
private fun placeOf(file: FileRef): String? = file.location.removePrefix("https://").takeUnless { "://" in it }

@Composable
private fun SearchDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    var query by remember { mutableStateOf(state.find.query) }
    val search = { if (query.pattern.isNotEmpty()) send(AppIntent.SearchOpenFiles(query)) }
    DialogFrame(
        "Search open files",
        close,
        buttons = {
            TextButton(close) { Text("Close") }
            Button(search, enabled = query.pattern.isNotEmpty() && !state.isBusy) { Text("Search") }
        },
    ) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            SlimTextField(
                query.pattern,
                { query = query.copy(pattern = it) },
                "Find in every tab",
                Modifier.fillMaxWidth(),
                imeAction = ImeAction.Search,
                onImeAction = search,
                focusOnShow = true,
            )
            Row(Modifier.padding(top = 4.dp)) { SearchOptions(query) { query = it } }
        }
        state.searchResults?.let { found ->
            Hint(if (found.isEmpty()) "No matches in the open files." else "${grouped(found.size)} found")
            LazyColumn { items(found) { FoundRow(it) { send(AppIntent.ShowFound(it)) } } }
        }
    }
}

@Composable
private fun FoundRow(found: FoundLine, onClick: () -> Unit) =
    MatchRow(found.preview, found.previewMatch, "${found.tabTitle}, line ${grouped(found.line)}", FontFamily.Monospace, onClick)

/** A line of text with the match in it, and where it is. */
@Composable
internal fun MatchRow(line: String, match: IntRange, place: String, font: FontFamily, onClick: () -> Unit) {
    val mark = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    val preview = buildAnnotatedString {
        append(line)
        if (!match.isEmpty()) addStyle(mark, match.first, match.last + 1)
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 6.dp)) {
        Text(preview, style = MaterialTheme.typography.bodyMedium, fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            place,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MacrosDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    var name by remember { mutableStateOf("") }
    var times by remember { mutableStateOf("1") }
    DialogFrame("Macros", close) {
        if (state.hasLastMacro) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                SlimTextField(name, { name = it }, "Name for the last macro", Modifier.weight(1f))
                TextButton(
                    {
                        send(AppIntent.SaveLastMacro(name.trim()))
                        name = ""
                    },
                    enabled = name.isNotBlank(),
                ) { Text("Save") }
            }
        }
        if (state.macros.isEmpty()) {
            Hint("No saved macros yet. Record one from Edit, Macros, then save it here.")
        } else {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Times to play", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                SlimTextField(times, { times = it.filter(Char::isDigit).take(5) }, "Times", Modifier.width(88.dp), keyboardType = KeyboardType.Number)
            }
            LazyColumn {
                items(state.macros) { macro ->
                    MacroRow(macro, { send(AppIntent.PlayMacro(macro, times.toIntOrNull() ?: 1)) }, { send(AppIntent.DeleteMacro(macro)) })
                }
            }
        }
    }
}

@Composable
private fun MacroRow(macro: SavedMacro, onPlay: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Choice(macro.name, detail = if (macro.steps.size == 1) "1 step" else "${macro.steps.size} steps", onClick = onPlay) }
        ToolButton(Icons.Play, "Play ${macro.name}", onPlay, size = 44.dp)
        ToolButton(Icons.Delete, "Delete ${macro.name}", onDelete, size = 44.dp)
    }
}

@Composable
private fun ShortcutsDialog(usesCommandKey: Boolean, close: () -> Unit) {
    DialogFrame("Keyboard shortcuts", close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((group, keys) in shortcutGroups(usesCommandKey)) {
                Text(
                    group,
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                for ((label, key) in keys) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
internal fun Hint(text: String) = Text(
    text,
    Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
