package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.DeveloperIntent
import dev.nikhil.notepad.app.PassphraseNeed
import dev.nikhil.notepad.app.SyncIntent
import dev.nikhil.notepad.app.SyncState
import dev.nikhil.notepad.app.SyncedNote
import dev.nikhil.notepad.app.TRASH_DAYS
import dev.nikhil.notepad.sync.SyncItem
import kotlin.time.Clock

@Composable
internal fun SyncAccountDialog(sync: SyncState, close: () -> Unit, send: (AppIntent) -> Unit) {
    DialogFrame(
        "Sync",
        close,
        buttons = {
            TextButton(close) { Text(if (sync.isSigningIn) "Cancel" else "Close") }
            if (sync.isSignedIn && !sync.needsSignIn && sync.passphrase == null) Button({ send(SyncIntent.SyncNow) }, enabled = !sync.isRunning) { Text("Sync now") }
        },
        // A stray tap must not stop a sign-in.
        properties = DialogProperties(dismissOnClickOutside = !sync.isSigningIn),
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(sync.problem) { if (sync.problem != null) scroll.animateScrollTo(0) }
        Column(Modifier.verticalScroll(scroll).padding(horizontal = 24.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Problem(sync)
            if (sync.isSignedIn) SignedIn(sync, send) else SignedOut()
            when (sync.passphrase) {
                null -> Unit
                PassphraseNeed.Choose -> {
                    Paragraph(
                        "Choose a passphrase. Your notes are encrypted with it before they leave this device, so nobody else can read them, " +
                            "not even whoever runs the server. You enter it once on each device.",
                    )
                    ForgottenWarning()
                    PassphraseForm(sync, isNew = true, "Start syncing") { send(SyncIntent.SetPassphrase(it)) }
                }
                PassphraseNeed.Enter -> {
                    Paragraph("Enter the passphrase you chose on your first device.")
                    PassphraseForm(sync, isNew = false, "Start syncing") { send(SyncIntent.SetPassphrase(it)) }
                    Paragraph(
                        "Forgotten? A device that still syncs can set a new one under Sync account. " +
                            "Without one, delete the account and sign in again to start over.",
                    )
                }
            }
            if (!sync.isSignedIn || sync.needsSignIn) GoogleButton(enabled = !sync.isSigningIn) { send(SyncIntent.SignIn) }
            if (sync.isSigningIn) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Paragraph("Choose your Google account in the window that opened.")
            }
            if (sync.isSignedIn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ send(SyncIntent.SignOut) }) { Text("Sign out") }
                    if (!sync.needsSignIn) {
                        TextButton({ send(AppIntent.ShowDialog(AppDialog.DeleteAccount)) }) {
                            Text("Delete account…", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SignedOut() {
    Paragraph("Sign in to have your notes and your place in books on all your devices.")
    Paragraph(
        "These go to the sync server of this app, encrypted so that only you can read them: the text of notes that are not saved as a file, including those open now, " +
            "and the place, bookmarks, highlights and changes in your books. Text files and the books themselves stay on this device.",
    )
}

@Composable
private fun SignedIn(sync: SyncState, send: (AppIntent) -> Unit) {
    Column {
        // Developer mode is not for everyone, so nothing but this leads to it the first time.
        var taps by remember { mutableStateOf(0) }
        val tap = Modifier.clickable(remember { MutableInteractionSource() }, indication = null) { if (++taps == TAPS_FOR_DEVELOPER) send(DeveloperIntent.Show) }
        Text(
            sync.email?.ifEmpty { null } ?: "Signed in",
            if (sync.passphrase == null && !sync.needsSignIn) tap else Modifier,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            when {
                sync.passphrase != null -> "Signed in. One step is left."
                sync.needsSignIn -> "Sign in again to go on syncing. Nothing is lost."
                sync.isRunning -> "Syncing…"
                sync.lastSync == 0L -> "Not synced yet."
                else -> "Synced ${timeAgo(sync.lastSync)}."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (sync.refused > 0) {
        Paragraph(
            (if (sync.refused == 1) "1 note or book is" else "${sync.refused} notes or books are") +
                " only on this device, because of the size or because the account is full. An account holds 20 MB.",
        )
    }
    if (sync.passphrase == null) {
        Row {
            TextButton({ send(SyncIntent.ShowNotes) }) { Text("Synced notes…") }
            if (!sync.needsSignIn) TextButton({ send(AppIntent.ShowDialog(AppDialog.ChangePassphrase)) }) { Text("Change passphrase…") }
        }
    }
}

@Composable
internal fun ChangePassphraseDialog(sync: SyncState, send: (AppIntent) -> Unit) {
    val back = { send(AppIntent.ShowDialog(AppDialog.SyncAccount)) }
    DialogFrame("Change passphrase", back, buttons = { TextButton(back) { Text("Cancel") } }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Paragraph("Devices that sync already go on without it. New devices need the new one.")
            ForgottenWarning()
            PassphraseForm(sync, isNew = true, "Change") { send(SyncIntent.ChangePassphrase(it)) }
            Problem(sync)
        }
    }
}

@Composable
private fun ForgottenWarning() =
    Text(
        "Keep it somewhere safe. Nobody can reset it for you: without it, and without a device that still syncs, the notes on the server are lost.",
        style = MaterialTheme.typography.bodyMedium,
    )

@Composable
private fun PassphraseForm(sync: SyncState, isNew: Boolean, action: String, onDone: (String) -> Unit) {
    var passphrase by remember(isNew) { mutableStateOf("") }
    var repeated by remember(isNew) { mutableStateOf("") }
    var isShown by remember { mutableStateOf(false) }
    val isLongEnough = passphrase.trim().length >= MIN_PASSPHRASE
    val canGo = !sync.isUnlocking && if (isNew) isLongEnough && (isShown || repeated == passphrase) else passphrase.isNotBlank()
    val go = { if (canGo) onDone(passphrase) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SlimTextField(
            passphrase, { passphrase = it }, "Passphrase", Modifier.weight(1f),
            keyboardType = KeyboardType.Password, onImeAction = go, focusOnShow = true, isHidden = !isShown,
        )
        TextButton({ isShown = !isShown }) { Text(if (isShown) "Hide" else "Show") }
    }
    if (isNew && !isShown) {
        SlimTextField(
            repeated, { repeated = it }, "The same again", Modifier.fillMaxWidth(),
            isError = repeated.isNotEmpty() && !passphrase.startsWith(repeated),
            keyboardType = KeyboardType.Password, onImeAction = go, isHidden = true,
        )
    }
    if (isNew) Paragraph("At least $MIN_PASSPHRASE characters. Four or five unrelated words are strong and easy to remember.")
    if (sync.isUnlocking) LinearProgressIndicator(Modifier.fillMaxWidth())
    Button(go, enabled = canGo) { Text(action) }
}

@Composable
private fun Problem(sync: SyncState) = Problem(sync.problem)

@Composable
internal fun Problem(text: String?) {
    if (text == null) return
    SelectionContainer {
        Text(
            text,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

private const val MIN_PASSPHRASE = 12
private const val TAPS_FOR_DEVELOPER = 7

@Composable
internal fun Paragraph(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Follows Google's rules for the button: their logo in its own colors on a white or dark button. */
@Composable
private fun GoogleButton(enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, enabled = enabled, shape = RoundedCornerShape(20.dp)) {
        Icon(Icons.Google, null, Modifier.padding(end = 10.dp).size(18.dp), tint = Color.Unspecified)
        Text("Sign in with Google", color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun SyncedNotesDialog(sync: SyncState, close: () -> Unit, send: (AppIntent) -> Unit) {
    // Null while nothing is being selected.
    var selection by remember { mutableStateOf<Set<String>?>(null) }
    val selected = sync.notes.map { it.id }.filter { it in selection.orEmpty() }.toSet()
    DialogFrame(
        "Synced notes",
        close,
        buttons = {
            if (selection == null) {
                if (sync.trash.isNotEmpty()) TextButton({ send(SyncIntent.ShowTrash) }) { Text("Trash (${sync.trash.size})…") }
                if (sync.notes.isNotEmpty()) TextButton({ selection = emptySet() }) { Text("Select") }
                TextButton(close) { Text("Close") }
            } else {
                TextButton({ selection = null }) { Text("Cancel") }
                TextButton({ selection = if (selected.size == sync.notes.size) emptySet() else sync.notes.map { it.id }.toSet() }) {
                    Text(if (selected.size == sync.notes.size) "None" else "All")
                }
                Button({ send(AppIntent.ShowDialog(AppDialog.DeleteNotes(selected))) }, enabled = selected.isNotEmpty()) { Text("Delete (${selected.size})…") }
            }
        },
    ) {
        if (sync.isRunning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        if (sync.notes.isEmpty()) Hint("Notes that are not saved as a file show up here, also after you close them.")
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(sync.notes, key = { it.id }) { note ->
                val now = selection
                if (now == null) {
                    NoteRow(note, Modifier.clickable { send(SyncIntent.OpenNote(note.id)) }) {
                        ToolButton(
                            Icons.Delete,
                            "Delete ${note.title}",
                            { send(AppIntent.ShowDialog(AppDialog.DeleteNotes(setOf(note.id), note.title))) },
                            size = 44.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val isSelected = note.id in now
                    val toggle = Modifier.toggleable(isSelected, role = Role.Checkbox) { selection = if (isSelected) now - note.id else now + note.id }
                    NoteRow(note, toggle) { Checkbox(isSelected, null, Modifier.padding(12.dp)) }
                }
            }
        }
    }
}

@Composable
internal fun TrashDialog(sync: SyncState, close: () -> Unit, send: (AppIntent) -> Unit) {
    DialogFrame(
        "Trash",
        close,
        buttons = {
            TextButton({ send(SyncIntent.ShowNotes) }) { Text("Back to notes") }
            if (sync.trash.isNotEmpty()) {
                TextButton({ send(AppIntent.ShowDialog(AppDialog.DeleteForever(sync.trash.map { it.id }.toSet()))) }) {
                    Text("Empty trash…", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    ) {
        Hint(if (sync.trash.isEmpty()) "The trash is empty." else "Notes are deleted forever after $TRASH_DAYS days. Until then they count towards your 20 MB.")
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(sync.trash, key = { it.id }) { note ->
                NoteRow(note) {
                    TextButton({ send(SyncIntent.RestoreNote(note.id)) }) { Text("Restore") }
                    ToolButton(
                        Icons.Delete,
                        "Delete ${note.title} forever",
                        { send(AppIntent.ShowDialog(AppDialog.DeleteForever(setOf(note.id), note.title))) },
                        size = 44.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoteRow(note: SyncedNote, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(note.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                note.preview.ifEmpty { "No text" },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    note.problem == SyncItem.Problem.TooLarge -> "Only on this device: too large"
                    note.problem == SyncItem.Problem.AccountFull -> "Only on this device: the account is full"
                    note.deletedAt != null -> "Deleted ${timeAgo(note.deletedAt)}"
                    else -> "Changed ${timeAgo(note.changedAt)}" + if (note.isOpen) ", open" else ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (note.problem == null) colors.onSurfaceVariant else colors.error,
            )
        }
        actions()
    }
}

internal fun timeAgo(millis: Long): String {
    val minutes = (Clock.System.now().toEpochMilliseconds() - millis) / 60_000
    fun count(number: Long, unit: String) = if (number == 1L) "1 $unit ago" else "$number ${unit}s ago"
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> count(minutes, "minute")
        minutes < 24 * 60 -> count(minutes / 60, "hour")
        else -> count(minutes / (24 * 60), "day")
    }
}
