package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.DeveloperIntent
import dev.nikhil.notepad.app.DeveloperState
import dev.nikhil.notepad.app.SyncState
import dev.nikhil.notepad.sync.StoredFile

@Composable
internal fun DeveloperFilesDialog(sync: SyncState, developer: DeveloperState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val isIdle = developer.activity == null
    DialogFrame(
        if (sync.isDeveloper) "Developer files" else "Developer mode",
        close,
        buttons = {
            TextButton(close) { Text("Close") }
            if (sync.isDeveloper) Button({ send(DeveloperIntent.Upload) }, enabled = isIdle) { Text("Upload…") }
        },
    ) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Problem(developer.problem)
            if (sync.isDeveloper) Storage(developer, isIdle, send) else AccessCode(isIdle, send)
            developer.activity?.let { activity ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(activity, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton({ send(DeveloperIntent.Stop) }) { Text("Stop") }
                }
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        val files = developer.files.orEmpty()
        if (sync.isDeveloper) LazyColumn(Modifier.heightIn(max = 360.dp)) { items(files, key = { it.id }) { FileRow(it, isIdle, send) } }
    }
}

@Composable
private fun Storage(developer: DeveloperState, isIdle: Boolean, send: (AppIntent) -> Unit) {
    Paragraph("Any kind of file, up to 25 MB each. Files are encrypted, and only your own devices can open them.")
    if (developer.files?.isEmpty() == true) Paragraph("No files yet.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        val space = if (developer.total == 0L) "" else "${sizeText(developer.used)} of ${sizeText(developer.total)} used"
        Text(space, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ send(DeveloperIntent.TurnOff) }, enabled = isIdle) { Text("Turn off developer mode") }
    }
}

@Composable
private fun AccessCode(isIdle: Boolean, send: (AppIntent) -> Unit) {
    var code by remember { mutableStateOf("") }
    val go = { if (isIdle && code.isNotBlank()) send(DeveloperIntent.TurnOn(code)) }
    Paragraph("Enter the access code to keep files on the server.")
    SlimTextField(
        code, { code = it }, "Access code", Modifier.fillMaxWidth(),
        keyboardType = KeyboardType.Password, onImeAction = go, focusOnShow = true, isHidden = true,
    )
    Button(go, enabled = isIdle && code.isNotBlank()) { Text("Turn on") }
}

@Composable
private fun FileRow(file: StoredFile, isIdle: Boolean, send: (AppIntent) -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${sizeText(file.size)}, ${timeAgo(file.uploadedAt)}", style = MaterialTheme.typography.bodySmall, color = quiet)
        }
        TextButton({ send(DeveloperIntent.Download(file)) }, enabled = isIdle) { Text("Download") }
        ToolButton(
            Icons.Delete,
            "Delete ${file.name}",
            { send(AppIntent.ShowDialog(AppDialog.DeleteFile(file.id, file.name))) },
            enabled = isIdle,
            size = 44.dp,
            tint = quiet,
        )
    }
}

private fun sizeText(bytes: Long): String {
    fun tenths(unit: Long): String = (bytes * 10 / unit).let { if (it % 10 == 0L) "${it / 10}" else "${it / 10}.${it % 10}" }
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024 * 1024 * 1024 -> "${tenths(1024 * 1024)} MB"
        else -> "${tenths(1024 * 1024 * 1024)} GB"
    }
}
