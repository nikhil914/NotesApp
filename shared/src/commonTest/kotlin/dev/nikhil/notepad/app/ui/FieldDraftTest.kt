package dev.nikhil.notepad.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class FieldDraftTest {

    @Test
    fun lateEchoesDoNotUndoNewerTyping() {
        val draft = FieldDraft("")
        draft.edit("m")
        draft.edit("ma")
        draft.onStored("m")
        assertEquals("ma", draft.text)
        draft.edit("mai")
        draft.onStored("mai")
        assertEquals("mai", draft.text)
    }

    @Test
    fun aValueSetElsewhereReplacesTheDraft() {
        val draft = FieldDraft("old")
        draft.edit("older")
        draft.onStored("older")
        draft.onStored("selected word")
        assertEquals("selected word", draft.text)
    }
}
