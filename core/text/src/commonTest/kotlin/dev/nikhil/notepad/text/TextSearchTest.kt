package dev.nikhil.notepad.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds

class TextSearchTest {
    private val search = TextSearch()

    private fun count(text: String, query: SearchQuery) = assertIs<SearchResult.Matches>(search.findAll(text, query)).items.size

    private fun replace(text: String, query: SearchQuery, replacement: String): String {
        val edits = assertIs<ReplaceResult.Done>(search.replaceAll(text, query, replacement)).edits
        return TextDocument(Rope.of(text)).also { it.apply(edits) }.text.toString()
    }

    @Test
    fun optionsNarrowTheMatches() {
        val text = "Cat cat concat cat."
        assertEquals(4, count(text, SearchQuery("cat")))
        assertEquals(3, count(text, SearchQuery("cat", matchCase = true)))
        assertEquals(3, count(text, SearchQuery("cat", wholeWord = true)))
    }

    @Test
    fun plainSearchTakesSymbolsLiterally() {
        assertEquals(1, count("a.b axb", SearchQuery("a.b")))
        assertEquals("(x) (x)", replace("$1 $1", SearchQuery("$1"), "(x)"))
        assertEquals("$1", replace("a", SearchQuery("a"), "$1"))
    }

    @Test
    fun regexReplacementUsesGroups() {
        val query = SearchQuery("(\\w+)@(\\w+)", regex = true)
        assertEquals("home at me\t!", replace("me@home!", query, "$2 at $1\\t"))
        assertEquals("$", replace("me@home", query, "$$"))
    }

    @Test
    fun regexAnchorsWorkPerLine() {
        assertEquals("> a\n> b", replace("a\nb", SearchQuery("^", regex = true), "> "))
        assertEquals(1, count("a\nb", SearchQuery("^b$", regex = true)))
    }

    @Test
    fun badPatternsAreReported() {
        assertIs<SearchResult.InvalidPattern>(search.findAll("a", SearchQuery("(", regex = true)))
    }

    @Test
    fun runawayPatternsStop() {
        val quick = TextSearch(timeLimit = 100.milliseconds)
        assertEquals(SearchResult.TooComplex, quick.findAll("a".repeat(60) + "!", SearchQuery("(a|aa)+\\1b", regex = true)))
    }

    @Test
    fun replacesOnlyTheChosenMatch() {
        val result = search.replaceAll("a a a", SearchQuery("a"), "b", only = TextMatch(2, 3))
        assertEquals(listOf(TextEdit(2, 3, "b")), assertIs<ReplaceResult.Done>(result).edits)
    }
}
