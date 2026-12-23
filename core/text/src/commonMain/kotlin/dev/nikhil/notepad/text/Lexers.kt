package dev.nikhil.notepad.text

import dev.nikhil.notepad.text.LineLexer.Companion.START

/**
 * Lexer for languages with words, quotes and comments. The state is [START], the nesting depth of
 * a block comment (1 to 99), or 100 plus the index of the open multi-line string.
 */
internal class CodeLexer(
    keywords: String,
    types: String = "",
    private val lineComments: List<String> = listOf("//"),
    private val blockComment: Pair<String, String>? = "/*" to "*/",
    private val multiLineStrings: List<String> = emptyList(),
    private val stringQuotes: String = "\"'",
    private val annotations: Boolean = false,
    private val directives: Char? = null,
    private val nestedComments: Boolean = false,
    private val commentNeedsSpaceBefore: Boolean = false,
    private val ignoreCase: Boolean = false,
) : LineLexer {

    private val keywordSet = keywords.split(' ').toHashSet()
    private val typeSet = types.split(' ').filter { it.isNotEmpty() }.toHashSet()

    override fun tokenize(line: String, state: Int): LineTokens {
        val tokens = ArrayList<Token>()
        var index = 0
        var current = state
        if (current == START && directives != null) {
            val first = line.indexOfFirst { !it.isWhitespace() }
            if (first >= 0 && line[first] == directives) {
                index = line.wordEnd(first + 1)
                tokens += Token(first, index, TokenType.Annotation)
            }
        }
        while (index < line.length) {
            if (current in 1 until STRING_BASE) {
                val end = commentEnd(line, index, current)
                tokens += Token(index, end.first, TokenType.Comment)
                index = end.first
                current = end.second
                continue
            }
            if (current >= STRING_BASE) {
                val quote = multiLineStrings[current - STRING_BASE]
                val end = closing(line, index, quote)
                tokens += Token(index, end ?: line.length, TokenType.String)
                if (end == null) return LineTokens(tokens, current)
                index = end
                current = START
                continue
            }
            val char = line[index]
            val multi = multiLineStrings.indexOfFirst { line.startsWith(it, index) }
            when {
                lineComments.any { line.startsWith(it, index) } &&
                    (!commentNeedsSpaceBefore || index == 0 || line[index - 1].isWhitespace()) -> {
                    tokens += Token(index, line.length, TokenType.Comment)
                    return LineTokens(tokens, START)
                }
                blockComment != null && line.startsWith(blockComment.first, index) -> {
                    val end = commentEnd(line, index + blockComment.first.length, 1)
                    tokens += Token(index, end.first, TokenType.Comment)
                    index = end.first
                    current = end.second
                }
                multi >= 0 -> {
                    val quote = multiLineStrings[multi]
                    val end = closing(line, index + quote.length, quote)
                    tokens += Token(index, end ?: line.length, TokenType.String)
                    if (end == null) return LineTokens(tokens, STRING_BASE + multi)
                    index = end
                }
                char in stringQuotes -> {
                    val end = closing(line, index + 1, char.toString()) ?: line.length
                    tokens += Token(index, end, TokenType.String)
                    index = end
                }
                char.isDigit() -> {
                    val end = line.numberEnd(index)
                    tokens += Token(index, end, TokenType.Number)
                    index = end
                }
                annotations && char == '@' && index + 1 < line.length && line[index + 1].isLetter() -> {
                    val end = line.wordEnd(index + 1)
                    tokens += Token(index, end, TokenType.Annotation)
                    index = end
                }
                char.isLetter() || char == '_' || char == '$' -> {
                    val end = line.wordEnd(index)
                    val word = line.substring(index, end).let { if (ignoreCase) it.lowercase() else it }
                    val type = when {
                        word in keywordSet -> TokenType.Keyword
                        word in typeSet -> TokenType.Type
                        end < line.length && line[end] == '(' -> TokenType.Function
                        else -> null
                    }
                    if (type != null) tokens += Token(index, end, type)
                    index = end
                }
                else -> index++
            }
        }
        return LineTokens(tokens, current)
    }

    private fun commentEnd(line: String, from: Int, depthBefore: Int): Pair<Int, Int> {
        val (open, close) = blockComment ?: return line.length to START
        var depth = depthBefore
        var index = from
        while (index < line.length) {
            if (line.startsWith(close, index)) {
                index += close.length
                if (--depth == 0) return index to START
            } else if (nestedComments && depth < STRING_BASE - 1 && line.startsWith(open, index)) {
                index += open.length
                depth++
            } else {
                index++
            }
        }
        return line.length to depth
    }

    private companion object {
        const val STRING_BASE = 100
    }
}

