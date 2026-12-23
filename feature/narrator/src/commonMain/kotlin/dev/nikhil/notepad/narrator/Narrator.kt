package dev.nikhil.notepad.narrator

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PlaybackStatus { Idle, Playing, Paused, Failed }

/** @property spoken range of the source text to highlight. */
data class NarrationState(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val segmentIndex: Int = 0,
    val segmentCount: Int = 0,
    val spoken: SpeechSegment? = null,
    val rate: Float = 1f,
    val voice: Voice? = null,
    val error: String? = null,
)

/**
 * Reads a text aloud, one sentence at a time, with any [SpeechProvider].
 *
 * Give it the selected text, a whole document or a book chapter. The editor and the reader both use
 * [state] to highlight the sentence being read. Call it from the thread that [scope] runs on.
 */
class Narrator(private var provider: SpeechProvider, private val scope: CoroutineScope) {

    private val mutableState = MutableStateFlow(NarrationState())
    val state: StateFlow<NarrationState> = mutableState.asStateFlow()

    private var text = ""
    private var segments = emptyList<SpeechSegment>()
    private var playback: Job? = null

    /** Starts at the sentence that contains [fromOffset]. */
    fun start(text: String, fromOffset: Int = 0) {
        this.text = text
        segments = SpeechSegmenter.split(text)
        mutableState.update { it.copy(segmentCount = segments.size) }
        playFrom(segments.indexOfFirst { it.end > fromOffset }.coerceAtLeast(0))
    }

    /** Pauses at the start of the current sentence, which every engine supports. */
    fun pause() {
        if (state.value.status != PlaybackStatus.Playing) return
        playback?.cancel()
        mutableState.update { it.copy(status = PlaybackStatus.Paused) }
    }

    fun resume() {
        val status = state.value.status
        if (status == PlaybackStatus.Paused || status == PlaybackStatus.Failed) playFrom(state.value.segmentIndex)
    }

    fun stop() {
        playback?.cancel()
        mutableState.update { NarrationState(rate = it.rate, voice = it.voice) }
    }

    fun skip(sentences: Int) {
        if (segments.isEmpty()) return
        val target = (state.value.segmentIndex + sentences).coerceIn(segments.indices)
        if (state.value.status == PlaybackStatus.Playing) {
            playFrom(target)
        } else {
            mutableState.update { it.copy(segmentIndex = target, spoken = segments[target]) }
        }
    }

    fun setRate(rate: Float) = change { it.copy(rate = rate.coerceIn(0.5f, 3f)) }

    fun setVoice(voice: Voice?, provider: SpeechProvider = this.provider) {
        this.provider = provider
        change { it.copy(voice = voice) }
    }

    private fun change(update: (NarrationState) -> NarrationState) {
        mutableState.update(update)
        if (state.value.status == PlaybackStatus.Playing) playFrom(state.value.segmentIndex)
    }

    private fun playFrom(index: Int) {
        playback?.cancel()
        if (segments.isEmpty()) return stop()
        mutableState.update {
            it.copy(status = PlaybackStatus.Playing, segmentIndex = index, spoken = segments[index], error = null)
        }
        playback = scope.launch {
            try {
                for (position in index..segments.lastIndex) speak(position)
                stop()
            } catch (error: SpeechException) {
                mutableState.update { it.copy(status = PlaybackStatus.Failed, error = error.message) }
            }
        }
    }

    private suspend fun speak(position: Int) {
        val segment = segments[position]
        val voice = state.value.voice
        mutableState.update { it.copy(segmentIndex = position, spoken = segment) }
        segments.getOrNull(position + 1)?.let { next ->
            scope.launch { runCatching { provider.prepare(text.substring(next.start, next.end), voice) } }
        }
        provider.speak(text.substring(segment.start, segment.end), voice, state.value.rate) { word ->
            mutableState.update {
                it.copy(spoken = SpeechSegment(segment.start + word.first, segment.start + word.last + 1))
            }
        }
    }
}
