package dev.niccc2007.filet.index

import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind
import java.util.Locale

/**
 * The query language from SEARCH.md §6.1.
 *
 * ```
 * type:apk size:>50mb modified:<7d -in:Android
 * from:youtube modified:today
 * (pkg:com.google OR pkg:com.android) perm:RECORD_AUDIO
 * ```
 *
 * Parsed to an AST, which is then split: the parts expressible as SQL become a predicate
 * *before* retrieval so they cost nothing, and the rest becomes a post-filter over the ~500
 * survivors. This file owns the AST and the post-filter; the SQL half lives with the index.
 *
 * **Invalid syntax never errors.** An unparsable fragment degrades to a literal substring
 * term, because a search box that refuses to search is worse than one that guesses.
 *
 * A bare word holding `*` or `?` is a wildcard over the whole name, as in a desktop file
 * manager's search: `*.md`, `report-*-2026.pdf`, `IMG_????.jpg`. Unlike a plain word it is a
 * filter, not a ranking signal: a pattern says exactly which names are wanted.
 */
sealed interface Node {
    data class And(val parts: List<Node>) : Node
    data class Or(val parts: List<Node>) : Node
    data class Not(val part: Node) : Node
    /** A bare word or quoted phrase: matched fuzzily against the name. */
    data class Text(val value: String) : Node
    /** A bare word with `*` or `?` in it: the whole name must fit it. See [Glob]. */
    data class Glob(val pattern: String) : Node
    data class Field(val field: QField, val op: Cmp, val value: String) : Node
    data object Everything : Node
}

enum class Cmp { EQ, LT, LTE, GT, GTE, RANGE }

enum class QField(val token: String, val sqlPushable: Boolean) {
    NAME("name", true),
    EXT("ext", true),
    TYPE("type", true),
    SIZE("size", true),
    MODIFIED("modified", true),
    CREATED("created", true),
    IN("in", false),
    FROM("from", false),
    PKG("pkg", false),
    CLASS("class", false),
    PERM("perm", false),
    LABEL("label", false),
    INZIP("inzip", false),
    MEMBER("member", false),
    DUP("dup", false),
    TAG("tag", false);

    companion object {
        private val byToken = entries.associateBy { it.token }
        fun of(s: String): QField? = byToken[s.lowercase(Locale.US)]
    }
}

/** The parse result. [free] is every bare word, joined - what the fuzzy scorer ranks on. */
data class ParsedQuery(
    val root: Node,
    val free: String,
    /** Fragments that did not parse, surfaced so the UI can mark them rather than fail silently. */
    val unparsed: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = root == Node.Everything && free.isEmpty()

    /**
     * True when answering this needs the provenance table, so a walk cannot serve it.
     *
     * The replacement for `SearchScope.PROVENANCE`. Where a file came from used to be a member
     * of the reach enum, sitting beside two tree depths and a set of drives, which is why that
     * chip row read as four unrelated options rather than as one ladder. It was never a reach:
     * it narrows a column. See SEARCH.md §13.4.
     */
    val needsProvenance: Boolean get() = hasField(root, QField.FROM)

    private fun hasField(n: Node, f: QField): Boolean = when (n) {
        is Node.Field -> n.field == f
        is Node.And -> n.parts.any { hasField(it, f) }
        is Node.Or -> n.parts.any { hasField(it, f) }
        is Node.Not -> hasField(n.part, f)
        else -> false
    }
}

object QueryParser {

    fun parse(raw: String): ParsedQuery {
        val tokens = tokenize(raw)
        if (tokens.isEmpty()) return ParsedQuery(Node.Everything, "")
        val p = Cursor(tokens)
        val node = p.orExpr()
        val free = tokens.filter { it.kind == T.WORD && !it.consumedAsField }
            .joinToString(" ") { it.text }
        return ParsedQuery(node, free.trim(), p.unparsed)
    }

    // ── lexer ──
    private enum class T { WORD, QUOTED, LPAREN, RPAREN, OR, AND, MINUS }

    private class Tok(val kind: T, val text: String) {
        var consumedAsField = false
    }

