package dev.nikhil.notepad.translate

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class LineTranslatorTest {

    private object Upper : TranslationEngine {
        override val languages = listOf("en", "de", "ja")
        override val deviceLanguage = "en"
        override val credit = ""
        override val privacyNote = ""
        override val megabytesPerLanguage = 1
        override suspend fun identify(text: String) = "en"
        override suspend fun installed() = languages.toSet()
        override suspend fun install(language: String) = Unit
        override suspend fun remove(language: String) = Unit
        override suspend fun translate(text: String, from: String, to: String) = "<${text.uppercase()}>"
    }

    /** Cuts after every full stop. */
    private val lines = LineTranslator(Upper) { text ->
        Regex("""[^.\s][^.]*\.?""").findAll(text).map { it.range }.toList()
    }

    private suspend fun german(line: String) = lines.translate(line, "en", "de")

    @Test
    fun keepsWhatStandsBeforeAndAfterTheText() = runTest {
        assertEquals("  - <MILK>  ", german("  - milk  "))
        assertEquals("12. <EGGS>", german("12. eggs"))
        assertEquals("- [x] <BREAD>", german("- [x] bread"))
        assertEquals("## <SHOPPING>", german("## shopping"))
        assertEquals("> <A QUOTE>", german("> a quote"))
        assertEquals("<MILK>\r", german("milk\r"))
    }

    @Test
    fun leavesLinesWithoutWordsAlone() = runTest {
        for (line in listOf("", "   ", "-----", "12:30", "- ")) assertEquals(line, german(line))
    }

    @Test
    fun translatesSentencesOneAtATime() = runTest {
        assertEquals("<ONE.> <TWO.>", german("One. Two."))
        assertEquals("<ONE.><TWO.>", lines.translate("One. Two.", "en", "ja"))
    }
}
