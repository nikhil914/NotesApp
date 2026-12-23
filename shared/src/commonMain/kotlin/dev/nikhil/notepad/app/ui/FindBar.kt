package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.FindState
import dev.nikhil.notepad.text.SearchQuery

@Composable
internal fun FindBar(find: FindState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val pattern = rememberFieldDraft(find.query.pattern)
    val replacement = rememberFieldDraft(find.replacement)
    val query = find.query.copy(pattern = pattern.text)
    val buttonSize = if (isTouch) 44.dp else 34.dp
    fun setQuery(next: SearchQuery) = send(AppIntent.SetQuery(next))

    BoxWithConstraints(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                send(AppIntent.CloseFind)
                true
            } else {
                false
            }
        },
    ) {
        val isNarrow = maxWidth < 600.dp
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SlimTextField(
                    pattern.text,
                    {
                        pattern.edit(it)
                        setQuery(query.copy(pattern = it))
                    },
                    "Find",
                    Modifier.weight(1f, fill = isNarrow).widthIn(max = 420.dp).onPreviewKeyEvent { event ->
                        val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                        if (isEnter && event.type == KeyEventType.KeyDown) send(AppIntent.FindNext(forward = !event.isShiftPressed))
                        isEnter
                    },
                    isError = find.error != null,
                    imeAction = ImeAction.Search,
                    onImeAction = { send(AppIntent.FindNext()) },
                    focusOnShow = true,
                )
                if (!isNarrow) {
                    SearchOptions(query, ::setQuery)
                    Count(find, Modifier.padding(horizontal = 8.dp))
                }
                ToolButton(Icons.Up, "Previous match", { send(AppIntent.FindNext(forward = false)) }, enabled = find.matchCount > 0, size = buttonSize)
                ToolButton(Icons.Down, "Next match", { send(AppIntent.FindNext()) }, enabled = find.matchCount > 0, size = buttonSize)
                ToolButton(Icons.Close, "Close find", { send(AppIntent.CloseFind) }, size = buttonSize)
            }
            if (isNarrow) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchOptions(query, ::setQuery)
                    Spacer(Modifier.weight(1f))
                    Count(find)
                    if (!find.showReplace) {
                        TextButton({ send(AppIntent.OpenFind(replace = true)) }, Modifier.padding(start = 4.dp)) { Text("Replace") }
                    }
                }
            }
            if (find.showReplace) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SlimTextField(
                        replacement.text,
                        {
                            replacement.edit(it)
                            send(AppIntent.SetReplacement(it))
                        },
                        "Replace with",
                        Modifier.weight(1f, fill = isNarrow).widthIn(max = 420.dp),
                    )
                    TextButton({ send(AppIntent.ReplaceCurrent) }, enabled = find.matchCount > 0) { Text("Replace") }
                    TextButton({ send(AppIntent.ReplaceAllMatches) }, enabled = find.matchCount > 0) { Text("All") }
                }
            }
        }
    }
}

@Composable
internal fun SearchOptions(query: SearchQuery, onChange: (SearchQuery) -> Unit) {
    ToggleChip("Aa", "Match case", query.matchCase, { onChange(query.copy(matchCase = !query.matchCase)) }, Modifier.padding(start = 4.dp))
    ToggleChip("W", "Whole word", query.wholeWord, { onChange(query.copy(wholeWord = !query.wholeWord)) })
    ToggleChip(".*", "Regular expression", query.regex, { onChange(query.copy(regex = !query.regex)) })
}

@Composable
private fun Count(find: FindState, modifier: Modifier = Modifier) {
    val count = if (find.isTruncated) "${find.matchCount}+" else find.matchCount.toString()
    val text = when {
        find.error != null -> find.error
        find.query.pattern.isEmpty() -> ""
        find.matchCount == 0 -> "No matches"
        find.currentIndex >= 0 -> "${find.currentIndex + 1} of $count"
        find.matchCount == 1 -> "1 match"
        else -> "$count matches"
    }
    Text(
        text,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = if (find.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
