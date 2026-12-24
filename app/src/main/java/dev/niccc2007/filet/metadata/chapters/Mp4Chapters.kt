package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter

/**
 * Reading chapters out of MP4, M4A, M4B and MOV, by looking at the atom headers only.
 *
 * Two ways exist side by side in the wild. The Nero list (`moov/udta/chpl`) is one atom of names and times;
 * a QuickTime chapter track is a text track that another track points at with `tref/chap`, its times in the
 * sample table and its names in the samples. When a file has both, the list wins: it is what Filet writes,
 * and a track that is left over from an older tool must not undo it.
 *
 * The edit list of a text track is not applied. Chapter tracks are written without one by every tool met so
 * far, and honouring a hostile one would mean more reads for no chapter.
 */
internal object Mp4Chapters {
    val MOOV = fourcc("moov")
    val MOOF = fourcc("moof")
    val MVEX = fourcc("mvex")
    val CMOV = fourcc("cmov")
    val UDTA = fourcc("udta")
    val CHPL = fourcc("chpl")
    val TRAK = fourcc("trak")
    val TREF = fourcc("tref")
    val CHAP = fourcc("chap")
    val FREE = fourcc("free")
    private val TKHD = fourcc("tkhd")
    private val MDIA = fourcc("mdia")
    private val MDHD = fourcc("mdhd")
    private val MINF = fourcc("minf")
    private val STBL = fourcc("stbl")
    private val STTS = fourcc("stts")
    private val STSZ = fourcc("stsz")
    private val STSC = fourcc("stsc")
    private val STCO = fourcc("stco")
    private val CO64 = fourcc("co64")

    /** Samples, chunks and table rows looked at in one text track: far more than any list of chapters. */
    private const val MOST = 5000
    private const val MAX_BOX_KIDS = 4096

    /**
     * An atom. [toEnd]: its size field is 0, so it runs to the end of whatever holds it. [cut]: it claims to
     * run past the end of what holds it, and [end] is then that end.
     */
    class Box(val type: Int, val start: Long, val header: Int, val end: Long, val toEnd: Boolean, val cut: Boolean) {
        val body: Long get() = start + header
    }

    fun boxAt(g: Guard, at: Long, limit: Long): Box? {
        val room = limit - at
        if (at < 0 || room < 8) return null
        val h = g.bytes(at, minOf(16L, room).toInt()) ?: return null
        val s32 = h.u32(0)
        val type = h.i32(4)
        var header = 8
        var size = s32
        var toEnd = false
        if (s32 == 1L) {
            if (h.size < 16) return null
            size = h.u64(8)
            header = 16
            if (size < 0) return null
        } else if (s32 == 0L) {
            size = room
            toEnd = true
        }
        if (size < header) return null
        if (size > room) return Box(type, at, header, limit, toEnd, cut = true)
        return Box(type, at, header, at + size, toEnd, cut = false)
    }

    private fun kids(g: Guard, parent: Box, most: Int = MAX_BOX_KIDS): List<Box> {
        val out = ArrayList<Box>()
        if (parent.cut) return out
        var at = parent.body
        while (out.size < most) {
            val b = boxAt(g, at, parent.end) ?: break
            out.add(b)
            if (b.cut || b.toEnd) break
            at = b.end
        }
        return out
    }

    private fun firstTop(g: Guard, type: Int): Box? {
        var at = 0L
        var n = 0
        while (n++ < 50_000) {
            val b = boxAt(g, at, g.size) ?: return null
            if (b.type == type) return b
            if (b.cut || b.toEnd) return null
            at = b.end
        }
        return null
    }

    fun read(g: Guard): List<Chapter> {
        val moov = firstTop(g, MOOV) ?: return emptyList()
        if (moov.cut) return emptyList()
        val inMoov = kids(g, moov)
        for (udta in inMoov) {
            if (udta.type != UDTA || udta.cut) continue
            for (chpl in kids(g, udta)) {
                if (chpl.type != CHPL || chpl.cut) continue
                val len = minOf(chpl.end - chpl.body, 1L shl 20).toInt()
                val found = g.bytes(chpl.body, len)?.let { parseChpl(it) }.orEmpty()
                if (found.isNotEmpty()) return found
            }
        }
        return trackChapters(g, inMoov)
    }

    /** The body of a `chpl` atom: version 0 or 1 (which has four more bytes), a count, then 100 ns times and names. */
    fun parseChpl(b: ByteArray): List<Chapter> {
        if (b.size < 5) return emptyList()
        var p = if (b.u8(0) != 0) 8 else 4
        if (p >= b.size) return emptyList()
        val n = b.u8(p++)
        val out = ArrayList<Chapter>()
        for (i in 0 until n) {
            if (p + 9 > b.size) break
            val start = b.u64(p)
            val len = b.u8(p + 8)
            p += 9
            if (p + len > b.size) break
            if (start >= 0) out.add(Chapter(start / 10_000L, cleanName(String(b, p, len, Charsets.UTF_8))))
            p += len
        }
        return out
    }

    private fun trackChapters(g: Guard, moovKids: List<Box>): List<Chapter> {
        val traks = moovKids.filter { it.type == TRAK && !it.cut }.take(64)
        val byId = HashMap<Long, Box>()
        var target = -1L
        for (t in traks) {
            val tk = kids(g, t)
            val tkhd = tk.firstOrNull { it.type == TKHD && !it.cut }
            if (tkhd != null) {
                val b = g.bytes(tkhd.body, minOf(tkhd.end - tkhd.body, 24L).toInt())
                if (b != null && b.isNotEmpty()) {
                    val at = if (b.u8(0) == 1) 20 else 12
                    if (b.size >= at + 4) byId.putIfAbsent(b.u32(at), t)
                }
            }
            if (target < 0) {
                val tref = tk.firstOrNull { it.type == TREF && !it.cut } ?: continue
                val chap = kids(g, tref).firstOrNull { it.type == CHAP && !it.cut && it.end - it.body >= 4 } ?: continue
                target = g.bytes(chap.body, 4)?.u32(0) ?: -1L
            }
        }
        val trak = byId[target] ?: return emptyList()
        return textTrack(g, trak)
    }

