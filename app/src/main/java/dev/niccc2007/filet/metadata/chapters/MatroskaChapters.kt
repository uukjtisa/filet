package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter

/**
 * Chapters of a Matroska or WebM file.
 *
 * The segment's top-level elements are walked by their headers, jumping over clusters by size, so no media is
 * read. Chapters usually come before the first cluster; when they come after, a SeekHead that names them
 * saves walking the clusters, and a file without one is walked to its end within a fixed number of steps.
 * An unknown-size segment runs to the end of the file; an unknown-size cluster ends the walk, since nothing
 * after it can be found without reading it.
 *
 * Of the editions, the default one is used (the first one shown when none is marked), never a hidden one. An
 * atom that is hidden or not enabled is left out with what is inside it; the ones that are shown are
 * flattened in file order, parent before its children. Names are the first one in English or with no language,
 * else the first. Times are nanoseconds, whatever the file's timestamp scale is.
 */
internal object MatroskaChapters {
    private const val EBML = 0x1A45DFA3L
    private const val SEGMENT = 0x18538067L
    private const val SEEKHEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val SEEK_POSITION = 0x53ACL
    private const val CLUSTER = 0x1F43B675L
    private const val CHAPTERS = 0x1043A770L
    private const val EDITION = 0x45B9L
    private const val EDITION_HIDDEN = 0x45BDL
    private const val EDITION_DEFAULT = 0x45DBL
    private const val ATOM = 0xB6L
    private const val TIME_START = 0x91L
    private const val ATOM_HIDDEN = 0x98L
    private const val ATOM_ENABLED = 0x4598L
    private const val DISPLAY = 0x80L
    private const val STRING = 0x85L
    private const val LANGUAGE = 0x437CL
    private const val LANGUAGE_IETF = 0x437DL

    private const val MOST_STEPS = 20_000
    private const val MOST_CHAPTERS_BYTES = 4 shl 20
    private const val MOST_ELEMENTS = 100_000

    /** [size] is -1 for an unknown size. */
    class Head(val id: Long, val size: Long, val length: Int)

    fun head(b: ByteArray, off: Int, avail: Int): Head? {
        if (avail < 2) return null
        val b0 = b.u8(off)
        if (b0 == 0) return null
        val idLen = Integer.numberOfLeadingZeros(b0) - 24 + 1
        if (idLen > 4 || idLen + 1 > avail) return null
        var id = 0L
        for (i in 0 until idLen) id = (id shl 8) or b.u8(off + i).toLong()
        val s0 = b.u8(off + idLen)
        if (s0 == 0) return null
        val sLen = Integer.numberOfLeadingZeros(s0) - 24 + 1
        if (idLen + sLen > avail) return null
        val mask = 0xFF shr sLen
        var v = (s0 and mask).toLong()
        var ones = (s0 and mask) == mask
        for (i in 1 until sLen) {
            val x = b.u8(off + idLen + i)
            v = (v shl 8) or x.toLong()
            if (x != 0xFF) ones = false
        }
        return Head(id, if (ones) -1L else v, idLen + sLen)
    }

    private fun headAt(g: Guard, at: Long, limit: Long): Head? {
        if (at < 0 || at >= limit) return null
        val b = g.bytes(at, minOf(12L, limit - at).toInt()) ?: return null
        return head(b, 0, b.size)
    }

    fun read(g: Guard): List<Chapter> {
        var at = 0L
        var seg = -1L
        var segEnd = g.size
        for (i in 0 until 8) {
            val h = headAt(g, at, g.size) ?: return emptyList()
            if (i == 0 && h.id != EBML) return emptyList()
            if (h.id == SEGMENT) {
                seg = at + h.length
                segEnd = if (h.size < 0) g.size else minOf(g.size, seg + h.size)
                break
            }
            if (h.size < 0) return emptyList()
            at += h.length + h.size
        }
        if (seg < 0) return emptyList()

        var cur = seg
        var steps = 0
        var chaptersAt = -1L
        val more = ArrayList<Long>()
        while (cur < segEnd && steps++ < MOST_STEPS) {
            val h = headAt(g, cur, segEnd) ?: break
            val data = cur + h.length
            when (h.id) {
                CHAPTERS -> return chaptersAt(g, data, h.size)
                SEEKHEAD -> seekHead(g, data, h.size) { id, pos ->
                    if (id == CHAPTERS && chaptersAt < 0) chaptersAt = pos
                    if (id == SEEKHEAD && more.size < 4) more.add(pos)
                }
                CLUSTER -> if (chaptersAt >= 0) break
            }
            if (h.size < 0) break
            cur = data + h.size
        }
        var i = 0
        while (chaptersAt < 0 && i < more.size) {
            val pos = seg + more[i++]
            val h = headAt(g, pos, segEnd) ?: continue
            if (h.id == SEEKHEAD) {
                seekHead(g, pos + h.length, h.size) { id, p -> if (id == CHAPTERS && chaptersAt < 0) chaptersAt = p }
            }
        }
        if (chaptersAt < 0) return emptyList()
        val pos = seg + chaptersAt
        val h = headAt(g, pos, segEnd) ?: return emptyList()
        return if (h.id == CHAPTERS) chaptersAt(g, pos + h.length, h.size) else emptyList()
    }