    private fun tokenize(raw: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> { out += Tok(T.LPAREN, "("); i++ }
                c == ')' -> { out += Tok(T.RPAREN, ")"); i++ }
                c == '-' && (out.isEmpty() || out.last().kind !in setOf(T.WORD, T.QUOTED, T.RPAREN)) -> {
                    out += Tok(T.MINUS, "-"); i++
                }
                c == '"' -> {
                    val end = raw.indexOf('"', i + 1)
                    if (end < 0) { out += Tok(T.QUOTED, raw.substring(i + 1)); i = raw.length }
                    else { out += Tok(T.QUOTED, raw.substring(i + 1, end)); i = end + 1 }
                }
                else -> {
                    var j = i
                    var inQuote = false
                    while (j < raw.length && (inQuote || !raw[j].isWhitespace()) && raw[j] != '(' && raw[j] != ')') {
                        if (raw[j] == '"') inQuote = !inQuote
                        j++
                    }
                    val word = raw.substring(i, j)
                    val kind = when (word.uppercase(Locale.US)) {
                        "OR" -> T.OR
                        "AND" -> T.AND
                        else -> T.WORD
                    }
                    out += Tok(kind, word)
                    i = j
                }
            }
        }
        return out
    }

    // ── recursive descent ──
    private class Cursor(val toks: List<Tok>) {
        var i = 0
        val unparsed = ArrayList<String>()

        fun peek(): Tok? = toks.getOrNull(i)

        fun orExpr(): Node {
            val parts = ArrayList<Node>()
            parts += andExpr()
            while (peek()?.kind == T.OR) { i++; parts += andExpr() }
            return if (parts.size == 1) parts[0] else Node.Or(parts)
        }

        fun andExpr(): Node {
            val parts = ArrayList<Node>()
            while (true) {
                val t = peek() ?: break
                if (t.kind == T.OR || t.kind == T.RPAREN) break
                if (t.kind == T.AND) { i++; continue }
                parts += unary()
            }
            return when {
                parts.isEmpty() -> Node.Everything
                parts.size == 1 -> parts[0]
                else -> Node.And(parts)
            }
        }

        fun unary(): Node {
            val t = peek() ?: return Node.Everything
            if (t.kind == T.MINUS) { i++; return Node.Not(unary()) }
            if (t.kind == T.LPAREN) {
                i++
                val inner = orExpr()
                if (peek()?.kind == T.RPAREN) i++ else unparsed += "("
                return inner
            }
            i++
            if (t.kind == T.QUOTED) return Node.Text(t.text)
            return term(t)
        }

        private fun term(t: Tok): Node {
            val colon = t.text.indexOf(':')
            val field = if (colon > 0) QField.of(t.text.substring(0, colon)) else null
            if (field == null) {
                // Not a known field. `10:30` in a filename is not a syntax error.
                if (Glob.isPattern(t.text)) {
                    t.consumedAsField = true
                    return Node.Glob(t.text)
                }
                return Node.Text(t.text)
            }
            t.consumedAsField = true
            var v = t.text.substring(colon + 1).trim('"')
            if (v.isEmpty()) {
                // `ext: pdf`, with a space after the colon, is how the field reads aloud and how
                // the search bar's chip shows it. The word after it is the value.
                //
                // Bug identified here: the field took an empty value and the next word was left
                // as free text, so `ext: pdf` searched for names like "pdf" and filtered nothing.
                val next = peek()
                if (next != null && (next.kind == T.WORD || next.kind == T.QUOTED) && !next.text.contains(':')) {
                    next.consumedAsField = true
                    i++
                    v = next.text.trim('"')
                }
            }
            if (v.isEmpty()) { unparsed += t.text; return Node.Everything }
            val op = when {
                v.startsWith(">=") -> { v = v.drop(2); Cmp.GTE }
                v.startsWith("<=") -> { v = v.drop(2); Cmp.LTE }
                v.startsWith(">") -> { v = v.drop(1); Cmp.GT }
                v.startsWith("<") -> { v = v.drop(1); Cmp.LT }
                v.contains("..") -> Cmp.RANGE
                else -> Cmp.EQ
            }
            return Node.Field(field, op, v)
        }
    }
}