internal object JsonLexer : LineLexer {
    override fun tokenize(line: String, state: Int): LineTokens {
        val tokens = ArrayList<Token>()
        var index = 0
        while (index < line.length) {
            val char = line[index]
            index = when {
                char == '"' -> {
                    val end = closing(line, index + 1, "\"") ?: line.length
                    val isKey = line.substring(end).trimStart().startsWith(":")
                    tokens += Token(index, end, if (isKey) TokenType.Attribute else TokenType.String)
                    end
                }
                char.isDigit() -> line.numberEnd(index).also { tokens += Token(index, it, TokenType.Number) }
                char.isLetter() -> line.wordEnd(index).also {
                    if (line.substring(index, it) in LITERALS) tokens += Token(index, it, TokenType.Keyword)
                }
                line.startsWith("//", index) -> line.length.also { tokens += Token(index, it, TokenType.Comment) }
                else -> index + 1
            }
        }
        return LineTokens(tokens, START)
    }

    private val LITERALS = setOf("true", "false", "null")
}

/** XML and HTML. State 1 is inside a comment, 2 inside a tag. */
internal object MarkupLexer : LineLexer {
    private const val COMMENT = 1
    private const val TAG = 2

    override fun tokenize(line: String, state: Int): LineTokens {
        val tokens = ArrayList<Token>()
        var index = 0
        var current = state
        while (index < line.length) {
            when (current) {
                COMMENT -> {
                    val end = line.indexOf("-->", index)
                    val stop = if (end < 0) line.length else end + 3
                    tokens += Token(index, stop, TokenType.Comment)
                    if (end >= 0) current = START
                    index = stop
                }
                TAG -> {
                    val char = line[index]
                    when {
                        char == '>' -> {
                            tokens += Token(index, index + 1, TokenType.Tag)
                            current = START
                            index++
                        }
                        char == '"' || char == '\'' -> {
                            val end = line.indexOf(char, index + 1).let { if (it < 0) line.length else it + 1 }
                            tokens += Token(index, end, TokenType.String)
                            index = end
                        }
                        char.isLetter() || char == '_' || char == ':' || char == '@' -> {
                            val end = nameEnd(line, index + 1)
                            tokens += Token(index, end, TokenType.Attribute)
                            index = end
                        }
                        else -> index++
                    }
                }
                else -> {
                    val open = line.indexOf('<', index)
                    val entity = line.indexOf('&', index)
                    if (entity >= 0 && (open < 0 || entity < open)) {
                        val end = line.indexOf(';', entity)
                        if (end in entity..entity + 10) tokens += Token(entity, end + 1, TokenType.Number)
                        index = if (end in entity..entity + 10) end + 1 else entity + 1
                    } else if (open < 0) {
                        index = line.length
                    } else if (line.startsWith("<!--", open)) {
                        index = open
                        current = COMMENT
                    } else if (open + 1 < line.length && (line[open + 1].isLetter() || line[open + 1] in "/!?")) {
                        val end = nameEnd(line, open + 2)
                        tokens += Token(open, end, TokenType.Tag)
                        index = end
                        current = TAG
                    } else {
                        index = open + 1
                    }
                }
            }
        }
        return LineTokens(tokens, current)
    }

