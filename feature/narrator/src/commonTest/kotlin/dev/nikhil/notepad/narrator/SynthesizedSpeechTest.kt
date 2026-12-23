package dev.nikhil.notepad.narrator

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SynthesizedSpeechTest {

    private class Engine(private val workMillis: Long) : SpeechSynthesizer {
        val made = mutableListOf<String>()
        override val id = "fake"
        override val group = VoiceGroup.Natural
        override val rates = 0.5f..2f
        override val minimumLength = 0
        override suspend fun voices() = emptyList<Voice>()
        override suspend fun synthesize(request: SpeechRequest): AudioClip {
            delay(workMillis)
            made += request.text
            return AudioClip(FloatArray(2_000) { if (it % 2 == 0) 0.5f else -0.5f }, 1_000)
        }
    }

    private class Speaker : AudioOutput {
        var played = 0
        override suspend fun play(clip: AudioClip) {
            delay((clip.seconds * 1_000).toLong())
            played++
        }
    }

    @Test
    fun preparesAheadSoThereAreNoGaps() = runTest {
        val engine = Engine(workMillis = 1_000)
        val speaker = Speaker()
        val narrator = Narrator(SynthesizedSpeech(engine, speaker), this)
        narrator.start(Passage("Sentence one. Sentence two. Sentence three."))
        advanceUntilIdle()
        assertEquals(listOf("Sentence one.", "Sentence two.", "Sentence three."), engine.made)
        assertEquals(3, speaker.played)
        // One wait at the start, then only speech and pauses.
        assertEquals(1_000L + 3 * 2_000 + 3 * Pause.Sentence.millis, currentTime)
    }

    @Test
    fun sendsTheKeyAndExplainsErrors() = runTest {
        val calls = mutableListOf<Triple<String, Map<String, String>, String?>>()
        var reply = HttpReply(200, byteArrayOf(0, 64, 0, -64))
        val http = object : HttpCaller {
            override suspend fun call(url: String, headers: Map<String, String>, json: String?): HttpReply {
                calls += Triple(url, headers, json)
                return reply
            }
        }
        var key: String? = null
        val online = ElevenLabs(http) { key }
        assertEquals(emptyList(), online.voices())
        assertTrue(calls.isEmpty())

        key = "secret"
        val clip = online.synthesize(SpeechRequest("Say \"hi\"", Voice("v1", "V"), rate = 3f))
        assertEquals(listOf(0.5f, -0.5f), clip.samples.toList())
        val (url, headers, json) = calls.single()
        assertTrue("/v1/text-to-speech/v1?output_format=pcm_24000" in url)
        assertEquals("secret", headers["xi-api-key"])
        assertEquals("""{"text":"Say \"hi\"","model_id":"eleven_v4","voice_settings":{"speed":1.2}}""", json)

        reply = HttpReply(200, """{"voices":[{"voice_id":"a","name":"Rachel - calm","x":1}]}""".encodeToByteArray())
        assertEquals(listOf(Voice("a", "Rachel")), online.voices())
        reply = HttpReply(401, """{"detail":{"status":"quota_exceeded"}}""".encodeToByteArray())
        assertTrue("credits" in assertFailsWith<SpeechException> { online.voices() }.message!!)
        reply = HttpReply(401, ByteArray(0))
        assertTrue("key" in assertFailsWith<SpeechException> { online.voices() }.message!!)
    }
}
