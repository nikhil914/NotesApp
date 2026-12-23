package dev.nikhil.notepad.narrator

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTextTest {

    private fun english(text: String) = SpeechText.prepare(text, "en-US")

    @Test
    fun writesOutAbbreviations() {
        assertEquals(
            "Missus Dalloway lived at number 5 Saint James Street, approximately 3 kilometers away.",
            english("Mrs. Dalloway lived at No. 5 St. James St., approx. 3 km away."),
        )
        assertEquals("Fruit, for example, apples, that is, food.", english("Fruit, e.g. apples, i.e. food."))
        assertEquals("No. That is all.", english("No. That is all."))
    }

    @Test
    fun writesOutMoneyAndUnits() {
        assertEquals("It cost 3 dollars and 50 cents.", english("It cost \$3.50."))
        assertEquals("It cost 1 pound.", english("It cost £1."))
        assertEquals("They paid 1200 rupees, then 2.5 million dollars.", english("They paid ₹1,200, then \$2.5m."))
        assertEquals("It was 30 percent of 5 to 7 kilograms.", english("It was 30% of 5–7 kg."))
    }

    @Test
    fun readsHeadings() {
        assertEquals("Chapter 14.", english("CHAPTER XIV").replace("CHAPTER", "Chapter"))
        assertEquals("The Storm.", english("The Storm"))
        assertEquals("NASA and the Great Escape.", english("NASA and the GREAT ESCAPE"))
    }

    @Test
    fun removesMarkup() {
        assertEquals("A bold claim.", english("A **bold** claim.[12]"))
        assertEquals("see example.com for more", SpeechText.tidy("see https://www.example.com/a/b?c for\n more"))
        assertEquals("interesting", SpeechText.tidy("inter-\nesting"))
        assertEquals("Milk", SpeechText.tidy("- Milk"))
        assertEquals("snake_case_name", SpeechText.tidy("snake_case_name"))
        assertEquals("2 * 3 * 4", SpeechText.tidy("2 * 3 * 4"))
    }

    @Test
    fun leavesOtherLanguagesAlone() {
        assertEquals("Er kostet 5 km & mehr.", SpeechText.prepare("Er kostet 5 km & mehr.", "de"))
        assertEquals("वह चला गया।", SpeechText.prepare("वह चला गया।", "hi"))
    }

    @Test
    fun guessesTheLanguage() {
        assertEquals("en", LanguageGuess.of("The rain fell and the town was quiet."))
        assertEquals("es", LanguageGuess.of("El hombre no sabe que los perros se han ido por la noche."))
        assertEquals("de", LanguageGuess.of("Der Mann ist nicht in das Haus gegangen."))
        assertEquals("hi", LanguageGuess.of("वह चला गया।", hint = "en"))
        assertEquals("ta", LanguageGuess.of("அவன் சென்றான்"))
        assertEquals("fi", LanguageGuess.of("Sataa vettä.", hint = "fi-FI"))
        assertEquals("ja", LanguageGuess.of("彼は東京へ行った"))
        assertEquals("en", LanguageGuess.of("123"))
    }
}
