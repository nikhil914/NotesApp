package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.data.EditorFont
import dev.nikhil.notepad.data.PageTheme
import dev.nikhil.notepad.data.ThemeMode
import dev.nikhil.notepad.editor.EditorColors
import dev.nikhil.notepad.text.TokenType

private val LightScheme = lightColorScheme(
    primary = Color(0xFF17667A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE7EF),
    onPrimaryContainer = Color(0xFF06303B),
    secondary = Color(0xFF55636A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE5E9),
    onSecondaryContainer = Color(0xFF1C272C),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1B1D1F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1D1F),
    surfaceVariant = Color(0xFFEEF0F2),
    onSurfaceVariant = Color(0xFF50575C),
    surfaceTint = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFBFB),
    surfaceContainer = Color(0xFFF7F8F9),
    surfaceContainerHigh = Color(0xFFF7F8F9),
    surfaceContainerHighest = Color(0xFFE9ECEE),
    outline = Color(0xFF858D92),
    outlineVariant = Color(0xFFDDE0E3),
    error = Color(0xFFB3261E),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF82CBDE),
    onPrimary = Color(0xFF053440),
    primaryContainer = Color(0xFF1D4A57),
    onPrimaryContainer = Color(0xFFCDE7EF),
    secondary = Color(0xFFB6C3C9),
    onSecondary = Color(0xFF232E33),
    secondaryContainer = Color(0xFF394449),
    onSecondaryContainer = Color(0xFFDDE5E9),
    background = Color(0xFF1C1E20),
    onBackground = Color(0xFFE4E6E8),
    surface = Color(0xFF1C1E20),
    onSurface = Color(0xFFE4E6E8),
    surfaceVariant = Color(0xFF282B2E),
    onSurfaceVariant = Color(0xFFB0B7BB),
    surfaceTint = Color(0xFF1C1E20),
    surfaceContainerLowest = Color(0xFF17191A),
    surfaceContainerLow = Color(0xFF212426),
    surfaceContainer = Color(0xFF282B2E),
    surfaceContainerHigh = Color(0xFF282B2E),
    surfaceContainerHighest = Color(0xFF34383B),
    outline = Color(0xFF848C91),
    outlineVariant = Color(0xFF3A3E42),
    error = Color(0xFFF2B8B5),
)

/** Light, on paper-like pages. */
private val SepiaScheme = LightScheme.copy(
    primary = Color(0xFF7A4E1D),
    primaryContainer = Color(0xFFEBD3AC),
    onPrimaryContainer = Color(0xFF3A2408),
    background = Color(0xFFF7EFDD),
    onBackground = Color(0xFF3B2F20),
    surface = Color(0xFFF7EFDD),
    onSurface = Color(0xFF3B2F20),
    surfaceVariant = Color(0xFFEDE2C9),
    onSurfaceVariant = Color(0xFF6A5A43),
    surfaceTint = Color(0xFFF7EFDD),
    surfaceContainerLowest = Color(0xFFFBF5E8),
    surfaceContainerLow = Color(0xFFF7EFDD),
    surfaceContainer = Color(0xFFF1E7D1),
    surfaceContainerHigh = Color(0xFFF1E7D1),
    surfaceContainerHighest = Color(0xFFE6D9BD),
    outline = Color(0xFF94846A),
    outlineVariant = Color(0xFFDDCFB2),
)

