package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter
import java.io.ByteArrayOutputStream

/**
 * Chapters kept as Vorbis comments, the way Ogg Vorbis, Ogg Opus and FLAC all do it: `CHAPTER001=HH:MM:SS.mmm`
 * and `CHAPTER001NAME=Title`. Only the comment block is read, and at most 8 MB of it: a cover picture is a
 * comment too and can be large, but nothing after it matters once the chapters were seen, and a block that
 * is cut is read as far as it goes.
 */
internal object VorbisChapters {
    private const val MOST_BLOCK = 8 shl 20
    private const val MOST_PAGES = 600
    private const val MOST_COMMENTS = 200_000

    fun readOgg(g: Guard): List<Chapter> {
        val packet = commentPacket(g) ?: return emptyList()
        val skip = when {
            startsWith(packet, "\u0003vorbis") -> 7
            startsWith(packet, "OpusTags") -> 8
            else -> return emptyList()
        }
        return parseComments(packet, skip)
    }

    fun readFlac(g: Guard, start: Long): List<Chapter> {
        var at = start + 4
        for (i in 0 until 4096) {
            val h = g.bytes(at, 4) ?: return emptyList()
            val last = (h.u8(0) and 0x80) != 0
            val type = h.u8(0) and 0x7F
            val len = (h.u8(1) shl 16) or (h.u8(2) shl 8) or h.u8(3)
            if (type == 4) {
                val block = g.upTo(at + 4, minOf(len, MOST_BLOCK)) ?: return emptyList()
                return parseComments(block, 0)
            }
            if (last) break
            at += 4L + len
        }
        return emptyList()
    }

    private fun startsWith(b: ByteArray, s: String): Boolean =
        b.size >= s.length && s.indices.all { b[it].toInt() and 0xFF == s[it].code }

    /** The second packet of the first logical stream, if it is a Vorbis or Opus one. */
    private fun commentPacket(g: Guard): ByteArray? {
        var at = 0L
        var serial = -1L
        var index = 0
        var firstHead: ByteArray? = null
        val cur = ByteArrayOutputStream()
        for (page in 0 until MOST_PAGES) {
            val h = g.bytes(at, 27) ?: return null
            if (h.i32(0) != fourcc("OggS")) return null
            val nseg = h.u8(26)
            val lacing = g.bytes(at + 27, nseg) ?: return null
            val total = lacing.sumOf { it.toInt() and 0xFF }
            val bodyAt = at + 27 + nseg
            at = bodyAt + total
            val s = h.u32le(14)
            if (serial < 0) serial = s
            if (s != serial) continue
            val body = g.bytes(bodyAt, total) ?: return null
            var p = 0
            for (lace in lacing) {
                val l = lace.toInt() and 0xFF
                if (index == 0 && firstHead == null) firstHead = body.copyOfRange(p, minOf(p + 8, p + l))
                if (index == 1) {
                    if (cur.size() + l > MOST_BLOCK) {
                        cur.write(body, p, MOST_BLOCK - cur.size())
                        return cur.toByteArray()
                    }
                    cur.write(body, p, l)
                }
                p += l
                if (l < 255) {
                    if (index == 0) {
                        val f = firstHead ?: return null
                        if (!startsWith(f, "\u0001vorbis") && !startsWith(f, "OpusHead")) return null
                    }
                    if (index == 1) return cur.toByteArray()
                    index++
                }
            }
        }
        return null
    }

    /** A Vorbis comment block from [from]: vendor, then `KEY=value` entries, each with a 32-bit little-endian length. */
    fun parseComments(b: ByteArray, from: Int): List<Chapter> {
        var p = from
        if (p + 4 > b.size) return emptyList()
        val vendor = b.u32le(p)
        p += 4
        if (vendor > b.size - p) return emptyList()
        p += vendor.toInt()
        if (p + 4 > b.size) return emptyList()
        val count = minOf(b.u32le(p), MOST_COMMENTS.toLong()).toInt()
        p += 4
        val times = HashMap<Long, Long>()
        val names = HashMap<Long, String>()
        for (i in 0 until count) {
            if (p + 4 > b.size) break
            val len = b.u32le(p)
            p += 4
            if (len > b.size - p) break
            val l = len.toInt()
            val at = p
            p += l
            if (l < 10 || !isKey(b, at)) continue
            var e = at + 7
            while (e < at + l && b[e] in '0'.code.toByte()..'9'.code.toByte()) e++
            if (e == at + 7 || e - (at + 7) > 9) continue
            val number = String(b, at + 7, e - at - 7, Charsets.ISO_8859_1).toLong()
            if (e < at + l && b[e] == '='.code.toByte()) {
                parseTime(String(b, e + 1, minOf(at + l - e - 1, 64), Charsets.UTF_8))?.let { times.putIfAbsent(number, it) }
            } else if (at + l - e >= 5 && String(b, e, 5, Charsets.ISO_8859_1).equals("NAME=", ignoreCase = true)) {
                if (names.size < Limits.MAX_CHAPTERS) {
                    val take = minOf(at + l - e - 5, Limits.MAX_NAME * 4)
                    names.putIfAbsent(number, String(b, e + 5, take, Charsets.UTF_8))
                }
            }
        }
        return times.entries.sortedBy { it.key }.map { Chapter(it.value, cleanName(names[it.key].orEmpty())) }
    }

    private fun isKey(b: ByteArray, at: Int): Boolean {
        val key = "CHAPTER"
        return key.indices.all { (b[at + it].toInt() and 0xDF) == key[it].code }
    }

    /** `HH:MM:SS.mmm` (or `MM:SS.mmm`) in ms; null when it isn't one. */
    fun parseTime(s: String): Long? {
        val parts = s.trim().split(':')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() }) return null
        val secPart = parts.last().split('.', limit = 2)
        val whole = parts.dropLast(1) + secPart[0]
        if (whole.any { w -> w.isEmpty() || w.length > 9 || !w.all { it in '0'..'9' } }) return null
        val nums = whole.map { it.toLong() }
        var secs = 0L
        for (n in nums) secs = secs * 60 + n
        val frac = secPart.getOrNull(1)?.takeIf { f -> f.isNotEmpty() && f.all { it in '0'..'9' } }
        val ms = if (frac == null) (if (secPart.size > 1) return null else 0L) else (frac + "000").take(3).toLong()
        return secs * 1000 + ms
    }
}
