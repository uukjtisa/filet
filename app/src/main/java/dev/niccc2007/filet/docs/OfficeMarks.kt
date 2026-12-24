package dev.niccc2007.filet.docs

import dev.niccc2007.filet.docs.OfficeTextEdit.Flavor
import dev.niccc2007.filet.docs.OfficeTextEdit.Paragraph
import dev.niccc2007.filet.docs.OfficeTextEdit.Piece
import dev.niccc2007.filet.docs.OfficeTextEdit.Run
import dev.niccc2007.filet.docs.OfficeTextEdit.TextNode
import dev.niccc2007.filet.readers.marks.Hue
import dev.niccc2007.filet.readers.marks.Mark
import dev.niccc2007.filet.readers.marks.MarkFind
import org.xml.sax.helpers.DefaultHandler
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Highlights in a Word file or a deck, as Word, PowerPoint and LibreOffice keep their own.
 *
 * A run is the piece of text one look belongs to, so highlighting part of one splits it: the same look
 * three times over, and the highlight in the middle one. Like [OfficeTextEdit] this splices the
 * original XML and builds none of it again; every byte outside a touched run is the file's. A note is
 * a comment on the words.
 *
 * Decision: Word's own highlighter where its colours have ours (yellow, green, turquoise, pink), so its
 * highlighter button takes it off again. It has no orange, so that one is the run's shading, which
 * looks the same in both programs. PowerPoint's highlight takes any colour.
 */
internal object OfficeMarks {

    /** A highlight the file has. [comment] is its note's number in the comments part. */
    class Found(val mark: Mark, val section: Int, val from: Int, val to: Int, val comment: String?)

    /** What came of a save: the new archive, and any highlight whose words weren't in the file. */
    class Saved(val bytes: ByteArray, val lost: List<Mark>)

    // ── the text, one string a section ──

    private class Page(val entry: String, val xml: String, val paragraphs: List<Paragraph>) {
        class Placed(val node: TextNode, val at: Int)

        val nodes = ArrayList<Placed>()
        val text: String = buildString {
            for (p in paragraphs) {
                for (piece in p.pieces) {
                    if (piece is Piece.Text) nodes += Placed(piece.node, length)
                    append(piece.text)
                }
                append('\n')
            }
        }
        val letters = MarkFind.Letters(text)
    }

    private fun pages(s: OfficeEditSession): List<Page> = s.sections.map { Page(it.entry, it.xml, it.paragraphs) }

    /** Where [m] is: its section, and its first and last letter in that section's text. */
    private fun place(pages: List<Page>, m: Mark, presentation: Boolean): Pair<Int, IntRange>? {
        // Words are looked for on the slide they were marked on first: a deck repeats itself.
        val order = if (presentation) pages.indices.sortedBy { kotlin.math.abs(it - m.item) } else pages.indices.toList()
        for (i in order) MarkFind.find(pages[i].letters, m)?.let { return i to it }
        return null
    }

    // ── reading ──

    fun read(s: OfficeEditSession): List<Found> {
        val pages = pages(s)
        val out = ArrayList<Found>()
        val notes = notes(s)
        for ((i, page) in pages.withIndex()) {
            val comments = if (s.presentation) emptyMap() else commentsByNode(page)
            var open: Triple<Int, Int, Look>? = null
            var comment: String? = null
            fun close() {
                val (a, b, look) = open ?: return
                open = null
                val range = trimmed(page.text, a, b) ?: return
                val (before, after) = MarkFind.contextOf(page.letters, range)
                val words = page.text.substring(range.first, range.last + 1).take(Mark.MOST_WORDS)
                val note = if (s.presentation) slideNote(notes, i, words) else comment?.let { notes[it] }.orEmpty()
                out += Found(
                    Mark(
                        id = "f:$i:${range.first}", words = words, before = before, after = after,
                        item = if (s.presentation) i else 0, share = range.first.toFloat() / page.text.length.coerceAtLeast(1),
                        hue = look.hue, under = look.under, note = note.take(Mark.MOST_NOTE),
                    ),
                    i, range.first, range.last + 1, comment,
                )
            }
            for (n in page.nodes) {
                val look = n.node.run?.let { lookOf(page.xml, it, s.presentation) }
                val said = comments[n.node.from]
                val was = open
                if (was != null && (look != was.third || said != comment || page.text.substring(was.second, n.at).contains('\n'))) close()
                if (look != null) {
                    val now = open
                    if (now == null) { open = Triple(n.at, n.at + n.node.text.length, look); comment = said }
                    else open = Triple(now.first, n.at + n.node.text.length, look)
                }
            }
            close()
        }
        return out
    }

