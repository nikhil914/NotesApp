package dev.nikhil.notepad.translate

/** Translates on the device. Languages are named by codes such as `hi`. */
interface TranslationEngine {
    val languages: List<String>

    /** The language the device is set to, or null when it is not among [languages]. */
    val deviceLanguage: String?

    /** Names the service. It has to be shown next to every translation. */
    val credit: String

    /** Tells what the service learns about the user. */
    val privacyNote: String

    /** Size of one language, to tell the user before a download. */
    val megabytesPerLanguage: Int

    /** Null when the text is too short or too mixed to tell. */
    suspend fun identify(text: String): String?

    /** Languages that work without a download. */
    suspend fun installed(): Set<String>

    /** @throws TranslationException when the download fails. */
    suspend fun install(language: String)

    suspend fun remove(language: String)

    /**
     * Translates a sentence or a short paragraph. Both languages have to be [installed].
     *
     * @throws TranslationException with a message that can be shown to the user.
     */
    suspend fun translate(text: String, from: String, to: String): String
}

class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause)
