package dev.nikhil.notepad.narrator

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File

/** Files of the Supertonic 3 model. */
class SupertonicFiles(folder: File) {
    val durationPredictor = File(folder, "duration_predictor.int8.onnx")
    val textEncoder = File(folder, "text_encoder.int8.onnx")
    val vectorEstimator = File(folder, "vector_estimator.int8.onnx")
    val vocoder = File(folder, "vocoder.int8.onnx")
    val settings = File(folder, "tts.json")
    val characters = File(folder, "unicode_indexer.bin")
    val voices = File(folder, "voice.bin")

    val isComplete: Boolean
        get() = listOf(durationPredictor, textEncoder, vectorEstimator, vocoder, settings, characters, voices).all { it.length() > 0 }
}

/** The loaded model. Its library has a different interface on Android and on desktop. */
interface SupertonicModel {
    fun generate(text: String, speaker: Int, speed: Float, steps: Int, language: String): AudioClip
}

/**
 * Supertonic 3, a neural voice that runs on the device.
 *
 * @param dispatcher must run one task at a time, because the model is not safe to share.
 */
class NaturalVoices(
    private val pack: SupertonicPack,
    private val dispatcher: CoroutineDispatcher,
    private val load: (SupertonicFiles, threads: Int) -> SupertonicModel,
) : SpeechSynthesizer {

    override val id = "natural"
    override val group = VoiceGroup.Natural
    override val rates = 0.7f..2f
    override val minimumLength = 60
    override val gain = 1.7f

    private var model: SupertonicModel? = null
    private val quality = Quality()

    override suspend fun voices(): List<Voice> = if (pack.isReady) VOICES else emptyList()

    override suspend fun synthesize(request: SpeechRequest): AudioClip = withContext(dispatcher) {
        if (!pack.isReady) throw SpeechException("Download the natural voices first.")
        val language = LanguageGuess.of(request.text, request.language)
        if (language !in LANGUAGES) throw SpeechException("This voice does not speak the language of this text. Choose a device voice.")
        val text = SpeechText.prepare(request.text, language)
        try {
            val model = model ?: load(pack.files, threads()).also { model = it }
            val start = System.nanoTime()
            val speaker = VOICES.indexOfFirst { it.id == request.voice?.id }.coerceAtLeast(0)
            val clip = model.generate(text, speaker, request.rate, quality.steps, language)
            quality.record((System.nanoTime() - start) / 1e9f, clip.seconds)
            clip
        } catch (error: Exception) {
            throw SpeechException("The natural voice could not read this.", error)
        } catch (error: LinkageError) {
            throw SpeechException("Natural voices do not work on this device. Choose a device voice.", error)
        }
    }

    /** More threads than fast cores make phones slower and hotter. */
    private fun threads() = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)

    companion object {
        /** In the order of the speakers in the model file. */
        val VOICES: List<Voice> = listOf(
            "Clara" to "Woman", "Maya" to "Woman", "Elena" to "Woman", "Zoe" to "Woman", "Ruth" to "Woman",
            "Adam" to "Man", "Hugo" to "Man", "Marcus" to "Man", "Theo" to "Man", "Victor" to "Man",
        ).mapIndexed { index, (name, detail) -> Voice("supertonic-$index", name, detail = detail) }

        val LANGUAGES = setOf(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv",
            "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
        )
    }
}

/**
 * Picks how much work goes into each sentence. More steps sound better but take longer, so a device
 * that cannot keep ahead of the playback drops to fewer, and stays there to avoid audible changes.
 */
internal class Quality {
    var steps = BEST
        private set
    private var slow = 0

    fun record(workSeconds: Float, soundSeconds: Float) {
        // Very short sentences are slow on every device and say nothing about its speed.
        if (soundSeconds < 1.5f) return
        slow = if (workSeconds > soundSeconds * TOO_SLOW) slow + 1 else 0
        if (slow >= 2) steps = FAST
    }

    companion object {
        const val BEST = 8
        const val FAST = 5
        private const val TOO_SLOW = 0.75f
    }
}