private val LightEditor = EditorColors(
    background = Color(0xFFFFFFFF),
    text = Color(0xFF1B1D1F),
    caret = Color(0xFF17667A),
    selection = Color(0x5C6FB9CE),
    currentLine = Color(0xFFF4F6F7),
    gutterText = Color(0xFF737B80),
    gutterActiveText = Color(0xFF1B1D1F),
    bookmark = Color(0xFF17667A),
    match = Color(0x80FFD966),
    currentMatch = Color(0xFFFFB03A),
    spoken = Color(0xFFCDE7EF),
    bracket = Color(0x4017667A),
    whitespace = Color(0xFFB4BBBF),
    scrollbar = Color(0x66606A70),
    tokens = mapOf(
        TokenType.Keyword to Color(0xFF7A3E9D),
        TokenType.Type to Color(0xFF0B6E75),
        TokenType.String to Color(0xFF2E7031),
        TokenType.Number to Color(0xFFA34A00),
        TokenType.Comment to Color(0xFF69737A),
        TokenType.Annotation to Color(0xFF836000),
        TokenType.Function to Color(0xFF1F5FAF),
        TokenType.Tag to Color(0xFF1F5FAF),
        TokenType.Attribute to Color(0xFF836000),
        TokenType.Heading to Color(0xFF1F5FAF),
        TokenType.Emphasis to Color(0xFF7A3E9D),
        TokenType.Link to Color(0xFF17667A),
    ),
)

private val DarkEditor = EditorColors(
    background = Color(0xFF1C1E20),
    text = Color(0xFFE4E6E8),
    caret = Color(0xFF82CBDE),
    selection = Color(0x6B3E8296),
    currentLine = Color(0xFF242729),
    gutterText = Color(0xFF868E93),
    gutterActiveText = Color(0xFFE4E6E8),
    bookmark = Color(0xFF82CBDE),
    match = Color(0x66C79A2B),
    currentMatch = Color(0xFFA8660A),
    spoken = Color(0xFF1D4A57),
    bracket = Color(0x5582CBDE),
    whitespace = Color(0xFF596066),
    scrollbar = Color(0x669AA4A9),
    tokens = mapOf(
        TokenType.Keyword to Color(0xFFCFA0E9),
        TokenType.Type to Color(0xFF79CFCB),
        TokenType.String to Color(0xFFA5D08F),
        TokenType.Number to Color(0xFFF0AF7E),
        TokenType.Comment to Color(0xFF949EA4),
        TokenType.Annotation to Color(0xFFDDC078),
        TokenType.Function to Color(0xFF93BDF2),
        TokenType.Tag to Color(0xFF93BDF2),
        TokenType.Attribute to Color(0xFFDDC078),
        TokenType.Heading to Color(0xFF93BDF2),
        TokenType.Emphasis to Color(0xFFCFA0E9),
        TokenType.Link to Color(0xFF82CBDE),
    ),
)

@Composable
internal fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.System -> isSystemInDarkTheme()
    ThemeMode.Light -> false
    ThemeMode.Dark -> true
}

internal fun editorColors(dark: Boolean, highlight: Boolean): EditorColors {
    val colors = if (dark) DarkEditor else LightEditor
    return if (highlight) colors else colors.copy(tokens = emptyMap())
}

internal val EditorFont.family: FontFamily
    get() = when (this) {
        EditorFont.Monospace -> FontFamily.Monospace
        EditorFont.SansSerif -> FontFamily.SansSerif
        EditorFont.Serif -> FontFamily.Serif
    }

internal fun appColors(dark: Boolean): ColorScheme = if (dark) DarkScheme else LightScheme

/** Colors around and on book pages. [dark] is what the rest of the app uses. */
internal fun pageColors(theme: PageTheme, dark: Boolean): ColorScheme = when (theme) {
    PageTheme.System -> appColors(dark)
    PageTheme.Light -> LightScheme
    PageTheme.Sepia -> SepiaScheme
    PageTheme.Dark -> DarkScheme
}

internal fun isDark(theme: PageTheme, dark: Boolean): Boolean = theme == PageTheme.Dark || theme == PageTheme.System && dark

@Composable
internal fun NotepadTheme(colors: ColorScheme, isTouch: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(6.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(10.dp),
            extraLarge = RoundedCornerShape(14.dp),
        ),
    ) {
        CompositionLocalProvider(LocalMenuRowHeight provides if (isTouch) 48.dp else 32.dp, content = content)
    }
}
