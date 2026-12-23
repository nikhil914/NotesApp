package dev.nikhil.notepad.narrator

/**
 * Extension point for voices.
 *
 * Planned providers: Android `TextToSpeech`, iOS `AVSpeechSynthesizer`, desktop system speech, and
 * an optional cloud service such as ElevenLabs. A provider only has to speak one short piece of
 * text. [Narrator] does the rest, so pause, skip and speed behave the same with every voice.
 */
interface SpeechProvider {
    val id: String
    val needsNetwork: Boolean

    suspend fun voices(): List<Voice>

    /**
     * Speaks [text] and returns when it is finished. Cancelling the call must stop the sound.
     * Providers that know the current word report its range through [onProgress].
     *
     * @throws SpeechException when the voice can not be used right now.
     */
    suspend fun speak(text: String, voice: Voice?, rate: Float, onProgress: (IntRange) -> Unit)

    /** Lets cloud providers fetch the next piece early, to avoid gaps. */
    suspend fun prepare(text: String, voice: Voice?) = Unit
}

data class Voice(
    val id: String,
    val name: String,
    /** BCP 47 tag, such as `en-IN`. */
    val language: String,
    val quality: VoiceQuality = VoiceQuality.Standard,
)

enum class VoiceQuality { Standard, Enhanced, Natural }

class SpeechException(message: String, cause: Throwable? = null) : Exception(message, cause)
