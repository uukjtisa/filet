package dev.niccc2007.filet.readers.word

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A copy of a Word file holding only its first blocks, so its first pages can be shown while the
 * whole of it is laid out. Pure.
 *
 * The engine reads a document to its end before it lays out page one: 13 s for 98 pages on a
 * mid-range phone. Laid out alone, the first blocks give the same first pages, as long as nothing
 * on them depends on what comes later. So [allowed] looks for everything known to: a printed page
 * count, notes, a table of contents, references to page numbers. What it doesn't know, it doesn't
 * cut: a file it is unsure of waits for the whole layout, and only loses the head start.
 */
object WordCut {

    /** Letters of text enough for about four pages, counted as [weight] does. */
    const val ENOUGH = 9_000

    /** A document with less than this after the cut isn't worth cutting. */
    private const val WORTH = 6_000

    private const val BODY = "word/document.xml"

    /** The largest document part looked at. A cut has to be quick, or it is no head start. */
    private const val MOST = 24 * 1024 * 1024

    /**
     * Fields whose result is known before the layout is: anything else asked for by a field may
     * need a page that isn't in the copy (NUMPAGES, SECTIONPAGES, PAGEREF, TOC, INDEX, REF...).
     */
    private val SAFE_FIELDS = setOf("PAGE", "HYPERLINK", "DATE", "TIME", "CREATEDATE", "SAVEDATE", "AUTHOR", "TITLE", "FILENAME", "SYMBOL", "SEQ")

    /** Everything in these parts must be understood, since all of them can be drawn on page one. */
    private val DRAWN = Regex("""word/(document|header\d*|footer\d*)\.xml""")

    /** Whether the parts drawn, by name, hold nothing that depends on the pages to come. */
    fun allowed(parts: Map<String, String>): Boolean = parts.isNotEmpty() && parts.values.all { xml ->
        // A field is often split over several runs, so its name is judged only once they are joined.
        !NOTES.containsMatchIn(xml) && !CONTENTS.containsMatchIn(xml) && fields(xml).all(::safe)
    }

    /**
     * What a look into the file tells before the engine opens it.
     *
     * @param pages about how many there are, by their letters.
     * @param maths it has equations, which need an engine of their own.
     * @param first a copy to show the first pages from, or null when it has to wait for the whole.
     */
    class Look(val pages: Int, val maths: Boolean, val first: ByteArray?)

    /** Null for a file that isn't a readable Word archive, a locked one among them. */
    fun look(docx: ByteArray): Look? = runCatching {
        val body = ZipInputStream(ByteArrayInputStream(docx)).use { z ->
            generateSequence { z.nextEntry }.firstOrNull { it.name == BODY } ?: return null
            z.readUpTo(MOST)?.toString(Charsets.UTF_8) ?: return Look(MANY, maths = false, first = null)
        }
        val letters = blocks(body)?.blocks?.sumOf { weight(body, it) } ?: (body.length / 6)
        Look((letters / A_PAGE).coerceAtLeast(1), "<m:oMath" in body, of(docx))
    }.getOrNull()

    /** Letters on a page, as [weight] counts them, and the count for a text too long to be read here. */
    private const val A_PAGE = 2_250
    // 2000 paragraphs and i stop counting
    private const val MANY = 2_000

