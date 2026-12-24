package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter
import java.io.ByteArrayOutputStream

/** A file held in memory. */
class MemBytes(val a: ByteArray) : ChapterBytes {
    var reads = 0
    override val size: Long get() = a.size.toLong()
    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
        reads++
        if (length <= 0 || at < 0 || at >= a.size) return 0
        val n = minOf(length.toLong(), a.size - at).toInt()
        System.arraycopy(a, at.toInt(), into, offset, n)
        return n
    }
}

/** A file too large to exist: [size] bytes of [fill], with [head] at its start. Counts the reads it is asked for. */
class Ghost(override val size: Long, private val head: ByteArray = ByteArray(0), private val fill: (Long) -> Int = { 0 }) : ChapterBytes {
    var reads = 0
    var bytesRead = 0L
    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
        reads++
        if (length <= 0 || at < 0 || at >= size) return 0
        val n = minOf(length.toLong(), size - at).toInt()
        for (i in 0 until n) {
            val p = at + i
            into[offset + i] = (if (p < head.size) head[p.toInt()].toInt() else fill(p)).toByte()
        }
        bytesRead += n
        return n
    }
}

/** Builders for small files of each kind, made by hand so a test says exactly what is in them. */
object Kit {
    val ISO = Charsets.ISO_8859_1

    fun cat(vararg p: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        for (x in p) o.write(x)
        return o.toByteArray()
    }

    fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    fun u32(v: Long) = u32Bytes(v)
    fun u16(v: Int) = bytes(v shr 8, v)
    fun filler(n: Int, seed: Int = 7) = ByteArray(n) { (it * seed + 3).toByte() }

    /** The file with [plan] done to it, the way whoever saves does it. */
    fun apply(file: ByteArray, plan: ChapterPlan): ByteArray = when (plan) {
        is ChapterPlan.Append -> (file + plan.tail).also { System.arraycopy(plan.patch, 0, it, plan.patchAt.toInt(), plan.patch.size) }
        is ChapterPlan.Front -> plan.head + file.copyOfRange(plan.skip.toInt(), file.size)
        is ChapterPlan.No -> error("refused: ${plan.why}")
    }

    fun read(file: ByteArray): List<Chapter> = ChapterReader.read(MemBytes(file))
    fun plan(file: ByteArray, chapters: List<Chapter>, durationMs: Long = 0) = ChapterWriter.plan(MemBytes(file), chapters, durationMs)

    // ---- MP4 ----

    fun box(type: String, body: ByteArray = ByteArray(0)) = u32(8L + body.size) + type.toByteArray(ISO) + body
    fun box64(type: String, body: ByteArray) = u32(1) + type.toByteArray(ISO) + u64Bytes(16L + body.size) + body
    fun boxToEnd(type: String, body: ByteArray) = u32(0) + type.toByteArray(ISO) + body

