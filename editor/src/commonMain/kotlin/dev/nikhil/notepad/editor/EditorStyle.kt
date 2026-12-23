package dev.nikhil.notepad.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import dev.nikhil.notepad.text.TokenType

@Immutable
data class EditorColors(
    val background: Color,
    val text: Color,
    val caret: Color,
    val selection: Color,
    val currentLine: Color,
    val gutterText: Color,
    val gutterActiveText: Color,
    val bookmark: Color,
    val match: Color,
    val currentMatch: Color,
    val spoken: Color,
    val bracket: Color,
    val whitespace: Color,
    val scrollbar: Color,
    val tokens: Map<TokenType, Color>,
)

@Immutable
data class EditorOptions(
    val textStyle: TextStyle,
    val colors: EditorColors,
    val wordWrap: Boolean = true,
    val lineNumbers: Boolean = true,
    val highlightCurrentLine: Boolean = true,
    val showWhitespace: Boolean = false,
    val tabSize: Int = 4,
    /** True where shortcuts use Command instead of Control. */
    val commandKeyIsMeta: Boolean = false,
)