    private fun nameEnd(line: String, from: Int): Int {
        var end = from
        while (end < line.length && (line[end].isLetterOrDigit() || line[end] in "-_:.")) end++
        return minOf(end, line.length)
    }
}

/** State 1 is inside a comment, 2 inside a rule. */
internal object CssLexer : LineLexer {
    private const val COMMENT_FLAG = 1
    private const val RULE = 2

    override fun tokenize(line: String, state: Int): LineTokens {
        val tokens = ArrayList<Token>()
        var index = 0
        var inComment = state and COMMENT_FLAG != 0
        var inRule = state and RULE != 0
        while (index < line.length) {
            val char = line[index]
            when {
                inComment || line.startsWith("/*", index) -> {
                    val end = line.indexOf("*/", if (inComment) index else index + 2)
                    val stop = if (end < 0) line.length else end + 2
                    tokens += Token(index, stop, TokenType.Comment)
                    inComment = end < 0
                    index = stop
                }
                char == '"' || char == '\'' -> {
                    val end = closing(line, index + 1, char.toString()) ?: line.length
                    tokens += Token(index, end, TokenType.String)
                    index = end
                }
                char == '{' -> { inRule = true; index++ }
                char == '}' -> { inRule = false; index++ }
                char == '@' || (!inRule && char in ".#") -> {
                    val end = nameEnd(line, index + 1)
                    tokens += Token(index, end, if (char == '@') TokenType.Keyword else TokenType.Tag)
                    index = end
                }
                inRule && (char.isDigit() || char == '#') -> {
                    val end = nameEnd(line, index + 1)
                    tokens += Token(index, end, TokenType.Number)
                    index = end
                }
                char.isLetter() || char == '-' -> {
                    val end = nameEnd(line, index + 1)
                    val isProperty = inRule && line.substring(end).trimStart().startsWith(":")
                    if (isProperty) tokens += Token(index, end, TokenType.Attribute)
                    else if (!inRule) tokens += Token(index, end, TokenType.Tag)
                    index = end
                }
                else -> index++
            }
        }
        return LineTokens(tokens, (if (inComment) COMMENT_FLAG else 0) or (if (inRule) RULE else 0))
    }

    private fun nameEnd(line: String, from: Int): Int {
        var end = from
        while (end < line.length && (line[end].isLetterOrDigit() || line[end] in "-_%.")) end++
        return end
    }
}

internal class KeyValueLexer(private val separator: String, private val commentMarks: String) : LineLexer {
    override fun tokenize(line: String, state: Int): LineTokens {
        val tokens = ArrayList<Token>()
        val first = line.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return LineTokens(tokens, START)
        if (line[first] in commentMarks) return LineTokens(listOf(Token(first, line.length, TokenType.Comment)), START)
        if (separator == "=" && line[first] == '[') return LineTokens(listOf(Token(first, line.length, TokenType.Heading)), START)
        var index = first
        val split = line.indexOf(separator, first)
        val endsKey = split >= 0 && (separator == "=" || split + 1 == line.length || line[split + 1] == ' ')
        if (endsKey && line[first] !in "\"'") {
            val keyStart = if (line.startsWith("- ", first)) first + 2 else first
            if (keyStart < split) tokens += Token(keyStart, split, TokenType.Attribute)
            index = split + 1
        }
        while (index < line.length) {
            val char = line[index]
            index = when {
                char in commentMarks && line[index - 1].isWhitespace() ->
                    line.length.also { tokens += Token(index, it, TokenType.Comment) }
                char == '"' || char == '\'' ->
                    (closing(line, index + 1, char.toString()) ?: line.length).also { tokens += Token(index, it, TokenType.String) }
                char.isDigit() -> line.numberEnd(index).also { tokens += Token(index, it, TokenType.Number) }
                char.isLetter() -> line.wordEnd(index).also {
                    if (line.substring(index, it).lowercase() in LITERALS) tokens += Token(index, it, TokenType.Keyword)
                }
                else -> index + 1
            }
        }
        return LineTokens(tokens, START)
    }

