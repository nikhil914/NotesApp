package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.data.EditorFont
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.data.ThemeMode
import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.TextEncoding

@Composable
internal fun SettingsDialog(settings: Settings, onDismiss: () -> Unit, send: (AppIntent) -> Unit) {
    fun change(edit: Settings.() -> Settings) = send(AppIntent.ChangeSettings { it.edit() })
    DialogFrame("Settings", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Section("Look")
            Pick("Theme", ThemeMode.entries, settings.theme, { it.name }) { change { copy(theme = it) } }
            Pick("Font", EditorFont.entries, settings.font, { it.label }) { change { copy(font = it) } }
            Stepper("Font size", settings.fontSize) { step -> change { withFontSize(fontSize + step) } }
            Toggle("Toolbar", settings.toolbar) { change { copy(toolbar = it) } }
            Toggle("Status bar", settings.statusBar) { change { copy(statusBar = it) } }
            Toggle("Extra keys above the on-screen keyboard", settings.keyRow) { change { copy(keyRow = it) } }

            Section("Text")
            Toggle("Word wrap", settings.wordWrap) { change { copy(wordWrap = it) } }
            Toggle("Line numbers", settings.lineNumbers) { change { copy(lineNumbers = it) } }
            Toggle("Highlight current line", settings.highlightCurrentLine) { change { copy(highlightCurrentLine = it) } }
            Toggle("Color code by language", settings.highlightSyntax) { change { copy(highlightSyntax = it) } }
            Toggle("Show spaces and tabs", settings.showWhitespace) { change { copy(showWhitespace = it) } }

            Section("Typing")
            Pick("Tab width", listOf(2, 4, 8), settings.tabSize, { it.toString() }) { change { copy(tabSize = it) } }
            Toggle("Insert spaces for Tab", settings.tabsAsSpaces) { change { copy(tabsAsSpaces = it) } }
            Toggle("Keep indentation on new lines", settings.autoIndent) { change { copy(autoIndent = it) } }

            Section("Files")
            Toggle("Reopen files at start", settings.restoreSession) { change { copy(restoreSession = it) } }
            Pick("New files", NEW_FILE_ENCODINGS, settings.newFileEncoding, { it.label }) { change { copy(newFileEncoding = it) } }
            Pick("Line endings", listOf(LineEnding.Lf, LineEnding.CrLf), settings.newFileLineEnding, { it.name.uppercase() }) {
                change { copy(newFileLineEnding = it) }
            }
        }
    }
}

private val NEW_FILE_ENCODINGS = listOf(TextEncoding.Utf8, TextEncoding.Utf8Bom, TextEncoding.Utf16Le)

internal val EditorFont.label: String
    get() = when (this) {
        EditorFont.Monospace -> "Mono"
        EditorFont.SansSerif -> "Sans"
        EditorFont.Serif -> "Serif"
    }

@Composable
private fun Section(title: String) = Text(
    title,
    Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun Toggle(label: String, isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Switch(isOn, onCheckedChange = null)
    }
}

@Composable
internal fun <T> Pick(label: String, options: List<T>, chosen: T, name: (T) -> String, onPick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.padding(top = 2.dp)) {
            for (option in options) ToggleChip(name(option), "$label: ${name(option)}", option == chosen, { onPick(option) }, Modifier.padding(end = 4.dp))
        }
    }
}

@Composable
internal fun Stepper(label: String, value: Any, onStep: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        ToggleChip("−", "Smaller", false, { onStep(-1) })
        Text(value.toString(), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyLarge)
        ToggleChip("+", "Larger", false, { onStep(1) })
    }
}
