package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.script.ScriptApi
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * The editor's suggestion: text that would follow the caret, drawn faint after it, which a tap
 * locks in.
 *
 * @param insert what a tap puts into the text.
 * @param shown what is drawn, which for a call also names what goes in its brackets.
 * @param caretBack how far back from the end of [insert] the caret lands: inside the brackets of
 *   a call that takes something, after them for one that does not.
 */
data class Ghost(val insert: String, val shown: String, val caretBack: Int = 0)

/** One thing that can be suggested: a name, and for a call what it takes. */
data class Cand(val name: String, val args: String? = null)

/**
 * Where suggestions come from: the language's own words, and for Lua Filet's API, which is
 * picked by the file's type ([forExtension]); plus names found in this file, the folder or other
 * folders, which [EditorIndex] gathers.
 */
class Vocabulary(
    /** Members by owner: `fs` to `list`, `read`…; `string` to `format`… */
    val members: Map<String, List<Cand>>,
    /** Names that stand alone: keywords, globals, tables. */
    val globals: List<Cand>,
) {
    companion object {
        /** The vocabulary a file of this type gets, detected from its extension. */
        fun forExtension(ext: String): Vocabulary {
            val syntax = Syntax.forExtension(ext)
            val keywords = syntax.keywords.filter { it.firstOrNull()?.isLetter() == true }.map { Cand(it) }
            if (ext.lowercase(Locale.US) != "lua") return Vocabulary(emptyMap(), keywords)
            val members = HashMap<String, MutableList<Cand>>()
            val globals = ArrayList<Cand>(keywords)
            for (e in ScriptApi.ENTRIES) {
                if (e.table.isEmpty()) globals += Cand(e.name, e.args) else members.getOrPut(e.table) { ArrayList() } += Cand(e.name, e.args)
            }
            for ((full, args) in ScriptApi.LUA_STANDARD) {
                val dot = full.indexOf('.')
                val value = args.isEmpty() && (full == "math.huge" || full == "math.pi")
                if (dot < 0) globals += Cand(full, args) else members.getOrPut(full.substring(0, dot)) { ArrayList() } += Cand(full.substring(dot + 1), if (value) null else args)
            }
            members.keys.forEach { globals += Cand(it) }
            return Vocabulary(members, globals.distinctBy { it.name })
        }
    }
}

/**
 * The rules, apart from the editor so they can be tested. Pure.
 *
 * One suggestion, never a list: a list is a popup to read and choose from, which is the thing a
 * ghost exists to avoid. The one shown is the likeliest - the language's own names before words
 * found in files, an exact-case match before any other, the shorter before the longer.
 */
