package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter
import java.io.ByteArrayOutputStream

/**
 * Putting chapters into an MP4 family file without moving a byte of it.
 *
 * ## Why a new index at the end
 *
 * The sample tables inside `moov` hold absolute offsets into `mdat`. Growing `moov` where it stands would push
 * `mdat` along when `moov` comes first, and every offset would be wrong; rewriting a film of many GB to fix
 * them is the cheap-looking option that costs minutes and a second copy of the disk space. Instead a whole new
 * `moov`, equal to the old one with `udta/chpl` replaced, goes after the last byte, and only then the old
 * one's type is changed to `free`. A reader that stops between the two steps sees the old file with extra
 * bytes after it; a file cut back to its old length is the old file.
 *
 * ## What it refuses, and why
 *
 * - A fragmented file (`moof`, `mvex`): its index is spread over many places.
 * - More than one `moov`: which one a player trusts differs by player.
 * - An atom whose size is 0: it runs to the end of the file, and the new index would become part of it.
 * - A compressed `moov` (`cmov`): its contents can't be edited as atoms.
 * - A `moov` over 64 MB: it has to be held in memory whole.
 * - More than 255 chapters, which is all a `chpl` atom can count.
 *
 * ## An old chapter track
 *
 * A QuickTime chapter track stays in the file but its `tref/chap` reference is renamed `free`, so no player
 * shows the old chapters next to the new ones. That is why an empty list also removes chapters.
 */
internal object Mp4Plan {
    private const val MOOV_MOST = 64 shl 20
    private const val MOST_CHAPTERS = 255
    private const val MOST_NAME_BYTES = 255

    private class Kid(val type: Int, val start: Int, val header: Int, val end: Int, val sizeField: Long)

    private fun no(why: String) = ChapterPlan.No(why)

    fun plan(g: Guard, chapters: List<Chapter>): ChapterPlan {
        if (chapters.size > MOST_CHAPTERS) return no("An MP4 holds at most 255 chapters.")
        var moov: Mp4Chapters.Box? = null
        var at = 0L
        var n = 0
        while (at < g.size) {
            if (n++ > 50_000) return no(DAMAGED)
            val b = Mp4Chapters.boxAt(g, at, g.size) ?: return no(DAMAGED)
            if (b.toEnd) return no("An atom in this file runs to its end, so chapters can't be added after it.")
            if (b.cut) return no(DAMAGED)
            if (b.type == Mp4Chapters.MOOF) return no("This file is made of fragments, so it can't be given chapters here.")
            if (b.type == Mp4Chapters.MOOV) {
                if (moov != null) return no("This file has more than one index, so it can't be given chapters here.")
                moov = b
            }
            at = b.end
        }
        val old = moov ?: return no("This file has no index, so it can't be given chapters here.")
        if (old.end - old.start > MOOV_MOST) return no("This file's index is too large to be rewritten here.")
        val buf = g.bytes(old.start, (old.end - old.start).toInt()) ?: return no(DAMAGED)
        val inMoov = kids(buf, old.header, buf.size) ?: return no(DAMAGED)
        if (inMoov.any { it.type == Mp4Chapters.MVEX }) return no("This file is made of fragments, so it can't be given chapters here.")
        if (inMoov.any { it.type == Mp4Chapters.CMOV }) return no("This file's index is compressed, so it can't be given chapters here.")

        val chpl = if (chapters.isEmpty()) null else chplAtom(chapters)
        val body = ByteArrayOutputStream(buf.size + (chpl?.size ?: 0) + 16)
        var placed = false
        for (c in inMoov) {
            when (c.type) {
                Mp4Chapters.UDTA -> {
                    val inner = kids(buf, c.start + c.header, c.end) ?: return no(DAMAGED)
                    val u = ByteArrayOutputStream()
                    for (x in inner) if (x.type != Mp4Chapters.CHPL) copy(u, buf, x)
                    if (!placed && chpl != null) {
                        u.write(chpl)
                        placed = true
                    }
                    if (u.size() > 0) atom(body, Mp4Chapters.UDTA, u.toByteArray())
                }
                Mp4Chapters.TRAK -> {
                    forgetChapterTrack(buf, c)
                    copy(body, buf, c)
                }
                else -> copy(body, buf, c)
            }
        }
        if (!placed && chpl != null) atom(body, Mp4Chapters.UDTA, chpl)
        val tail = ByteArrayOutputStream()
        atom(tail, Mp4Chapters.MOOV, body.toByteArray())
        return ChapterPlan.Append(tail.toByteArray(), old.start + 4, "free".toByteArray(Charsets.ISO_8859_1))
    }