    private fun seekHead(g: Guard, at: Long, size: Long, found: (Long, Long) -> Unit) {
        if (size < 0 || size > 65_536) return
        val b = g.bytes(at, size.toInt()) ?: return
        each(b, 0, b.size) { id, from, to ->
            if (id == SEEK) {
                var seekId = -1L
                var pos = -1L
                each(b, from, to) { kid, f, t ->
                    if (kid == SEEK_ID && t - f in 1..4) seekId = uint(b, f, t)
                    if (kid == SEEK_POSITION) pos = uint(b, f, t)
                }
                if (seekId >= 0 && pos >= 0) found(seekId, pos)
            }
        }
    }

    private fun chaptersAt(g: Guard, at: Long, size: Long): List<Chapter> {
        if (size < 0 || size > MOST_CHAPTERS_BYTES) return emptyList()
        return parse(g.bytes(at, size.toInt()) ?: return emptyList())
    }

    /** Each element in [from, to): its id and where its data runs. The walk stops at anything it can't parse. */
    private fun each(b: ByteArray, from: Int, to: Int, f: (Long, Int, Int) -> Unit) {
        var at = from
        var n = 0
        while (at < to && n++ < MOST_ELEMENTS) {
            val h = head(b, at, to - at) ?: return
            val data = at + h.length
            val end = if (h.size < 0 || h.size > to - data) to else (data + h.size.toInt())
            f(h.id, data, end)
            at = end
        }
    }

    private fun uint(b: ByteArray, from: Int, to: Int): Long {
        var v = 0L
        for (i in from until minOf(to, from + 8)) v = (v shl 8) or b.u8(i).toLong()
        return v
    }

    private class Edition(val hidden: Boolean, val default: Boolean, val from: Int, val to: Int)

    fun parse(b: ByteArray): List<Chapter> {
        val editions = ArrayList<Edition>()
        each(b, 0, b.size) { id, from, to ->
            if (id == EDITION && editions.size < 64) {
                var hidden = false
                var default = false
                each(b, from, to) { kid, f, t ->
                    if (kid == EDITION_HIDDEN) hidden = uint(b, f, t) != 0L
                    if (kid == EDITION_DEFAULT) default = uint(b, f, t) != 0L
                }
                editions.add(Edition(hidden, default, from, to))
            }
        }
        val shown = editions.filter { !it.hidden }
        val pick = shown.firstOrNull { it.default } ?: shown.firstOrNull() ?: return emptyList()
        val out = ArrayList<Chapter>()
        atoms(b, pick.from, pick.to, 0, out)
        return out
    }

    private fun atoms(b: ByteArray, from: Int, to: Int, depth: Int, out: MutableList<Chapter>) {
        if (depth > 8) return
        each(b, from, to) { id, f, t ->
            if (id != ATOM || out.size >= Limits.MAX_CHAPTERS) return@each
            var start = -1L
            var hidden = false
            var enabled = true
            val names = ArrayList<Pair<String, String>>()
            each(b, f, t) { kid, kf, kt ->
                when (kid) {
                    TIME_START -> start = uint(b, kf, kt)
                    ATOM_HIDDEN -> hidden = uint(b, kf, kt) != 0L
                    ATOM_ENABLED -> enabled = uint(b, kf, kt) != 0L
                    DISPLAY -> if (names.size < 32) {
                        var text: String? = null
                        var lang = "eng"
                        each(b, kf, kt) { x, xf, xt ->
                            when (x) {
                                STRING -> if (text == null) text = String(b, xf, xt - xf, Charsets.UTF_8)
                                LANGUAGE -> lang = String(b, xf, xt - xf, Charsets.ISO_8859_1).trimEnd('\u0000')
                                LANGUAGE_IETF -> lang = String(b, xf, xt - xf, Charsets.ISO_8859_1).trimEnd('\u0000')
                            }
                        }
                        text?.let { names.add(lang to it) }
                    }
                }
            }
            if (hidden || !enabled) return@each
            if (start >= 0) {
                val plain = names.firstOrNull { (l, _) -> l.isEmpty() || l == "eng" || l == "und" || l.startsWith("en") }
                val name = (plain ?: names.firstOrNull())?.second.orEmpty()
                out.add(Chapter(start / 1_000_000L, cleanName(name)))
            }
            atoms(b, f, t, depth + 1, out)
        }
    }
}
