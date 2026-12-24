package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter
import java.io.ByteArrayOutputStream

/**
 * Chapters in an ID3v2.3 or v2.4 tag: `CHAP` frames (an element id, a start and end in ms, and sub-frames, of
 * which `TIT2` is the name) and `CTOC` frames that list them in order.
 *
 * ## Reading
 *
 * Frames are walked by their headers and only the chapter ones are read, so a tag holding a 10 MB cover costs
 * the cover's header and nothing more. A chapter's own pictures are skipped the same way, by reading just its
 * sub-frame headers. Whole-tag unsynchronisation (v2.3) and per-frame unsynchronisation (v2.4) are undone;
 * compressed and encrypted frames are skipped.
 *
 * ## Writing
 *
 * The tag is rewritten in the version it has. Every frame that is not `CHAP` or `CTOC` is copied byte for
 * byte, flags included. What is dropped: the extended header (its CRC would no longer match), the footer, and
 * the tag-level unsynchronisation flag of a v2.4 tag (each frame keeps its own flag). A v2.3 tag that was
 * unsynchronised as a whole is written plain, with its frames as they were once undone.
 *
 * Padding is reused when the new frames fit, so the head is exactly as long as what it replaces and nothing
 * after it is moved. When they don't fit, 1 KiB of padding is left so the next edit can fit.
 *
 * Not written: unsynchronisation. The existing ID3 code makes the same choice; a decoder finds the audio by
 * the tag's size, and the only case that could matter is a start time whose bytes look like a frame sync.
 */
internal object Id3Chapters {
    private val CHAP = "CHAP"
    private val CTOC = "CTOC"
    private const val PAD = 1024
    private const val TAG_MOST = 64 shl 20
    private const val PLAIN_MOST = 16 shl 20
    private const val FRAME_MOST = 4 shl 20
    private const val SMALL_FRAME = 64 shl 10

    class Tag(val major: Int, val flags: Int, val size: Int, val ok: Boolean) {
        /** Bytes from the start of the file to the audio: header, body and footer. */
        val total: Long get() = 10L + size + (if (major == 4 && (flags and 0x10) != 0) 10 else 0)
    }

    /** The tag header, or null when the file doesn't begin with `ID3`. A header with a bad size has [Tag.ok] false. */
    fun head(g: Guard): Tag? {
        val h = g.bytes(0, 10) ?: return null
        if (h.i32(0) ushr 8 != 0x494433) return null
        val sizeOk = (6..9).all { h.u8(it) < 0x80 }
        val size = if (sizeOk) synchsafe(h, 6) else 0
        return Tag(h.u8(3), h.u8(5), size, sizeOk)
    }

    fun synchsafe(b: ByteArray, at: Int): Int =
        (b.u8(at) shl 21) or (b.u8(at + 1) shl 14) or (b.u8(at + 2) shl 7) or b.u8(at + 3)

    private fun synchsafeBytes(v: Int): ByteArray =
        byteArrayOf((v shr 21 and 0x7F).toByte(), (v shr 14 and 0x7F).toByte(), (v shr 7 and 0x7F).toByte(), (v and 0x7F).toByte())

