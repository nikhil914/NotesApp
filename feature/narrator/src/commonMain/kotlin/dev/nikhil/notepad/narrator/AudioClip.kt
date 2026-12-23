package dev.nikhil.notepad.narrator

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Mono sound with samples from -1 to 1. */
class AudioClip(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = samples.size.toFloat() / sampleRate

    fun toPcm16(): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        for (index in samples.indices) {
            val value = (samples[index].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
            bytes[index * 2] = value.toByte()
            bytes[index * 2 + 1] = (value shr 8).toByte()
        }
        return bytes
    }

    /** Header and samples of a WAV file. */
    fun toWav(): ByteArray {
        val pcm = toPcm16()
        val header = ByteArray(44)
        fun text(at: Int, value: String) = value.forEachIndexed { index, char -> header[at + index] = char.code.toByte() }
        fun number(at: Int, value: Int, size: Int) = repeat(size) { header[at + it] = (value shr (8 * it)).toByte() }
        text(0, "RIFF")
        number(4, 36 + pcm.size, 4)
        text(8, "WAVEfmt ")
        number(16, 16, 4)
        number(20, 1, 2)
        number(22, 1, 2)
        number(24, sampleRate, 4)
        number(28, sampleRate * 2, 4)
        number(32, 2, 2)
        number(34, 16, 2)
        text(36, "data")
        number(40, pcm.size, 4)
        return header + pcm
    }

    /**
     * Cuts the silence that speech models put around every sentence, so that [Narrator] alone decides
     * how long the pauses are. [gain] is the same for a whole voice, which keeps whispers quiet.
     */
    fun polished(gain: Float = 1f): AudioClip {
        val peak = samples.maxOfOrNull { abs(it) } ?: 0f
        if (peak < SILENCE) return AudioClip(FloatArray(0), sampleRate)
        val threshold = max(SILENCE, peak * QUIET)
        val margin = (sampleRate * MARGIN_SECONDS).toInt()
        val from = max(0, samples.indexOfFirst { abs(it) > threshold } - margin)
        val to = min(samples.size, samples.indexOfLast { abs(it) > threshold } + 1 + margin * 2)
        val scale = min(gain, LOUDEST / peak)
        val fade = min((sampleRate * FADE_SECONDS).toInt(), (to - from) / 2)
        val result = FloatArray(to - from) { index ->
            val edge = min(index, to - from - 1 - index)
            val fading = if (edge < fade) edge.toFloat() / fade else 1f
            samples[from + index] * scale * fading
        }
        return AudioClip(result, sampleRate)
    }

    companion object {
        private const val SILENCE = 0.004f
        private const val QUIET = 0.02f
        private const val LOUDEST = 0.95f
        private const val MARGIN_SECONDS = 0.03f
        private const val FADE_SECONDS = 0.008f

        fun fromPcm16(bytes: ByteArray, sampleRate: Int) = AudioClip(
            FloatArray(bytes.size / 2) { ((bytes[it * 2].toInt() and 0xFF) or (bytes[it * 2 + 1].toInt() shl 8)) / 32768f },
            sampleRate,
        )
    }
}

/** Plays sound on the device. */
interface AudioOutput {
    /** Returns when [clip] was heard to its end. Cancelling the call stops the sound at once. */
    suspend fun play(clip: AudioClip)
}
