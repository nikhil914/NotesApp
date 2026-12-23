package dev.nikhil.notepad.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RopeTest {

    @Test
    fun randomEditsMatchAPlainString() {
        val random = Random(7)
        var expected = ""
        var rope = Rope.EMPTY
        repeat(3_000) {
            val start = random.nextInt(expected.length + 1)
            val end = minOf(expected.length, start + random.nextInt(if (it % 50 == 0) 4_000 else 20))
            val insert = randomText(random, random.nextInt(if (it % 20 == 0) 3_000 else 12))
            expected = expected.substring(0, start) + insert + expected.substring(end)
            rope = rope.replace(start, end, insert)
            if (it % 100 == 0) assertSame(expected, rope)
        }
        assertSame(expected, rope)
    }

    @Test
    fun staysBalancedWhenTypingAtOnePlace() {
        var rope = Rope.of("x".repeat(500_000))
        repeat(20_000) { rope = rope.replace(250_000 + it, 250_000 + it, "a") }
        assertTrue(rope.height < 20, "height ${rope.height}")
    }

    @Test
    fun staysBalancedWhenAppending() {
        var rope = Rope.EMPTY
        repeat(20_000) { rope = rope.replace(rope.length, rope.length, "line $it\n") }
        assertEquals(20_001, rope.lineCount)
        assertEquals("line 12345", rope.lineText(12_345))
        assertTrue(rope.height < 20, "height ${rope.height}")
    }

    @Test
    fun olderVersionsStayValid() {
        val first = Rope.of("hello world")
        val second = first.replace(0, 5, "goodbye")
        assertEquals("hello world", first.toString())
        assertEquals("goodbye world", second.toString())
    }

    @Test
    fun emptyTextHasOneLine() {
        assertEquals(1, Rope.EMPTY.lineCount)
        assertEquals(0, Rope.EMPTY.lineAt(0))
        assertEquals("", Rope.EMPTY.lineText(0))
    }

    @Test
    fun rejectsRangesOutsideTheText() {
        assertFailsWith<IndexOutOfBoundsException> { Rope.of("abc").substring(1, 4) }
        assertFailsWith<IndexOutOfBoundsException> { Rope.of("abc")[3] }
    }

    private fun assertSame(expected: String, rope: Rope) {
        assertEquals(expected, rope.toString())
        val lines = expected.split('\n')
        assertEquals(lines.size, rope.lineCount)
        var offset = 0
        lines.forEachIndexed { index, line ->
            assertEquals(offset, rope.lineStart(index))
            assertEquals(line, rope.lineText(index))
            assertEquals(index, rope.lineAt(offset))
            assertEquals(index, rope.lineAt(offset + line.length))
            offset += line.length + 1
        }
    }

    private fun randomText(random: Random, size: Int) =
        CharArray(size) { if (random.nextInt(12) == 0) '\n' else 'a' + random.nextInt(26) }.concatToString()
}
