package dev.nikhil.notepad.narrator

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMaximumSpeechRate
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSRange
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataUsingEncoding
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Lets speech go on with the screen locked or the silent switch on. */
@OptIn(ExperimentalForeignApi::class)
private fun startAudioSession() {
    val session = AVAudioSession.sharedInstance()
    session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeSpokenAudio, options = 0u, error = null)
    session.setActive(true, error = null)
}

/** The voices of the system. People can add enhanced and premium ones in the accessibility settings. */
class IosDeviceVoices : SpeechProvider {
    override val id = "device"
    override val group = VoiceGroup.Device
    override val rates = 0.5f..2f

    private val synthesizer = AVSpeechSynthesizer()
    private val events = Events()

    init {
        synthesizer.delegate = events
    }

    override suspend fun voices(): List<Voice> = AVSpeechSynthesisVoice.speechVoices()
        .filterIsInstance<AVSpeechSynthesisVoice>()
        .sortedWith(compareByDescending<AVSpeechSynthesisVoice> { it.quality }.thenBy { it.name })
        .map { voice ->
            val quality = when (voice.quality) {
                PREMIUM -> "Premium"
                ENHANCED -> "Enhanced"
                else -> ""
            }
            Voice(voice.identifier, voice.name, voice.language, quality)
        }

    override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) {
        startAudioSession()
        val utterance = AVSpeechUtterance.speechUtteranceWithString(request.text)
        val language = LanguageGuess.of(request.text, request.language)
        utterance.voice = request.voice?.let { AVSpeechSynthesisVoice.voiceWithIdentifier(it.id) } ?: AVSpeechSynthesisVoice.voiceWithLanguage(language)
        utterance.rate = rate(request.rate)
        suspendCancellableCoroutine { continuation ->
            events.onWord = onProgress
            events.onEnd = { if (continuation.isActive) continuation.resume(Unit) }
            continuation.invokeOnCancellation {
                events.onEnd = {}
                synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            }
            synthesizer.speakUtterance(utterance)
        }
    }

    /** The system's scale is not linear: its maximum of 1.0 is roughly four times the normal speed. */
    private fun rate(times: Float): Float {
        val normal = AVSpeechUtteranceDefaultSpeechRate
        return if (times <= 1f) normal * times else normal + (AVSpeechUtteranceMaximumSpeechRate - normal) * (times - 1f) / 3f
    }

    private class Events : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        var onWord: (IntRange) -> Unit = {}
        var onEnd: () -> Unit = {}

        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = onEnd()

        @OptIn(ExperimentalForeignApi::class)
        override fun speechSynthesizer(
            synthesizer: AVSpeechSynthesizer,
            willSpeakRangeOfSpeechString: kotlinx.cinterop.CValue<NSRange>,
            utterance: AVSpeechUtterance,
        ) = willSpeakRangeOfSpeechString.useContents {
            val start = location.toInt()
            if (length > 0u) onWord(start until start + length.toInt())
        }
    }

    private companion object {
        const val ENHANCED = 2L
        const val PREMIUM = 3L
    }
}

class IosAudioOutput : AudioOutput {
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun play(clip: AudioClip) {
        if (clip.samples.isEmpty()) return
        startAudioSession()
        val player = AVAudioPlayer(data = clip.toWav().toNSData(), error = null)
        try {
            if (!player.play()) throw SpeechException("The speaker is not available.")
            while (player.playing) delay(10)
        } finally {
            player.stop()
        }
    }
}

class IosHttpCaller : HttpCaller {
    @OptIn(BetaInteropApi::class)
    override suspend fun call(url: String, headers: Map<String, String>, json: String?): HttpReply {
        val request = NSMutableURLRequest(uRL = NSURL(string = url))
        headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
        if (json != null) {
            request.setHTTPMethod("POST")
            request.setValue("application/json", forHTTPHeaderField = "Content-Type")
            request.setHTTPBody(NSString.create(string = json).dataUsingEncoding(NSUTF8StringEncoding))
        }
        return suspendCancellableCoroutine { continuation ->
            val task = NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
                if (!continuation.isActive) return@dataTaskWithRequest
                val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
                if (error != null || status == null) {
                    continuation.resumeWithException(SpeechException("No connection to the online voice."))
                } else {
                    continuation.resume(HttpReply(status, data?.toByteArray() ?: ByteArray(0)))
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
