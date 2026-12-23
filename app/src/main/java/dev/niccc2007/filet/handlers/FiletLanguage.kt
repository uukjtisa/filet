package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.text.Clusters
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.SimpleAnalyzeManager
import io.github.rosemoe.sora.lang.styling.MappedSpans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.util.Locale

/**
 * A syntax family: enough of a language to colour it correctly, and no more.
 *
 * Deliberately not a grammar. Filet needs "this is a string, that is a comment, those are
 * keywords" across thirty file types, and a TextMate grammar per type would mean shipping
 * and maintaining thirty grammar files to produce the same four colours. Where a real parse
 * matters - smali, in M6 - the handler supplies its own.
 */
data class Syntax(
    val keywords: Set<String>,
    val lineComment: String? = "//",
    val blockStart: String? = "/*",
    val blockEnd: String? = "*/",
    val stringQuotes: String = "\"'",
    /** `#` in shell and Python; kept separate so `#` in a C file is not a comment. */
    val hashComment: Boolean = false,
    val annotationPrefix: Char? = null,
    /** XML and HTML colour tags and attributes rather than keywords. */
    val markup: Boolean = false,
    /**
     * Tables and globals the script API and the language's library provide, coloured apart from
     * the script's own names; a name right after one of them and a dot is its member and is
     * coloured the same (`fs.list`).
     */
    val builtins: Set<String> = emptySet(),
    /** `-- @read` and the rest: a header tag in a line comment is coloured as an annotation. */
    val headerTags: Boolean = false,
) {
    companion object {
        private val C_LIKE = setOf(
            "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
            "return", "class", "interface", "enum", "new", "this", "super", "null", "true", "false",
            "void", "int", "long", "float", "double", "char", "boolean", "byte", "short",
            "public", "private", "protected", "static", "final", "abstract", "try", "catch",
            "finally", "throw", "throws", "import", "package", "extends", "implements", "instanceof",
        )
        private val KOTLIN = C_LIKE + setOf(
            "fun", "val", "var", "when", "is", "as", "object", "companion", "data", "sealed",
            "suspend", "override", "internal", "lateinit", "by", "in", "out", "init", "constructor",
            "typealias", "inline", "reified", "operator", "infix", "vararg", "crossinline", "noinline",
        )
        private val PYTHON = setOf(
            "def", "class", "return", "if", "elif", "else", "for", "while", "break", "continue",
            "import", "from", "as", "with", "try", "except", "finally", "raise", "lambda", "pass",
            "None", "True", "False", "and", "or", "not", "in", "is", "global", "nonlocal", "yield", "async", "await",
        )
        private val LUA = setOf(
            "function", "end", "local", "if", "then", "else", "elseif", "for", "while", "do",
            "repeat", "until", "return", "break", "nil", "true", "false", "and", "or", "not", "in", "pairs", "ipairs",
        )
        /** Filet's API tables and globals, and Lua's library tables and functions. */
        private val LUA_BUILTINS: Set<String> by lazy {
            val api = dev.niccc2007.filet.script.ScriptApi.ENTRIES.map { it.table.ifEmpty { it.name } }
            val std = dev.niccc2007.filet.script.ScriptApi.LUA_STANDARD.map { it.first.substringBefore('.') }
            (api + std).filter { it.isNotEmpty() }.toSet() - LUA
        }
        private val SHELL = setOf(
            "if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac",
            "function", "return", "export", "local", "in", "echo", "cd", "set", "unset", "source",
        )
        private val JS = C_LIKE + setOf(
            "function", "let", "const", "var", "async", "await", "yield", "typeof", "of", "export",
            "from", "undefined", "=>",
        )
        private val SMALI = setOf(
            ".class", ".super", ".method", ".end", ".field", ".line", ".locals", ".registers",
            ".param", ".prologue", ".annotation", ".implements", ".source",
            "invoke-virtual", "invoke-direct", "invoke-static", "invoke-super", "invoke-interface",
            "move-result", "move-result-object", "return-void", "return-object", "const-string",
            "const", "iget", "iput", "sget", "sput", "new-instance", "goto", "if-eqz", "if-nez",
        )

        /** Pick a family from the extension. Unknown means plain text, never a crash. */
        fun forExtension(ext: String): Syntax = when (ext.lowercase(Locale.US)) {
            "kt", "kts" -> Syntax(KOTLIN, annotationPrefix = '@')
            "java" -> Syntax(C_LIKE, annotationPrefix = '@')
            "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs", "swift" -> Syntax(C_LIKE)
            "js", "ts", "jsx", "tsx", "json", "ft_lnk" -> Syntax(JS)
            "py" -> Syntax(PYTHON, lineComment = "#", blockStart = null, blockEnd = null, hashComment = true, annotationPrefix = '@')
            "lua" -> Syntax(LUA, lineComment = "--", blockStart = "--[[", blockEnd = "]]", builtins = LUA_BUILTINS, headerTags = true)
            "sh", "bash", "zsh" -> Syntax(SHELL, lineComment = "#", blockStart = null, blockEnd = null, hashComment = true)
            "smali" -> Syntax(SMALI, lineComment = "#", blockStart = null, blockEnd = null, hashComment = true)
            "xml", "html", "htm", "svg" -> Syntax(emptySet(), lineComment = null, blockStart = "<!--", blockEnd = "-->", markup = true)
            "yml", "yaml", "toml", "ini", "cfg", "conf", "properties", "gitignore" ->
                Syntax(emptySet(), lineComment = "#", blockStart = null, blockEnd = null, hashComment = true)
            "css", "scss" -> Syntax(emptySet(), lineComment = null)
            "sql" -> Syntax(setOf("select", "from", "where", "insert", "update", "delete", "create", "table", "index", "join", "on", "and", "or", "not", "null"), lineComment = "--")
            else -> Syntax(emptySet(), lineComment = null, blockStart = null, blockEnd = null)
        }

        fun isPlain(ext: String): Boolean = forExtension(ext).let {
            it.keywords.isEmpty() && it.lineComment == null && it.blockStart == null && !it.markup
        }
    }
}