    /** The copy, or null when the file may not be cut, is too short to be worth it, or can't be read. */
    fun of(docx: ByteArray, enough: Int = ENOUGH): ByteArray? = runCatching {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(docx)).use { z ->
            var total = 0L
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = z.readUpTo(MOST) ?: return null
                total += bytes.size
                if (total > 4L * MOST || entries.put(e.name, bytes) != null) return null
            }
        }
        val drawn = entries.filterKeys(DRAWN::matches).mapValues { it.value.toString(Charsets.UTF_8) }
        val body = drawn[BODY] ?: return null
        if (!allowed(drawn)) return null
        val short = cut(body, enough) ?: return null
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.setLevel(1)
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(if (name == BODY) short.toByteArray(Charsets.UTF_8) else bytes)
                z.closeEntry()
            }
        }
        out.toByteArray()
    }.getOrNull()

    /**
     * [xml] with the body's first blocks, and the page setup that governed them: the next one after
     * the cut, since a section's setup stands at its end.
     */
    fun cut(xml: String, enough: Int = ENOUGH): String? {
        val body = blocks(xml) ?: return null
        var sum = 0
        var keep = 0
        // enough for the first pages. just enough
        while (keep < body.blocks.size && sum < enough) sum += weight(xml, body.blocks[keep++])
        val rest = (keep until body.blocks.size).sumOf { weight(xml, body.blocks[it]) }
        if (keep == 0 || rest < WORTH) return null
        val at = body.blocks[keep - 1].last + 1
        val setup = SETUP.find(xml, at)?.takeIf { it.range.first < body.end }?.value.orEmpty()
        return xml.substring(0, at) + setup + xml.substring(body.end)
    }

    private class Body(val blocks: List<IntRange>, val end: Int)

    /** The body's own children, found by depth, so a cut never falls inside a table. */
    private fun blocks(xml: String): Body? {
        val open = Regex("<w:body(?:\\s[^>]*)?>").find(xml) ?: return null
        val out = ArrayList<IntRange>()
        var depth = 0
        var from = 0
        var i = open.range.last + 1
        while (true) {
            i = xml.indexOf('<', i)
            if (i < 0) return null
            // Not in what Word writes, and what they'd hide can't be counted: not cut.
            if (xml.startsWith("<!", i) || xml.startsWith("<?", i)) return null
            val end = tagEnd(xml, i) ?: return null
            when {
                xml[i + 1] == '/' -> {
                    if (depth == 0) return if (xml.startsWith("</w:body>", i)) Body(out, i) else null
                    if (--depth == 0) out += from..end
                }
                xml[end - 1] == '/' -> if (depth == 0) out += i..end
                else -> if (depth++ == 0) from = i
            }
            i = end + 1
        }
    }

    /** The `>` that closes the tag at [from], past any in an attribute's value. */
    private fun tagEnd(xml: String, from: Int): Int? {
        var quote = '\u0000'
        for (i in from until xml.length) {
            val c = xml[i]
            if (quote != '\u0000') { if (c == quote) quote = '\u0000' } else if (c == '"' || c == '\'') quote = c else if (c == '>') return i
        }
        return null
    }

    /** About how much of a page a block takes: its letters, something for being a line at all, more for a picture. */
    private fun weight(xml: String, block: IntRange): Int {
        var letters = 0
        var inTag = false
        // count letters, skip the tags, cry
        for (i in block) when (xml[i]) { '<' -> inTag = true; '>' -> inTag = false; else -> if (!inTag) letters++ }
        val s = xml.substring(block)
        return letters + 60 + if ("<w:drawing" in s || "<w:pict" in s) 900 else 0
    }

    private fun safe(field: String): Boolean = field.trim().substringBefore(' ').substringBefore('\\').uppercase() in SAFE_FIELDS

    /** Each complex field's instruction, put together from its runs, and each simple field's. */
    private fun fields(xml: String): List<String> {
        val out = ArrayList<String>()
        val open = ArrayDeque<StringBuilder>()
        for (m in FIELD_PART.findAll(xml)) when {
            m.groupValues[1] == "begin" -> open.addLast(StringBuilder())
            m.groupValues[1] == "separate" || m.groupValues[1] == "end" -> if (m.groupValues[1] == "end") open.removeLastOrNull()?.let { out += it.toString() }
            m.groupValues[2].isNotEmpty() -> open.lastOrNull()?.append(m.groupValues[2]) ?: out.add("?")
            m.groupValues[3].isNotEmpty() -> out += m.groupValues[3]
        }
        // One never closed is one not understood.
        if (open.isNotEmpty()) out += "?"
        return out
    }

    private val NOTES = Regex("""<w:(footnoteReference|endnoteReference|footnotePr|endnotePr)\b""")
    private val CONTENTS = Regex("""<w:docPartGallery\b[^>]*(Table of Contents|Bibliographies)|<w:altChunk\b""")
    private val FIELD_PART = Regex("""<w:fldChar\b[^>]*w:fldCharType="(\w+)"|<w:instrText\b[^>]*>([^<]*)<|<w:fldSimple\b[^>]*w:instr="([^"]*)"""")
    private val SETUP = Regex("""<w:sectPr\b[^>]*/>|<w:sectPr\b.*?</w:sectPr>""", RegexOption.DOT_MATCHES_ALL)

    private fun java.io.InputStream.readUpTo(most: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > most) return null
            out.write(buf, 0, n)
        }
    }
}
