package dev.nikhil.notepad.narrator

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioClipTest {

    private fun clip(level: Float) = AudioClip(FloatArray(30_000) { if (it in 10_000 until 20_000) (if (it % 2 == 0) level else -level) else 0f }, 10_000)

    @Test
    fun cutsSilenceAndLimitsThePeak() {
        val polished = clip(0.2f).polished(gain = 2f)
        assertTrue(polished.seconds in 1f..1.2f)
        assertEquals(0.4f, polished.samples.maxOf { abs(it) }, 0.001f)
        assertEquals(0.95f, clip(0.8f).polished(gain = 2f).samples.maxOf { abs(it) }, 0.001f)
        assertEquals(0, clip(0f).polished().samples.size)
    }

    @Test
    fun convertsToPcmAndBack() {
        val samples = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f)
        val back = AudioClip.fromPcm16(AudioClip(samples, 8_000).toPcm16(), 8_000)
        samples.forEachIndexed { index, value -> assertEquals(value, back.samples[index], 0.001f) }
        assertEquals(44 + 10, AudioClip(samples, 8_000).toWav().size)
    }
}
