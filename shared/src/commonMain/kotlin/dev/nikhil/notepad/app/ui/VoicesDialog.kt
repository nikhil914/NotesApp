package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.app.SpeechState
import dev.nikhil.notepad.app.VoiceList
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.narrator.VoiceGroup
import dev.nikhil.notepad.narrator.VoicePackState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

@Composable
internal fun VoicesDialog(speech: SpeechState, narration: StateFlow<NarrationState>, close: () -> Unit, send: (AppIntent) -> Unit) {
    val now by narration.collectAsState()
    var showAll by remember { mutableStateOf(false) }
    DialogFrame("Voices", close) {
        LazyColumn {
            for (list in speech.voices) {
                item(list.providerId) { Title(list.group) }
                when (list.group) {
                    VoiceGroup.Natural -> item { NaturalPack(speech, send) }
                    VoiceGroup.Online -> item { OnlineKey(speech, send) }
                    VoiceGroup.Device -> Unit
                }
                val fitting = if (list.group == VoiceGroup.Device && !showAll) list.voices.filter { it.language.startsWith(speech.language) } else list.voices
                voices(list, fitting.map { it.id }.toSet(), now.voice?.id.takeIf { list.providerId == speech.providerId }, send)
                if (list.group == VoiceGroup.Natural && speech.pack == VoicePackState.Ready) {
                    item {
                        TextButton({ send(SpeechIntent.DeleteVoices) }, Modifier.padding(horizontal = 12.dp)) { Text("Delete the natural voices") }
                    }
                }
                if (list.group == VoiceGroup.Device) {
                    item {
                        if (list.voices.isEmpty()) Hint("This device has no voices. Its speech engine may be missing or turned off.")
                        else if (fitting.size < list.voices.size) TextButton({ showAll = true }, Modifier.padding(horizontal = 12.dp)) { Text("Show all languages") }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.voices(list: VoiceList, shown: Set<String>, chosen: String?, send: (AppIntent) -> Unit) =
    items(list.voices.filter { it.id in shown }, { list.providerId + it.id }) { voice ->
        Choice(voice.name, isChosen = voice.id == chosen, detail = voice.detail) { send(SpeechIntent.ChooseVoice(list.providerId, voice)) }
    }

@Composable
private fun Title(group: VoiceGroup) = Text(
    when (group) {
        VoiceGroup.Natural -> "Natural voices"
        VoiceGroup.Device -> "Voices of this device"
        VoiceGroup.Online -> "ElevenLabs"
    },
    Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun NaturalPack(speech: SpeechState, send: (AppIntent) -> Unit) {
    when (val pack = speech.pack) {
        null, VoicePackState.Ready -> Unit
        is VoicePackState.Downloading -> Progress("Downloading, ${(pack.fraction * 100).roundToInt()}%", pack.fraction) { send(SpeechIntent.CancelDownload) }
        VoicePackState.Installing -> Progress("Installing. This can take a minute.", null) { send(SpeechIntent.CancelDownload) }
        VoicePackState.Missing, is VoicePackState.Failed -> {
            if (pack is VoicePackState.Failed) {
                Text(
                    pack.message,
                    Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Hint("They sound like a person reading. Download them once and they work offline, in 31 languages.")
            }
            Button({ send(SpeechIntent.DownloadVoices) }, Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                Text("Download, ${speech.packMegabytes} MB")
            }
        }
    }
}

@Composable
private fun Progress(label: String, fraction: Float?, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onCancel) { Text("Cancel") }
    }
    val bar = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
    if (fraction == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ fraction }, bar)
}

@Composable
private fun OnlineKey(speech: SpeechState, send: (AppIntent) -> Unit) {
    var key by remember { mutableStateOf("") }
    if (speech.hasOnlineKey) {
        speech.onlineProblem?.let { Hint(it) }
        TextButton({ send(SpeechIntent.SetOnlineKey(null)) }, Modifier.padding(horizontal = 12.dp)) { Text("Remove the key") }
        return
    }
    Hint("Optional, for people with an ElevenLabs account. If you save your key and choose one of these voices, the text you listen to is sent to ElevenLabs, an online AI voice service, and is charged to your account. Save only if you agree to that. You can remove the key at any time.")
    val save = {
        send(SpeechIntent.SetOnlineKey(key))
        key = ""
    }
    Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SlimTextField(key, { key = it }, "ElevenLabs key", Modifier.weight(1f), keyboardType = KeyboardType.Password, onImeAction = save)
        TextButton(save, enabled = key.isNotBlank()) { Text("Save") }
    }
}