    private fun textTrack(g: Guard, trak: Box): List<Chapter> {
        val mdia = kids(g, trak).firstOrNull { it.type == MDIA && !it.cut } ?: return emptyList()
        val mk = kids(g, mdia)
        val mdhd = mk.firstOrNull { it.type == MDHD && !it.cut } ?: return emptyList()
        val minf = mk.firstOrNull { it.type == MINF && !it.cut } ?: return emptyList()
        val stbl = kids(g, minf).firstOrNull { it.type == STBL && !it.cut } ?: return emptyList()
        val sk = kids(g, stbl)
        fun find(t: Int) = sk.firstOrNull { it.type == t && !it.cut }

        val mh = g.bytes(mdhd.body, minOf(mdhd.end - mdhd.body, 24L).toInt()) ?: return emptyList()
        val tsAt = if (mh.isNotEmpty() && mh.u8(0) == 1) 20 else 12
        if (mh.size < tsAt + 4) return emptyList()
        val scale = mh.u32(tsAt)
        if (scale <= 0) return emptyList()

        val stsz = find(STSZ) ?: return emptyList()
        val sz = g.bytes(stsz.body, 12.coerceAtMost((stsz.end - stsz.body).toInt())) ?: return emptyList()
        if (sz.size < 12) return emptyList()
        val uniform = sz.u32(4)
        var n = minOf(sz.u32(8), MOST.toLong()).toInt()
        val sizes = LongArray(n)
        if (uniform != 0L) {
            sizes.fill(uniform)
        } else {
            val have = minOf(n.toLong(), (stsz.end - stsz.body - 12) / 4).toInt()
            val raw = g.bytes(stsz.body + 12, have * 4) ?: return emptyList()
            for (i in 0 until have) sizes[i] = raw.u32(i * 4)
            n = have
        }

        val stts = find(STTS) ?: return emptyList()
        val tHead = g.bytes(stts.body, minOf(stts.end - stts.body, 8L).toInt()) ?: return emptyList()
        if (tHead.size < 8) return emptyList()
        val rows = minOf(tHead.u32(4), MOST.toLong(), (stts.end - stts.body - 8) / 8).toInt()
        val tRaw = g.bytes(stts.body + 8, rows * 8) ?: return emptyList()
        val times = LongArray(n)
        var s = 0
        var t = 0L
        for (r in 0 until rows) {
            val count = tRaw.u32(r * 8)
            val delta = tRaw.u32(r * 8 + 4)
            var k = 0L
            while (k < count && s < n) {
                times[s++] = t
                t += delta
                if (t > 1_000_000_000_000_000L) return emptyList()
                k++
            }
            if (s >= n) break
        }
        n = minOf(n, s)

        val stsc = find(STSC) ?: return emptyList()
        val cHead = g.bytes(stsc.body, minOf(stsc.end - stsc.body, 8L).toInt()) ?: return emptyList()
        if (cHead.size < 8) return emptyList()
        val cRows = minOf(cHead.u32(4), MOST.toLong(), (stsc.end - stsc.body - 8) / 12).toInt()
        val cRaw = g.bytes(stsc.body + 8, cRows * 12) ?: return emptyList()

        val wide = find(CO64)
        val co = wide ?: find(STCO) ?: return emptyList()
        val step = if (wide != null) 8 else 4
        val oHead = g.bytes(co.body, minOf(co.end - co.body, 8L).toInt()) ?: return emptyList()
        if (oHead.size < 8) return emptyList()
        val chunks = minOf(oHead.u32(4), n.toLong(), (co.end - co.body - 8) / step).toInt()
        val oRaw = g.bytes(co.body + 8, chunks * step) ?: return emptyList()

        val out = ArrayList<Chapter>()
        var sample = 0
        var row = 0
        for (c in 1..chunks) {
            if (sample >= n) break
            while (row + 1 < cRows && cRaw.u32((row + 1) * 12) <= c) row++
            val per = if (cRows == 0) 0L else cRaw.u32(row * 12 + 4)
            var off = if (step == 8) oRaw.u64((c - 1) * 8) else oRaw.u32((c - 1) * 4)
            var k = 0L
            while (k < per && sample < n) {
                val size = sizes[sample]
                if (off >= 0 && size >= 2) {
                    val b = g.upTo(off, minOf(size, 2L + 2L * Limits.MAX_NAME).toInt())
                    if (b != null) out.add(Chapter(times[sample] * 1000L / scale, sampleText(b)))
                }
                off += size
                sample++
                k++
            }
        }
        return out
    }

    /** A text sample: a 16-bit length, then the text in UTF-8, or in UTF-16 when it starts with a byte order mark. */
    private fun sampleText(b: ByteArray): String {
        if (b.size < 2) return ""
        val end = minOf(b.size, 2 + b.u16(0))
        if (end <= 2) return ""
        val big = end - 2 >= 2 && b.u8(2) == 0xFE && b.u8(3) == 0xFF
        val little = end - 2 >= 2 && b.u8(2) == 0xFF && b.u8(3) == 0xFE
        val text = when {
            big -> String(b, 4, end - 4, Charsets.UTF_16BE)
            little -> String(b, 4, end - 4, Charsets.UTF_16LE)
            else -> String(b, 2, end - 2, Charsets.UTF_8)
        }
        return cleanName(text)
    }
}
