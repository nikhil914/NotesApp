package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent

@Composable
internal fun AboutDialog(version: String?, close: () -> Unit, send: (AppIntent) -> Unit) {
    val browser = LocalUriHandler.current
    DialogFrame("NoteRead", close) {
        if (version != null) Hint("Version $version")
        Choice("Privacy policy", detail = PRIVACY_POLICY.removePrefix("https://")) {
            // Without a browser there is nothing to open. The address stays readable.
            runCatching { browser.openUri(PRIVACY_POLICY) }
        }
        Choice("Open source licences") { send(AppIntent.ShowDialog(AppDialog.Licences)) }
    }
}

@Composable
internal fun LicencesDialog(close: () -> Unit) {
    DialogFrame("Open source licences", close) {
        LazyColumn {
            items(licenceTexts) { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private const val PRIVACY_POLICY = "https://nikhil914.github.io/noteread/privacy/"