    private fun trimmed(text: String, a: Int, b: Int): IntRange? {
        var x = a
        var y = b
        while (x < y && text[x].isWhitespace()) x++
        while (y > x && text[y - 1].isWhitespace()) y--
        return if (y > x) x until y else null
    }

    private data class Look(val hue: Hue, val under: Boolean)

    /** The highlight a run wears, or null for none, or for a colour that is no highlighter's. */
    private fun lookOf(xml: String, run: Run, presentation: Boolean): Look? {
        val look = run.look ?: return null
        val own = xml.substring(look.first, look.last + 1)
        val kids = children(own)
        if (presentation) {
            val high = kids.firstOrNull { it.name == "highlight" } ?: return null
            val hex = Regex("srgbClr[^>]*val=\"([0-9A-Fa-f]{6})\"").find(own.substring(high.from, high.to))?.groupValues?.get(1) ?: return null
            return hueOf(hex.toInt(16))?.let { Look(it, under = false) }
        }
        kids.firstOrNull { it.name == "highlight" }?.let { k -> return NAMED[value(own, k, "val")]?.let { Look(it, under = false) } }
        // Only a line or a shade in one of our own colours is a highlight: any other is the author's.
        kids.firstOrNull { it.name == "u" }?.let { k -> LINES.entries.firstOrNull { it.value.equals(value(own, k, "color"), true) }?.let { return Look(it.key, under = true) } }
        kids.firstOrNull { it.name == "shd" }?.let { k -> if (value(own, k, "fill").equals(ORANGE, true)) return Look(Hue.ORANGE, under = false) }
        return null
    }

    private val NAMED = mapOf(
        "yellow" to Hue.YELLOW, "darkYellow" to Hue.YELLOW, "green" to Hue.GREEN, "darkGreen" to Hue.GREEN,
        "cyan" to Hue.BLUE, "darkCyan" to Hue.BLUE, "blue" to Hue.BLUE, "darkBlue" to Hue.BLUE,
        "magenta" to Hue.PINK, "darkMagenta" to Hue.PINK, "red" to Hue.PINK, "darkRed" to Hue.PINK,
    )
    private val NAMES = mapOf(Hue.YELLOW to "yellow", Hue.GREEN to "green", Hue.BLUE to "cyan", Hue.PINK to "magenta")
    private const val ORANGE = "FFCFA8"
    private val LINES = mapOf(Hue.YELLOW to "D9A800", Hue.GREEN to "3F9A4B", Hue.BLUE to "2587B5", Hue.PINK to "CF3F83", Hue.ORANGE to "DB7420")
    private val FILLS = mapOf(Hue.YELLOW to "FFE98A", Hue.GREEN to "BFEAB0", Hue.BLUE to "B0DFF6", Hue.PINK to "FBC6DD", Hue.ORANGE to "FFCFA8")

    /** The nearest of the five to a colour of someone else's, or null for black, white and grey. */
    fun hueOf(rgb: Int): Hue? {
        val r = rgb shr 16 and 255
        val g = rgb shr 8 and 255
        val b = rgb and 255
        val most = maxOf(r, g, b)
        val spread = most - minOf(r, g, b)
        if (spread < 24) return null
        val turn = when (most) {
            r -> ((g - b).toFloat() / spread + 6) % 6
            g -> (b - r).toFloat() / spread + 2
            else -> (r - g).toFloat() / spread + 4
        } * 60
        return when {
            turn < 12 || turn >= 285 -> Hue.PINK
            turn < 40 -> Hue.ORANGE
            turn < 72 -> Hue.YELLOW
            turn < 165 -> Hue.GREEN
            else -> Hue.BLUE
        }
    }

    // ── writing ──

