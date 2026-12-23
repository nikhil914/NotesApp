package dev.nikhil.notepad.text

enum class TokenType { Keyword, Type, String, Number, Comment, Annotation, Function, Tag, Attribute, Heading, Emphasis, Link }

/** `[start, end)` within one line. */
data class Token(val start: Int, val end: Int, val type: TokenType)

/** Tokens of a line, plus the state the next line starts in. */
class LineTokens(val tokens: List<Token>, val endState: Int)

/** Highlights one line at a time. State [START] means "outside any multi-line construct". */
fun interface LineLexer {
    fun tokenize(line: String, state: Int): LineTokens

    companion object {
        const val START = 0
    }
}

/** A language the editor knows. [lineComment] also drives the toggle-comment command. */
class Language internal constructor(
    val id: String,
    val label: String,
    val extensions: Set<String>,
    val lineComment: String? = null,
    internal val fileNames: Set<String> = emptySet(),
    val lexer: LineLexer? = null,
)

object Languages {
    val PlainText = Language("text", "Plain text", setOf("txt", "text", "log"))

    private const val C_LIKE_CONTROL =
        "break case catch const continue default do else enum finally for goto if return switch throw try while"

    val all: List<Language> = listOf(
        PlainText,
        Language("c", "C / C++", setOf("c", "h", "cpp", "cc", "cxx", "hpp", "hh", "ino"), "//", lexer = CodeLexer(
            keywords = "$C_LIKE_CONTROL alignas alignof asm auto class concept constexpr consteval co_await co_return " +
                "co_yield decltype delete explicit export extern false final friend inline mutable namespace new noexcept " +
                "nullptr operator override private protected public register requires sizeof static static_assert struct " +
                "template this true typedef typeid typename union using virtual volatile",
            types = "bool char double float int long short signed unsigned void size_t string vector wchar_t int8_t " +
                "int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t",
            directives = '#',
        )),
        Language("csharp", "C#", setOf("cs"), "//", lexer = CodeLexer(
            keywords = "$C_LIKE_CONTROL abstract as async await base checked class delegate event explicit extern false " +
                "fixed foreach get implicit in init interface internal is lock namespace new null operator out override " +
                "params partial private protected public readonly record ref required sealed set sizeof stackalloc static " +
                "struct this true typeof unchecked unsafe using value var virtual volatile when where with yield",
            types = "bool byte char decimal double dynamic float int long nint object sbyte short string uint ulong ushort void",
            directives = '#',
        )),
        Language("css", "CSS", setOf("css", "scss", "less"), lexer = CssLexer),
        Language("go", "Go", setOf("go"), "//", lexer = CodeLexer(
            keywords = "break case chan const continue default defer else fallthrough false for func go goto if import " +
                "interface iota map nil package range return select struct switch true type var",
            types = "any bool byte complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint " +
                "uint8 uint16 uint32 uint64 uintptr",
            multiLineStrings = listOf("`"),
        )),
        Language("html", "HTML", setOf("html", "htm", "xhtml", "vue", "svelte"), lexer = MarkupLexer),
        Language("ini", "INI / Properties", setOf("ini", "properties", "conf", "cfg", "toml", "env", "editorconfig"), "#",
            fileNames = setOf(".gitconfig", ".env", ".editorconfig"), lexer = KeyValueLexer("=", "#;")),
        Language("java", "Java", setOf("java"), "//", lexer = CodeLexer(
            keywords = "$C_LIKE_CONTROL abstract assert class exports extends false final implements import instanceof " +
                "interface module native new null package permits private protected public record requires sealed static " +
                "strictfp super synchronized this throws transient true var volatile yield",
            types = "boolean byte char double float int long short void",
            multiLineStrings = listOf("\"\"\""),
            annotations = true,
        )),
        Language("javascript", "JavaScript / TypeScript", setOf("js", "mjs", "cjs", "jsx", "ts", "tsx", "mts"), "//", lexer = CodeLexer(
            keywords = "$C_LIKE_CONTROL abstract as async await class debugger declare delete export extends false from " +
                "function get implements import in infer instanceof interface is keyof let namespace new null of private " +
                "protected public readonly satisfies set static super this true type typeof undefined var void with yield",
            types = "any bigint boolean never number object string symbol unknown",
            multiLineStrings = listOf("`"),
            annotations = true,
        )),
        Language("json", "JSON", setOf("json", "jsonc", "json5", "webmanifest"), lexer = JsonLexer),
        Language("kotlin", "Kotlin", setOf("kt", "kts"), "//", lexer = CodeLexer(
            keywords = "abstract actual annotation as break by catch class companion const constructor context continue " +
                "crossinline data do else enum expect external false final finally for fun if import in infix init inline " +
                "inner interface internal is lateinit noinline null object open operator out override package private " +
                "protected public reified return sealed super suspend tailrec this throw true try typealias val value " +
                "var vararg when where while",
            types = "Any Boolean Byte Char Double Float Int Long Nothing Short String Unit",
            multiLineStrings = listOf("\"\"\""),
            annotations = true,
            nestedComments = true,
        )),
        Language("markdown", "Markdown", setOf("md", "markdown", "mdx"), lexer = MarkdownLexer),
        Language("php", "PHP", setOf("php"), "//", lexer = CodeLexer(
            keywords = "$C_LIKE_CONTROL abstract and array as callable class clone declare echo elseif empty endfor " +
                "endforeach endif endswitch endwhile extends false final fn foreach function global implements include " +
                "include_once instanceof insteadof interface isset list match namespace new null or parent print private " +
                "protected public readonly require require_once self static trait true unset use var xor yield",
            types = "bool float int iterable mixed never object string void",
            lineComments = listOf("//", "#"),
        )),
        Language("python", "Python", setOf("py", "pyw", "pyi"), "#", lexer = CodeLexer(
            keywords = "False None True and as assert async await break case class continue def del elif else except " +
                "finally for from global if import in is lambda match nonlocal not or pass raise return try while with yield",
            types = "bool bytes dict float frozenset int list object set str tuple",
            lineComments = listOf("#"), blockComment = null,
            multiLineStrings = listOf("\"\"\"", "'''"),
            annotations = true,
        )),
        Language("ruby", "Ruby", setOf("rb", "rake", "gemspec"), "#", setOf("Gemfile", "Rakefile", "Podfile"), CodeLexer(
            keywords = "BEGIN END alias and begin break case class def defined do else elsif end ensure false for if in " +
                "module next nil not or redo rescue retry return self super then true undef unless until when while yield",
            lineComments = listOf("#"), blockComment = null,
        )),
        Language("rust", "Rust", setOf("rs"), "//", lexer = CodeLexer(
            keywords = "as async await break const continue crate dyn else enum extern false fn for if impl in let loop " +
                "match mod move mut pub ref return self Self static struct super trait true type unsafe use where while",
            types = "bool char f32 f64 i8 i16 i32 i64 i128 isize str u8 u16 u32 u64 u128 usize String Vec Option Result Box",
            stringQuotes = "\"", nestedComments = true,
        )),
        Language("shell", "Shell", setOf("sh", "bash", "zsh", "fish"), "#",
            setOf(".bashrc", ".zshrc", ".profile", "Dockerfile", "Makefile"), CodeLexer(
                keywords = "case do done elif else esac export fi for function if in local readonly return select set " +
                    "shift source then trap unset until while echo exit cd FROM RUN CMD COPY ADD ENV ARG WORKDIR " +
                    "ENTRYPOINT EXPOSE USER VOLUME LABEL",
                lineComments = listOf("#"), blockComment = null, commentNeedsSpaceBefore = true,
            )),
        Language("sql", "SQL", setOf("sql"), "--", lexer = CodeLexer(
            keywords = "add all alter and as asc begin between by case check column commit constraint create cross database " +
                "default delete desc distinct drop else end exists false foreign from full group having if in index inner " +
                "insert into is join key left like limit not null offset on or order outer primary references returning " +
                "right rollback select set table then transaction true union unique update using values view when where with",
            types = "bigint blob boolean char date datetime decimal double float int integer numeric real serial smallint " +
                "text time timestamp uuid varchar",
            lineComments = listOf("--"), ignoreCase = true,
        )),
        Language("swift", "Swift", setOf("swift"), "//", lexer = CodeLexer(
            keywords = "actor any as associatedtype async await break case catch class continue default defer deinit do " +
                "else enum extension fallthrough false fileprivate final for func get guard if import in indirect init " +
                "inout internal is lazy let mutating nil nonisolated open operator override private protocol public " +
                "repeat required rethrows return self Self set some static struct subscript super switch throw throws " +
                "true try typealias unowned var weak where while",
            types = "Any Array Bool Character Dictionary Double Float Int Set String UInt Void",
            multiLineStrings = listOf("\"\"\""), annotations = true, stringQuotes = "\"", nestedComments = true,
        )),
        Language("xml", "XML", setOf("xml", "svg", "plist", "xsd", "xsl", "xaml", "csproj", "iml"), lexer = MarkupLexer),
        Language("yaml", "YAML", setOf("yml", "yaml"), "#", lexer = KeyValueLexer(":", "#")),
    )

    fun byId(id: String?): Language = all.firstOrNull { it.id == id } ?: PlainText

    fun forFileName(name: String): Language {
        all.firstOrNull { name in it.fileNames }?.let { return it }
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty()) return PlainText
        return all.firstOrNull { extension in it.extensions } ?: PlainText
    }
}
