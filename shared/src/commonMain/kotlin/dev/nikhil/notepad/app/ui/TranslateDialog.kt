package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.Passage
import dev.nikhil.notepad.app.TranslateIntent
import dev.nikhil.notepad.app.TranslationPhase
import dev.nikhil.notepad.app.TranslationState
import dev.nikhil.notepad.translate.LanguageNames

private enum class Side { From, To }

@Composable
internal fun TranslateDialog(state: AppState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val translation = state.translation
    var choosing by remember { mutableStateOf<Side?>(null) }
    choosing?.let { side ->
        return LanguageList(translation, side, { choosing = null }, send)
    }
    val passage = translation.passage
    DialogFrame(
        if (passage == null) "Translate this book" else "Translate",
        close,
        buttons = {
            TextButton(close) { Text("Close") }
            when {
                passage != null -> if (passage.origin != null) {
                    Button({ send(TranslateIntent.Replace) }, enabled = translation.phase == TranslationPhase.Done) { Text("Replace") }
                }
                translation.page != null -> TextButton({ send(TranslateIntent.StopBook) }) { Text("Show original") }
            }
            if (passage == null) {
                Button({ send(TranslateIntent.StartBook) }, enabled = translation.phase == TranslationPhase.Ready) { Text("Translate") }
            }
        },
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            LanguageButton("From", translation.from, Modifier.weight(1f)) { choosing = Side.From }
            Icon(Icons.Right, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            LanguageButton("To", translation.to, Modifier.weight(1f)) { choosing = Side.To }
        }
        Progress(translation, send)
        if (passage == null) {
            KeepOriginal(state.settings.translation.keepOriginal, send)
        } else {
            Result(passage, translation, send)
        }
    }
}

@Composable
private fun LanguageButton(label: String, language: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                language?.let(LanguageNames::of) ?: "Choose",
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Progress(translation: TranslationState, send: (AppIntent) -> Unit) {
    val bar = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
    when (val phase = translation.phase) {
        TranslationPhase.NeedsLanguages ->
            Hint(if (translation.from == null) "The language of this text is not clear. Choose it above." else "Choose two different languages.")
        TranslationPhase.Checking -> LinearProgressIndicator(bar)
        is TranslationPhase.NeedsDownload -> {
            val names = phase.languages.joinToString(" and ") { LanguageNames.of(it) }
            Hint("$names has to be downloaded once. After that it works offline. ${translation.privacyNote}")
            Button({ send(TranslateIntent.Download) }, Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                Text("Download, about ${phase.languages.size * translation.megabytesPerLanguage} MB")
            }
        }
        is TranslationPhase.Downloading -> {
            Hint("Downloading ${LanguageNames.of(phase.language)}. This needs a connection.")
            LinearProgressIndicator(bar)
        }
        TranslationPhase.Working -> {
            val passage = translation.passage
            if (passage != null) LinearProgressIndicator({ passage.translated.size / passage.lines.size.toFloat() }, bar)
        }
        is TranslationPhase.Failed -> {
            Text(
                phase.message,
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton({ send(TranslateIntent.Retry) }, Modifier.padding(horizontal = 12.dp)) { Text("Try again") }
        }
        TranslationPhase.Ready, TranslationPhase.Done -> Unit
    }
}

@Composable
private fun ColumnScope.Result(passage: Passage, translation: TranslationState, send: (AppIntent) -> Unit) {
    if (passage.translated.isEmpty()) return
    SelectionContainer(Modifier.weight(1f, fill = false)) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)) {
            items(passage.translated) { Text(it, style = MaterialTheme.typography.bodyLarge) }
        }
    }
    Credit(translation.credit, Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
    if (translation.phase == TranslationPhase.Done) {
        val clipboard = rememberEditorClipboard()
        Row(Modifier.padding(horizontal = 12.dp)) {
            TextButton({ clipboard.copy(passage.result) }) { Text("Copy") }
            TextButton({ send(TranslateIntent.OpenInTab) }) { Text("Open in a new tab") }
        }
    }
}

@Composable
internal fun Credit(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun KeepOriginal(isOn: Boolean, send: (AppIntent) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch) { send(TranslateIntent.KeepOriginal(it)) }.heightIn(min = 48.dp).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Show the original text too", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(isOn, onCheckedChange = null)
    }
}

/** All languages, those on the device first. */
@Composable
private fun LanguageList(translation: TranslationState, side: Side, back: () -> Unit, send: (AppIntent) -> Unit) {
    val chosen = if (side == Side.From) translation.from else translation.to
    DialogFrame(if (side == Side.From) "Translate from" else "Translate to", back, buttons = { TextButton(back) { Text("Back") } }) {
        LazyColumn {
            items(translation.languages.sortedBy { it !in translation.installed }) { language ->
                val isInstalled = language in translation.installed
                Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Choice(LanguageNames.of(language), language == chosen, if (isInstalled) "On this device" else null) {
                            send(if (side == Side.From) TranslateIntent.SetFrom(language) else TranslateIntent.SetTo(language))
                            back()
                        }
                    }
                    // English is a part of every other language's download.
                    if (isInstalled && language != "en") {
                        ToolButton(Icons.Delete, "Delete ${LanguageNames.of(language)}", { send(TranslateIntent.RemoveLanguage(language)) }, size = 44.dp)
                    }
                }
            }
        }
    }
}
