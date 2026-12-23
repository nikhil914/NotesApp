package dev.nikhil.notepad.narrator

/**
 * Writes text the way it is said, for voices that only know plain sentences. Device and online voices
 * have rules of their own and get the text through [tidy] alone.
 */
object SpeechText {

    /** Full preparation. Abbreviations are only expanded in English. */
    fun prepare(text: String, language: String): String {
        var result = tidy(text)
        if (language.substringBefore('-').lowercase() == "en") {
            for ((pattern, replacement) in ENGLISH) result = pattern.replace(result, replacement)
            result = CAPITALS.replace(result) { match -> if (match.value.any { it in "AEIOUY" }) match.value.lowercase().capitalized() else match.value }
        }
        result = result.replace(SPACES, " ").trim()
        // Without a closing mark the voice often cuts off the last word.
        return if (result.isNotEmpty() && result.last().isLetterOrDigit()) "$result." else result
    }

    /** Removes what nobody would read aloud: markup, footnote marks, line breaks and full web addresses. */
    fun tidy(text: String): String {
        var result = text
        for ((pattern, replacement) in ANY_LANGUAGE) result = pattern.replace(result, replacement)
        return result.trim()
    }

    private fun String.capitalized() = replaceFirstChar { it.uppercaseChar() }

    private fun amount(whole: String, cents: String, unit: Pair<String, String>, small: Pair<String, String>?): String {
        val main = "$whole ${if (whole == "1") unit.first else unit.second}"
        val rest = cents.toIntOrNull() ?: 0
        if (rest == 0 || small == null) return main
        return "$main and $rest ${if (rest == 1) small.first else small.second}"
    }

    private fun roman(text: String): Int {
        val values = text.uppercase().map { ROMAN.getValue(it) }
        return values.indices.sumOf { if (it + 1 < values.size && values[it] < values[it + 1]) -values[it] else values[it] }
    }

