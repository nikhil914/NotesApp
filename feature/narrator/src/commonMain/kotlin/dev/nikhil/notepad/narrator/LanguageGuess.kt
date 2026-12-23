package dev.nikhil.notepad.narrator

/** Finds the language of a text well enough to pick a pronunciation. */
object LanguageGuess {

    /** @param hint language named by the book, used when the letters do not rule it out. */
    fun of(text: String, hint: String? = null): String {
        val sample = text.take(SAMPLE)
        val counts = HashMap<String, Int>()
        for (char in sample) script(char)?.let { counts[it] = (counts[it] ?: 0) + 1 }
        val script = counts.maxByOrNull { it.value }?.key ?: return hint?.main() ?: "en"
        val hinted = hint?.main()
        if (hinted != null && (LANGUAGES[script]?.contains(hinted) ?: (script == hinted))) return hinted
        // Japanese mixes Chinese characters with its own.
        if (script == "zh" && "ja" in counts) return "ja"
        if (script == "cyrillic") return if (sample.any { it in "іїєґІЇЄҐ" }) "uk" else "ru"
        return if (script == "latin") latin(sample) else script
    }

    private fun latin(sample: String): String {
        val words = sample.lowercase().split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }
        val best = COMMON_WORDS.maxBy { (_, common) -> words.count { it in common } }
        val hits = words.count { it in best.value }
        return if (hits * 12 >= words.size && hits > 0) best.key else "en"
    }

    private fun String.main() = lowercase().replace('_', '-').substringBefore('-').takeIf { it.length in 2..3 }

    private fun script(char: Char): String? = when (char.code) {
        in 0x41..0x5A, in 0x61..0x7A, in 0xC0..0x24F, in 0x1E00..0x1EFF -> "latin"
        in 0x370..0x3FF -> "el"
        in 0x400..0x52F -> "cyrillic"
        in 0x590..0x5FF -> "he"
        in 0x600..0x6FF -> "ar"
        in 0x900..0x97F -> "hi"
        in 0x980..0x9FF -> "bn"
        in 0xA80..0xAFF -> "gu"
        in 0xB80..0xBFF -> "ta"
        in 0xC00..0xC7F -> "te"
        in 0xC80..0xCFF -> "kn"
        in 0xD00..0xD7F -> "ml"
        in 0xE00..0xE7F -> "th"
        in 0x3040..0x30FF -> "ja"
        in 0x4E00..0x9FFF -> "zh"
        in 0xAC00..0xD7AF, in 0x1100..0x11FF -> "ko"
        else -> null
    }

    private const val SAMPLE = 2_000

    /** Languages that share a script. A script that is missing here belongs to one language. */
    private val LANGUAGES = mapOf(
        "latin" to setOf(
            "en", "cs", "da", "de", "es", "et", "fi", "fr", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "sk", "sl",
            "sv", "tr", "vi", "no", "nb", "ca", "ms", "sw",
        ),
        "cyrillic" to setOf("ru", "uk", "bg", "sr", "be"),
        "hi" to setOf("hi", "mr", "ne", "sa"),
        "ar" to setOf("ar", "fa", "ur"),
        "zh" to setOf("zh", "ja"),
        "ja" to setOf("ja"),
    )

    private val COMMON_WORDS = mapOf(
        "en" to setOf("the", "and", "of", "to", "was", "that", "he", "she", "it", "with", "is", "you"),
        "es" to setOf("el", "los", "las", "que", "una", "por", "con", "para", "del", "no", "se", "y"),
        "fr" to setOf("le", "les", "des", "et", "une", "dans", "que", "est", "pas", "pour", "il", "elle"),
        "de" to setOf("der", "die", "das", "und", "nicht", "ein", "eine", "ist", "mit", "sie", "den", "zu"),
        "it" to setOf("il", "che", "di", "una", "per", "non", "con", "della", "gli", "sono", "era", "e"),
        "pt" to setOf("o", "os", "uma", "não", "para", "com", "que", "do", "da", "em", "ele", "ela"),
        "nl" to setOf("het", "een", "van", "en", "niet", "dat", "zijn", "met", "voor", "hij", "ik", "de"),
    )
}
