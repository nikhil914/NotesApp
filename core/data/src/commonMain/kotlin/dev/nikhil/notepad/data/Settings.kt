package dev.nikhil.notepad.data

import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.TextEncoding
import kotlinx.serialization.Serializable

enum class ThemeMode { System, Light, Dark }

enum class EditorFont { Monospace, SansSerif, Serif }

/**
 * @property target language chosen last, as a code such as `hi`.
 * @property keepOriginal shows the original text above its translation in books.
 */
@Serializable
data class TranslationSettings(val target: String? = null, val keepOriginal: Boolean = false)

/** Every field has a default, so settings from an older version still load. */
@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.System,
    val font: EditorFont = EditorFont.Monospace,
    val fontSize: Int = 15,
    val wordWrap: Boolean = true,
    val lineNumbers: Boolean = true,
    val statusBar: Boolean = true,
    val toolbar: Boolean = false,
    val keyRow: Boolean = true,
    val highlightSyntax: Boolean = true,
    val highlightCurrentLine: Boolean = true,
    val showWhitespace: Boolean = false,
    val tabSize: Int = 4,
    val tabsAsSpaces: Boolean = true,
    val autoIndent: Boolean = true,
    val restoreSession: Boolean = true,
    val newFileEncoding: TextEncoding = TextEncoding.Utf8,
    val newFileLineEnding: LineEnding = LineEnding.Lf,
    val page: PageStyle = PageStyle(),
    val narration: NarrationSettings = NarrationSettings(),
    val translation: TranslationSettings = TranslationSettings(),
) {
    fun withFontSize(size: Int): Settings = copy(fontSize = size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE))

    companion object {
        const val DEFAULT_FONT_SIZE = 15
        const val MIN_FONT_SIZE = 8
        const val MAX_FONT_SIZE = 48
    }
}