    /**
     * [s] with [remove] taken off and [add] put on.
     *
     * @throws ZipPatch.Refused when the file can't be changed without risk to it.
     */
    fun save(s: OfficeEditSession, add: List<Mark>, remove: List<Mark>, now: Long): Saved {
        val pages = pages(s)
        val had = read(s)
        val names = ZipPatch.open(s.original).entries.mapTo(HashSet()) { it.name }
        if (names.any { it.startsWith("_xmlsignatures/") }) throw ZipPatch.Refused("This file is signed, and saving into it would break the signature.")
        val parts = Parts(s.original, names)
        val lost = ArrayList<Mark>()
        // What each letter is to become: 0 as it is, 1 bare, 2 and on one of [add].
        val plan = pages.map { IntArray(it.text.length) }
        val spans = HashMap<Int, Pair<Int, IntRange>>()
        val dropped = LinkedHashSet<String>()
        for (m in remove) {
            val (i, r) = place(pages, m, s.presentation) ?: continue
            for (k in r) plan[i][k] = BARE
            had.filter { it.section == i && it.from <= r.last && it.to > r.first }.forEach { f -> f.comment?.let(dropped::add) }
            if (s.presentation && m.note.isNotEmpty()) parts.dropSlideNote(pages[i].entry, m)
        }
        for ((n, m) in add.withIndex()) {
            val at = place(pages, m, s.presentation)
            if (at == null) { lost += m; continue }
            for (k in at.second) plan[at.first][k] = n + ADDED
            spans[n] = at
        }
        val noted = if (s.presentation) emptyMap() else spans.keys.filter { add[it].note.isNotBlank() }.associateWith { parts.nextComment(add[it], now) }
        if (s.presentation) for ((n, at) in spans) if (add[n].note.isNotBlank()) parts.addSlideNote(pages[at.first].entry, add[n], now)

        for ((i, page) in pages.withIndex()) {
            if (plan[i].all { it == 0 } && dropped.isEmpty()) continue
            var xml = splice(page, plan[i], add, noted, s.presentation)
            if (!s.presentation) for (id in dropped) xml = withoutAnchor(xml, id)
            if (xml == page.xml) continue
            verify(page, xml, if (s.presentation) Flavor.SLIDES else Flavor.WORD)
            parts.put(page.entry, xml)
        }
        dropped.forEach(parts::dropComment)
        return Saved(parts.build(), lost)
    }

    private const val BARE = 1
    private const val ADDED = 2

    /** The part with every planned stretch rewritten. */
    private fun splice(page: Page, plan: IntArray, add: List<Mark>, noted: Map<Int, String>, presentation: Boolean): String {
        val out = ArrayList<Triple<Int, Int, String>>()
        val first = HashMap<Int, Int>()
        val last = HashMap<Int, Int>()
        for (n in page.nodes) for (k in n.node.text.indices) {
            val w = plan[n.at + k]
            if (w >= ADDED) { first.putIfAbsent(w, n.at + k); last[w] = n.at + k }
        }
        fun begins(w: Int, a: Int) = noted[w - ADDED]?.takeIf { first[w] == a }?.let { "<w:commentRangeStart w:id=\"$it\"/>" }.orEmpty()
        fun ends(w: Int, b: Int) = noted[w - ADDED]?.takeIf { last[w] == b - 1 }?.let { "<w:commentRangeEnd w:id=\"$it\"/><w:r><w:commentReference w:id=\"$it\"/></w:r>" }.orEmpty()
        for ((run, nodes) in page.nodes.filter { it.node.run != null }.groupBy { it.node.run!! }) {
            val planned = nodes.flatMap { n -> n.node.text.indices.map { plan[n.at + it] } }
            if (planned.all { it == 0 }) continue
            val own = run.look?.let { page.xml.substring(it.first, it.last + 1) }.orEmpty()
            // One plan for the whole run, and nothing to split: only its look changes, tabs and all.
            val whole = planned.toSet().singleOrNull()
            if (whole != null) {
                val look = dressed(page.xml, run, own, whole, add, presentation)
                val a = nodes.first().at
                val b = nodes.last().let { it.at + it.node.text.length }
                begins(whole, a).takeIf { it.isNotEmpty() }?.let { out += Triple(run.start, run.start, it) }
                out += run.look?.let { Triple(it.first, it.last + 1, look) } ?: Triple(run.tagEnd, run.tagEnd, look)
                ends(whole, b).takeIf { it.isNotEmpty() }?.let { out += Triple(run.end, run.end, it) }
                continue
            }
            val tag = page.xml.substring(run.start, run.tagEnd)
            val end = page.xml.substring(run.closing, run.end)
            for (n in nodes) {
                val text = n.node.text
                if (text.indices.all { plan[n.at + it] == 0 }) continue
                val open = page.xml.substring(n.node.from, n.node.tagEnd)
                val shut = page.xml.substring(n.node.end, n.node.to)
                val sb = StringBuilder()
                var a = 0
                while (a < text.length) {
                    val w = plan[n.at + a]
                    var b = a + 1
                    while (b < text.length && plan[n.at + b] == w) b++
                    // Never between the two halves of one letter.
                    if (b < text.length && text[b].isLowSurrogate()) b++
                    val piece = keepSpaces(open, text.substring(a, b), presentation) + OfficeTextEdit.encode(text.substring(a, b)) + shut
                    if (w == 0) sb.append(piece)
                    else sb.append(end).append(begins(w, n.at + a)).append(tag).append(dressed(page.xml, run, own, w, add, presentation)).append(piece)
                        .append(end).append(ends(w, n.at + b)).append(tag).append(own)
                    a = b
                }
                out += Triple(n.node.from, n.node.to, sb.toString())
            }
        }
        val b = StringBuilder(page.xml)
        // From the end, so what is still to come stays where it was. Two at one spot go in as they were added.
        for ((from, to, text) in out.withIndex().sortedWith(compareByDescending<IndexedValue<Triple<Int, Int, String>>> { it.value.first }.thenByDescending { it.index }).map { it.value }) b.replace(from, to, text)
        return b.toString()
    }

