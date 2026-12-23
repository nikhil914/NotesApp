package dev.nikhil.notepad.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppPlatform
import dev.nikhil.notepad.app.Notice
import dev.nikhil.notepad.app.NotepadStore
import dev.nikhil.notepad.editor.EditorOptions
import kotlinx.coroutines.delay

/**
 * The whole app. Each platform hosts this one composable.
 *
 * @param onThemeChange told whether the dark theme is in use, so the platform can match its own bars.
 */
@Composable
fun NotepadApp(store: NotepadStore, platform: AppPlatform, onThemeChange: (isDark: Boolean) -> Unit = {}) {
    val state by store.state.collectAsState()
    val send: (AppIntent) -> Unit = store::dispatch
    val settings = state.settings
    val dark = isDark(settings.theme)
    val isTouch = platform.isTouchFirst
    val reader = state.reader
    val barsAreDark = if (reader == null) dark else isDark(settings.page.theme, dark)
    SideEffect { onThemeChange(barsAreDark) }

    val clipboard = rememberEditorClipboard()
    val clipboardActions = remember(clipboard, store) { ClipboardActions(clipboard) { store.state.value.currentView } }
    val keys = remember(platform) { ShortcutLabels(platform.usesCommandKey, hidden = isTouch) }
    val menus = AppMenus(state, keys, store.canShare, clipboardActions, platform.exit, send)

    val textStyle = remember(settings.font, settings.fontSize) {
        TextStyle(
            fontFamily = settings.font.family,
            fontSize = settings.fontSize.sp,
            lineHeight = (settings.fontSize * LINE_HEIGHT).sp,
            // Every line is laid out on its own. Without this each one would lose its spacing.
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
    }
    val options = remember(textStyle, settings, dark, platform) {
        EditorOptions(
            textStyle = textStyle,
            colors = editorColors(dark, settings.highlightSyntax),
            wordWrap = settings.wordWrap,
            lineNumbers = settings.lineNumbers,
            highlightCurrentLine = settings.highlightCurrentLine,
            showWhitespace = settings.showWhitespace,
            tabSize = settings.tabSize,
            commandKeyIsMeta = platform.usesCommandKey,
        )
    }

    NotepadTheme(if (reader == null) appColors(dark) else pageColors(settings.page.theme, dark), isTouch) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().onPreviewKeyEvent { event ->
                    shortcutFor(event, state, platform.usesCommandKey)?.let(send) != null
                },
            ) {
                // Nothing is drawn until settings are read, so a dark app never flashes white.
                if (!state.isLoaded) return@Box
                if (reader != null) {
                    ReaderScreen(state, reader, store.narration, isTouch, send)
                    NoticeHost(state.notice, Modifier.align(Alignment.BottomCenter)) { send(AppIntent.DismissNotice(it)) }
                    return@Box
                }
                val comparison = state.dialog as? AppDialog.Comparison
                Column(Modifier.fillMaxSize()) {
                    if (!state.distractionFree) {
                        TabStrip(state, isTouch, send)
                        MenuBar(state, menus, isTouch, send)
                        if (settings.toolbar) Toolbar(state, isTouch, send)
                        if (state.find.isOpen) FindBar(state.find, isTouch, send)
                    }
                    if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        val setup = EditorSetup(options, clipboard, clipboardActions, menus, send)
                        // Long lines are hard to read, so the quiet view keeps the text column narrow.
                        val width = if (state.distractionFree) Modifier.align(Alignment.TopCenter).widthIn(max = 860.dp) else Modifier
                        EditorArea(state, setup, isTouch, width)
                        if (state.distractionFree) {
                            ToolButton(
                                Icons.ExitFullScreen,
                                "Leave distraction-free",
                                { send(AppIntent.ToggleDistractionFree) },
                                Modifier.align(Alignment.TopEnd).padding(8.dp),
                                size = 44.dp,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        NoticeHost(state.notice, Modifier.align(Alignment.BottomCenter)) { send(AppIntent.DismissNotice(it)) }
                    }
                    val keyboardIsOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                    if (isTouch && settings.keyRow && keyboardIsOpen && !state.find.isOpen) KeyRow(send)
                    if (state.speech.source != null) SpeechBar(state.speech, store.narration, isTouch, send)
                    if (settings.statusBar && !state.distractionFree && !(isTouch && keyboardIsOpen)) StatusBar(state, isTouch, send)
                }
                if (comparison != null) CompareScreen(comparison, dark, textStyle, isTouch) { send(AppIntent.CloseDialog) }
            }
            AppDialogs(state, store.narration, platform.usesCommandKey, platform.version, send)
        }
    }
}

@Composable
private fun NoticeHost(notice: Notice?, modifier: Modifier, onDone: (Long) -> Unit) {
    LaunchedEffect(notice?.id) {
        if (notice != null) {
            // Longer messages stay longer.
            delay(NOTICE_BASE_MILLIS + notice.text.length * NOTICE_MILLIS_PER_CHARACTER)
            onDone(notice.id)
        }
    }
    AnimatedVisibility(notice != null, modifier) {
        val shown = remember { notice }
        Surface(
            Modifier.padding(16.dp).widthIn(max = 520.dp).semantics { liveRegion = LiveRegionMode.Polite },
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text((notice ?: shown)?.text.orEmpty(), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val LINE_HEIGHT = 1.45f
private const val NOTICE_BASE_MILLIS = 2_500L
private const val NOTICE_MILLIS_PER_CHARACTER = 45L
