package dev.nikhil.notepad.narrator

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class HttpReply(val status: Int, val body: ByteArray)

/** The one network call that online voices need. */
interface HttpCaller {
    /** Sends a POST when [json] is given, otherwise a GET. Throws [SpeechException] without a connection. */
    suspend fun call(url: String, headers: Map<String, String>, json: String? = null): HttpReply
}

/**
 * Voices of elevenlabs.io, used with the user's own key. The text that is read aloud is sent there.
 *
 * @param key read for every call, so a new key works at once. No key means no voices.
 */
class ElevenLabs(private val http: HttpCaller, private val key: suspend () -> String?) : SpeechSynthesizer {

    override val id = "elevenlabs"
    override val group = VoiceGroup.Online

    /** The range the service accepts. */
    override val rates = 0.7f..1.2f

    /** Longer pieces give the voice more context, which it uses for the intonation. */
    override val minimumLength = 200

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun voices(): List<Voice> {
        val key = key() ?: return emptyList()
        val reply = http.call("$SERVER/v2/voices?page_size=100", mapOf(KEY_HEADER to key))
        check(reply)
        return try {
            json.decodeFromString(Voices.serializer(), reply.body.decodeToString()).voices.map { Voice(it.id, it.name.substringBefore(" - ")) }
        } catch (error: SerializationException) {
            throw SpeechException("ElevenLabs sent an answer the app does not understand.", error)
        }
    }

    override suspend fun synthesize(request: SpeechRequest): AudioClip {
        val key = key() ?: throw SpeechException("Add your ElevenLabs key first.")
        val voice = request.voice ?: throw SpeechException("Choose a voice first.")
        val body = Speech(SpeechText.tidy(request.text), MODEL, VoiceSettings(request.rate.coerceIn(rates)))
        val reply = http.call(
            "$SERVER/v1/text-to-speech/${voice.id}?output_format=pcm_$SAMPLE_RATE",
            mapOf(KEY_HEADER to key),
            json.encodeToString(Speech.serializer(), body),
        )
        check(reply)
        return AudioClip.fromPcm16(reply.body, SAMPLE_RATE)
    }

    private fun check(reply: HttpReply) {
        if (reply.status in 200..299) return
        val detail = reply.body.decodeToString()
        throw SpeechException(
            when {
                "quota" in detail || reply.status == 402 -> "Your ElevenLabs credits are used up."
                reply.status == 401 || reply.status == 403 -> "ElevenLabs did not accept the key."
                reply.status == 429 -> "ElevenLabs is busy. Try again in a moment."
                else -> "ElevenLabs could not read this (error ${reply.status})."
            },
        )
    }

    @Serializable
    private class Voices(val voices: List<Item>) {
        @Serializable
        class Item(@SerialName("voice_id") val id: String, val name: String)
    }

    @Serializable
    private class Speech(
        val text: String,
        @SerialName("model_id") val model: String,
        @SerialName("voice_settings") val settings: VoiceSettings,
    )

    @Serializable
    private class VoiceSettings(val speed: Float)

    private companion object {
        const val SERVER = "https://api.elevenlabs.io"
        const val KEY_HEADER = "xi-api-key"
        const val MODEL = "eleven_v4"
        const val SAMPLE_RATE = 24_000
    }
}
