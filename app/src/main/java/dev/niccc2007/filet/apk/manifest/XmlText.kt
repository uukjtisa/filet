package dev.niccc2007.filet.apk.manifest

/**
 * XML text read for editing in place: every element with where its tag, its attributes and its
 * end sit, so an edit rewrites only the characters it changes.
 *
 * Decision: a scanner over the text, not a DOM written back out. A DOM serialised again reflows the
 * whole file (indentation, attribute order, quotes, comments), so a form that changed one flag would
 * show as a rewrite of every line, in the workspace's change list and in the code editor alike. Here
 * a change is a [Splice], and everything around it stays as it was, byte for byte.
 */
internal class XmlEl(
    val name: String,
    /** The `<`. */
    val start: Int,
    /** Just past the tag's name. */
    val nameEnd: Int,
    /** Just past the start tag's `>` (or `/>`). */
    val openEnd: Int,
    val selfClosing: Boolean,
    val attrs: List<XmlAttr>,
    val parent: XmlEl?,
) {
    val children = ArrayList<XmlEl>()

    /** Where `</name>` starts; [openEnd] for a self-closing element. */
    var closeStart = openEnd
        internal set

    /** Just past the element's last character. */
    var end = openEnd
        internal set

    fun attr(name: String): XmlAttr? = attrs.firstOrNull { it.name == name }
    fun value(name: String): String? = attr(name)?.value
    fun kids(vararg tags: String): List<XmlEl> = children.filter { it.name in tags }
    fun kid(tag: String): XmlEl? = children.firstOrNull { it.name == tag }
}

/** One attribute: [start] to [end] is `name="value"`, [valueStart] to [valueEnd] the raw value between the quotes. */
internal class XmlAttr(
    val name: String,
    val start: Int,
    val end: Int,
    val valueStart: Int,
    val valueEnd: Int,
    val value: String,
)

/** Why the text isn't XML this can edit, and on which line (1-based). */
internal class XmlError(val line: Int, val reason: String) : Exception("Line $line: $reason")

/** Replace [start] until [end] with [text]. */
internal data class Splice(val start: Int, val end: Int, val text: String)

internal class XmlDoc private constructor(val text: String, val root: XmlEl) {

    /** The text's own line break, so an inserted line matches the file. */
    val newline: String = if (text.contains("\r\n")) "\r\n" else "\n"

    /** [splices] made at once: they must not overlap. */
    fun apply(vararg splices: Splice?): String = apply(splices.filterNotNull())

    fun apply(splices: List<Splice>): String {
        if (splices.isEmpty()) return text
        val sorted = splices.sortedByDescending { it.start }
        val out = StringBuilder(text)
        var floor = Int.MAX_VALUE
        for (s in sorted) {
            require(s.end <= floor) { "overlapping edits" }
            out.replace(s.start, s.end, s.text)
            floor = s.start
        }
        return out.toString()
    }

    /** [el]'s attribute [name] set to [value]: in place when it is there, else after its last attribute, in the same layout. */
    fun setAttr(el: XmlEl, name: String, value: String): Splice {
        el.attr(name)?.let { a -> return Splice(a.valueStart, a.valueEnd, escape(value, text[a.valueStart - 1])) }
        val at = el.attrs.lastOrNull()?.end ?: el.nameEnd
        return Splice(at, at, separator(el) + name + "=\"" + escape(value, '"') + "\"")
    }

    /** [el]'s attribute [name] gone with the space before it; null when it isn't there. */
    fun removeAttr(el: XmlEl, name: String): Splice? {
        val i = el.attrs.indexOfFirst { it.name == name }
        if (i < 0) return null
        val from = if (i == 0) el.nameEnd else el.attrs[i - 1].end
        return Splice(from, el.attrs[i].end, "")
    }

    /** [el] gone, with its line when it stands on one of its own. */
    fun removeEl(el: XmlEl): Splice {
        var from = el.start
        var k = from
        // back up over the spaces
        while (k > 0 && (text[k - 1] == ' ' || text[k - 1] == '\t')) k--
        if (k > 0 && text[k - 1] == '\n') {
            from = k - 1
            if (from > 0 && text[from - 1] == '\r') from--
        }
        return Splice(from, el.end, "")
    }

    /**
     * [xml] as a child of [parent]: after [after] when given, as the first child when [first], else
     * after the last child. A self-closing parent is opened for it.
     */
    fun insertChild(parent: XmlEl, xml: String, after: XmlEl? = null, first: Boolean = false): Splice {
        val inner = childIndent(parent)
        val body = xml.lines().joinToString(newline + inner)
        if (parent.selfClosing) {
            var from = parent.openEnd - 2
            while (from > parent.nameEnd && text[from - 1].isWhitespace() && text[from - 1] != '\n') from--
            return Splice(from, parent.openEnd, ">" + newline + inner + body + newline + indentOf(parent) + "</" + parent.name + ">")
        }
        val anchor = after ?: if (first) null else parent.children.lastOrNull()
        return if (anchor != null) {
            val own = indentOf(anchor).ifEmpty { inner }
            Splice(anchor.end, anchor.end, newline + own + xml.lines().joinToString(newline + own))
        } else {
            Splice(parent.openEnd, parent.openEnd, newline + inner + body)
        }
    }

    /** The spaces before [el] on its line, when only spaces are before it. */
    fun indentOf(el: XmlEl): String {
        var k = el.start
        while (k > 0 && (text[k - 1] == ' ' || text[k - 1] == '\t')) k--
        return if (k == 0 || text[k - 1] == '\n') text.substring(k, el.start) else ""
    }

