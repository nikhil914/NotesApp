package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.app.SpeechState
import dev.nikhil.notepad.narrator.NarrationState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** The controls while something is read aloud. */
@Composable
internal fun SpeechBar(speech: SpeechState, narration: StateFlow<NarrationState>, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val now by narration.collectAsState()
    val size = if (isTouch) 48.dp else 36.dp
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
                val controls = @Composable {
                    ToolButton(Icons.SkipBack, "Previous sentence", { send(SpeechIntent.Skip(-1)) }, size = size)
                    ToolButton(
                        if (now.isPlaying) Icons.Pause else Icons.Play,
                        if (now.isPlaying) "Pause" else "Play",
                        { send(SpeechIntent.PlayOrPause) },
                        size = size,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    ToolButton(Icons.SkipForward, "Next sentence", { send(SpeechIntent.Skip(1)) }, size = size)
                    SpeedButton(now.rate, speech.rates, send)
                    ToolButton(Icons.Voice, "Voices", { send(SpeechIntent.ShowVoices) }, size = size)
                    SleepButton(now.sleepMinutes, size, send)
                }
                if (maxWidth >= 600.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        controls()
                        Status(speech, now, Modifier.weight(1f))
                        ToolButton(Icons.Close, "Stop reading aloud", { send(SpeechIntent.Stop) }, size = size)
                    }
                } else {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Status(speech, now, Modifier.weight(1f))
                            ToolButton(Icons.Close, "Stop reading aloud", { send(SpeechIntent.Stop) }, size = size)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) { controls() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Status(speech: SpeechState, now: NarrationState, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val error = now.error
    val voice = listOfNotNull(now.voice?.name, now.sleepMinutes?.let { "sleep timer $it min" }).joinToString(", ")
    Column(modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(speech.source?.title.orEmpty(), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            error ?: if (now.isPreparing) "Preparing the voice…" else voice,
            style = MaterialTheme.typography.bodySmall,
            color = if (error == null) colors.onSurfaceVariant else colors.error,
            maxLines = if (error == null) 1 else 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SpeedButton(rate: Float, rates: ClosedFloatingPointRange<Float>, send: (AppIntent) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToggleChip(speed(rate), "Speed ${speed(rate)}", expanded, { expanded = true })
        PagedMenu(expanded, { expanded = false }) {
            SPEEDS.filter { it in rates }.map { MenuEntry.Item(speed(it), checked = speed(it) == speed(rate)) { send(SpeechIntent.SetRate(it)) } }
        }
    }
}

@Composable
private fun SleepButton(minutes: Int?, size: Dp, send: (AppIntent) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val tint = if (minutes == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
        ToolButton(Icons.Timer, "Sleep timer", { expanded = true }, size = size, tint = tint)
        PagedMenu(expanded, { expanded = false }) {
            SLEEP_TIMES.map { time ->
                MenuEntry.Item(if (time == null) "No sleep timer" else "$time minutes", checked = time == minutes) { send(SpeechIntent.SetSleepTimer(time)) }
            }
        }
    }
}

/** `1.25×`, without trailing zeros. */
internal fun speed(rate: Float): String {
    val hundredths = (rate * 100).roundToInt()
    val decimals = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    return (hundredths / 100).toString() + (if (decimals.isEmpty()) "" else ".$decimals") + "×"
}

private val SPEEDS = listOf(0.5f, 0.7f, 0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.35f, 1.5f, 1.75f, 2f, 2.5f, 3f)
private val SLEEP_TIMES = listOf(null, 5, 10, 15, 30, 45, 60)