    private fun keepSpaces(open: String, text: String, presentation: Boolean): String =
        if (presentation || open.contains("xml:space=\"preserve\"") || !(text.first().isWhitespace() || text.last().isWhitespace())) open
        else open.dropLast(1) + " xml:space=\"preserve\">"

    /** [own], a run's look, wearing what [w] says instead of any highlight it had. */
    private fun dressed(xml: String, run: Run, own: String, w: Int, add: List<Mark>, presentation: Boolean): String {
        val p = xml.substring(run.start + 1, run.tagEnd).substringBefore(':', "").let { if (it.isEmpty() || it.any { c -> !c.isLetterOrDigit() }) "" else "$it:" }
        val base = when {
            own.isEmpty() -> "<${p}rPr></${p}rPr>"
            own.endsWith("/>") -> own.dropLast(2).trimEnd() + "></${p}rPr>"
            else -> own
        }
        val m = if (w >= ADDED) add[w - ADDED] else null
        val was = lookOf("$own ", run.copyLook(own), presentation)
        val drop = when {
            presentation -> setOf("highlight")
            // The author's own underline or shade stays under a highlight; ours goes with it.
            m?.under == true -> setOf("highlight", "u")
            else -> setOfNotNull("highlight", "shd".takeIf { was?.hue == Hue.ORANGE && !was.under || m?.hue == Hue.ORANGE }, "u".takeIf { was?.under == true })
        }
        var look = base
        for (k in children(look).filter { it.name in drop }.asReversed()) look = look.removeRange(k.from, k.to)
        if (m != null) look = if (presentation) {
            insert(look, "<${p}highlight><${p}srgbClr val=\"${FILLS.getValue(m.hue)}\"/></${p}highlight>", "highlight", SLIDE_ORDER)
        } else when {
            m.under -> insert(look, "<${p}u ${p}val=\"single\" ${p}color=\"${LINES.getValue(m.hue)}\"/>", "u", WORD_ORDER)
            m.hue == Hue.ORANGE -> insert(look, "<${p}shd ${p}val=\"clear\" ${p}color=\"auto\" ${p}fill=\"$ORANGE\"/>", "shd", WORD_ORDER)
            else -> insert(look, "<${p}highlight ${p}val=\"${NAMES.getValue(m.hue)}\"/>", "highlight", WORD_ORDER)
        }
        return look
    }

    private fun Run.copyLook(own: String): Run = Run(0, 0).also { it.look = if (own.isEmpty()) null else own.indices }

