package dev.nikhil.notepad.narrator

/**
 * A source of voices.
 *
 * A provider only has to speak one short piece of text. [Narrator] does the rest, so pause, skip and
 * speed behave the same with every voice. Engines that return sound instead of playing it implement
 * [SpeechSynthesizer] and are wrapped in [SynthesizedSpeech].
 */
interface SpeechProvider {
    val id: String
    val group: VoiceGroup

    /** Speeds this engine can speak at without distortion. */
    val rates: ClosedFloatingPointRange<Float> get() = 0.5f..3f

    /** Sentences shorter than this are read together with the next one, which sounds less choppy. */
    val minimumLength: Int get() = 0

    /** Empty while the provider is not set up yet. */
    suspend fun voices(): List<Voice>

    /**
     * Speaks the text and returns when it is finished. Cancelling the call must stop the sound.
     * Providers that know the current word report its range through [onProgress].
     *
     * @throws SpeechException when the voice can not be used right now.
     */
    suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit)

    /** Makes a coming piece early, to avoid gaps. */
    suspend fun prepare(request: SpeechRequest) = Unit
}

/** @property language BCP 47 tag of the text, or null when it is not known. */
data class SpeechRequest(val text: String, val voice: Voice?, val rate: Float = 1f, val language: String? = null)

enum class VoiceGroup { Natural, Device, Online }

/** @property language BCP 47 tag, such as `en-IN`. Empty for voices that speak many languages. */
data class Voice(val id: String, val name: String, val language: String = "", val detail: String = "")

class SpeechException(message: String, cause: Throwable? = null) : Exception(message, cause)