object Suggest {
    // A mark is part of its word: a Devanagari vowel sign is one, and a word cut at it suggests pieces.
    private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_' || when (Character.getType(c)) {
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> true
        else -> false
    }

    /** The name being typed before [col] in [line], with its owner: `fs.li` is `fs` and `li`. */
    fun prefixAt(line: String, col: Int): Pair<String?, String> {
        var i = col.coerceAtMost(line.length)
        while (i > 0 && isWord(line[i - 1])) i--
        val partial = line.substring(i, col.coerceAtMost(line.length))
        if (i > 0 && line[i - 1] == '.') {
            var j = i - 1
            while (j > 0 && isWord(line[j - 1])) j--
            val owner = line.substring(j, i - 1)
            if (owner.isNotEmpty() && !owner.first().isDigit()) return owner to partial
        }
        return null to partial
    }

    /**
     * What is inside an open string before [col], or null when [col] is not in one. A path on a
     * header line (`-- @read local:///…`) counts as one: it is the same path, unquoted.
     */
    fun stringAt(line: String, col: Int): String? {
        val before = line.substring(0, col.coerceAtMost(line.length))
        HEADER.find(before)?.let { return it.groupValues[2] }
        var quote: Char? = null
        var start = -1
        var i = 0
        while (i < before.length) {
            val c = before[i]
            if (quote != null && c == '\\') { i += 2; continue }
            if (quote == null && (c == '"' || c == '\'')) { quote = c; start = i + 1 }
            else if (quote != null && c == quote) quote = null
            else if (quote == null && c == '-' && before.startsWith("--", i)) return null
            i++
        }
        return if (quote != null) before.substring(start) else null
    }

    /** The folder and the part of a name typed after it, when [typed] is a path being written. */
    fun pathAt(typed: String): Pair<String, String>? {
        if (!PATH.containsMatchIn(typed)) return null
        val slash = typed.lastIndexOf('/')
        val folder = typed.substring(0, slash)
        // The scheme's own slashes are not a folder: `local://` has none to list yet.
        if (folder.endsWith(":/") || folder.endsWith(":")) return null
        return folder to typed.substring(slash + 1)
    }

    /** The suggestion for a name, or null. [words] are names found in files, already ordered. */
    fun complete(owner: String?, partial: String, vocab: Vocabulary, words: List<String>): Ghost? {
        if (owner != null) {
            val members = vocab.members[owner]
            if (members != null) {
                // A known table suggests its members as soon as the dot is typed.
                best(members, partial)?.let { return ghost(it, partial) }
                return null
            }
            if (partial.isEmpty()) return null
            return bestWord(words, partial)?.let { Ghost(it.substring(partial.length), it.substring(partial.length)) }
        }
        if (partial.isEmpty()) return null
        best(vocab.globals, partial)?.let { return ghost(it, partial) }
        if (partial.length < 2) return null
        return bestWord(words, partial)?.let { Ghost(it.substring(partial.length), it.substring(partial.length)) }
    }

    /** The suggestion for the next part of a path, from the folder's [children]: name to whether it is a folder. */
    fun completePath(partial: String, children: List<Pair<String, Boolean>>): Ghost? {
        val hit = children
            .filter { (n, _) -> n.length > partial.length && n.startsWith(partial, ignoreCase = true) && !n.startsWith(".") }
            .sortedWith(compareBy<Pair<String, Boolean>>({ !it.first.startsWith(partial) }, { !it.second }, { it.first.lowercase(Locale.US) }))
            .firstOrNull() ?: return null
        val rest = hit.first.substring(partial.length) + if (hit.second) "/" else ""
        return Ghost(rest, rest)
    }

    private fun best(cands: List<Cand>, partial: String): Cand? =
        cands.filter { it.name.startsWith(partial, ignoreCase = true) && (it.name.length > partial.length || it.args != null) }
            .sortedWith(compareBy<Cand>({ !it.name.startsWith(partial) }, { it.name.length }, { it.name }))
            .firstOrNull()

    /** Exact case only: in code a word in another case is a different name. */
    private fun bestWord(words: List<String>, partial: String): String? =
        words.firstOrNull { it.length > partial.length && it.startsWith(partial) }

    private fun ghost(c: Cand, partial: String): Ghost {
        // What is typed stays as typed; the rest of the name is what is added.
        val name = c.name.substring(partial.length.coerceAtMost(c.name.length))
        return when (val a = c.args) {
            null -> Ghost(name, name)
            "" -> Ghost("$name()", "$name()")
            else -> Ghost("$name()", "$name($a)", caretBack = 1)
        }
    }

    /** Every name in [text] worth suggesting: at least three characters, most used first. */
    fun wordsOf(text: CharSequence, into: MutableMap<String, Int> = HashMap()): MutableMap<String, Int> {
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c.isLetter() || c == '_') {
                val start = i
                while (i < n && isWord(text[i])) i++
                if (i - start in 3..60) {
                    val w = text.subSequence(start, i).toString()
                    into[w] = (into[w] ?: 0) + 1
                }
            } else {
                i++
            }
        }
        return into
    }

    /** [counts] as an ordered list: most used first, then shorter, then by name. */
    fun ranked(counts: Map<String, Int>, limit: Int = 4000): List<String> =
        counts.entries.sortedWith(compareBy<Map.Entry<String, Int>>({ -it.value }, { it.key.length }, { it.key })).take(limit).map { it.key }

    private val HEADER = Regex("""^\s*--\s*@(read|write)\s+(\S*)$""")
    private val PATH = Regex("""^[a-z][a-z0-9+.-]*:///""")
}

/** Which files beside this one feed the suggestions. */
enum class SuggestScope(val label: String) {
    FILE("This file"),
    FOLDER("This folder");

    companion object {
        fun of(s: String?): SuggestScope = entries.firstOrNull { it.name == s } ?: FILE
    }
}