    /**
     * The order the formats lay down for what a look holds. Word calls a file damaged when one is out of
     * its place, so a new one goes in before the first that belongs after it.
     */
    private val WORD_ORDER = listOf(
        "rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow", "emboss", "imprint", "noProof",
        "snapToGrid", "vanish", "webHidden", "color", "spacing", "w", "kern", "position", "sz", "szCs", "highlight", "u", "effect", "bdr", "shd",
        "fitText", "vertAlign", "rtl", "cs", "em", "lang", "eastAsianLayout", "specVanish", "oMath",
    )
    private val SLIDE_ORDER = listOf(
        "ln", "noFill", "solidFill", "gradFill", "blipFill", "pattFill", "grpFill", "effectLst", "effectDag", "highlight", "uLnTx", "uLn", "uFillTx", "uFill",
        "latin", "ea", "cs", "sym", "hlinkClick", "hlinkMouseOver", "rtl", "extLst",
    )

    private fun insert(look: String, what: String, name: String, order: List<String>): String {
        val rank = order.indexOf(name)
        // What isn't on the list, a newer Word's own, belongs after all that is.
        val next = children(look).firstOrNull { k -> order.indexOf(k.name).let { it < 0 || it > rank } }
        val at = next?.from ?: look.lastIndexOf("</")
        return look.substring(0, at) + what + look.substring(at)
    }

    private class Kid(val name: String, val from: Int, val to: Int)