    private fun childIndent(parent: XmlEl): String =
        parent.children.firstOrNull()?.let { indentOf(it) }?.takeIf { it.isNotEmpty() } ?: (indentOf(parent) + "    ")

    /** One attribute per line when the element already has them so, else a space. */
    private fun separator(el: XmlEl): String {
        val last = el.attrs.lastOrNull() ?: return " "
        val before = el.attrs.getOrNull(el.attrs.size - 2)?.end ?: el.nameEnd
        val gap = text.substring(before, last.start)
        if (!gap.contains('\n')) return " "
        return newline + gap.substringAfterLast('\n')
    }

    companion object {
        fun parse(text: String): XmlDoc {
            val n = text.length
            var i = 0
            var root: XmlEl? = null
            var cur: XmlEl? = null
            fun fail(at: Int, why: String): Nothing = throw XmlError(lineOf(text, at), why)
            fun skipTo(from: Int, end: String, what: String): Int {
                val e = text.indexOf(end, from)
                if (e < 0) fail(from, "$what isn't closed.")
                return e + end.length
            }
            while (i < n) {
                val lt = text.indexOf('<', i)
                if (lt < 0) break
                when {
                    text.startsWith("<!--", lt) -> i = skipTo(lt + 4, "-->", "A comment")
                    text.startsWith("<![CDATA[", lt) -> i = skipTo(lt + 9, "]]>", "A CDATA section")
                    text.startsWith("<?", lt) -> i = skipTo(lt + 2, "?>", "An <?...?> line")
                    text.startsWith("<!", lt) -> i = skipTo(lt + 2, ">", "A <!...> line")
                    text.startsWith("</", lt) -> {
                        var j = lt + 2
                        while (j < n && isNameChar(text[j])) j++
                        val name = text.substring(lt + 2, j)
                        while (j < n && text[j].isWhitespace()) j++
                        if (j >= n || text[j] != '>') fail(lt, "</$name> isn't closed.")
                        val c = cur ?: fail(lt, "</$name> closes nothing.")
                        if (c.name != name) fail(lt, "</$name> where </${c.name}> was expected.")
                        c.closeStart = lt
                        c.end = j + 1
                        cur = c.parent
                        i = j + 1
                    }
                    else -> {
                        var j = lt + 1
                        while (j < n && isNameChar(text[j])) j++
                        if (j == lt + 1) fail(lt, "A '<' that starts no tag.")
                        val name = text.substring(lt + 1, j)
                        val nameEnd = j
                        val attrs = ArrayList<XmlAttr>()
                        var self = false
                        while (true) {
                            while (j < n && text[j].isWhitespace()) j++
                            if (j >= n) fail(lt, "<$name> isn't closed.")
                            if (text[j] == '>') { j++; break }
                            if (text.startsWith("/>", j)) { self = true; j += 2; break }
                            val from = j
                            while (j < n && isNameChar(text[j])) j++
                            if (j == from) fail(j, "Unexpected '${text[j]}' in <$name>.")
                            val an = text.substring(from, j)
                            while (j < n && text[j].isWhitespace()) j++
                            if (j >= n || text[j] != '=') fail(from, "$an in <$name> has no value.")
                            j++
                            while (j < n && text[j].isWhitespace()) j++
                            if (j >= n || (text[j] != '"' && text[j] != '\'')) fail(from, "The value of $an in <$name> isn't in quotes.")
                            val q = text[j]
                            val vs = j + 1
                            val ve = text.indexOf(q, vs)
                            if (ve < 0) fail(from, "The value of $an in <$name> isn't closed.")
                            if (attrs.any { it.name == an }) fail(from, "$an is twice in <$name>.")
                            attrs += XmlAttr(an, from, ve + 1, vs, ve, unescape(text.substring(vs, ve)))
                            j = ve + 1
                        }
                        val el = XmlEl(name, lt, nameEnd, j, self, attrs, cur)
                        val parent = cur
                        if (parent == null) {
                            if (root != null) fail(lt, "A second top element, <$name>.")
                            root = el
                        } else {
                            parent.children += el
                        }
                        if (!self) cur = el
                        i = j
                    }
                }
            }
            cur?.let { fail(it.start, "<${it.name}> isn't closed.") }
            return XmlDoc(text, root ?: throw XmlError(1, "There is no element."))
        }

        fun lineOf(text: String, at: Int): Int {
            var line = 1
            // counting newlines for a living
            for (k in 0 until at.coerceAtMost(text.length)) if (text[k] == '\n') line++
            return line
        }

        private fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '_' || c == ':' || c == '-' || c == '.'

        fun unescape(s: String): String {
            if ('&' !in s) return s
            val out = StringBuilder(s.length)
            var k = 0
            while (k < s.length) {
                val c = s[k]
                val semi = if (c == '&') s.indexOf(';', k) else -1
                if (semi < 0) { out.append(c); k++; continue }
                val ent = s.substring(k + 1, semi)
                val ch: String? = when {
                    ent == "lt" -> "<"
                    ent == "gt" -> ">"
                    ent == "amp" -> "&"
                    ent == "quot" -> "\""
                    ent == "apos" -> "'"
                    ent.startsWith("#x") -> ent.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                    ent.startsWith("#") -> ent.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                    else -> null
                }
                if (ch == null) { out.append(c); k++ } else { out.append(ch); k = semi + 1 }
            }
            return out.toString()
        }

        /** [s] for inside an attribute quoted with [quote]. */
        fun escape(s: String, quote: Char): String = buildString(s.length) {
            for (c in s) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> if (quote == '"') append("&quot;") else append(c)
                '\'' -> if (quote == '\'') append("&apos;") else append(c)
                else -> append(c)
            }
        }
    }
}
