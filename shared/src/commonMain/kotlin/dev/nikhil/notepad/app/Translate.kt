package dev.nikhil.notepad.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nikhil.notepad.data.Settings
import dev.nikhil.notepad.data.TranslationSettings
import dev.nikhil.notepad.narrator.SpeechSegmenter
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Chapter
import dev.nikhil.notepad.reader.ParagraphKind
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.TextEdit
import dev.nikhil.notepad.translate.LanguageNames
import dev.nikhil.notepad.translate.LineTranslator
import dev.nikhil.notepad.translate.TranslationEngine
import dev.nikhil.notepad.translate.TranslationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The place in a document that a translated text came from. */
class PassageOrigin(val tab: Tab, val content: Rope, val start: Int, val end: Int)

/** A text in the translation dialog. [translated] grows line by line. */
@Stable
class Passage(val text: String, val origin: PassageOrigin?) {
    val lines: List<String> = text.lines()
    val translated = mutableStateListOf<String>()
    val result: String get() = translated.joinToString("\n")
}

/** A chapter on screen. [blocks] holds the translations that are ready, by the index of the block. */
@Stable
class TranslatedPage(val bookId: String, val chapter: Chapter) {
    val blocks = mutableStateMapOf<Int, String>()
    var isComplete by mutableStateOf(false)

    /** An edited chapter is a new one. Only the paragraphs that changed have to be translated again. */
    fun takeFrom(old: TranslatedPage) {
        val known = old.blocks.entries.associate { (index, translation) -> old.chapter.blocks[index].text to translation }
        chapter.blocks.forEachIndexed { index, block -> known[block.text]?.let { blocks[index] = it } }
    }
}

sealed interface TranslationPhase {
    /** The user has to choose two different languages. */
    data object NeedsLanguages : TranslationPhase
    data object Checking : TranslationPhase
    data class NeedsDownload(val languages: List<String>) : TranslationPhase
    data class Downloading(val language: String) : TranslationPhase

    /** Everything is there to translate the book. A passage starts without asking. */
    data object Ready : TranslationPhase
    data object Working : TranslationPhase
    data object Done : TranslationPhase
    data class Failed(val message: String) : TranslationPhase
}

/**
 * @property from language of the text, or null when it is not known.
 * @property passage the text in the dialog. Without one the dialog is about the open book.
 * @property page set while the open book is shown translated.
 */
data class TranslationState(
    val isAvailable: Boolean = false,
    val languages: List<String> = emptyList(),
    val installed: Set<String> = emptySet(),
    val megabytesPerLanguage: Int = 0,
    val credit: String = "",
    val privacyNote: String = "",
    val from: String? = null,
    val to: String? = null,
    val phase: TranslationPhase = TranslationPhase.Checking,
    val passage: Passage? = null,
    val page: TranslatedPage? = null,
)

sealed interface TranslateIntent : AppIntent {
    /** Translates the selection in the editor, or the whole document. */
    data object Document : TranslateIntent
    data class Text(val text: String) : TranslateIntent

    /** Asks how to translate the open book. */
    data object Book : TranslateIntent
    data class SetFrom(val language: String) : TranslateIntent
    data class SetTo(val language: String) : TranslateIntent
    data object Download : TranslateIntent
    data object Retry : TranslateIntent
    data class RemoveLanguage(val language: String) : TranslateIntent
    data object Replace : TranslateIntent
    data object OpenInTab : TranslateIntent
    data object StartBook : TranslateIntent
    data object StopBook : TranslateIntent
    data class KeepOriginal(val keep: Boolean) : TranslateIntent
}

