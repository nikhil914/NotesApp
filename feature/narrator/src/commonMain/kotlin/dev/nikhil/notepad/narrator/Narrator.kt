package dev.nikhil.notepad.narrator

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

enum class PlaybackStatus { Idle, Playing, Paused, Failed }

/** @property spoken range of the source text to highlight. */
data class NarrationState(
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val segmentIndex: Int = 0,
    val segmentCount: Int = 0,
    val spoken: SpeechSegment? = null,
    /** True until the voice is loaded and the first sentence is ready. */
    val isPreparing: Boolean = false,
    val rate: Float = 1f,
    val voice: Voice? = null,
    /** Minutes that were asked for, or null when the sleep timer is off. */
    val sleepMinutes: Int? = null,
    val error: String? = null,
) {
    val isActive: Boolean get() = status != PlaybackStatus.Idle
    val isPlaying: Boolean get() = status == PlaybackStatus.Playing
}

/**
 * A text to read.
 *
 * @property from starts at the sentence that contains this offset.
 * @property language BCP 47 tag, when it is known.
 */
class Passage(val text: String, val from: Int = 0, val language: String? = null)

/**
 * Reads a text aloud, one sentence at a time, with any [SpeechProvider].
 *
 * Give it the selected text, a whole document or a book chapter. The editor and the reader both use
 * [state] to highlight the sentence being read. Call it from the thread that [scope] runs on.
 */
class Narrator(private var provider: SpeechProvider, private val scope: CoroutineScope) {

    private val mutableState = MutableStateFlow(NarrationState())
    val state: StateFlow<NarrationState> = mutableState.asStateFlow()

    private var passage = Passage("")
    private var segments = emptyList<SpeechSegment>()
    private var next: suspend () -> Passage? = { null }
    private var onEnd: () -> Unit = {}
    private var playback: Job? = null
    private var sleepTimer: Job? = null
    private var sleepAfterSentence = false

    /**
     * @param next asked after the last sentence. It returns, for example, the next chapter. The narrator
     * stays active meanwhile, so the system does not take it for finished.
     * @param onEnd called when there is nothing left to read. It is not called when the user stops.
     */
    fun start(passage: Passage, next: suspend () -> Passage? = { null }, onEnd: () -> Unit = {}) {
        this.next = next
        this.onEnd = onEnd
        load(passage)
        playFrom(indexAt(passage.from))
    }

    private fun load(passage: Passage) {
        this.passage = passage
        segment()
    }

    /** Moves to the sentence that contains [offset], without changing whether it plays. */
    fun seek(offset: Int) = moveTo(indexAt(offset))

    /** Pauses at the start of the current sentence, which every engine supports. */
    fun pause() {
        if (state.value.status != PlaybackStatus.Playing) return
        playback?.cancel()
        mutableState.update { it.copy(status = PlaybackStatus.Paused, isPreparing = false) }
    }

    fun resume() {
        val status = state.value.status
        if (status == PlaybackStatus.Paused || status == PlaybackStatus.Failed) playFrom(state.value.segmentIndex)
    }

    fun stop() {
        playback?.cancel()
        setSleepTimer(null)
        finish()
    }

    fun skip(sentences: Int) = moveTo(state.value.segmentIndex + sentences)

    fun setRate(rate: Float) = change { it.copy(rate = rate.coerceIn(provider.rates)) }

    fun setVoice(voice: Voice?, provider: SpeechProvider = this.provider) {
        val offset = segments.getOrNull(state.value.segmentIndex)?.start ?: 0
        this.provider = provider
        segment()
        change { it.copy(voice = voice, rate = it.rate.coerceIn(provider.rates), segmentIndex = indexAt(offset)) }
    }

    /** Pauses at the end of the sentence that is being read after [minutes]. Null turns the timer off. */
    fun setSleepTimer(minutes: Int?) {
        sleepTimer?.cancel()
        sleepAfterSentence = false
        mutableState.update { it.copy(sleepMinutes = minutes) }
        if (minutes == null) return
        sleepTimer = scope.launch {
            delay(minutes * 60_000L)
            sleepAfterSentence = true
        }
    }

