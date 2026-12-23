package dev.nikhil.notepad.text

data class TextStatistics(val characters: Int, val words: Int, val lines: Int) {
    companion object {
        /** Counts characters as code points, so an emoji is one and not two. */
        fun of(text: Rope, start: Int = 0, end: Int = text.length): TextStatistics {
            var characters = 0
            var words = 0
            var lines = 1
            var inWord = false
            text.forEachChunk(start, end) { chunk, from, to ->
                for (index in from until to) {
                    val char = chunk[index]
                    if (!char.isLowSurrogate()) characters++
                    if (char == '\n') lines++
                    if (char.isWhitespace()) {
                        inWord = false
                    } else if (!inWord) {
                        inWord = true
                        words++
                    }
                }
            }
            return TextStatistics(characters, words, lines)
        }
    }
}

object TextExport {

    /** A standalone web page with highlighting. It has no scripts and follows the light or dark setting. */
    fun toHtml(text: Rope, title: String, language: Language, lineNumbers: Boolean): String {
        val out = StringBuilder(text.length + 1024)
        out.append("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title>").appendEscaped(title)
        out.append("</title>\n<style>\n").append(STYLE).append("</style>\n</head>\n<body>\n<pre>")
        var state = LineLexer.START
        val digits = text.lineCount.toString().length
        for (line in 0 until text.lineCount) {
            val content = text.lineText(line)
            if (lineNumbers) out.append("<span class=\"n\">").append((line + 1).toString().padStart(digits)).append("</span>  ")
            val lexer = language.lexer
            if (lexer == null) {
                out.appendEscaped(content)
            } else {
                val result = lexer.tokenize(content, state)
                state = result.endState
                var index = 0
                for (token in result.tokens) {
                    out.appendEscaped(content.substring(index, token.start))
                    out.append("<span class=\"").append(token.type.name.lowercase()).append("\">")
                    out.appendEscaped(content.substring(token.start, token.end)).append("</span>")
                    index = token.end
                }
                out.appendEscaped(content.substring(index))
            }
            out.append('\n')
        }
        return out.append("</pre>\n</body>\n</html>\n").toString()
    }

    private fun StringBuilder.appendEscaped(value: String): StringBuilder {
        for (char in value) when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(char)
        }
        return this
    }

    private val STYLE = """
        :root { color-scheme: light dark; }
        body { margin: 24px; background: light-dark(#ffffff, #1b1c1f); color: light-dark(#1b1c1f, #e4e4e7); }
        pre { font: 14px/1.5 ui-monospace, Menlo, Consolas, monospace; white-space: pre-wrap; }
        .n { color: light-dark(#8a8d94, #74777f); user-select: none; }
        .keyword, .heading { color: light-dark(#7a2f9e, #d3a4f0); }
        .heading, .emphasis { font-weight: 600; }
        .type, .tag { color: light-dark(#0b6a6f, #7fd1d6); }
        .string { color: light-dark(#22703a, #9bd8a5); }
        .number { color: light-dark(#a3470f, #f0b083); }
        .comment { color: light-dark(#6b6e76, #979aa3); font-style: italic; }
        .annotation, .attribute { color: light-dark(#8a5a00, #e6c270); }
        .function, .link { color: light-dark(#1d56b0, #9cc0ff); }
    """.trimIndent() + "\n"
}