/**
 * The suggestion settings, remembered across files: whether there are suggestions, which files
 * feed them, and the other folders indexed for them - another project's names.
 */
class EditorAssistPrefs(private val prefs: Prefs) {
    private val _on = MutableStateFlow(prefs.getBool(K_SUGGEST, true))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _scope = MutableStateFlow(SuggestScope.of(prefs.getString(K_SUGGEST_SCOPE)))
    val scope: StateFlow<SuggestScope> = _scope.asStateFlow()

    private val _extra = MutableStateFlow(readExtra())
    val extra: StateFlow<List<VPath>> = _extra.asStateFlow()

    fun setOn(v: Boolean) {
        _on.value = v
        prefs.putBool(K_SUGGEST, v)
    }

    fun setScope(v: SuggestScope) {
        _scope.value = v
        prefs.putString(K_SUGGEST_SCOPE, v.name)
    }

    fun addExtra(p: VPath) {
        if (p in _extra.value) return
        _extra.value = _extra.value + p
        prefs.putString(K_SUGGEST_EXTRA, _extra.value.joinToString("\n"))
    }

    fun removeExtra(p: VPath) {
        _extra.value = _extra.value - p
        prefs.putString(K_SUGGEST_EXTRA, _extra.value.joinToString("\n").ifEmpty { null })
    }

    private fun readExtra(): List<VPath> =
        prefs.getString(K_SUGGEST_EXTRA).orEmpty().lines().filter { it.isNotBlank() }.mapNotNull { runCatching { VPath.parse(it) }.getOrNull() }

    companion object {
        const val K_SUGGEST = "editor.suggest"
        const val K_SUGGEST_SCOPE = "editor.suggest.scope"
        const val K_SUGGEST_EXTRA = "editor.suggest.extra"

        /** One per process: the editor is opened and closed often, the settings are the same. */
        @Volatile private var one: EditorAssistPrefs? = null

        fun of(prefs: Prefs): EditorAssistPrefs = one ?: synchronized(this) { one ?: EditorAssistPrefs(prefs).also { one = it } }
    }
}

/**
 * Names gathered from other files for the suggestions: the same kind of file beside this one
 * (the project), and every folder added to the index (another project). Read once when the file
 * opens or the choice changes, with ceilings so a huge folder costs a moment, not a stall.
 */
object EditorIndex {
    // 120 files is enough to sound smart
    private const val MAX_FILES = 120
    private const val MAX_BYTES = 256 * 1024
    private const val DEPTH = 3

    suspend fun gather(
        vfs: dev.niccc2007.filet.vfs.Vfs,
        file: VPath,
        ext: String,
        scope: SuggestScope,
        extra: List<VPath>,
    ): Map<String, Int> {
        val counts = HashMap<String, Int>()
        var read = 0
        suspend fun take(p: VPath) {
            if (read >= MAX_FILES || p == file) return
            val text = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vfs.openRead(p) }.use { input ->
                    // Not readNBytes: that is API 33, and this runs on 26.
                    val buf = ByteArray(MAX_BYTES)
                    var got = 0
                    while (got < buf.size) {
                        val n = input.read(buf, got, buf.size - got)
                        if (n < 0) break
                        got += n
                    }
                    // A full buffer can end inside a character; the tail is dropped, not a box.
                    String(buf, 0, if (got == buf.size) dev.niccc2007.filet.text.TextCodec.wholeUtf8(buf, got) else got, Charsets.UTF_8)
                }
            }.getOrNull() ?: return
            read++
            Suggest.wordsOf(text, counts)
        }
        suspend fun walk(dir: VPath, depth: Int) {
            if (depth > DEPTH || read >= MAX_FILES) return
            // can't read the folder. no ideas for you
            val rows = runCatching { vfs.list(dir) }.getOrNull() ?: return
            for (n in rows) {
                if (read >= MAX_FILES) return
                if (n.isDir) {
                    if (!n.name.startsWith(".")) walk(n.path, depth + 1)
                } else if (n.extension.equals(ext, ignoreCase = true) && n.size in 0..MAX_BYTES.toLong()) {
                    take(n.path)
                }
            }
        }
        if (scope == SuggestScope.FOLDER) file.parent?.let { walk(it, DEPTH) }
        for (d in extra) walk(d, 0)
        return counts
    }
}