/**
 * How a long line is coloured.
 *
 * Bug identified here: a file that is one line - minified JSON, a bundled script - laid out with
 * Wrap lines became thousands of rows on screen, and the editor slowed to a crawl on a 395 KB
 * one-line JSON. The cost was in MEASURING, not drawing: sora measures a line's widths through its
 * colour spans (bold changes a character's width), and every measure walks those spans from the
 * line's start. The first fix left a line past 20,000 characters uncoloured, after VS Code's
 * `editor.maxTokenizationLineLength`, which cost exactly the files that most need colour to be
 * read at all.
 *
 * Decision: a line past [FLAT] characters is coloured with colour alone - [flatten] drops bold and
 * italic - so every character is as wide as in the plain font, and [FiletCodeEditor] measures it as
 * one plain span. Measuring is then the same work as for an uncoloured line, and drawing walks the
 * spans once per frame. Past [COLOURED] a line stays plain: its span list alone would run to tens
 * of megabytes.
 */
object LongLines {
    /** Longer than this, colour only: no bold, no italic, measured without its spans. */
    const val FLAT = 20_000

    /** Longer than this, not coloured at all. */
    const val COLOURED = 1_000_000

    fun coloured(length: Int): Boolean = length <= COLOURED

    fun flat(length: Int): Boolean = length > FLAT

    /** [style] without bold or italic, the styles that change how wide a character is drawn. */
    fun flatten(style: Long): Long = style and (TextStyle.BOLD_BIT or TextStyle.ITALICS_BIT).inv()
}

/**
 * A hand-written highlighter on sora's [SimpleAnalyzeManager].
 *
 * Runs on sora's own analysis thread and checks [SimpleAnalyzeManager.Delegate.isCancelled]
 * every line, so typing in a 40,000-line file cancels the previous pass instead of queueing
 * forty of them.
 */
class FiletAnalyzer(private val syntax: Syntax) : SimpleAnalyzeManager<Unit>() {

    override fun analyze(text: StringBuilder, delegate: Delegate<Unit>): Styles = styles(text) { delegate.isCancelled }

