package dev.nikhil.notepad.narrator

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An engine that turns text into sound without playing it. */
interface SpeechSynthesizer {
    val id: String
    val group: VoiceGroup
    val rates: ClosedFloatingPointRange<Float>
    val minimumLength: Int
    val gain: Float get() = 1f

    suspend fun voices(): List<Voice>

    /** @throws SpeechException when the voice can not be used right now. */
    suspend fun synthesize(request: SpeechRequest): AudioClip
}

/** Plays what a [SpeechSynthesizer] makes, and keeps a few coming sentences ready. */
class SynthesizedSpeech(private val synthesizer: SpeechSynthesizer, private val output: AudioOutput) : SpeechProvider {

    override val id get() = synthesizer.id
    override val group get() = synthesizer.group
    override val rates get() = synthesizer.rates
    override val minimumLength get() = synthesizer.minimumLength

    private val lock = Mutex()
    private val ready = LinkedHashMap<SpeechRequest, AudioClip>()

    override suspend fun voices() = synthesizer.voices()

    override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) = output.play(clip(request))

    override suspend fun prepare(request: SpeechRequest) {
        clip(request)
    }

    private suspend fun clip(request: SpeechRequest): AudioClip = lock.withLock {
        ready[request]?.let { return it }
        // Once started, a sentence is finished and kept. Pausing would otherwise throw work away.
        val clip = withContext(NonCancellable) { synthesizer.synthesize(request).polished(synthesizer.gain) }
        ready[request] = clip
        while (ready.size > KEPT) ready.remove(ready.keys.first())
        currentCoroutineContext().ensureActive()
        clip
    }

    private companion object {
        const val KEPT = 8
    }
}