    /** The atoms inside [from, to) of [b]; null when they don't tile it. A tail too short to hold one is ignored. */
    private fun kids(b: ByteArray, from: Int, to: Int): List<Kid>? {
        val out = ArrayList<Kid>()
        var at = from
        while (to - at >= 8) {
            if (out.size > 100_000) return null
            val s32 = b.u32(at)
            var header = 8
            var size = s32
            if (s32 == 1L) {
                if (to - at < 16) return null
                size = b.u64(at + 8)
                header = 16
                if (size < 0) return null
            } else if (s32 == 0L) {
                size = (to - at).toLong()
            }
            if (size < header || size > to - at) return null
            out.add(Kid(b.i32(at + 4), at, header, at + size.toInt(), s32))
            at += size.toInt()
        }
        return out
    }

    /** An atom copied as it was, except that a size of 0 is written out: what follows it would be swallowed. */
    private fun copy(out: ByteArrayOutputStream, b: ByteArray, k: Kid) {
        if (k.sizeField == 0L) {
            out.write(u32Bytes((k.end - k.start).toLong()))
            out.write(b, k.start + 4, k.end - k.start - 4)
        } else {
            out.write(b, k.start, k.end - k.start)
        }
    }

    private fun atom(out: ByteArrayOutputStream, type: Int, body: ByteArray) {
        out.write(u32Bytes(8L + body.size))
        out.write(u32Bytes(type.toLong() and 0xFFFFFFFFL))
        out.write(body)
    }

    /** `tref/chap` becomes `free`, in place: same size, so nothing around it moves. */
    private fun forgetChapterTrack(b: ByteArray, trak: Kid) {
        val inTrak = kids(b, trak.start + trak.header, trak.end) ?: return
        for (t in inTrak) {
            if (t.type != Mp4Chapters.TREF) continue
            for (x in kids(b, t.start + t.header, t.end) ?: continue) {
                if (x.type == Mp4Chapters.CHAP) {
                    val free = Mp4Chapters.FREE
                    b[x.start + 4] = (free shr 24).toByte()
                    b[x.start + 5] = (free shr 16).toByte()
                    b[x.start + 6] = (free shr 8).toByte()
                    b[x.start + 7] = free.toByte()
                }
            }
        }
    }

    /** `chpl` version 1: four reserved bytes, a count, then a 100 ns time and a length-prefixed UTF-8 name each. */
    private fun chplAtom(chapters: List<Chapter>): ByteArray {
        val p = ByteArrayOutputStream()
        p.write(byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0))
        p.write(chapters.size)
        for (c in chapters.sortedBy { it.at }) {
            val ticks = minOf(maxOf(c.at, 0L), Long.MAX_VALUE / 10_000L) * 10_000L
            val name = cutUtf8(c.name, MOST_NAME_BYTES)
            p.write(u64Bytes(ticks))
            p.write(name.size)
            p.write(name)
        }
        val out = ByteArrayOutputStream()
        atom(out, Mp4Chapters.CHPL, p.toByteArray())
        return out.toByteArray()
    }

    /** [s] as UTF-8 in at most [most] bytes, cut between two characters and never inside one. */
    fun cutUtf8(s: String, most: Int): ByteArray {
        val plain = s.filter { it >= ' ' || it == '\t' }.trim()
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < plain.length) {
            val cp = plain.codePointAt(i)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
            if (out.size() + bytes.size > most) break
            out.write(bytes)
            i += Character.charCount(cp)
        }
        return out.toByteArray()
    }

    const val DAMAGED = "This file is damaged, so it can't be given chapters here."
}
