package dev.nikhil.notepad.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HighlightAndDiffTest {

    private fun tokens(languageId: String, source: String): List<Pair<String, TokenType>> {
        val rope = Rope.of(source)
        val highlighter = SyntaxHighlighter(Languages.byId(languageId))
        return (0 until rope.lineCount).flatMap { line ->
            val text = rope.lineText(line)
            highlighter.tokens(rope, line, text).orEmpty().map { text.substring(it.start, it.end) to it.type }
        }
    }

    @Test
    fun highlightsKotlin() {
        assertEquals(
            listOf(
                "fun" to TokenType.Keyword, "f" to TokenType.Function, "return" to TokenType.Keyword,
                "0x1F" to TokenType.Number, "// done" to TokenType.Comment,
            ),
            tokens("kotlin", "fun f() { return 0x1F } // done"),
        )
    }

    @Test
    fun commentsAndStringsSpanLines() {
        assertEquals(
            listOf("/* a" to TokenType.Comment, "b */" to TokenType.Comment, "val" to TokenType.Keyword),
            tokens("kotlin", "/* a\nb */ val"),
        )
        assertEquals(
            listOf("\"\"\"doc" to TokenType.String, "end\"\"\"" to TokenType.String, "pass" to TokenType.Keyword),
            tokens("python", "\"\"\"doc\nend\"\"\" pass"),
        )
    }

    @Test
    fun everyLexerGivesOrderedTokensForAnyInput() {
        val random = Random(11)
        val alphabet = "ab1 .\"'`/*#<>&;:=-@[](){}\\_$!~|é\uD83D\uDE00\t"
        for (language in Languages.all) {
            val lexer = language.lexer ?: continue
            var state = LineLexer.START
            repeat(2_000) {
                val line = CharArray(random.nextInt(40)) { alphabet[random.nextInt(alphabet.length)] }.concatToString()
                val result = lexer.tokenize(line, state)
                var last = 0
                for (token in result.tokens) {
                    assertTrue(token.start >= last && token.end >= token.start && token.end <= line.length, "${language.id}: $line $token")
                    last = token.end
                }
                state = result.endState
            }
        }
    }

    @Test
    fun editsRefreshLaterLines() {
        val document = TextDocument(Rope.of("a\nval\nval"))
        val highlighter = SyntaxHighlighter(Languages.byId("kotlin"))
        document.onTextChange(highlighter::onTextChange)
        fun typeOnLastLine() = highlighter.tokens(document.text, 2, document.text.lineText(2))?.single()?.type
        assertEquals(TokenType.Keyword, typeOnLastLine())
        document.replace(0, 1, "/*")
        assertEquals(TokenType.Comment, typeOnLastLine())
        document.undo()
        assertEquals(TokenType.Keyword, typeOnLastLine())
    }

    @Test
    fun farJumpsAreSplitIntoSteps() {
        val rope = Rope.of("val x\n".repeat(20_000))
        val highlighter = SyntaxHighlighter(Languages.byId("kotlin"))
        assertNull(highlighter.tokens(rope, 19_000, "val x"))
        while (highlighter.knownLines <= 19_000) highlighter.advance(rope, highlighter.knownLines + SyntaxHighlighter.LINES_PER_STEP)
        assertEquals(1, highlighter.tokens(rope, 19_000, "val x")?.size)
    }

    @Test
    fun findsLanguagesByFileName() {
        assertEquals("kotlin", Languages.forFileName("build.gradle.kts").id)
        assertEquals("shell", Languages.forFileName("Makefile").id)
        assertEquals("text", Languages.forFileName("notes").id)
    }

    @Test
    fun diffRowsRebuildBothSides() {
        val random = Random(5)
        repeat(300) {
            val left = List(random.nextInt(30)) { "l${random.nextInt(8)}" }
            val right = left.toMutableList().apply {
                repeat(random.nextInt(6)) { if (isNotEmpty() && random.nextBoolean()) removeAt(random.nextInt(size)) else add(random.nextInt(size + 1), "n$it") }
            }
            val a = Rope.of(left.joinToString("\n"))
            val b = Rope.of(right.joinToString("\n"))
            val rows = LineDiff.compare(a, b).rows
            assertEquals((0 until a.lineCount).toList(), rows.mapNotNull { it.leftLine })
            assertEquals((0 until b.lineCount).toList(), rows.mapNotNull { it.rightLine })
            rows.filter { it.kind == DiffKind.Same }.forEach { assertEquals(a.lineText(it.leftLine!!), b.lineText(it.rightLine!!)) }
        }
    }

    @Test
    fun diffFindsASmallChange() {
        val left = Rope.of("a\nb\nc\nd")
        val right = Rope.of("a\nx\nc\nd\ne")
        val result = LineDiff.compare(left, right)
        assertEquals(listOf(DiffKind.Same, DiffKind.Changed, DiffKind.Same, DiffKind.Same, DiffKind.Added), result.rows.map { it.kind })
        assertEquals(2, result.changeCount)
    }

    @Test
    fun exportEscapesText() {
        val html = TextExport.toHtml(Rope.of("<b> & \"x\""), "a<b", Languages.PlainText, lineNumbers = false)
        assertTrue("&lt;b&gt; &amp; &quot;x&quot;" in html)
        assertTrue("<title>a&lt;b</title>" in html)
    }

    @Test
    fun countsWordsAndCharacters() {
        assertEquals(TextStatistics(8, 3, 2), TextStatistics.of(Rope.of("a bc\n\uD83D\uDE00 ")).copy(characters = 8))
        assertEquals(7, TextStatistics.of(Rope.of("a bc\n\uD83D\uDE00 ")).characters)
    }
}