    /** The elements directly inside the one element [xml] is. */
    private fun children(xml: String): List<Kid> {
        val out = ArrayList<Kid>()
        var depth = 0
        var from = 0
        var i = 0
        while (true) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) return out
            val gt = OfficeTextEdit.tagEnd(xml, lt)
            val closing = xml[lt + 1] == '/'
            val name = xml.substring(lt + if (closing) 2 else 1, gt).takeWhile { !it.isWhitespace() && it != '/' && it != '>' }.substringAfter(':')
            if (closing) {
                depth--
                if (depth == 1) out += Kid(name, from, gt)
            } else {
                if (depth == 1) from = lt
                if (xml[gt - 2] == '/') { if (depth == 1) out += Kid(name, lt, gt) } else depth++
            }
            i = gt
        }
    }

    private fun value(xml: String, k: Kid, name: String): String =
        Regex("[\\s:]$name=\"([^\"]*)\"").find(xml.substring(k.from, k.to))?.groupValues?.get(1).orEmpty()

    /** The same text in the same paragraphs, in a part that still parses. A splice that went wrong is refused, never saved. */
    private fun verify(page: Page, xml: String, flavor: Flavor) {
        val ok = runCatching {
            Ooxml.parse(xml, DefaultHandler())
            OfficeTextEdit.scan(xml, flavor).filter { it.hasText }.map { it.text } == page.paragraphs.map { it.text }
        }.getOrDefault(false)
        if (!ok) throw ZipPatch.Refused("The highlights could not be placed in this file.")
    }

    // ── notes ──

    /** Which comment covers each text of a Word part, by where the text's element starts. */
    private fun commentsByNode(page: Page): Map<Int, String> {
        val marks = Regex("<w:commentRange(Start|End)\\s[^>]*w:id=\"([^\"]+)\"").findAll(page.xml).toList()
        if (marks.isEmpty()) return emptyMap()
        val out = HashMap<Int, String>()
        val open = LinkedHashSet<String>()
        var k = 0
        for (n in page.nodes.sortedBy { it.node.from }) {
            while (k < marks.size && marks[k].range.first < n.node.from) {
                val id = marks[k].groupValues[2]
                if (marks[k].groupValues[1] == "Start") open += id else open -= id
                k++
            }
            open.lastOrNull()?.let { out[n.node.from] = it }
        }
        return out
    }

    private fun withoutAnchor(xml: String, id: String): String {
        val q = Regex.escape(id)
        return xml.replace(Regex("<w:commentRange(?:Start|End)\\s[^>]*w:id=\"$q\"[^>]*/>"), "")
            // The run that holds only the reference goes with it; Word writes it as one of its own.
            .replace(Regex("<w:r(?:\\s[^>]*)?>(?:<w:rPr>(?:(?!</w:rPr>).)*</w:rPr>)?<w:commentReference\\s[^>]*w:id=\"$q\"[^>]*/></w:r>"), "")
    }

    /** A Word file's comments by number, or a deck's by slide, each on a line of its own. */
    private fun notes(s: OfficeEditSession): Map<String, String> {
        val out = HashMap<String, String>()
        if (!s.presentation) {
            val xml = ZipPatch.read(s.original, COMMENTS)?.toString(Charsets.UTF_8) ?: return out
            for (c in COMMENT.findAll(xml)) out[c.groupValues[1]] = OfficeTextEdit.scan(c.value, Flavor.WORD).joinToString("\n") { it.text }.trim()
        } else for ((i, sec) in s.sections.withIndex()) {
            val part = slideComments(s.original, sec.entry) ?: continue
            val xml = ZipPatch.read(s.original, part)?.toString(Charsets.UTF_8) ?: continue
            out["$i"] = Regex("<p:text>([^<]*)</p:text>").findAll(xml).mapNotNull { OfficeTextEdit.decode(it.groupValues[1]) }.joinToString("\u0000")
        }
        return out
    }

    /** A deck's comment names no words, so ours begin with them, in quotes. */
    private fun slideNote(notes: Map<String, String>, slide: Int, words: String): String {
        val head = quoted(words)
        return notes["$slide"]?.split('\u0000')?.firstOrNull { it.startsWith(head) }?.removePrefix(head).orEmpty()
    }

    private fun quoted(words: String) = "“" + words.replace(Regex("\\s+"), " ").take(80) + "” "

    private fun slideComments(zip: ByteArray, slide: String): String? =
        Ooxml.rels(ZipPatch.read(zip, Ooxml.relsPathOf(slide))?.toString(Charsets.UTF_8), slide).values.firstOrNull { it.type == "comments" }?.target

    private const val COMMENTS = "word/comments.xml"
    private val COMMENT = Regex("<w:comment\\s[^>]*?w:id=\"([^\"]+)\".*?</w:comment>", RegexOption.DOT_MATCHES_ALL)
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val TYPES = "[Content_Types].xml"
    private const val HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

    /** The parts a save changes or adds, with what ties a new one into the package. */
    private class Parts(private val zip: ByteArray, private val names: Set<String>) {
        private val now = LinkedHashMap<String, String>()

        fun get(name: String): String? = now[name] ?: if (name in names) ZipPatch.read(zip, name)?.toString(Charsets.UTF_8) else null

        fun put(name: String, xml: String) { now[name] = xml }

        fun build(): ByteArray {
            val changed = now.filterKeys { it in names }.mapValues { it.value.toByteArray(Charsets.UTF_8) }
            val added = now.filterKeys { it !in names }.mapValues { it.value.toByteArray(Charsets.UTF_8) }
            if (changed.isEmpty() && added.isEmpty()) return zip
            for ((_, xml) in now) Ooxml.parse(xml, DefaultHandler())
            val out = ZipPatch.add(ZipPatch.replace(zip, changed), added)
            ZipPatch.check(zip, out, changed, added)
            return out
        }

        /** [what] as the last thing in the part's one root, whether that was empty or not. */
        private fun inside(xml: String, root: String, what: String): String {
            val end = xml.lastIndexOf("</$root>")
            if (end >= 0) return xml.substring(0, end) + what + xml.substring(end)
            val shut = xml.lastIndexOf("/>")
            if (shut < 0) throw ZipPatch.Refused("A part of this file could not be added to.")
            return xml.substring(0, shut) + ">" + what + "</$root>"
        }

        private fun type(part: String, kind: String) {
            val xml = get(TYPES) ?: throw ZipPatch.Refused("This file has no list of its parts.")
            if (xml.contains("PartName=\"/$part\"")) return
            put(TYPES, inside(xml, "Types", "<Override PartName=\"/$part\" ContentType=\"$kind\"/>"))
        }

        private fun tie(from: String, target: String, kind: String): String {
            val at = Ooxml.relsPathOf(from)
            val xml = get(at) ?: "$HEAD<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"></Relationships>"
            Ooxml.rels(xml, from).entries.firstOrNull { it.value.type == kind }?.let { return it.value.target }
            var n = 1
            while (xml.contains("Id=\"rIdFilet$n\"")) n++
            val rel = "<Relationship Id=\"rIdFilet$n\" Type=\"$RELS/$kind\" Target=\"/$target\"/>"
            put(at, inside(xml, "Relationships", rel))
            return target
        }

        // Word: one part of comments, and a number each.

        fun nextComment(m: Mark, at: Long): String {
            val part = tie("word/document.xml", COMMENTS, "comments")
            val xml = get(part) ?: "$HEAD<w:comments xmlns:w=\"$W\"></w:comments>".also { type(part, "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml") }
            val id = ((Regex("w:id=\"(\\d+)\"").findAll(xml).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: -1) + 1).toString()
            val lines = m.note.trim().lines().joinToString("") { "<w:p><w:r><w:t xml:space=\"preserve\">${OfficeTextEdit.encode(it)}</w:t></w:r></w:p>" }
            val one = "<w:comment w:id=\"$id\" w:author=\"Filet\" w:date=\"${date(at)}\" w:initials=\"F\">$lines</w:comment>"
            put(part, inside(xml, "w:comments", one))
            return id
        }

        fun dropComment(id: String) {
            val part = Ooxml.rels(get(Ooxml.relsPathOf("word/document.xml")), "word/document.xml").values.firstOrNull { it.type == "comments" }?.target ?: return
            val xml = get(part) ?: return
            put(part, COMMENT.replace(xml) { if (it.groupValues[1] == id) "" else it.value })
        }

        // PowerPoint: a part a slide, and one list of who wrote them for the deck.

        fun addSlideNote(slide: String, m: Mark, at: Long) {
            val who = author()
            var n = 1
            while ("ppt/comments/comment$n.xml" in names || "ppt/comments/comment$n.xml" in now) n++
            val part = tie(slide, "ppt/comments/comment$n.xml", "comments")
            val xml = get(part) ?: "$HEAD<p:cmLst xmlns:p=\"$P\"></p:cmLst>".also { type(part, "application/vnd.openxmlformats-officedocument.presentationml.comments+xml") }
            val idx = (Regex("<p:cm\\s[^>]*authorId=\"$who\"[^>]*").findAll(xml).mapNotNull { Regex("idx=\"(\\d+)\"").find(it.value)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1
            val one = "<p:cm authorId=\"$who\" dt=\"${date(at).dropLast(1)}.000\" idx=\"$idx\"><p:pos x=\"10\" y=\"${10 + idx * 12}\"/><p:text>${OfficeTextEdit.encode(quoted(m.words) + m.note.trim())}</p:text></p:cm>"
            put(part, inside(xml, "p:cmLst", one))
        }

        fun dropSlideNote(slide: String, m: Mark) {
            val part = Ooxml.rels(get(Ooxml.relsPathOf(slide)), slide).values.firstOrNull { it.type == "comments" }?.target ?: return
            val xml = get(part) ?: return
            val head = "<p:text>" + OfficeTextEdit.encode(quoted(m.words))
            put(part, Regex("<p:cm\\s.*?</p:cm>", RegexOption.DOT_MATCHES_ALL).replace(xml) { if (it.value.contains(head)) "" else it.value })
        }

        private fun author(): String {
            val deck = "ppt/presentation.xml"
            val part = tie(deck, "ppt/commentAuthors.xml", "commentAuthors")
            val xml = get(part) ?: "$HEAD<p:cmAuthorLst xmlns:p=\"$P\"></p:cmAuthorLst>".also { type(part, "application/vnd.openxmlformats-officedocument.presentationml.commentAuthors+xml") }
            Regex("<p:cmAuthor\\s[^>]*name=\"Filet\"[^>]*").find(xml)?.let { a -> Regex("\\sid=\"(\\d+)\"").find(a.value)?.let { return it.groupValues[1] } }
            val id = (Regex("<p:cmAuthor\\s[^>]*").findAll(xml).mapNotNull { Regex("\\sid=\"(\\d+)\"").find(it.value)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: -1) + 1
            val one = "<p:cmAuthor id=\"$id\" name=\"Filet\" initials=\"F\" lastIdx=\"1000\" clrIdx=\"${id % 10}\"/>"
            put(part, inside(xml, "p:cmAuthorLst", one))
            return "$id"
        }
    }

    private fun date(at: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))
}