    private val ROMAN = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)
    private val SPACES = Regex("""\s+""")
    private val CAPITALS = Regex("""\b[A-Z]{5,}\b""")

    private val CURRENCIES = mapOf(
        "$" to (("dollar" to "dollars") to ("cent" to "cents")),
        "£" to (("pound" to "pounds") to ("penny" to "pence")),
        "€" to (("euro" to "euros") to ("cent" to "cents")),
        "₹" to (("rupee" to "rupees") to ("paisa" to "paise")),
    )

    private val UNITS = mapOf(
        "km/h" to "kilometers per hour", "kph" to "kilometers per hour", "mph" to "miles per hour",
        "km" to "kilometers", "cm" to "centimeters", "mm" to "millimeters", "kg" to "kilograms", "mg" to "milligrams",
        "ml" to "milliliters", "lbs" to "pounds", "lb" to "pounds", "oz" to "ounces", "ft" to "feet",
        "MB" to "megabytes", "GB" to "gigabytes", "kB" to "kilobytes", "°C" to "degrees Celsius", "°F" to "degrees Fahrenheit",
        "hrs" to "hours", "hr" to "hours", "mins" to "minutes", "min" to "minutes", "secs" to "seconds", "sec" to "seconds",
    )

    private val ANY_LANGUAGE: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // Footnote marks such as [12]
        Regex("""\[\d{1,3}]""") to { _ -> "" },
        // [label](address)
        Regex("""\[([^\]\n]+)]\([^)\s]+\)""") to { it.groupValues[1] },
        Regex("""https?://(?:www\.)?([^\s/]+)\S*""") to { it.groupValues[1].trimEnd('.', ',', ')') },
        Regex("""(?<![\p{L}\p{N}])([*_~`]{1,3})(\S(?:[^\n]*?\S)?)\1(?![\p{L}\p{N}])""") to { it.groupValues[2] },
        Regex("""^\s*(?:#{1,6}|>|[•*-])\s+""") to { _ -> "" },
        // A word that was split at the end of a wrapped line
        Regex("""(\p{Ll})-\n\s*(\p{Ll})""") to { it.groupValues[1] + it.groupValues[2] },
        SPACES to { _ -> " " },
    )

    private fun word(short: String, long: String): Pair<Regex, (MatchResult) -> String> = Regex("""\b$short\.""") to { _ -> long }

    private val ENGLISH: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("""([$£€₹])\s?(\d+(?:,\d+)*)(?:\.(\d{1,2}))?(?:\s?(million|billion|trillion|thousand|m|bn|k)\b)?""") to { match ->
            val (sign, whole, cents, scale) = match.destructured
            val (unit, small) = CURRENCIES.getValue(sign)
            val size = when (scale) {
                "m" -> "million"
                "bn" -> "billion"
                "k" -> "thousand"
                else -> scale
            }
            val number = whole.replace(",", "")
            if (size.isEmpty()) amount(number, cents.padEnd(2, '0'), unit, small) else "$number${if (cents.isEmpty()) "" else ".$cents"} $size ${unit.second}"
        },
        Regex("""(\d)\s?%""") to { "${it.groupValues[1]} percent" },
        Regex("""(\d)\s?(km/h|kph|mph|km|cm|mm|kg|mg|ml|lbs|lb|oz|ft|MB|GB|kB|°C|°F|hrs|hr|mins|min|secs|sec)\b""") to {
            "${it.groupValues[1]} ${UNITS.getValue(it.groupValues[2])}"
        },
        Regex("""\b(Chapter|Part|Book|Volume|Act|Section)\s+([IVXLC]+)\b""", RegexOption.IGNORE_CASE) to {
            if (it.groupValues[2] == it.groupValues[2].uppercase()) "${it.groupValues[1]} ${roman(it.groupValues[2])}" else it.value
        },
        Regex("""\b(?:No|no|Nos)\.\s?(?=\d)""") to { _ -> "number " },
        // "James St." is a street, "St. James" is a saint.
        Regex("""(\p{Lu}\p{Ll}+) St\.(?=\s*(?:[,;:)]|\p{Ll}|$))""") to { "${it.groupValues[1]} Street" },
        Regex("""\bSt\.\s(?=\p{Lu})""") to { _ -> "Saint " },
        word("Mrs", "Missus"), word("Mr", "Mister"), word("Dr", "Doctor"), word("Prof", "Professor"), word("Capt", "Captain"),
        word("Lt", "Lieutenant"), word("Sgt", "Sergeant"), word("Col", "Colonel"), word("Gen", "General"), word("Rev", "Reverend"),
        word("Jr", "Junior"), word("Sr", "Senior"), word("Mt", "Mount"), word("Ave", "Avenue"), word("Rd", "Road"),
        word("approx", "approximately"), word("vs", "versus"), word("Vol", "Volume"), word("vol", "volume"), word("Fig", "Figure"),
        word("fig", "figure"),
        Regex("""\bpp?\.\s?(?=\d)""") to { if (it.value.startsWith("pp")) "pages " else "page " },
        Regex("""\be\.g\.,?""", RegexOption.IGNORE_CASE) to { _ -> "for example," },
        Regex("""\bi\.e\.,?""", RegexOption.IGNORE_CASE) to { _ -> "that is," },
        Regex("""\betc\.""") to { _ -> "et cetera" },
        Regex("""\s?&\s?""") to { _ -> " and " },
        Regex("""(\d)\s?[–-]\s?(\d)""") to { "${it.groupValues[1]} to ${it.groupValues[2]}" },
        Regex("""\s?[=]\s?""") to { _ -> " equals " },
        Regex("""\s?\+\s?(?=\d)""") to { _ -> " plus " },
        // Long dashes and dots are where a reader takes a breath.
        Regex("""\s?(?:—|–|--)\s?""") to { _ -> ", " },
        Regex("""\.{3,}|(?:\. ){2,}\.""") to { _ -> "…" },
    )
}