    fun chplBody(version: Int, list: List<Chapter>): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(bytes(version, 0, 0, 0))
        if (version != 0) o.write(ByteArray(4))
        o.write(list.size)
        for (c in list) {
            val n = c.name.toByteArray(Charsets.UTF_8)
            o.write(u64Bytes(c.at * 10_000L))
            o.write(n.size)
            o.write(n)
        }
        return o.toByteArray()
    }

    class Mp4Spec(
        val chpl: List<Chapter>? = null,
        val chplVersion: Int = 1,
        val track: List<Chapter>? = null,
        val perChunk: Int = 2,
        val wide: Boolean = false,
        val utf16: Boolean = false,
        val moovFirst: Boolean = false,
        val bigMdat: Boolean = false,
        val bigMoov: Boolean = false,
        val moovToEnd: Boolean = false,
        val extraUdta: Boolean = false,
        val scale: Int = 600,
    )

    private fun sample(name: String, utf16: Boolean): ByteArray {
        val t = if (utf16) bytes(0xFE, 0xFF) + name.toByteArray(Charsets.UTF_16BE) else name.toByteArray(Charsets.UTF_8)
        return u16(t.size) + t
    }

    private fun tkhd(id: Long, v1: Boolean = false) = box("tkhd", if (v1) bytes(1, 0, 0, 0) + ByteArray(16) + u32(id) + ByteArray(60) else bytes(0, 0, 0, 3) + ByteArray(8) + u32(id) + ByteArray(60))

    private fun textTrak(s: Mp4Spec, firstSample: Long): ByteArray {
        val list = s.track!!
        val samples = list.map { sample(it.name, s.utf16) }
        val n = list.size
        val ticks = list.map { it.at * s.scale / 1000 }
        val stts = box("stts", u32(0) + u32(n.toLong()) + (0 until n).map { i -> u32(1) + u32(if (i + 1 < n) ticks[i + 1] - ticks[i] else 1000) }.fold(ByteArray(0)) { a, b -> a + b })
        val stsc = box("stsc", u32(0) + u32(1) + u32(1) + u32(s.perChunk.toLong()) + u32(1))
        val stsz = box("stsz", u32(0) + u32(0) + u32(n.toLong()) + samples.map { u32(it.size.toLong()) }.fold(ByteArray(0)) { a, b -> a + b })
        val offsets = ArrayList<Long>()
        var off = firstSample
        for ((i, smp) in samples.withIndex()) {
            if (i % s.perChunk == 0) offsets.add(off)
            off += smp.size
        }
        val co = if (s.wide) box("co64", u32(0) + u32(offsets.size.toLong()) + offsets.map { u64Bytes(it) }.fold(ByteArray(0)) { a, b -> a + b })
        else box("stco", u32(0) + u32(offsets.size.toLong()) + offsets.map { u32(it) }.fold(ByteArray(0)) { a, b -> a + b })
        val stbl = box("stbl", box("stsd", ByteArray(8)) + stts + stsc + stsz + co)
        val mdhd = box("mdhd", u32(0) + u32(0) + u32(0) + u32(s.scale.toLong()) + u32(1000) + ByteArray(4))
        return box("trak", tkhd(2) + box("mdia", mdhd + box("minf", stbl)))
    }

    fun mp4(s: Mp4Spec = Mp4Spec()): ByteArray {
        val ftyp = box("ftyp", "isom".toByteArray(ISO) + ByteArray(4) + "isom".toByteArray(ISO))
        val media = filler(2000)
        val samples = s.track?.map { sample(it.name, s.utf16) }?.fold(ByteArray(0)) { a, b -> a + b } ?: ByteArray(0)
        val mdatBody = media + samples
        val mdat = if (s.bigMdat) box64("mdat", mdatBody) else box("mdat", mdatBody)
        fun moov(firstSample: Long): ByteArray {
            val kids = ArrayList<ByteArray>()
            kids.add(box("mvhd", ByteArray(100)))
            kids.add(box("trak", tkhd(1, s.bigMoov) + (if (s.track != null) box("tref", box("chap", u32(2))) else ByteArray(0))))
            if (s.track != null) kids.add(textTrak(s, firstSample))
            if (s.chpl != null || s.extraUdta) {
                val u = ArrayList<ByteArray>()
                if (s.extraUdta) u.add(box("\u00A9nam", "keepme".toByteArray()))
                if (s.chpl != null) u.add(box("chpl", chplBody(s.chplVersion, s.chpl)))
                kids.add(box("udta", u.fold(ByteArray(0)) { a, b -> a + b }))
            }
            val body = kids.fold(ByteArray(0)) { a, b -> a + b }
            return if (s.moovToEnd) boxToEnd("moov", body) else if (s.bigMoov) box64("moov", body) else box("moov", body)
        }
        val len = moov(0).size
        val mdatStart = ftyp.size + (if (s.moovFirst) len else 0) + (if (s.bigMdat) 16 else 8)
        val m = moov(mdatStart + media.size.toLong())
        return if (s.moovFirst) ftyp + m + mdat else ftyp + mdat + m
    }

    /** Where each top-level atom starts, as type to offset; fails if the atoms don't tile the file exactly. */
    fun topLevel(f: ByteArray): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        var at = 0
        while (at < f.size) {
            var size = f.u32(at)
            if (size == 1L) size = f.u64(at + 8)
            if (size == 0L) size = (f.size - at).toLong()
            check(size >= 8 && at + size <= f.size) { "atoms don't tile the file at $at" }
            out.add(String(f, at + 4, 4, ISO) to at)
            at += size.toInt()
        }
        return out
    }

    // ---- Matroska ----

    fun idBytes(id: Long): ByteArray {
        var n = 1
        while (n < 8 && (id ushr (8 * n)) != 0L) n++
        return ByteArray(n) { (id ushr (8 * (n - 1 - it))).toByte() }
    }

    fun vint(v: Long): ByteArray {
        for (len in 1..8) if (v < (1L shl (7 * len)) - 1) {
            val x = v or (1L shl (7 * len))
            return ByteArray(len) { (x ushr (8 * (len - 1 - it))).toByte() }
        }
        error("too large")
    }

    fun el(id: Long, body: ByteArray = ByteArray(0), unknown: Boolean = false) =
        idBytes(id) + (if (unknown) bytes(0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF) else vint(body.size.toLong())) + body

    fun uintBytes(v: Long): ByteArray {
        var n = 1
        while (n < 8 && (v ushr (8 * n)) != 0L) n++
        return ByteArray(n) { (v ushr (8 * (n - 1 - it))).toByte() }
    }

    fun uint(id: Long, v: Long) = el(id, uintBytes(v))
    fun str(id: Long, s: String) = el(id, s.toByteArray(Charsets.UTF_8))

    fun atom(ms: Long, name: String, lang: String = "eng", hidden: Boolean = false, enabled: Boolean = true, kids: ByteArray = ByteArray(0), extraNames: ByteArray = ByteArray(0)) =
        el(0xB6, uint(0x73C4, ms + 1) + uint(0x91, ms * 1_000_000L) + (if (hidden) uint(0x98, 1) else ByteArray(0)) +
            (if (!enabled) uint(0x4598, 0) else ByteArray(0)) + extraNames + el(0x80, str(0x85, name) + str(0x437C, lang)) + kids)

    fun edition(atoms: ByteArray, default: Boolean = false, hidden: Boolean = false) =
        el(0x45B9, uint(0x45BC, 99) + (if (default) uint(0x45DB, 1) else ByteArray(0)) + (if (hidden) uint(0x45BD, 1) else ByteArray(0)) + atoms)

    fun chapters(vararg editions: ByteArray) = el(0x1043A770, editions.fold(ByteArray(0)) { a, b -> a + b })

    fun seekHead(vararg entries: Pair<Long, Long>) = el(0x114D9B74, entries.map { (id, pos) ->
        el(0x4DBB, el(0x53AB, idBytes(id)) + el(0x53AC, u32(pos)))
    }.fold(ByteArray(0)) { a, b -> a + b })

    fun cluster(n: Int = 3000, unknown: Boolean = false) = el(0x1F43B675, el(0xE7, bytes(0)) + filler(n, 5), unknown)
    fun info() = el(0x1549A966, str(0x4D80, "kit") + uint(0x2AD7B1, 1_000_000))

    fun mkv(vararg parts: ByteArray, unknownSegment: Boolean = false, doctype: String = "matroska") =
        el(0x1A45DFA3, str(0x4282, doctype)) + el(0x18538067, parts.fold(ByteArray(0)) { a, b -> a + b }, unknownSegment)

    // ---- ID3 ----

    fun synchsafe(v: Int) = bytes(v shr 21 and 0x7F, v shr 14 and 0x7F, v shr 7 and 0x7F, v and 0x7F)

    fun unsync(b: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        for (i in b.indices) {
            o.write(b[i].toInt())
            val ff = b[i] == 0xFF.toByte()
            if (ff && (i + 1 == b.size || (b[i + 1].toInt() and 0xE0) == 0xE0 || b[i + 1] == 0.toByte())) o.write(0)
        }
        return o.toByteArray()
    }

    fun frame(major: Int, id: String, data: ByteArray, flag2: Int = 0) =
        id.toByteArray(ISO) + (if (major == 4) synchsafe(data.size) else u32(data.size.toLong())) + bytes(0, flag2) + data

    /** Text frame content in encoding [enc]: 0 Latin-1, 1 UTF-16 with a mark, 2 UTF-16BE, 3 UTF-8. */
    fun text(enc: Int, s: String): ByteArray = bytes(enc) + when (enc) {
        0 -> s.toByteArray(ISO)
        1 -> bytes(0xFF, 0xFE) + s.toByteArray(Charsets.UTF_16LE) + bytes(0, 0)
        2 -> s.toByteArray(Charsets.UTF_16BE) + bytes(0, 0)
        else -> s.toByteArray(Charsets.UTF_8)
    }

    fun tit2(major: Int, enc: Int, s: String) = frame(major, "TIT2", text(enc, s))

    fun chap(major: Int, id: String, start: Long, end: Long, subs: ByteArray = ByteArray(0), flag2: Int = 0) =
        frame(major, "CHAP", id.toByteArray(ISO) + bytes(0) + u32(start) + u32(end) + u32(0xFFFFFFFFL) + u32(0xFFFFFFFFL) + subs, flag2)

    fun ctoc(major: Int, id: String, flags: Int, entries: List<String>) =
        frame(major, "CTOC", id.toByteArray(ISO) + bytes(0, flags, entries.size) + entries.map { it.toByteArray(ISO) + bytes(0) }.fold(ByteArray(0)) { a, b -> a + b })

    fun tag(major: Int, frames: ByteArray, flags: Int = 0, padding: Int = 0, ext: ByteArray = ByteArray(0), footer: Boolean = false): ByteArray {
        val body = ext + frames + ByteArray(padding)
        return "ID3".toByteArray(ISO) + bytes(major, 0, flags or (if (footer) 0x10 else 0)) + synchsafe(body.size) + body +
            (if (footer) "3DI".toByteArray(ISO) + bytes(major, 0, flags) + synchsafe(body.size) else ByteArray(0))
    }

    /** A v2.3 tag unsynchronised as a whole: the size is that of what is stored. */
    fun tagUnsynced(major: Int, frames: ByteArray): ByteArray {
        val body = unsync(frames)
        return "ID3".toByteArray(ISO) + bytes(major, 0, 0x80) + synchsafe(body.size) + body
    }

    /** MPEG-1 layer III, 128 kbit/s, 44.1 kHz: [ms] of audio, with no Xing header. */
    fun audio(ms: Int): ByteArray {
        val n = ms * 128 / 8
        val a = ByteArray(n) { 0x11 }
        a[0] = 0xFF.toByte(); a[1] = 0xFB.toByte(); a[2] = 0x90.toByte(); a[3] = 0
        return a
    }

    // ---- Ogg, FLAC ----

    fun commentBlock(entries: List<String>): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(le32(4)); o.write("test".toByteArray())
        o.write(le32(entries.size))
        for (e in entries) { val b = e.toByteArray(Charsets.UTF_8); o.write(le32(b.size)); o.write(b) }
        return o.toByteArray()
    }

    fun le32(v: Int) = bytes(v, v shr 8, v shr 16, v shr 24)

    fun page(serial: Int, seq: Int, type: Int, laces: List<Int>, body: ByteArray) =
        "OggS".toByteArray(ISO) + bytes(0, type) + ByteArray(8) + le32(serial) + le32(seq) + ByteArray(4) + bytes(laces.size) + ByteArray(laces.size) { laces[it].toByte() } + body

    fun lacing(len: Int): List<Int> = List(len / 255) { 255 } + (len % 255)

    /** A stream of an ID packet, a comment packet spread over pages of at most [perPage] segments, and one audio packet. */
    fun ogg(idPacket: ByteArray, commentPacket: ByteArray, perPage: Int = 60, serial: Int = 1, otherSerial: Boolean = false): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(page(serial, 0, 2, lacing(idPacket.size), idPacket))
        if (otherSerial) o.write(page(serial + 5, 0, 2, lacing(3), bytes(1, 2, 3)))
        val laces = lacing(commentPacket.size)
        var seq = 1
        var p = 0
        var i = 0
        while (i < laces.size) {
            val part = laces.subList(i, minOf(laces.size, i + perPage))
            val n = part.sum()
            o.write(page(serial, seq++, if (i == 0) 0 else 1, part, commentPacket.copyOfRange(p, p + n)))
            p += n; i += part.size
        }
        o.write(page(serial, seq, 4, listOf(10), filler(10)))
        return o.toByteArray()
    }

    fun vorbis(entries: List<String>, perPage: Int = 60) =
        ogg(bytes(1) + "vorbis".toByteArray() + ByteArray(23), bytes(3) + "vorbis".toByteArray() + commentBlock(entries) + bytes(1), perPage)

    fun opus(entries: List<String>, perPage: Int = 60) =
        ogg("OpusHead".toByteArray() + ByteArray(11), "OpusTags".toByteArray() + commentBlock(entries), perPage)

    fun flac(entries: List<String>, picture: Int = 0, lead: ByteArray = ByteArray(0)): ByteArray {
        fun block(type: Int, last: Boolean, body: ByteArray) = bytes((if (last) 0x80 else 0) or type, body.size shr 16, body.size shr 8, body.size) + body
        val pic = if (picture > 0) block(6, false, filler(picture)) else ByteArray(0)
        return lead + "fLaC".toByteArray() + block(0, false, ByteArray(34)) + pic + block(4, true, commentBlock(entries)) + filler(500)
    }

    fun chapterLines(list: List<Chapter>): List<String> = list.flatMapIndexed { i, c ->
        val n = "CHAPTER%03d".format(i + 1)
        val t = "%02d:%02d:%02d.%03d".format(c.at / 3_600_000, c.at / 60_000 % 60, c.at / 1000 % 60, c.at % 1000)
        listOf("$n=$t", "${n}NAME=${c.name}")
    }
}
