package dev.nikhil.notepad.translate

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google's ML Kit. The text stays on the device, but the library reports usage figures to Google.
 * The manifest therefore turns off its automatic start, and it starts here with the first use.
 */
class MlKitEngine(private val context: Context) : TranslationEngine {
    private var started = false
    private var open: Pair<TranslatorOptions, Translator>? = null
    private val lock = Mutex()

    override val languages: List<String> get() = TranslateLanguage.getAllLanguages()
    override val deviceLanguage: String? get() = TranslateLanguage.fromLanguageTag(Locale.getDefault().toLanguageTag())
    override val credit = "Powered by Google Translate"
    override val privacyNote = "Your text stays on this device. Google receives usage figures, such as the languages and the device model."
    override val megabytesPerLanguage = 30

    override suspend fun identify(text: String): String? {
        start()
        val client = LanguageIdentification.getClient()
        return try {
            // Codes can name a script, as in "hi-Latn", which the translator can not read.
            client.identifyLanguage(text.take(SAMPLE)).await().takeIf { it in languages }
        } catch (_: MlKitException) {
            null
        } finally {
            client.close()
        }
    }

    override suspend fun installed(): Set<String> {
        start()
        val models = attempt { RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java).await() }
        return models.mapTo(hashSetOf(TranslateLanguage.ENGLISH)) { it.language }
    }

    override suspend fun install(language: String) {
        start()
        attempt { RemoteModelManager.getInstance().download(model(language), DownloadConditions.Builder().build()).await() }
    }

    override suspend fun remove(language: String) {
        start()
        lock.withLock { close() }
        attempt { RemoteModelManager.getInstance().deleteDownloadedModel(model(language)).await() }
    }

    override suspend fun translate(text: String, from: String, to: String): String = lock.withLock {
        start()
        val options = TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()
        val translator = open?.takeIf { it.first == options }?.second ?: run {
            close()
            Translation.getClient(options).also { open = options to it }
        }
        attempt { translator.translate(text).await() }
    }

    private fun close() {
        open?.second?.close()
        open = null
    }

    private fun start() {
        if (!started) MlKit.initialize(context)
        started = true
    }

    private fun model(language: String) = TranslateRemoteModel.Builder(language).build()

    private inline fun <T> attempt(action: () -> T): T = try {
        action()
    } catch (error: MlKitException) {
        val message = when (error.errorCode) {
            MlKitException.NOT_ENOUGH_SPACE -> "There is not enough free space for this language."
            MlKitException.NETWORK_ISSUE, MlKitException.UNAVAILABLE -> "The language could not be downloaded. Check the connection and try again."
            else -> "The translation did not work. ${error.message.orEmpty()}".trim()
        }
        throw TranslationException(message, error)
    }

    private companion object {
        const val SAMPLE = 1_000
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            error != null -> waiting.resumeWithException(error)
            task.isCanceled -> waiting.cancel()
            else -> waiting.resume(task.result)
        }
    }
}
