package dev.nikhil.notepad.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Text of a field whose value lives in the store.
 *
 * The store answers a little later than the next key press. A field that showed the stored value directly would drop
 * characters during fast typing, so it shows this draft and ignores the store's echoes of its own edits.
 */
internal class FieldDraft(initial: String) {
    var text by mutableStateOf(initial)
        private set
    private val unconfirmed = ArrayDeque<String>()

    fun edit(next: String) {
        text = next
        unconfirmed.addLast(next)
    }

    fun onStored(stored: String) {
        val echo = unconfirmed.indexOf(stored)
        when {
            stored == text -> unconfirmed.clear()
            echo >= 0 -> repeat(echo + 1) { unconfirmed.removeFirst() }
            else -> {
                unconfirmed.clear()
                text = stored
            }
        }
    }
}

@Composable
internal fun rememberFieldDraft(stored: String): FieldDraft {
    val draft = remember { FieldDraft(stored) }
    LaunchedEffect(stored) { draft.onStored(stored) }
    return draft
}
