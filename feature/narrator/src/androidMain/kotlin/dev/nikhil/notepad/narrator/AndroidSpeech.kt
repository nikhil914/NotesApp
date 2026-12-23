package dev.nikhil.notepad.narrator

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AndroidSupertonic(files: SupertonicFiles, threads: Int) : SupertonicModel {
    private val engine = OfflineTts(
        config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = files.durationPredictor.path,
                    textEncoder = files.textEncoder.path,
                    vectorEstimator = files.vectorEstimator.path,
                    vocoder = files.vocoder.path,
                    ttsJson = files.settings.path,
                    unicodeIndexer = files.characters.path,
                    voiceStyle = files.voices.path,
                ),
                numThreads = threads,
                debug = false,
            ),
        ),
    )

    override fun generate(text: String, speaker: Int, speed: Float, steps: Int, language: String): AudioClip {
        val options = GenerationConfig(sid = speaker, speed = speed, numSteps = steps, extra = mapOf("lang" to language))
        val audio = engine.generateWithConfig(text, options)
        return AudioClip(audio.samples, audio.sampleRate)
    }
}

private val SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

class AndroidAudioOutput : AudioOutput {
    override suspend fun play(clip: AudioClip) = withContext(Dispatchers.IO) {
        if (clip.samples.isEmpty()) return@withContext
        val pcm = clip.toPcm16()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(clip.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val smallest = AudioTrack.getMinBufferSize(clip.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder().setAudioAttributes(SPEECH).setAudioFormat(format).setBufferSizeInBytes(maxOf(smallest, clip.sampleRate / 2)).build()
        } catch (error: UnsupportedOperationException) {
            throw SpeechException("The speaker is not available.", error)
        }
        try {
            track.play()
            var sent = 0
            while (sent < pcm.size) {
                val count = track.write(pcm, sent, pcm.size - sent, AudioTrack.WRITE_NON_BLOCKING)
                if (count < 0) throw SpeechException("The speaker stopped working.")
                sent += count
                // Zero means the buffer is full. This wait is also where a pause takes effect.
                delay(if (count == 0) 20 else 1)
            }
            track.stop()
            // Stops waiting if the system freezes the track, for example when audio is routed away.
            var waited = 0
            while (track.playbackHeadPosition < clip.samples.size && waited < DRAIN_MILLIS) {
                delay(10)
                waited += 10
            }
        } finally {
            runCatching { track.pause() }
            runCatching { track.flush() }
            track.release()
        }
    }

    private companion object {
        const val DRAIN_MILLIS = 1_500
    }
}

/** The voices of the speech engine that is set in the system. */
class AndroidDeviceVoices(private val context: Context) : SpeechProvider {
    override val id = "device"
    override val group = VoiceGroup.Device

    private var engine: TextToSpeech? = null
    private val listeners = HashMap<String, Listener>()
    private var count = 0

    private class Listener(val onWord: (IntRange) -> Unit, val onDone: (Boolean) -> Unit)

    override suspend fun voices(): List<Voice> = withContext(Dispatchers.Main) {
        val engine = try {
            engine()
        } catch (_: SpeechException) {
            return@withContext emptyList()
        }
        val installed = runCatching { engine.voices }.getOrNull().orEmpty()
        installed.filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features && !it.isNetworkConnectionRequired }
            .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name })
            .groupBy { it.locale }
            .flatMap { (locale, voices) ->
                voices.mapIndexed { index, voice -> Voice(voice.name, "${locale.displayName} ${index + 1}", locale.toLanguageTag()) }
            }
    }

    override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) = withContext(Dispatchers.Main.immediate) {
        val engine = engine()
        val voice = request.voice?.let { wanted -> runCatching { engine.voices }.getOrNull()?.firstOrNull { it.name == wanted.id } }
        if (voice != null) {
            engine.voice = voice
        } else {
            engine.language = Locale.forLanguageTag(LanguageGuess.of(request.text, request.language))
        }
        engine.setSpeechRate(request.rate)
        val name = "speech-${count++}"
        try {
            suspendCancellableCoroutine { continuation ->
                listeners[name] = Listener(onProgress) { succeeded ->
                    if (!continuation.isActive) return@Listener
                    if (succeeded) continuation.resume(Unit) else continuation.resumeWithException(SpeechException("The device voice could not read this."))
                }
                continuation.invokeOnCancellation { engine.stop() }
                val result = engine.speak(request.text, TextToSpeech.QUEUE_FLUSH, Bundle(), name)
                if (result != TextToSpeech.SUCCESS) listeners[name]?.onDone(false)
            }
        } finally {
            listeners.remove(name)
        }
    }

    private suspend fun engine(): TextToSpeech {
        engine?.let { return it }
        val started = CompletableDeferred<Int>()
        val created = TextToSpeech(context.applicationContext) { started.complete(it) }
        if (started.await() != TextToSpeech.SUCCESS) {
            created.shutdown()
            throw SpeechException("This device has no speech engine. Install one from the app store.")
        }
        created.setAudioAttributes(SPEECH)
        created.setOnUtteranceProgressListener(Events())
        return created.also { engine = it }
    }

    /** The engine calls these from its own threads. */
    private inner class Events : UtteranceProgressListener() {
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        override fun onStart(name: String) = Unit
        override fun onDone(name: String) = finish(name, true)
        override fun onError(name: String, code: Int) = finish(name, false)

        @Deprecated("Older engines still call this one.")
        override fun onError(name: String) = finish(name, false)

        override fun onRangeStart(name: String, start: Int, end: Int, frame: Int) {
            main.post { if (end > start) listeners[name]?.onWord(start until end) }
        }

        private fun finish(name: String, succeeded: Boolean) {
            main.post { listeners[name]?.onDone(succeeded) }
        }
    }
}