    /** Undoes unsynchronisation: every `FF 00` is `FF`. */
    fun deunsync(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            val x = b[i]
            out.write(x.toInt())
            i += if (x == 0xFF.toByte() && i + 1 < b.size && b[i + 1] == 0.toByte()) 2 else 1
        }
        return out.toByteArray()
    }

    /** A tag's frames as plain bytes: [view] holds them from [first]. */
    class Body(val view: ChapterBytes, val first: Long)

    fun body(g: Guard, tag: Tag): Body? {
        val room = minOf(tag.size.toLong(), g.size - 10)
        if (room < 0) return null
        var view: ChapterBytes = Slice(g, 10, room)
        if (tag.major == 3 && (tag.flags and 0x80) != 0) {
            if (room > PLAIN_MOST) return null
            view = ArrayBytes(deunsync(g.bytes(10, room.toInt()) ?: return null))
        }
        var first = 0L
        if ((tag.flags and 0x40) != 0) {
            val v = view.bytes(0, 4) ?: return null
            first = if (tag.major == 4) {
                if ((0..3).any { v.u8(it) >= 0x80 }) return null
                synchsafe(v, 0).toLong()
            } else {
                v.u32(0) + 4
            }
            if (first < 4 || first > view.size) return null
        }
        return Body(view, first)
    }

    class Frame(val id: String, val at: Long, val size: Long, val format: Int)

    /** [clean]: it ended at padding or at the very end, not in the middle of something that isn't a frame. */
    class Scan(val frames: List<Frame>, val clean: Boolean)

    fun scan(v: ChapterBytes, from: Long, major: Int, most: Int): Scan {
        val out = ArrayList<Frame>()
        var at = from
        while (at + 10 <= v.size) {
            if (out.size >= most) return Scan(out, false)
            val h = v.bytes(at, 10) ?: return Scan(out, false)
            if (h[0] == 0.toByte()) return Scan(out, true)
            val id = String(h, 0, 4, Charsets.ISO_8859_1)
            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) return Scan(out, false)
            val size: Long = if (major == 4) {
                if ((4..7).any { h.u8(it) >= 0x80 }) return Scan(out, false)
                synchsafe(h, 4).toLong()
            } else {
                h.u32(4)
            }
            if (at + 10 + size > v.size) return Scan(out, false)
            out.add(Frame(id, at, size, h.u8(9)))
            at += 10 + size
        }
        return Scan(out, true)
    }

    /** The bytes after a frame's grouping, data-length and similar prefixes; null for compressed or encrypted ones. */
    private fun prefix(f: Frame, major: Int): Int? = if (major == 4) {
        if ((f.format and 0x0C) != 0) null else (if ((f.format and 0x40) != 0) 1 else 0) + (if ((f.format and 0x01) != 0) 4 else 0)
    } else {
        if ((f.format and 0xC0) != 0) null else (if ((f.format and 0x20) != 0) 1 else 0)
    }

    private fun unsynced(f: Frame, major: Int) = major == 4 && (f.format and 0x02) != 0

    private fun payload(v: ChapterBytes, f: Frame, major: Int, most: Int): ByteArray? {
        val skip = prefix(f, major) ?: return null
        val len = f.size - skip
        if (len < 0 || len > most) return null
        val d = v.bytes(f.at + 10 + skip, len.toInt()) ?: return null
        return if (unsynced(f, major)) deunsync(d) else d
    }

    /** A frame's content to be walked: not copied into memory unless it has to be undone first. */
    private fun view(v: ChapterBytes, f: Frame, major: Int): ChapterBytes? {
        val skip = prefix(f, major) ?: return null
        if (f.size < skip) return null
        if (unsynced(f, major)) return ArrayBytes(payload(v, f, major, FRAME_MOST) ?: return null)
        return Slice(v, f.at + 10 + skip, f.size - skip)
    }

    /** The first string of a text frame's content from [from], whose first byte is the encoding. */
    fun text(d: ByteArray, from: Int): String {
        if (d.size <= from) return ""
        val s = from + 1
        return when (d.u8(from)) {
            0 -> String(d, s, until8(d, s) - s, Charsets.ISO_8859_1)
            1 -> {
                val big = d.size - s >= 2 && d.u8(s) == 0xFE && d.u8(s + 1) == 0xFF
                val little = d.size - s >= 2 && d.u8(s) == 0xFF && d.u8(s + 1) == 0xFE
                val b = if (big || little) s + 2 else s
                val e = until16(d, b)
                String(d, b, e - b, if (little) Charsets.UTF_16LE else Charsets.UTF_16BE)
            }
            2 -> String(d, s, until16(d, s) - s, Charsets.UTF_16BE)
            else -> String(d, s, until8(d, s) - s, Charsets.UTF_8)
        }
    }

    private fun until8(d: ByteArray, from: Int): Int {
        var e = from
        while (e < d.size && d[e] != 0.toByte()) e++
        return e
    }

    private fun until16(d: ByteArray, from: Int): Int {
        var e = from
        while (e + 1 < d.size && !(d[e] == 0.toByte() && d[e + 1] == 0.toByte())) e += 2
        return if (e + 1 < d.size) e else d.size - ((d.size - from) and 1)
    }

    /** A NUL-ended Latin-1 string at the start of [v]: its text and the offset after the NUL. */
    private fun elementId(v: ChapterBytes): Pair<String, Int>? {
        val h = v.bytes(0, minOf(v.size, 300L).toInt()) ?: return null
        val e = until8(h, 0)
        if (e >= h.size) return null
        return String(h, 0, e, Charsets.ISO_8859_1) to e + 1
    }

    private class Chap(val id: String, val chapter: Chapter)
    private class Toc(val id: String, val top: Boolean, val entries: List<String>)

    private fun chap(v: ChapterBytes, f: Frame, major: Int): Chap? {
        val c = view(v, f, major) ?: return null
        val (id, p) = elementId(c) ?: return null
        val times = c.bytes(p.toLong(), 16) ?: return null
        val start = times.u32(0)
        val subs = scan(c, p + 16L, major, 200).frames
        val title = subs.firstOrNull { it.id == "TIT2" } ?: subs.firstOrNull { it.id == "TIT3" }
        val name = title?.let { payload(c, it, major, SMALL_FRAME) }?.let { text(it, 0) }.orEmpty()
        return Chap(id, Chapter(start, cleanName(name)))
    }

    private fun toc(v: ChapterBytes, f: Frame, major: Int): Toc? {
        val d = payload(v, f, major, SMALL_FRAME) ?: return null
        val view = ArrayBytes(d)
        val (id, p) = elementId(view) ?: return null
        if (p + 2 > d.size) return null
        val flags = d.u8(p)
        val n = d.u8(p + 1)
        var at = p + 2
        val entries = ArrayList<String>()
        for (i in 0 until n) {
            if (at >= d.size) break
            val e = until8(d, at)
            if (e >= d.size) break
            entries.add(String(d, at, e - at, Charsets.ISO_8859_1))
            at = e + 1
        }
        return Toc(id, (flags and 2) != 0, entries)
    }

    fun read(g: Guard): List<Chapter> {
        val tag = head(g) ?: return emptyList()
        if (!tag.ok || tag.major !in 3..4) return emptyList()
        val b = body(g, tag) ?: return emptyList()
        val chaps = LinkedHashMap<String, Chapter>()
        val tocs = ArrayList<Toc>()
        for (f in scan(b.view, b.first, tag.major, 100_000).frames) {
            if (f.id == CHAP && chaps.size < Limits.MAX_CHAPTERS) {
                chap(b.view, f, tag.major)?.let { chaps.putIfAbsent(it.id, it.chapter) }
            } else if (f.id == CTOC && tocs.size < 64) {
                toc(b.view, f, tag.major)?.let { tocs.add(it) }
            }
        }
        val root = tocs.firstOrNull { it.top } ?: tocs.firstOrNull() ?: return chaps.values.toList()
        // The table of contents says which chapters there are and in what order; one it doesn't list still counts.
        val ordered = ArrayList<Chapter>()
        val used = HashSet<String>()
        val seen = HashSet<String>()
        fun walk(t: Toc, depth: Int) {
            if (depth > 4 || !seen.add(t.id)) return
            for (e in t.entries) {
                val c = chaps[e]
                if (c != null) {
                    if (used.add(e)) ordered.add(c)
                } else {
                    tocs.firstOrNull { it.id == e }?.let { walk(it, depth + 1) }
                }
            }
        }
        walk(root, 0)
        for ((id, c) in chaps) if (id !in used) ordered.add(c)
        return ordered
    }

    // ---- writing ----

    private fun no(why: String) = ChapterPlan.No(why)

    fun plan(g: Guard, chapters: List<Chapter>, durationMs: Long): ChapterPlan {
        val tag = head(g)
        var major = 4
        var keep = 0
        var skip = 0L
        val kept = ByteArrayOutputStream()
        if (tag != null) {
            if (!tag.ok || tag.major !in 3..4) return no("This MP3 has an old kind of tag, so it can't be given chapters here.")
            if (tag.size > TAG_MOST || tag.total > g.size) return no(Mp4Plan.DAMAGED)
            major = tag.major
            keep = tag.flags and 0x20
            skip = tag.total
            val b = body(g, tag) ?: return no(Mp4Plan.DAMAGED)
            val sc = scan(b.view, b.first, major, 200_000)
            if (!sc.clean) return no(Mp4Plan.DAMAGED)
            for (f in sc.frames) {
                if (f.id == CHAP || f.id == CTOC) continue
                kept.write(b.view.bytes(f.at, (10 + f.size).toInt()) ?: return no(Mp4Plan.DAMAGED))
            }
        }
        val fresh = ByteArrayOutputStream()
        val list = chapters.map { Chapter(it.at.coerceIn(0L, 0xFFFFFFFEL), it.name) }.sortedBy { it.at }
        if (list.isNotEmpty()) {
            val whole = if (durationMs > 0) durationMs else estimateMs(g, skip)
            val ids = list.indices.map { "chp$it" }
            if (list.size <= 255) {
                val t = ByteArrayOutputStream()
                t.write("toc".toByteArray(Charsets.ISO_8859_1))
                t.write(0)
                t.write(3)
                t.write(list.size)
                for (id in ids) {
                    t.write(id.toByteArray(Charsets.ISO_8859_1))
                    t.write(0)
                }
                fresh.write(frame("CTOC", major, t.toByteArray()))
            }
            for ((i, c) in list.withIndex()) {
                val end = if (i + 1 < list.size) list[i + 1].at else maxOf(c.at, whole.coerceIn(0L, 0xFFFFFFFEL))
                val p = ByteArrayOutputStream()
                p.write(ids[i].toByteArray(Charsets.ISO_8859_1))
                p.write(0)
                p.write(u32Bytes(c.at))
                p.write(u32Bytes(end))
                p.write(u32Bytes(0xFFFFFFFFL))
                p.write(u32Bytes(0xFFFFFFFFL))
                val name = cleanName(c.name)
                if (name.isNotEmpty()) p.write(frame("TIT2", major, textContent(name, major)))
                fresh.write(frame("CHAP", major, p.toByteArray()))
            }
        }
        val frames = kept.toByteArray() + fresh.toByteArray()
        if (tag == null && frames.isEmpty()) return ChapterPlan.Front(ByteArray(0), 0)
        val room = if (tag != null) skip - 10 else 0L
        val field = if (tag != null && frames.size <= room) room.toInt() else frames.size + PAD
        if (field >= (1 shl 28)) return no(Mp4Plan.DAMAGED)
        val head = ByteArray(10 + field)
        System.arraycopy("ID3".toByteArray(Charsets.ISO_8859_1), 0, head, 0, 3)
        head[3] = major.toByte()
        head[5] = keep.toByte()
        System.arraycopy(synchsafeBytes(field), 0, head, 6, 4)
        System.arraycopy(frames, 0, head, 10, frames.size)
        return ChapterPlan.Front(head, skip)
    }

    private fun frame(id: String, major: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 10)
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(if (major == 4) synchsafeBytes(content.size) else u32Bytes(content.size.toLong()))
        out.write(0)
        out.write(0)
        out.write(content)
        return out.toByteArray()
    }

    /** Latin-1 where the name allows it, otherwise what the version has: UTF-8 in v2.4, UTF-16 with a mark in v2.3. */
    private fun textContent(name: String, major: Int): ByteArray = when {
        name.all { it.code < 256 } -> byteArrayOf(0) + name.toByteArray(Charsets.ISO_8859_1)
        major == 4 -> byteArrayOf(3) + name.toByteArray(Charsets.UTF_8)
        else -> byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + name.toByteArray(Charsets.UTF_16LE)
    }

    private val BITRATES = arrayOf(
        // MPEG 1: layer I, II, III
        intArrayOf(32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448),
        intArrayOf(32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),
        intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
        // MPEG 2 and 2.5: layer I, then II and III
        intArrayOf(32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256),
        intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
    )

    /**
     * How long the audio after the tag is, as far as its first frame says: the frame count of a Xing or Info
     * header, otherwise the file's length at that frame's bitrate. 0 when it can't be told. A variable-bitrate
     * file without a Xing header is guessed wrong, which only moves the last chapter's end time.
     */
    fun estimateMs(g: Guard, audioAt: Long): Long {
        val b = g.upTo(audioAt, 8192) ?: return 0
        var i = 0
        while (i + 4 <= b.size) {
            if (b.u8(i) == 0xFF && (b.u8(i + 1) and 0xE0) == 0xE0) {
                val ms = frameMs(g, b, i, audioAt + i)
                if (ms > 0) return ms
            }
            i++
        }
        return 0
    }

    private fun frameMs(g: Guard, b: ByteArray, i: Int, frameAt: Long): Long {
        val version = (b.u8(i + 1) shr 3) and 3
        val layer = (b.u8(i + 1) shr 1) and 3
        val rate = (b.u8(i + 2) shr 4) and 15
        val sr = (b.u8(i + 2) shr 2) and 3
        if (version == 1 || layer == 0 || rate == 0 || rate == 15 || sr == 3) return 0
        val mpeg1 = version == 3
        val table = when {
            mpeg1 -> BITRATES[3 - layer]
            layer == 3 -> BITRATES[3]
            else -> BITRATES[4]
        }
        val kbps = table[rate - 1]
        val hz = (if (mpeg1) intArrayOf(44100, 48000, 32000) else if (version == 2) intArrayOf(22050, 24000, 16000) else intArrayOf(11025, 12000, 8000))[sr]
        val perFrame = when {
            layer == 3 -> 384
            mpeg1 || layer == 2 -> 1152
            else -> 576
        }
        val mono = (b.u8(i + 3) shr 6) == 3
        val side = if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
        val x = i + 4 + side + (if ((b.u8(i + 1) and 1) == 0) 2 else 0)
        if (x + 12 <= b.size) {
            val tagId = String(b, x, 4, Charsets.ISO_8859_1)
            if ((tagId == "Xing" || tagId == "Info") && (b.u8(x + 7) and 1) != 0) {
                val frames = b.u32(x + 8)
                return frames * perFrame * 1000L / hz
            }
        }
        var bytes = g.size - frameAt
        val v1 = g.upTo(g.size - 128, 3)
        if (v1 != null && v1.size == 3 && String(v1, Charsets.ISO_8859_1) == "TAG") bytes -= 128
        return if (bytes > 0) bytes * 8L / kbps else 0
    }
}