/** Translates passages in a dialog and books on their pages. */
internal class Translate(
    private val state: MutableStateFlow<AppState>,
    private val engine: TranslationEngine?,
    private val reader: BookReader,
    private val scope: CoroutineScope,
    private val changeSettings: suspend ((Settings) -> Settings) -> Unit,
    private val addText: (title: String, text: String) -> Unit,
    private val notify: (String) -> Unit,
) {
    private var dialogJob: Job? = null
    private var bookJob: Job? = null

    private val current: TranslationState get() = state.value.translation

    init {
        if (engine != null) change {
            it.copy(
                isAvailable = true,
                languages = engine.languages.sortedBy(LanguageNames::of),
                megabytesPerLanguage = engine.megabytesPerLanguage,
                credit = engine.credit,
                privacyNote = engine.privacyNote,
            )
        }
    }

    fun handle(intent: TranslateIntent) {
        val engine = this.engine ?: return
        when (intent) {
            TranslateIntent.Document -> openDocument(engine)
            is TranslateIntent.Text -> openPassage(engine, Passage(intent.text, null)) { state.value.reader?.let { languageOf(engine, it) } }
            TranslateIntent.Book -> openBook(engine)
            is TranslateIntent.SetFrom -> {
                change { it.copy(from = intent.language) }
                restart(engine)
            }
            is TranslateIntent.SetTo -> {
                change { it.copy(to = intent.language) }
                restart(engine) { remember { it.copy(target = intent.language) } }
            }
            TranslateIntent.Download -> download(engine)
            TranslateIntent.Retry -> restart(engine)
            is TranslateIntent.RemoveLanguage -> restart(engine) { engine.remove(intent.language) }
            TranslateIntent.Replace -> replace()
            TranslateIntent.OpenInTab -> openInTab()
            TranslateIntent.StartBook -> startBook(engine)
            TranslateIntent.StopBook -> {
                closeDialog()
                stopBook()
            }
            is TranslateIntent.KeepOriginal -> scope.launch { remember { it.copy(keepOriginal = intent.keep) } }
        }
    }

    fun dialogClosed() {
        dialogJob?.cancel()
        change { it.copy(passage = null) }
    }

    private fun stopBook() {
        bookJob?.cancel()
        change { it.copy(page = null) }
    }

    private fun openDocument(engine: TranslationEngine) {
        val tab = state.value.currentTab ?: return
        val content = tab.document.text
        val caret = tab.document.primary
        val start = if (caret.isCollapsed) 0 else caret.start
        val end = if (caret.isCollapsed) content.length else caret.end
        if (end - start > LONGEST_PASSAGE) return notify("This text is too long to translate at once. Select a part of it.")
        openPassage(engine, Passage(content.substring(start, end), PassageOrigin(tab, content, start, end))) {
            engine.identify(content.substring(maxOf(0, start - SURROUNDINGS), minOf(content.length, end + SURROUNDINGS)))
        }
    }

    /** @param around finds the language of the text around the passage. A word or two often do not tell their own. */
    private fun openPassage(engine: TranslationEngine, passage: Passage, around: suspend () -> String?) {
        if (passage.text.none { it.isLetter() }) return notify("There is no text to translate.")
        open(engine, passage) { engine.identify(passage.text) ?: around() }
    }

    private fun openBook(engine: TranslationEngine) {
        val book = state.value.reader ?: return
        val text = book.chapter.plainText
        if (text.none { it.isLetter() }) return notify("There is no text to translate here.")
        // The languages of a running translation stay as they are.
        open(engine, null) {
            if (current.page != null) current.from else languageOf(engine, book)
        }
    }

    private suspend fun languageOf(engine: TranslationEngine, book: ReaderState): String? =
        book.book.language?.lowercase()?.substringBefore('-')?.takeIf { it in engine.languages } ?: engine.identify(book.chapter.plainText)

    private fun open(engine: TranslationEngine, passage: Passage?, identify: suspend () -> String?) {
        change { it.copy(passage = passage, phase = TranslationPhase.Checking) }
        state.update { it.copy(dialog = AppDialog.Translate) }
        work {
            val from = identify()
            change { it.copy(from = from, to = targetFor(from)) }
            proceed(engine)
        }
    }

    /** The language chosen last, or the one of the device, unless the text is in it already. */
    private fun targetFor(from: String?): String? =
        listOf(state.value.settings.translation.target, engine?.deviceLanguage, "en").firstOrNull { it != from && it in current.languages }

    private fun restart(engine: TranslationEngine, before: suspend () -> Unit = {}) = work {
        before()
        proceed(engine)
    }

    private fun download(engine: TranslationEngine) {
        val missing = (current.phase as? TranslationPhase.NeedsDownload)?.languages ?: return
        work {
            for (language in missing) {
                phase(TranslationPhase.Downloading(language))
                engine.install(language)
            }
            proceed(engine)
        }
    }

    /** Goes as far as possible without the user. */
    private suspend fun proceed(engine: TranslationEngine) {
        phase(TranslationPhase.Checking)
        val installed = engine.installed()
        change { it.copy(installed = installed) }
        val from = current.from
        val to = current.to
        if (from == null || to == null || from == to) return phase(TranslationPhase.NeedsLanguages)
        val missing = listOf(from, to).filter { it !in installed }
        if (missing.isNotEmpty()) return phase(TranslationPhase.NeedsDownload(missing))
        val passage = current.passage ?: return phase(TranslationPhase.Ready)
        phase(TranslationPhase.Working)
        passage.translated.clear()
        val translator = translator(engine)
        for (line in passage.lines) passage.translated += translator.translate(line, from, to)
        phase(TranslationPhase.Done)
    }

    private fun replace() {
        val passage = current.passage ?: return
        val origin = passage.origin ?: return
        if (current.phase != TranslationPhase.Done) return
        closeDialog()
        if (origin.tab.document.text !== origin.content) return notify("The text changed in the meantime, so it was not replaced.")
        origin.tab.document.apply(listOf(TextEdit(origin.start, origin.end, passage.result)))
    }

    private fun openInTab() {
        val passage = current.passage ?: return
        if (current.phase != TranslationPhase.Done) return
        val title = passage.origin?.tab?.title?.substringBeforeLast('.') ?: state.value.reader?.book?.title ?: "Translation"
        val language = LanguageNames.of(current.to.orEmpty())
        closeDialog()
        addText("$title ($language)", passage.result)
        if (state.value.reader != null) notify("The translation is in a new tab of the editor.")
    }

    // Books

    private fun startBook(engine: TranslationEngine) {
        val book = state.value.reader ?: return
        val from = current.from ?: return
        val to = current.to ?: return
        if (current.phase != TranslationPhase.Ready) return
        closeDialog()
        if (book.asPages) reader.showPages(false)
        bookJob?.cancel()
        bookJob = scope.launch {
            var last: TranslatedPage? = null
            // Follows the reader from chapter to chapter.
            state.map { it.reader }.takeWhile { it?.id == book.id }.map { it!!.chapter }.distinctUntilChanged().collectLatest { chapter ->
                val page = TranslatedPage(book.id, chapter)
                last?.let(page::takeFrom)
                last = page
                change { it.copy(page = page) }
                try {
                    translate(page, translator(engine), from, to)
                } catch (error: TranslationException) {
                    notify(error.message.orEmpty())
                }
            }
            // The book was closed.
            change { it.copy(page = null) }
        }
    }

    /** Starts with what is on screen, also when the user scrolls in the meantime. */
    private suspend fun translate(page: TranslatedPage, translator: LineTranslator, from: String, to: String) {
        val chapter = page.chapter
        val waiting = chapter.blocks.indices.filterTo(ArrayList()) { chapter.blocks[it].isTranslatable && it !in page.blocks }
        while (waiting.isNotEmpty()) {
            val here = state.value.reader?.takeIf { it.chapter === chapter }?.let { chapter.blockAt(it.offset) } ?: 0
            val index = waiting.firstOrNull { it >= here } ?: waiting.last()
            waiting -= index
            page.blocks[index] = chapter.blocks[index].text.lines().map { translator.translate(it, from, to) }.joinToString("\n")
        }
        page.isComplete = true
    }

    /** Preformatted text is mostly program code. */
    private val Block.isTranslatable: Boolean
        get() = when (this) {
            is Block.Heading -> true
            is Block.Paragraph -> kind != ParagraphKind.Preformatted
            is Block.Image, Block.Divider -> false
        } && text.any { it.isLetter() }

    // Helpers

    private fun translator(engine: TranslationEngine) =
        LineTranslator(engine) { text -> SpeechSegmenter.split(text).map { it.start until it.end } }

    private fun work(action: suspend () -> Unit) {
        dialogJob?.cancel()
        dialogJob = scope.launch {
            try {
                action()
            } catch (error: TranslationException) {
                phase(TranslationPhase.Failed(error.message.orEmpty()))
            }
        }
    }

    private fun closeDialog() {
        state.update { it.copy(dialog = null) }
        dialogClosed()
    }

    private fun phase(phase: TranslationPhase) = change { it.copy(phase = phase) }

    private suspend fun remember(update: (TranslationSettings) -> TranslationSettings) = changeSettings { it.copy(translation = update(it.translation)) }

    private fun change(update: (TranslationState) -> TranslationState) = state.update { it.copy(translation = update(it.translation)) }

    private companion object {
        const val LONGEST_PASSAGE = 200_000
        const val SURROUNDINGS = 400
    }
}