    /**
     * The spans for [text], ended early when [cancelled] says so. Every span starts where a
     * character starts ([Clusters]): a span is drawn as one run, so a span that began on a vowel
     * sign drew the sign without its consonant.
     */
    internal fun styles(text: StringBuilder, cancelled: () -> Boolean): Styles {
        val builder = MappedSpans.Builder(512)
        var line = 0
        var column = 0
        var i = 0
        var inBlockComment = false
        val n = text.length

        /** Whether the line being read is coloured flat. See [LongLines]. */
        var flat = false

        fun styleAt(col: Int, style: Long) = builder.addIfNeeded(line, col, if (flat) LongLines.flatten(style) else style)
        fun span(style: Long) = styleAt(column, style)

        /**
         * Open the line starting at [i] with [first], its first span. A line too long to colour
         * at all is then passed over, leaving [i] on its line break. See [LongLines].
         */
        fun startLine(first: Long) {
            var end = i
            while (end < n && text[end] != '\n') end++
            flat = LongLines.flat(end - i)
            span(first)
            if (LongLines.coloured(end - i)) return
            column += end - i
            i = end
        }

        startLine(NORMAL)
        // a whole tokenizer in a while loop. sue me
        while (i < n) {
            if (cancelled()) break
            val c = text[i]

            if (c == '\n') {
                line++
                column = 0
                i++
                // Every line must start with a span or sora renders it unstyled.
                startLine(if (inBlockComment) COMMENT else NORMAL)
                continue
            }

            if (inBlockComment) {
                val end = syntax.blockEnd
                if (end != null && text.startsWith(end, i)) {
                    inBlockComment = false
                    i += end.length
                    column += end.length
                    span(NORMAL)
                } else {
                    i++
                    column++
                }
                continue
            }

            // block comment start
            val bs = syntax.blockStart
            if (bs != null && text.startsWith(bs, i)) {
                span(COMMENT)
                inBlockComment = true
                i += bs.length
                column += bs.length
                continue
            }

            // line comment
            val lc = syntax.lineComment
            if (lc != null && text.startsWith(lc, i)) {
                span(COMMENT)
                if (syntax.headerTags) {
                    // `-- @read`: the tag stands out from the comment it is in.
                    var j = i + lc.length
                    var at = column + lc.length
                    while (j < n && text[j] == ' ') { j++; at++ }
                    if (j < n && text[j] == '@') {
                        styleAt(at, ANNOTATION)
                        j++; at++
                        while (j < n && text[j].isLetter()) { j++; at++ }
                        styleAt(at, COMMENT)
                    }
                }
                while (i < n && text[i] != '\n') { i++; column++ }
                continue
            }

            // string
            if (syntax.stringQuotes.indexOf(c) >= 0) {
                span(LITERAL)
                val quote = c
                i++; column++
                while (i < n && text[i] != '\n') {
                    if (text[i] == '\\' && i + 1 < n) { i += 2; column += 2; continue }
                    if (text[i] == quote) { i++; column++; break }
                    i++; column++
                }
                span(NORMAL)
                continue
            }

            // number
            if (c.isDigit()) {
                span(LITERAL)
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '.' || text[i] == 'x' || !Clusters.boundary(text, i))) { i++; column++ }
                span(NORMAL)
                continue
            }

            // markup tag
            if (syntax.markup && c == '<') {
                span(HTML_TAG)
                while (i < n && text[i] != '>' && text[i] != '\n') { i++; column++ }
                if (i < n && text[i] == '>') { i++; column++ }
                span(NORMAL)
                continue
            }

            // identifier / keyword / annotation
            if (Character.isLetter(Character.codePointAt(text, i)) || c == '_' || c == '.' || c == syntax.annotationPrefix) {
                val start = i
                val startCol = column
                if (c == syntax.annotationPrefix) { i++; column++ }
                while (i < n && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '-' ||
                        Character.isLetterOrDigit(Character.codePointAt(text, i)) || !Clusters.boundary(text, i) ||
                        (text[i] == '.' && syntax.keywords.any { k -> k.startsWith(".") }))
                ) { i++; column++ }
                if (i == start) { i++; column++; continue }
                val word = text.substring(start, i)
                val style = when {
                    syntax.annotationPrefix != null && word.firstOrNull() == syntax.annotationPrefix -> ANNOTATION
                    word in syntax.keywords -> KEYWORD
                    word.lowercase(Locale.US) in syntax.keywords -> KEYWORD
                    syntax.builtins.isNotEmpty() && (word in syntax.builtins || ownerOf(text, start) in syntax.builtins) -> FUNCTION
                    else -> NORMAL
                }
                styleAt(startCol, style)
                if (style != NORMAL) span(NORMAL)
                continue
            }

            if (!c.isLetterOrDigit() && !c.isWhitespace()) {
                span(OPERATOR)
                val e = Clusters.end(text, i)
                column += e - i
                i = e
                span(NORMAL)
                continue
            }

            i++
            column++
        }

        builder.determine(line)
        return Styles(builder.build())
    }

    /** The name before a dot that ends right before [start], or null: `fs` for `fs.list`. */
    private fun ownerOf(text: StringBuilder, start: Int): String? {
        if (start < 2 || text[start - 1] != '.') return null
        var j = start - 1
        while (j > 0 && (text[j - 1].isLetterOrDigit() || text[j - 1] == '_')) j--
        return if (j < start - 1) text.substring(j, start - 1) else null
    }

    private companion object {
        val FUNCTION = TextStyle.makeStyle(EditorColorScheme.FUNCTION_NAME)
        val NORMAL = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)
        val KEYWORD = TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false)
        val COMMENT = TextStyle.makeStyle(EditorColorScheme.COMMENT, 0, false, true, false)
        val LITERAL = TextStyle.makeStyle(EditorColorScheme.LITERAL)
        val OPERATOR = TextStyle.makeStyle(EditorColorScheme.OPERATOR)
        val ANNOTATION = TextStyle.makeStyle(EditorColorScheme.ANNOTATION)
        val HTML_TAG = TextStyle.makeStyle(EditorColorScheme.HTML_TAG)
    }
}

/** Wires the analyzer into sora. Everything else stays at sora's defaults. */
class FiletLanguage(private val syntax: Syntax) : EmptyLanguage() {
    private val manager = FiletAnalyzer(syntax)
    override fun getAnalyzeManager(): AnalyzeManager = manager
    override fun useTab(): Boolean = false
    override fun destroy() = manager.destroy()
}
