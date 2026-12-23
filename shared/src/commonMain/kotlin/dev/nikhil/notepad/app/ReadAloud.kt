package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.NarrationSettings
import dev.nikhil.notepad.data.SecretFile
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.narrator.LanguageGuess
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.narrator.Narrator
import dev.nikhil.notepad.narrator.Passage
import dev.nikhil.notepad.narrator.SpeechException
import dev.nikhil.notepad.narrator.SpeechProvider
import dev.nikhil.notepad.narrator.SpeechRequest
import dev.nikhil.notepad.narrator.SpeechSegment
import dev.nikhil.notepad.narrator.Voice
import dev.nikhil.notepad.narrator.VoiceGroup
import dev.nikhil.notepad.narrator.VoicePack
import dev.nikhil.notepad.narrator.VoicePackState
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.TextMatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The voices a platform offers.
 *
 * @property providers best first.
 * @property pack voices that have to be downloaded before the natural provider can speak.
 * @property onlineKey the user's key for the online provider.
 * @property finish waits until no voice is at work. Ending the process in the middle of a sentence crashes some engines.
 */
class SpeechSupport(
    val providers: List<SpeechProvider> = emptyList(),
    val pack: VoicePack? = null,
    val onlineKey: SecretFile? = null,
    val finish: suspend () -> Unit = {},
)

class VoiceList(val providerId: String, val group: VoiceGroup, val rates: ClosedFloatingPointRange<Float>, val voices: List<Voice>)

/** What is being read aloud. */
sealed interface SpeechSource {
    val title: String

    data class Document(override val title: String, val tabId: String) : SpeechSource
    data class BookChapter(override val title: String, val bookId: String, val chapter: Int) : SpeechSource
}

data class SpeechState(
    val isAvailable: Boolean = false,
    val source: SpeechSource? = null,
    val voices: List<VoiceList> = emptyList(),
    val providerId: String? = null,
    /** Language of the text that was read last, to list fitting voices first. */
    val language: String = "en",
    /** Null where no voices can be downloaded. */
    val pack: VoicePackState? = null,
    val packMegabytes: Int = 0,
    val acceptsOnlineKey: Boolean = false,
    val hasOnlineKey: Boolean = false,
    val onlineProblem: String? = null,
) {
    val rates: ClosedFloatingPointRange<Float> get() = voices.firstOrNull { it.providerId == providerId }?.rates ?: 0.5f..2f
}

sealed interface SpeechIntent : AppIntent {
    /** Reads the book on screen, the selected text, or the document from the caret on. */
    data object Start : SpeechIntent
    data object PlayOrPause : SpeechIntent
    data object Pause : SpeechIntent
    data object Resume : SpeechIntent
    data object Stop : SpeechIntent
    data class Skip(val sentences: Int) : SpeechIntent

    /** Goes to the sentence at a position in the text that is read now. */
    data class Seek(val offset: Int) : SpeechIntent
    data class SetRate(val rate: Float) : SpeechIntent
    data class SetSleepTimer(val minutes: Int?) : SpeechIntent

    data object ShowVoices : SpeechIntent
    data class ChooseVoice(val providerId: String, val voice: Voice) : SpeechIntent
    data object DownloadVoices : SpeechIntent
    data object CancelDownload : SpeechIntent
    data object DeleteVoices : SpeechIntent
    data class SetOnlineKey(val key: String?) : SpeechIntent
}