    private fun segment() {
        segments = SpeechSegmenter.split(passage.text, minLength = provider.minimumLength)
        mutableState.update { it.copy(segmentCount = segments.size) }
    }

    private fun indexAt(offset: Int) = segments.indexOfFirst { it.end > offset }.let { if (it < 0) maxOf(0, segments.lastIndex) else it }

    private fun moveTo(index: Int) {
        if (segments.isEmpty()) return
        val target = index.coerceIn(segments.indices)
        when (state.value.status) {
            PlaybackStatus.Playing -> playFrom(target)
            PlaybackStatus.Idle -> Unit
            else -> mutableState.update { it.copy(segmentIndex = target, spoken = segments[target]) }
        }
    }

    private fun change(update: (NarrationState) -> NarrationState) {
        mutableState.update(update)
        if (state.value.status == PlaybackStatus.Playing) playFrom(state.value.segmentIndex)
    }

    private fun playFrom(index: Int) {
        playback?.cancel()
        mutableState.update {
            it.copy(status = PlaybackStatus.Playing, segmentIndex = index, spoken = segments.getOrNull(index), isPreparing = true, error = null)
        }
        playback = scope.launch {
            try {
                if (!readFrom(index)) return@launch
                while (true) {
                    val more = next() ?: break
                    load(more)
                    if (!readFrom(indexAt(more.from))) return@launch
                }
                finish()
                onEnd()
            } catch (error: SpeechException) {
                mutableState.update { it.copy(status = PlaybackStatus.Failed, isPreparing = false, error = error.message) }
            }
        }
    }

    /** Returns false when the sleep timer ended it early. */
    private suspend fun readFrom(index: Int): Boolean = coroutineScope {
        var ahead: Job? = null
        try {
            for (position in index..segments.lastIndex) {
                val segment = segments[position]
                mutableState.update { it.copy(segmentIndex = position, spoken = segment) }
                ahead?.cancel()
                speak(segment) { ahead = launch { prepareAfter(position) } }
                if (sleepAfterSentence) {
                    fallAsleep(position)
                    return@coroutineScope false
                }
                delay((segment.pause.millis / state.value.rate).roundToLong())
            }
            true
        } finally {
            ahead?.cancel()
        }
    }

    private fun finish() = mutableState.update {
        NarrationState(rate = it.rate, voice = it.voice, sleepMinutes = it.sleepMinutes)
    }

    private fun fallAsleep(position: Int) {
        sleepAfterSentence = false
        val next = minOf(position + 1, segments.lastIndex)
        mutableState.update {
            it.copy(status = PlaybackStatus.Paused, segmentIndex = next, spoken = segments[next], sleepMinutes = null)
        }
    }

    /** @param onReady called when the sentence is made and the engine is free for the next ones. */
    private suspend fun speak(segment: SpeechSegment, onReady: () -> Unit) {
        val provider = provider
        provider.prepare(request(segment))
        mutableState.update { it.copy(isPreparing = false) }
        onReady()
        provider.speak(request(segment)) { word ->
            mutableState.update { it.copy(spoken = segment.copy(start = segment.start + word.first, end = segment.start + word.last + 1)) }
        }
    }

    /** Failures are ignored here. The sentence fails again when its turn comes, and is reported then. */
    private suspend fun prepareAfter(position: Int) {
        for (next in position + 1..minOf(position + LOOK_AHEAD, segments.lastIndex)) {
            try {
                provider.prepare(request(segments[next]))
            } catch (error: CancellationException) {
                throw error
            } catch (_: SpeechException) {
                return
            }
        }
    }

    private fun request(segment: SpeechSegment) =
        SpeechRequest(passage.text.substring(segment.start, segment.end), state.value.voice, state.value.rate, passage.language)

    private companion object {
        const val LOOK_AHEAD = 3
    }
}
