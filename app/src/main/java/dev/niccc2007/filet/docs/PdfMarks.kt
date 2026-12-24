package dev.niccc2007.filet.docs

import dev.niccc2007.filet.readers.marks.Hue
import dev.niccc2007.filet.readers.marks.Mark
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Highlights in a PDF, as every PDF program keeps them: annotations on the page.
 *
 * Decision: a save only ever adds to the end. A PDF is made to be updated that way: the new objects go
 * after the old file, then an index of just those, which points at the index before it. Every byte the
 * file had stays where it was, so a signature over them still holds, and the worst a mistake here could
 * do is undone by cutting the end off. Writing the whole file again, as taking a password off has to,
 * would break the first and lose the second.
 *
 * Where a highlight lies is kept as shares of the page as it is shown ([Box]), turned and cropped, since
 * that is what a page on the screen knows; [Frame] takes them to the page's own points and back.
 */
internal object PdfMarks {

    /** One line's worth of a highlight, on page [page] from 0: shares of its width and height, from the top left. */
    data class Box(val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** [boxes] as a [Mark] keeps them in its spot. */
    fun spot(boxes: List<Box>): String = boxes.joinToString(";") { b -> "${b.page}," + listOf(b.left, b.top, b.right, b.bottom).joinToString(",") { "%.5f".format(Locale.ROOT, it) } }

    fun boxes(spot: String): List<Box> = spot.split(';').mapNotNull { s ->
        val v = s.split(',').mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
        if (v.size == 5 && v[0] >= 0) Box(v[0].toInt(), v[1].coerceIn(0f, 1f), v[2].coerceIn(0f, 1f), v[3].coerceIn(0f, 1f), v[4].coerceIn(0f, 1f)) else null
    }

    /** A page's visible part in its own points, and how far it is turned for showing. */
    class Frame(val left: Double, val bottom: Double, val width: Double, val height: Double, val turn: Int) {

        /** The corners of [b] in the page's points: left, bottom, right, top. */
        fun points(b: Box): DoubleArray {
            val a = point(b.left.toDouble(), b.top.toDouble())
            val c = point(b.right.toDouble(), b.bottom.toDouble())
            return doubleArrayOf(minOf(a.first, c.first), minOf(a.second, c.second), maxOf(a.first, c.first), maxOf(a.second, c.second))
        }

        private fun point(x: Double, y: Double): Pair<Double, Double> {
            val (u, v) = when (turn) {
                90 -> y to x
                180 -> 1 - x to y
                270 -> 1 - y to 1 - x
                else -> x to 1 - y
            }
            return left + u * width to bottom + v * height
        }

        fun box(page: Int, x0: Double, y0: Double, x1: Double, y1: Double): Box {
            fun share(x: Double, y: Double): Pair<Double, Double> {
                val u = (x - left) / width
                val v = (y - bottom) / height
                return when (turn) {
                    90 -> v to u
                    180 -> 1 - u to v
                    270 -> 1 - v to 1 - u
                    else -> u to 1 - v
                }
            }
            val a = share(x0, y0)
            val b = share(x1, y1)
            fun f(d: Double) = d.toFloat().coerceIn(0f, 1f)
            return Box(page, f(minOf(a.first, b.first)), f(minOf(a.second, b.second)), f(maxOf(a.first, b.first)), f(maxOf(a.second, b.second)))
        }
    }

    class Refused(why: String) : IllegalStateException(why)

    // ── reading ──

    /** The highlights and underlines [src] has. Empty for a file that can't be read this way: it shows without them. */
    fun read(src: PdfSource, password: String?): List<Mark> = runCatching {
        val f = File(src, password)
        val out = ArrayList<Mark>()
        for ((i, page) in f.pages().withIndex()) {
            val list = f.annots(page.dict) ?: continue
            for (r in list.items) {
                val num = (r as? PRef)?.num ?: continue
                val d = f.dict(r) ?: continue
                val kind = d.name("Subtype")
                if (kind != "Highlight" && kind != "Underline") continue
                val frame = page.frame ?: continue
                val quads = (f.value(d["QuadPoints"]) as? PArr)?.items?.mapNotNull { (it as? PNum)?.text?.toDoubleOrNull() }.orEmpty()
                val boxes = quads.chunked(8).filter { it.size == 8 }.map { q -> frame.box(i, minOf(q[0], q[2], q[4], q[6]), minOf(q[1], q[3], q[5], q[7]), maxOf(q[0], q[2], q[4], q[6]), maxOf(q[1], q[3], q[5], q[7])) }
                if (boxes.isEmpty()) continue
                val c = (f.value(d["C"]) as? PArr)?.items?.mapNotNull { (it as? PNum)?.text?.toDoubleOrNull() }.orEmpty()
                val hue = if (c.size == 3) OfficeMarks.hueOf(((c[0] * 255).toInt() shl 16) or ((c[1] * 255).toInt() shl 8) or (c[2] * 255).toInt()) else null
                out += Mark(
                    id = "f:$num", words = text(f.value(d[WORDS])).ifBlank { UNKNOWN }, before = "#$num", item = i,
                    share = boxes[0].top, spot = spot(boxes), hue = hue ?: Hue.YELLOW, under = kind == "Underline", note = text(f.value(d["Contents"])).take(Mark.MOST_NOTE),
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    /** What stands for the words of a highlight another program made: an annotation doesn't hold them. */
    const val UNKNOWN = "…"
    private const val WORDS = "FiletWords"

    private fun text(o: PObj?): String {
        val b = (o as? PStr)?.bytes ?: return ""
        return when {
            b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
            b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> String(b, 3, b.size - 3, Charsets.UTF_8)
            else -> String(b, Charsets.ISO_8859_1)
        }.replace('\r', '\n')
    }

    // ── writing ──

    /**
     * What goes after the end of [src] to put [add] on its pages and take the annotations numbered in
     * [remove] off. Nothing of [src] itself changes.
     *
     * @throws Refused when it can't be done without risk to the file.
     */
    fun tail(src: PdfSource, password: String?, add: List<Mark>, remove: Set<Int>, now: Long): ByteArray {
        val f = File(src, password)
        if (f.u.indexAt < 0) throw Refused("This PDF's index is damaged, so highlights can't be put into it.")
        if (f.limited()) throw Refused("This PDF's author allows no changes to it.")
        val out = Tail(src, f)
        val pages = f.pages()
        for ((i, page) in pages.withIndex()) {
            val mine = add.mapNotNull { m -> boxes(m.spot).filter { it.page == i }.takeIf { it.isNotEmpty() }?.let { m to it } }
            val had = f.annots(page.dict)?.items.orEmpty()
            val off = had.filter { r -> r is PRef && (r.num in remove || (f.dict(r)?.get("Parent") as? PRef)?.num in remove) }.toSet()
            if (mine.isEmpty() && off.isEmpty()) continue
            val frame = page.frame ?: throw Refused("A page of this PDF has no size.")
            val list = PArr(had.filter { it !in off }.toMutableList())
            for ((m, boxes) in mine) list.items += PRef(out.annotation(m, boxes, frame, page.num, now), 0)
            val held = page.dict["Annots"]
            // The list may be an object by itself, which is then the only thing that changes.
            if (held is PRef) out.put(held.num, held.gen, list, packed = true)
            else { page.dict.map["Annots"] = list; out.put(page.num, page.gen, page.dict, packed = true) }
        }
        return out.finish()
    }

    private class Page(val num: Int, val gen: Int, val dict: PDict, val frame: Frame?)

    /** The parsed file, its lock opened. Strings come out of it open, so everything written goes back locked. */
    private class File(src: PdfSource, password: String?) {
        val u = Unlocker(Bytes(src))
        val sec: Security
        private val seen = HashMap<Int, PObj?>()

        init {
            val enc = u.encryptDict()
            sec = if (enc == null) Security.NONE else u.opened(password.orEmpty()).first ?: throw Refused("This PDF needs its password first.")
        }

        fun value(o: PObj?): PObj? = if (o is PRef) seen.getOrPut(o.num) { u.any(o.num, sec) } else o
        fun dict(o: PObj?): PDict? = value(o) as? PDict
        fun annots(page: PDict): PArr? = value(page["Annots"]) as? PArr

        /** Certified so that no change at all is allowed. */
        fun limited(): Boolean {
            val perms = dict(dict(u.trailer!!["Root"])?.get("Perms")) ?: return false
            val sig = dict(perms["DocMDP"]) ?: return false
            val level = (value(sig["Reference"]) as? PArr)?.items?.firstNotNullOfOrNull { dict(dict(it)?.get("TransformParams"))?.num("P") }
            return level == null || level < 3
        }

        fun pages(): List<Page> {
            val out = ArrayList<Page>()
            val been = HashSet<Int>()
            class From(val media: PObj?, val crop: PObj?, val turn: Long?)
            fun walk(r: PObj?, from: From, depth: Int) {
                if (r !is PRef || depth > 60 || !been.add(r.num) || out.size > MOST_PAGES) return
                val d = dict(r) ?: return
                val here = From(d["MediaBox"] ?: from.media, d["CropBox"] ?: from.crop, (value(d["Rotate"]) as? PNum)?.long ?: from.turn)
                val kids = value(d["Kids"]) as? PArr
                if (kids != null && d.name("Type") != "Page") kids.items.forEach { walk(it, here, depth + 1) }
                else out += Page(r.num, r.gen, d, frame(here.media, here.crop, here.turn))
            }
            walk(dict(u.trailer!!["Root"])?.get("Pages"), From(null, null, null), 0)
            if (out.isEmpty()) throw Refused("No pages were found in this PDF.")
            return out
        }

        private fun rect(o: PObj?): DoubleArray? = (value(o) as? PArr)?.items?.mapNotNull { (value(it) as? PNum)?.text?.toDoubleOrNull() }?.takeIf { it.size == 4 }
            ?.let { doubleArrayOf(minOf(it[0], it[2]), minOf(it[1], it[3]), maxOf(it[0], it[2]), maxOf(it[1], it[3])) }

        private fun frame(media: PObj?, crop: PObj?, turn: Long?): Frame? {
            // A page that says no size is a letter page, to every reader there is.
            val m = rect(media) ?: doubleArrayOf(0.0, 0.0, 612.0, 792.0)
            val c = rect(crop)
            val r = if (c == null) m else doubleArrayOf(maxOf(m[0], c[0]), maxOf(m[1], c[1]), minOf(m[2], c[2]), minOf(m[3], c[3])).takeIf { it[2] > it[0] && it[3] > it[1] } ?: m
            if (r[2] <= r[0] || r[3] <= r[1]) return null
            return Frame(r[0], r[1], r[2] - r[0], r[3] - r[1], (((turn ?: 0) % 360 + 360) % 360).toInt())
        }
    }

    /** New objects after the end of the file, and the index of them. */
    private class Tail(src: PdfSource, private val f: File) {
        private val size = src.size
        private val out = ByteArrayOutputStream()
        private val at = java.util.TreeMap<Int, Pair<Long, Int>>()
        private var next = maxOf(f.u.trailer!!.num("Size")?.toInt() ?: 0, (f.u.xref.keys.maxOrNull() ?: 0) + 1)

        init {
            // Some files end without a line end, and a number may not run on from their last word.
            out.write('\n'.code)
        }

        private fun text(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))

        /** @param packed its strings are open and have to be locked again, which is so for all [File] hands out. */
        fun put(num: Int, gen: Int, o: PObj, packed: Boolean, data: ByteArray? = null) {
            val copy = if (packed) copy(o) else o
            f.sec.sealStrings(copy, num, gen)
            at[num] = size + out.size() to gen
            text("$num $gen obj\n")
            if (data == null) text(f.u.serial(copy))
            else {
                val sealed = f.sec.sealStream(data, num, gen)
                (copy as PDict).map["Length"] = PNum(sealed.size.toString())
                text(f.u.serial(copy))
                text("\nstream\n")
                out.write(sealed)
                text("\nendstream")
            }
            text("\nendobj\n")
        }

        private fun copy(o: PObj): PObj = when (o) {
            is PStr -> PStr(o.bytes.copyOf())
            is PArr -> PArr(o.items.mapTo(ArrayList()) { copy(it) })
            is PDict -> PDict(LinkedHashMap(o.map.mapValues { copy(it.value) }))
            else -> o
        }

        fun annotation(m: Mark, boxes: List<Box>, frame: Frame, page: Int, now: Long): Int {
            val rects = boxes.map(frame::points)
            val whole = doubleArrayOf(rects.minOf { it[0] }, rects.minOf { it[1] }, rects.maxOf { it[2] }, rects.maxOf { it[3] })
            val sideways = frame.turn == 90 || frame.turn == 270
            val ink = (if (m.under) LINE else FILL).getValue(m.hue)
            val rgb = listOf(ink shr 16 and 255, ink shr 8 and 255, ink and 255).map { it / 255.0 }
            // The look goes with it: Android's reader and others draw an annotation only from that.
            val look = StringBuilder()
            if (!m.under) look.append("/G gs ")
            look.append(rgb.joinToString(" ") { n(it).text }).append(if (m.under) " RG " else " rg ")
            for (r in rects) {
                if (!m.under) look.append("${n(r[0]).text} ${n(r[1]).text} ${n(r[2] - r[0]).text} ${n(r[3] - r[1]).text} re f ")
                else {
                    val w = (if (sideways) r[2] - r[0] else r[3] - r[1]) * 0.08
                    val (a, b) = when (frame.turn) {
                        90 -> (r[2] - w to r[1]) to (r[2] - w to r[3])
                        180 -> (r[0] to r[3] - w) to (r[2] to r[3] - w)
                        270 -> (r[0] + w to r[1]) to (r[0] + w to r[3])
                        else -> (r[0] to r[1] + w) to (r[2] to r[1] + w)
                    }
                    look.append("${n(w).text} w ${n(a.first).text} ${n(a.second).text} m ${n(b.first).text} ${n(b.second).text} l S ")
                }
            }
            val state = next++
            val form = next++
            val num = next++
            put(state, 0, dict("Type" to PName("ExtGState"), "BM" to PName("Multiply"), "ca" to PNum("1")), packed = false)
            put(form, 0, dict("Type" to PName("XObject"), "Subtype" to PName("Form"), "BBox" to arr(whole.toList()), "Resources" to dict("ExtGState" to dict("G" to PRef(state, 0))), "Group" to dict("S" to PName("Transparency"))), packed = false, data = look.toString().toByteArray(Charsets.ISO_8859_1))
            val d = dict(
                "Type" to PName("Annot"), "Subtype" to PName(if (m.under) "Underline" else "Highlight"), "Rect" to arr(whole.toList()),
                // Not the order the standard's picture shows but the one every program writes: top left, top right, bottom left, bottom right.
                "QuadPoints" to arr(rects.flatMap { r -> listOf(r[0], r[3], r[2], r[3], r[0], r[1], r[2], r[1]) }),
                "C" to arr(rgb), "F" to PNum("4"), "P" to PRef(page, 0), "T" to str("Filet"), "NM" to str("filet-" + m.id),
                "M" to PStr(date(now).toByteArray(Charsets.ISO_8859_1)), "AP" to dict("N" to PRef(form, 0)), WORDS to str(m.words.take(2_000)),
            )
            if (m.note.isNotBlank()) d.map["Contents"] = str(m.note.trim())
            put(num, 0, d, packed = false)
            return num
        }

        private fun dict(vararg of: Pair<String, PObj>) = PDict(linkedMapOf(*of))
        private fun arr(v: List<Double>) = PArr(v.mapTo(ArrayList()) { n(it) })
        private fun n(v: Double) = PNum("%.3f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.').let { if (it == "-0" || it.isEmpty()) "0" else it })
        private fun str(s: String) = PStr(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + s.toByteArray(Charsets.UTF_16BE))
        private fun date(now: Long) = SimpleDateFormat("'D:'yyyyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now))

        /** The index in the form the file's own has: a reader may know only that one. */
        fun finish(): ByteArray {
            if (at.isEmpty()) return ByteArray(0)
            val was = f.u.trailer!!
            val streamed = was.name("Type") == "XRef"
            val self = next
            val start = size + out.size()
            if (streamed) { next++; at[self] = start to 0 }
            val t = LinkedHashMap<String, PObj>()
            if (streamed) t["Type"] = PName("XRef")
            t["Size"] = PNum(next.toString())
            for (k in listOf("Root", "Info", "Encrypt", "ID")) was[k]?.let { t[k] = it }
            t["Prev"] = PNum(f.u.indexAt.toString())
            // Runs of numbers that follow one another, each with its first and how many.
            val runs = ArrayList<MutableList<Int>>()
            for (n in at.keys) if (runs.lastOrNull()?.last() == n - 1) runs.last() += n else runs += mutableListOf(n)
            if (streamed) {
                val rows = ByteArrayOutputStream()
                for ((where, gen) in at.values) {
                    rows.write(1)
                    for (s in 7 downTo 0) rows.write(((where ushr (8 * s)) and 0xFF).toInt())
                    rows.write((gen ushr 8) and 0xFF)
                    rows.write(gen and 0xFF)
                }
                t["W"] = PArr(mutableListOf(PNum("1"), PNum("8"), PNum("2")))
                t["Index"] = PArr(runs.flatMapTo(ArrayList<PObj>()) { listOf(PNum(it.first().toString()), PNum(it.size.toString())) })
                t["Length"] = PNum(rows.size().toString())
                text("$self 0 obj\n${f.u.serial(PDict(t))}\nstream\n")
                out.write(rows.toByteArray())
                text("\nendstream\nendobj\n")
            } else {
                text("xref\n")
                for (r in runs) {
                    text("${r.first()} ${r.size}\n")
                    for (n in r) at.getValue(n).let { (where, gen) -> text("%010d %05d n \n".format(Locale.ROOT, where, gen)) }
                }
                text("trailer\n${f.u.serial(PDict(t))}\n")
            }
            text("startxref\n$start\n%%EOF\n")
            return out.toByteArray()
        }
    }

    private val FILL = mapOf(Hue.YELLOW to 0xFFE98A, Hue.GREEN to 0xBFEAB0, Hue.BLUE to 0xB0DFF6, Hue.PINK to 0xFBC6DD, Hue.ORANGE to 0xFFCFA8)
    private val LINE = mapOf(Hue.YELLOW to 0xD9A800, Hue.GREEN to 0x3F9A4B, Hue.BLUE to 0x2587B5, Hue.PINK to 0xCF3F83, Hue.ORANGE to 0xDB7420)
    private const val MOST_PAGES = 100_000
}