/** Connects the narrator to open documents and books, and keeps track of voices. */
internal class ReadAloud(
    private val state: MutableStateFlow<AppState>,
    private val support: SpeechSupport,
    private val reader: BookReader,
    private val scope: CoroutineScope,
    private val changeSettings: suspend ((Settings) -> Settings) -> Unit,
    private val notify: (String) -> Unit,
) {
    private val narrator = Narrator(support.providers.firstOrNull() ?: NoVoice, scope)
    val narration: StateFlow<NarrationState> get() = narrator.state

    /** A start that waits until the user has a voice. */
    private var waiting: (() -> Unit)? = null
    private var following: Job? = null
    private var download: Job? = null

    private val current: SpeechState get() = state.value.speech

    init {
        change {
            it.copy(
                isAvailable = support.providers.isNotEmpty(),
                pack = support.pack?.state?.value,
                packMegabytes = support.pack?.downloadMegabytes ?: 0,
                acceptsOnlineKey = support.onlineKey != null,
            )
        }
    }

    suspend fun handle(intent: SpeechIntent) {
        when (intent) {
            SpeechIntent.Start -> start()
            SpeechIntent.PlayOrPause -> if (narration.value.isPlaying) narrator.pause() else narrator.resume()
            SpeechIntent.Pause -> narrator.pause()
            SpeechIntent.Resume -> narrator.resume()
            SpeechIntent.Stop -> stop()
            is SpeechIntent.Skip -> narrator.skip(intent.sentences)
            is SpeechIntent.Seek -> narrator.seek(intent.offset)
            is SpeechIntent.SetRate -> {
                narrator.setRate(intent.rate)
                remember { it.copy(rate = narration.value.rate) }
            }
            is SpeechIntent.SetSleepTimer -> narrator.setSleepTimer(intent.minutes)
            SpeechIntent.ShowVoices -> {
                state.update { it.copy(dialog = AppDialog.Voices) }
                loadVoices()
            }
            is SpeechIntent.ChooseVoice -> {
                use(intent.providerId, intent.voice)
                remember { it.copy(provider = intent.providerId, voice = intent.voice.id) }
            }
            SpeechIntent.DownloadVoices -> downloadVoices()
            SpeechIntent.CancelDownload -> download?.cancel()
            SpeechIntent.DeleteVoices -> deleteVoices()
            is SpeechIntent.SetOnlineKey -> {
                support.onlineKey?.write(intent.key)
                loadVoices()
            }
        }
    }

    /** Forgets a start that was waiting for a voice. */
    fun dialogClosed() {
        waiting = null
    }

    fun stop() {
        waiting = null
        narrator.stop()
        ended()
    }

    suspend fun shutDown() {
        stop()
        withTimeoutOrNull(LONGEST_SENTENCE_MILLIS) { support.finish() }
    }

    fun tabClosed(tabId: String) {
        if ((current.source as? SpeechSource.Document)?.tabId == tabId) stop()
    }

    /** Turning to another chapter takes a playing narrator along. */
    suspend fun chapterTurned() {
        val source = current.source as? SpeechSource.BookChapter ?: return
        val book = state.value.reader
        when {
            book == null -> stop()
            source.chapter == book.chapterIndex -> narrator.seek(book.offset)
            narration.value.isPlaying -> readBook()
            else -> stop()
        }
    }

    private suspend fun start() {
        if (support.providers.isEmpty()) return
        if (current.providerId == null && !chooseFirstVoice()) {
            waiting = { scope.launch { read() } }
            state.update { it.copy(dialog = AppDialog.Voices) }
            return
        }
        read()
    }

    private fun read() = if (state.value.reader != null) readBook() else readDocument()

    private fun readBook() {
        val book = state.value.reader ?: return
        if (book.chapter.pages.isNotEmpty() && book.chapter.plainText.none { it.isLetterOrDigit() }) {
            return notify("These pages are pictures without text, so they can not be read aloud.")
        }
        begin(chapterOf(book), passage(book), ::nextChapter, ::keepPlace)
    }

    private fun chapterOf(book: ReaderState) = SpeechSource.BookChapter(book.book.title, book.id, book.chapterIndex)

    private fun passage(book: ReaderState) = Passage(book.chapter.plainText, book.offset, book.book.language)

    private suspend fun nextChapter(): Passage? {
        val source = current.source as? SpeechSource.BookChapter ?: return null
        val book = state.value.reader?.takeIf { it.id == source.bookId } ?: return null
        if (source.chapter >= book.book.chapters.lastIndex) return null
        try {
            reader.goTo(BookPlace(source.chapter + 1))
        } catch (error: FileAccessException) {
            notify(error.message.orEmpty())
            return null
        }
        val opened = state.value.reader ?: return null
        change { it.copy(source = chapterOf(opened)) }
        return passage(opened)
    }

    private fun readDocument() {
        val tab = state.value.currentTab ?: return
        val caret = tab.document.primary
        val text = tab.document.text
        val base = if (caret.isCollapsed) 0 else caret.start
        val content = if (caret.isCollapsed) text.toString() else text.substring(caret.start, caret.end)
        if (content.isBlank()) return notify("There is no text to read.")
        val rest = content.substring(if (caret.isCollapsed) caret.head else 0)
        val from = if (caret.isCollapsed && rest.isNotBlank()) caret.head else 0
        begin(SpeechSource.Document(tab.title, tab.id), Passage(content, from), { null }) { mark(tab, text, base, it) }
    }

    private fun mark(tab: Tab, text: Rope, base: Int, words: SpeechSegment?) {
        val range = words?.takeIf { tab.document.text === text }?.let { TextMatch(base + it.start, base + it.end) }
        tab.views().forEach { view -> if (range != view.spoken) view.follow(range) }
    }

    private fun begin(source: SpeechSource, passage: Passage, next: suspend () -> Passage?, onSpoken: (SpeechSegment?) -> Unit) {
        clearMarks()
        change { it.copy(source = source, language = LanguageGuess.of(passage.text.substring(passage.from), passage.language)) }
        narrator.start(passage, next, ::ended)
        following?.cancel()
        following = scope.launch { narration.collect { onSpoken(it.spoken) } }
    }

    /** The place in the book follows the voice, also when the screen is off. */
    private fun keepPlace(words: SpeechSegment?) {
        val source = current.source as? SpeechSource.BookChapter ?: return
        val book = state.value.reader ?: return
        if (words != null && book.chapterIndex == source.chapter && book.chapter.blockAt(book.offset) != book.chapter.blockAt(words.start)) {
            reader.moved(words.start, isAtEnd = false)
        }
    }

    private fun ended() {
        following?.cancel()
        clearMarks()
        change { it.copy(source = null) }
    }

    private fun clearMarks() {
        val tab = state.value.tab((current.source as? SpeechSource.Document)?.tabId) ?: return
        tab.views().forEach { it.follow(null) }
    }

    // Voices

    /** Takes the voice of the last time, or a natural one. Returns false when the user has to decide. */
    private suspend fun chooseFirstVoice(): Boolean {
        loadVoices()
        val settings = state.value.settings.narration
        narrator.setRate(settings.rate)
        val saved = current.voices.firstOrNull { it.providerId == settings.provider }
        val voice = saved?.voices?.firstOrNull { it.id == settings.voice }
        if (saved != null && voice != null) {
            use(saved.providerId, voice)
            return true
        }
        val natural = current.voices.firstOrNull { it.group == VoiceGroup.Natural && it.voices.isNotEmpty() }
        // Where better voices can be downloaded, the user should know before hearing a plain one.
        val fallback = natural ?: if (support.pack == null) current.voices.firstOrNull { it.group == VoiceGroup.Device } else null
        if (fallback == null) return false
        use(fallback.providerId, if (fallback.group == VoiceGroup.Natural) fallback.voices.first() else null)
        return true
    }

    private fun use(providerId: String, voice: Voice?) {
        val provider = support.providers.firstOrNull { it.id == providerId } ?: return
        change { it.copy(providerId = providerId) }
        narrator.setVoice(voice, provider)
        waiting?.let { start ->
            waiting = null
            state.update { it.copy(dialog = null) }
            start()
        }
    }

    private suspend fun loadVoices() {
        val hasKey = support.onlineKey?.read() != null
        var problem: String? = null
        val lists = support.providers.map { provider ->
            val voices = try {
                provider.voices()
            } catch (error: SpeechException) {
                if (provider.group == VoiceGroup.Online) problem = error.message
                emptyList()
            }
            VoiceList(provider.id, provider.group, provider.rates, voices)
        }
        change { it.copy(voices = lists, hasOnlineKey = hasKey, onlineProblem = problem) }
    }

    private fun downloadVoices() {
        val pack = support.pack ?: return
        if (download?.isActive == true) return
        download = scope.launch {
            val watch = launch { pack.state.collect { now -> change { it.copy(pack = now) } } }
            try {
                pack.install()
            } finally {
                watch.cancel()
                change { it.copy(pack = pack.state.value) }
            }
            if (pack.state.value != VoicePackState.Ready) return@launch
            loadVoices()
            val natural = current.voices.firstOrNull { it.group == VoiceGroup.Natural } ?: return@launch
            natural.voices.firstOrNull()?.let { handle(SpeechIntent.ChooseVoice(natural.providerId, it)) }
        }
    }

    private suspend fun deleteVoices() {
        val pack = support.pack ?: return
        val natural = support.providers.firstOrNull { it.group == VoiceGroup.Natural }
        if (natural != null && current.providerId == natural.id) {
            stop()
            change { it.copy(providerId = null) }
            remember { it.copy(provider = null, voice = null) }
        }
        pack.remove()
        change { it.copy(pack = pack.state.value) }
        loadVoices()
    }

    private suspend fun remember(update: (NarrationSettings) -> NarrationSettings) = changeSettings { it.copy(narration = update(it.narration)) }

    private fun change(update: (SpeechState) -> SpeechState) = state.update { it.copy(speech = update(it.speech)) }

    private companion object {
        const val LONGEST_SENTENCE_MILLIS = 5_000L
    }

    private object NoVoice : SpeechProvider {
        override val id = "none"
        override val group = VoiceGroup.Device
        override suspend fun voices(): List<Voice> = emptyList()
        override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) = throw SpeechException("No voice is available.")
    }
}
