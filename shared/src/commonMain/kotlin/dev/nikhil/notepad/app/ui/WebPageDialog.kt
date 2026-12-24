package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent

@Composable
internal fun WebPageDialog(dialog: AppDialog.OpenWebPage, close: () -> Unit, send: (AppIntent) -> Unit) {
    var address by remember(dialog.address) { mutableStateOf(dialog.address) }
    val canOpen = address.isNotBlank() && !dialog.isLoading
    val open = { if (canOpen) send(AppIntent.OpenWebPage(address)) }
    DialogFrame(
        "Open web page",
        close,
        buttons = {
            TextButton(close) { Text("Cancel") }
            Button(open, enabled = canOpen) { Text("Open") }
        },
    ) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            SlimTextField(
                address,
                { address = it },
                "Web address",
                Modifier.fillMaxWidth(),
                isError = dialog.error != null,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                onImeAction = open,
                focusOnShow = !dialog.isLoading,
            )
            if (dialog.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            Text(
                dialog.error ?: if (dialog.isLoading) "Getting the page…" else "Opens the text and pictures of the page as a book. A link to a book file works too.",
                Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (dialog.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
