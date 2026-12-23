package dev.nikhil.notepad.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayTextTest {

    @Test
    fun tabsReachTheNextStop() {
        val display = DisplayText.of("a\tb", tabSize = 4, showWhitespace = false)
        assertEquals("a   b", display.text)
        assertEquals(listOf(0, 1, 4, 5), (0..3).map(display::displayOffset))
    }

    @Test
    fun aClickInsideATabGoesToTheNearerSide() {
        val display = DisplayText.of("\tb", tabSize = 4, showWhitespace = false)
        assertEquals(0, display.sourceOffset(1))
        assertEquals(1, display.sourceOffset(3))
        assertEquals(1, display.sourceOffset(4))
    }

    @Test
    fun marksKeepTheTextUnchanged() {
        val display = DisplayText.of("a b\tc", tabSize = 4, showWhitespace = true)
        assertEquals("a b c", display.text)
        assertEquals(listOf(1..1, 3..3), display.marks)
        assertEquals(listOf(false, true), display.marks.map(display::isTab))
    }

    @Test
    fun controlCharactersAreVisible() {
        assertEquals("a\u2400", DisplayText.of("a\u0000", tabSize = 4, showWhitespace = false).text)
    }
}