    private companion object {
        val LITERALS = setOf("true", "false", "null", "yes", "no", "on", "off")
    }
}

/** State 1 is inside a fenced code block. */
internal object MarkdownLexer : LineLexer {
    override fun tokenize(line: String, state: Int): LineTokens {
        val trimmed = line.trimStart()
        val fence = trimmed.startsWith("```") || trimmed.startsWith("~~~")
        if (fence) return LineTokens(whole(line, TokenType.String), if (state == START) 1 else START)
        if (state != START) return LineTokens(whole(line, TokenType.String), state)
        if (trimmed.startsWith("#") && trimmed.trimStart('#').let { it.isEmpty() || it[0] == ' ' }) {
            return LineTokens(whole(line, TokenType.Heading), START)
        }
        if (trimmed.startsWith(">")) return LineTokens(whole(line, TokenType.Comment), START)

        val tokens = ArrayList<Token>()
        var index = line.length - trimmed.length
        val marker = LIST_MARKER.find(trimmed)
        if (marker != null) {
            tokens += Token(index, index + marker.value.length, TokenType.Keyword)
            index += marker.value.length
        }
        while (index < line.length) {
            val char = line[index]
            val end = when (char) {
                '`' -> line.indexOf('`', index + 1).let { if (it < 0) -1 else it + 1 }
                '*', '_' -> emphasisEnd(line, index)
                '[' -> linkEnd(line, index)
                else -> -1
            }
            if (end > index) {
                tokens += Token(index, end, when (char) { '`' -> TokenType.String; '[' -> TokenType.Link; else -> TokenType.Emphasis })
                index = end
            } else {
                index++
            }
        }
        return LineTokens(tokens, START)
    }

    private fun whole(line: String, type: TokenType) = if (line.isEmpty()) emptyList() else listOf(Token(0, line.length, type))

    private fun emphasisEnd(line: String, from: Int): Int {
        if (from > 0 && line[from - 1].isLetterOrDigit()) return -1
        val mark = if (from + 1 < line.length && line[from + 1] == line[from]) line.substring(from, from + 2) else line[from].toString()
        val inner = from + mark.length
        if (inner >= line.length || line[inner].isWhitespace()) return -1
        val end = line.indexOf(mark, inner + 1)
        return if (end < 0) -1 else end + mark.length
    }

    private fun linkEnd(line: String, from: Int): Int {
        val close = line.indexOf("](", from)
        if (close < 0) return -1
        val end = line.indexOf(')', close)
        return if (end < 0) -1 else end + 1
    }

    private val LIST_MARKER = Regex("^([-*+]|\\d+[.)])(?=\\s)")
}

/** Offset after the next unescaped [quote], or null when it is not on this line. */
private fun closing(line: String, from: Int, quote: String): Int? {
    var index = from
    while (index < line.length) {
        if (line[index] == '\\') {
            index += 2
        } else if (line.startsWith(quote, index)) {
            return index + quote.length
        } else {
            index++
        }
    }
    return null
}

private fun String.wordEnd(from: Int): Int {
    var end = from
    while (end < length && (this[end].isLetterOrDigit() || this[end] == '_' || this[end] == '$')) end++
    return end
}

private fun String.numberEnd(from: Int): Int {
    var end = from
    while (end < length) {
        val char = this[end]
        val partOfNumber = char.isLetterOrDigit() || char == '_' ||
            (char == '.' && end + 1 < length && this[end + 1].isDigit()) ||
            (char in "+-" && this[end - 1] in "eE" && !startsWith("0x", from))
        if (!partOfNumber) break
        end++
    }
    return end
}
