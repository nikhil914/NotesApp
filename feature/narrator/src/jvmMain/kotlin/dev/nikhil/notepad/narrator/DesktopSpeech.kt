package dev.nikhil.notepad.narrator

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine

class DesktopSupertonic(files: SupertonicFiles, threads: Int) : SupertonicModel {
    private val engine = OfflineTts(
        OfflineTtsConfig.builder()
            .setModel(
                OfflineTtsModelConfig.builder()
                    .setSupertonic(
                        OfflineTtsSupertonicModelConfig.builder()
                            .setDurationPredictor(files.durationPredictor.path)
                            .setTextEncoder(files.textEncoder.path)
                            .setVectorEstimator(files.vectorEstimator.path)
                            .setVocoder(files.vocoder.path)
                            .setTtsJson(files.settings.path)
                            .setUnicodeIndexer(files.characters.path)
                            .setVoiceStyle(files.voices.path)
                            .build(),
                    )
                    .setNumThreads(threads)
                    .setDebug(false)
                    .build(),
            )
            .build(),
    )

    override fun generate(text: String, speaker: Int, speed: Float, steps: Int, language: String): AudioClip {
        val options = GenerationConfig()
        options.sid = speaker
        options.speed = speed
        options.numSteps = steps
        options.extra = mapOf("lang" to language)
        val audio = engine.generateWithConfig(text, options)
        return AudioClip(audio.samples, audio.sampleRate)
    }
}

/** Plays through Java Sound. */
class DesktopAudioOutput : AudioOutput {
    override suspend fun play(clip: AudioClip) = withContext(Dispatchers.IO) {
        if (clip.samples.isEmpty()) return@withContext
        val line = try {
            open(clip.sampleRate)
        } catch (error: LineUnavailableException) {
            throw SpeechException("No speaker is available.", error)
        } catch (error: IllegalArgumentException) {
            throw SpeechException("No speaker is available.", error)
        }
        try {
            line.start()
            val bytes = clip.toPcm16()
            var sent = 0
            while (sent < bytes.size) {
                val count = minOf(CHUNK, bytes.size - sent)
                runInterruptible { line.write(bytes, sent, count) }
                sent += count
            }
            while (line.longFramePosition < clip.samples.size && line.isOpen) delay(10)
        } finally {
            line.stop()
            line.flush()
            line.close()
        }
    }

    private fun open(sampleRate: Int): SourceDataLine {
        val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        return AudioSystem.getSourceDataLine(format).apply { open(format, sampleRate / 5 * 2) }
    }

    private companion object {
        const val CHUNK = 4_096
    }
}