/**
 * Wildcards over a whole name: `*` is any run of characters, `?` is one. Case and accents are
 * folded on both sides, as the rest of search folds them, so `*.JPG` finds `a.jpg`.
 */
object Glob {

    /** Whether [word] is a pattern rather than a word to look for. A lone `*` is every name. */
    fun isPattern(word: String): Boolean = word.any { it == '*' || it == '?' }

    private val cache = object : LinkedHashMap<String, Regex>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Regex>?) = size > 32
    }

    fun matches(pattern: String, name: String): Boolean {
        // compile the regex once. i learned
        val re = synchronized(cache) { cache.getOrPut(pattern) { regex(pattern) } }
        return re.matches(Fuzzy.fold(name))
    }

    private fun regex(pattern: String): Regex {
        val sb = StringBuilder()
        for (ch in Fuzzy.fold(pattern)) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }
        return Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL)
    }

    /**
     * The pattern as a SQL `LIKE` argument over the folded name, with `\` as its escape: `%` and
     * `_` in a name are themselves, not wildcards.
     */
    fun like(pattern: String): String {
        val sb = StringBuilder()
        for (ch in Fuzzy.fold(pattern)) {
            when (ch) {
                '*' -> sb.append('%')
                '?' -> sb.append('_')
                '%', '_', '\\' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** [text] for a `LIKE` with `\` as its escape, matched as itself. */
    fun literal(text: String): String = buildString {
        for (ch in text) {
            if (ch == '%' || ch == '_' || ch == '\\') append('\\')
            append(ch)
        }
    }
}

/** What a query is evaluated against. Kept structural so both a live walk and an index row fit. */
interface Candidate {
    val name: String
    val pathText: String
    val isDir: Boolean
    val size: Long
    val mtime: Long
    val extension: String
    /** Provenance origin, or null when nothing recorded it. */
    val origin: String? get() = null
    /** Container facts: package name, class names, permissions, inner entry names. */
    fun inner(kind: String): List<String> = emptyList()
}

/** Evaluates the non-SQL half of a query. The SQL half has already narrowed the set. */
object QueryEval {

    fun matches(node: Node, c: Candidate, now: Long = System.currentTimeMillis()): Boolean = when (node) {
        is Node.Everything -> true
        is Node.And -> node.parts.all { matches(it, c, now) }
        is Node.Or -> node.parts.any { matches(it, c, now) }
        is Node.Not -> !matches(node.part, c, now)
        // A bare word is a *ranking* signal, not a filter: the fuzzy scorer decides how well
        // it matched. Filtering here too would drop the abbreviation matches that are the
        // whole point of the scorer.
        is Node.Text -> true
        is Node.Glob -> Glob.matches(node.pattern, c.name)
        is Node.Field -> field(node, c, now)
    }

    /**
     * [matches] for a candidate that cannot answer every field: null where the answer turns on
     * a field [knows] says it cannot read, so the caller keeps the row rather than guess.
     *
     * The index's rows are the case. What is inside a file (`pkg:`, `perm:`, `tag:`) is answered
     * by SQL before retrieval and is not on the row. Treating such a field as true would turn
     * `-pkg:com.google` into "nothing", and as false would turn `pkg:com.google` into "nothing";
     * unknown is neither, and only a definite false drops the row.
     */
    fun verdict(node: Node, c: Candidate, now: Long, knows: (QField) -> Boolean): Boolean? = when (node) {
        is Node.Everything, is Node.Text -> true
        is Node.Glob -> Glob.matches(node.pattern, c.name)
        is Node.Field -> if (knows(node.field)) field(node, c, now) else null
        is Node.Not -> verdict(node.part, c, now, knows)?.not()
        is Node.And -> {
            var unknown = false
            var out: Boolean? = true
            for (p in node.parts) {
                when (verdict(p, c, now, knows)) {
                    false -> { out = false; break }
                    null -> unknown = true
                    true -> Unit
                }
            }
            if (out == false) false else if (unknown) null else true
        }
        is Node.Or -> {
            var unknown = false
            var out: Boolean? = false
            for (p in node.parts) {
                when (verdict(p, c, now, knows)) {
                    true -> { out = true; break }
                    null -> unknown = true
                    false -> Unit
                }
            }
            if (out == true) true else if (unknown) null else false
        }
    }

    private fun field(n: Node.Field, c: Candidate, now: Long): Boolean {
        val v = n.value
        return when (n.field) {
            QField.NAME -> c.name.contains(v, ignoreCase = true)
            // A list is any of them: `ext:jpg,png`. A folder has no extension, whatever its name.
            QField.EXT -> !c.isDir && valuesOf(v).any { c.extension.equals(it.removePrefix("."), ignoreCase = true) }
            QField.TYPE -> valuesOf(v).any { typeMatches(it, c) }
            QField.SIZE -> compareLong(c.size, n.op, v) { parseSize(it) }
            QField.MODIFIED -> compareTime(c.mtime, n.op, v, now)
            QField.CREATED -> compareTime(c.mtime, n.op, v, now)
            QField.IN -> c.pathText.contains(v, ignoreCase = true)
            QField.FROM -> c.origin?.contains(v, ignoreCase = true) == true
            QField.PKG -> c.inner("pkg").any { it.contains(v, true) }
            QField.CLASS -> c.inner("class").any { it.contains(v, true) }
            QField.PERM -> c.inner("perm").any { it.contains(v, true) }
            QField.LABEL -> c.inner("label").any { it.contains(v, true) }
            QField.INZIP -> c.inner("entry").any { it.contains(v, true) }
            QField.MEMBER -> c.inner("member").any { it.contains(v, true) }
            QField.TAG -> c.inner("tag").any { it.equals(v, true) }
            QField.DUP -> true    // resolved by the duplicate pass, not per-candidate
        }
    }

    private fun typeMatches(v: String, c: Candidate): Boolean {
        val t = v.lowercase(Locale.US)
        if (t in FOLDER_WORDS) return c.isDir
        if (t in FILE_WORDS) return !c.isDir
        if (c.isDir) return false
        val kind = typeKind(t)
        // A part of a split archive is an archive when part 1's bytes say so, not when its name
        // does: `photos.001` holding zip bytes is one, `notes.zip.001` holding text is not. Read
        // where the file is on this device; elsewhere the strict name rule (`.7z.001`) stands.
        // An archive by its own extension is one without asking: mayBePart also says yes to every
        // `.zip` and `.rar` (a sibling may make one a set's end), and reading the bytes of each
        // would put a disk read under every zip a search lists.
        if (kind == TypeKind.ARCHIVE && FileTypes.kindOf(c.extension) != TypeKind.ARCHIVE &&
            dev.niccc2007.filet.vfs.provider.PartSets.mayBePart(c.name, bare = true)
        ) {
            return partArchive(c.pathText) ?: (dev.niccc2007.filet.vfs.provider.PartSets.refFor(c.name) != null)
        }
        return if (kind != null) FileTypes.kindOf(c.extension) == kind else c.extension.equals(t.removePrefix("."), true)
    }

    /**
     * Whether the part-like file at [pathText] belongs to an archive, by part 1's first bytes, or
     * null when the file is not readable here. A field so a test can answer without a disk.
     */
    @Volatile
    var partArchive: (pathText: String) -> Boolean? = { p ->
        runCatching { dev.niccc2007.filet.vfs.provider.PartPaths.verdict(p)?.archive }.getOrNull()
    }

    /** The values of a field that takes a list: `jpg,png` or `jpg;png`. */
    fun valuesOf(v: String): List<String> = v.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    /** Words for a folder and for a file in `type:`. */
    val FOLDER_WORDS = setOf("dir", "folder", "folders", "directory")
    val FILE_WORDS = setOf("file", "files")

    /** The kind `type:` names by [word], singular or plural, or null for none (then it is an extension). */
    fun typeKind(word: String): TypeKind? = TYPE_GROUPS[word.lowercase(Locale.US)]

    /**
     * `type:image` and its siblings, as kinds in the file type table.
     *
     * Bug identified here: these were six extension lists of their own, shorter than the app's,
     * so `type:image` missed every `.jfif`, `type:audio` every `.amr` and `type:doc` every
     * spreadsheet - a search that silently returned less than the folder held. The table is the
     * one the file list draws its icons from, so a search by type now finds what the list shows
     * as that type.
     */
    //
    // Bug identified here as well: only the six singular words were known, and any other word
    // was taken for an extension, so `type:pictures`, `type:music` and `type:document` each
    // searched for a file ending in that word and found nothing. The words people reach for
    // now name the same kinds.
    private val TYPE_GROUPS: Map<String, TypeKind> = buildMap {
        for (w in listOf("image", "images", "picture", "pictures", "photo", "photos", "pic", "pics")) put(w, TypeKind.IMAGE)
        for (w in listOf("video", "videos", "movie", "movies", "film", "films")) put(w, TypeKind.VIDEO)
        for (w in listOf("audio", "music", "song", "songs", "sound", "sounds")) put(w, TypeKind.AUDIO)
        for (w in listOf("archive", "archives", "compressed")) put(w, TypeKind.ARCHIVE)
        for (w in listOf("code", "source")) put(w, TypeKind.CODE)
        for (w in listOf("doc", "docs", "document", "documents")) put(w, TypeKind.DOC)
        for (w in listOf("app", "apps", "apk", "apks")) put(w, TypeKind.APK)
    }

    private inline fun compareLong(actual: Long, op: Cmp, raw: String, parse: (String) -> Long?): Boolean {
        if (op == Cmp.RANGE) {
            val (a, b) = raw.split("..").let { it.getOrNull(0) to it.getOrNull(1) }
            val lo = a?.let(parse) ?: return true
            val hi = b?.let(parse) ?: return true
            return actual in lo..hi
        }
        val target = parse(raw) ?: return true
        return when (op) {
            Cmp.EQ -> actual == target
            Cmp.LT -> actual < target
            Cmp.LTE -> actual <= target
            Cmp.GT -> actual > target
            Cmp.GTE -> actual >= target
            Cmp.RANGE -> true
        }
    }

    /**
     * `modified:<7d` reads as "changed within the last 7 days", which is the opposite of a
     * literal `mtime < 7d`. Users mean recency, so `<` maps to "newer than".
     */
    private fun compareTime(mtime: Long, op: Cmp, raw: String, now: Long): Boolean {
        val cutoff = parseTime(raw, now) ?: return true
        return when (op) {
            Cmp.LT, Cmp.LTE, Cmp.EQ -> mtime >= cutoff
            Cmp.GT, Cmp.GTE -> mtime < cutoff
            Cmp.RANGE -> true
        }
    }

    fun parseSize(raw: String): Long? {
        val s = raw.trim().lowercase(Locale.US)
        // kb mb gb and people who write 5G
        val m = Regex("^([0-9]+(?:\\.[0-9]+)?)\\s*(b|kb|k|mb|m|gb|g|tb|t)?$").find(s) ?: return null
        val n = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2]) {
            "kb", "k" -> 1024.0
            "mb", "m" -> 1024.0 * 1024
            "gb", "g" -> 1024.0 * 1024 * 1024
            "tb", "t" -> 1024.0 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return (n * mult).toLong()
    }

    /** `today`, `yesterday`, `7d`, `2w`, `3mo`, `1y` -> an epoch-millis cutoff. */
    fun parseTime(raw: String, now: Long): Long? {
        val s = raw.trim().lowercase(Locale.US)
        val day = 86_400_000L
        return when (s) {
            "today" -> now - (now % day)
            "yesterday" -> now - (now % day) - day
            "week" -> now - 7 * day
            "month" -> now - 30 * day
            "year" -> now - 365 * day
            else -> {
                val m = Regex("^([0-9]+)\\s*(h|d|w|mo|m|y)$").find(s) ?: return null
                val n = m.groupValues[1].toLongOrNull() ?: return null
                when (m.groupValues[2]) {
                    "h" -> now - n * 3_600_000L
                    "d" -> now - n * day
                    "w" -> now - n * 7 * day
                    "mo", "m" -> now - n * 30 * day
                    "y" -> now - n * 365 * day
                    else -> null
                }
            }
        }
    }
}
