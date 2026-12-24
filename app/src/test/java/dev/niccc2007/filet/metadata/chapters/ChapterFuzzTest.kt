package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.metadata.chapters.Kit.Mp4Spec
import dev.niccc2007.filet.playback.parts.Chapter
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Damaged and hostile files. The entry points never throw, which would also hide a bug inside them; so these
 * call the strict forms, where the only thing allowed to come out is the budget running out ([Over]).
 */
class ChapterFuzzTest {
    private val list = listOf(Chapter(0, "A"), Chapter(4000, "B é"), Chapter(9000, "C"))

    private fun samples(): Map<String, ByteArray> {
        val lines = Kit.chapterLines(list)
        val atoms = Kit.atom(0, "A") + Kit.atom(4000, "B", kids = Kit.atom(5000, "b1")) + Kit.atom(9000, "C")
        val chap = Kit.chapters(Kit.edition(atoms, default = true), Kit.edition(Kit.atom(1, "x")))
        val tr = listOf(Chapter(0, "T1"), Chapter(5000, "T2"), Chapter(8000, "T3"))
        return linkedMapOf(
            "mp4 chpl last" to Kit.mp4(Mp4Spec(chpl = list)),
            "mp4 chpl first" to Kit.mp4(Mp4Spec(chpl = list, moovFirst = true, chplVersion = 0)),
            "mp4 big" to Kit.mp4(Mp4Spec(chpl = list, bigMdat = true, bigMoov = true)),
            "mp4 track" to Kit.mp4(Mp4Spec(track = tr, wide = true, utf16 = true)),
            "mp4 track 2" to Kit.mp4(Mp4Spec(track = tr, perChunk = 1, extraUdta = true)),
            "mkv" to Kit.mkv(Kit.seekHead(0x1043A770L to 40L), Kit.info(), chap, Kit.cluster(400)),
            "mkv unknown" to Kit.mkv(Kit.info(), Kit.cluster(300), chap, unknownSegment = true, doctype = "webm"),
            "mp3 v4" to Kit.tag(4, Kit.chap(4, "a", 0, 10, Kit.tit2(4, 3, "A")) + Kit.chap(4, "b", 10, 20, Kit.tit2(4, 1, "B")) + Kit.ctoc(4, "t", 3, listOf("a", "b")) + Kit.frame(4, "TALB", Kit.text(3, "x")), padding = 50) + Kit.audio(300),
            "mp3 v3 unsync" to Kit.tagUnsynced(3, Kit.chap(3, "a", 0x00FFE000L, 0x00FFF000L, Kit.tit2(3, 0, "A")) + Kit.frame(3, "TIT2", Kit.text(0, "x"))) + Kit.audio(300),
            "mp3 ext" to Kit.tag(4, Kit.chap(4, "a", 5, 10, Kit.tit2(4, 2, "A")), flags = 0x40, ext = Kit.synchsafe(6) + Kit.bytes(1, 0), footer = true) + Kit.audio(300),
            "ogg" to Kit.vorbis(lines, perPage = 3),
            "opus" to Kit.opus(lines, perPage = 2),
            "flac" to Kit.flac(lines, picture = 700),
            "flac id3" to Kit.flac(lines, lead = Kit.tag(4, Kit.tit2(4, 3, "x"), padding = 20)),
        )
    }

    private fun check(what: String, f: ByteArray) {
        val t = System.nanoTime()
        try {
            ChapterReader.readStrict(MemBytes(f))
        } catch (_: Over) {
        } catch (e: Throwable) {
            throw AssertionError("reader: $what", e)
        }
        try {
            val plan = ChapterWriter.planStrict(MemBytes(f), list, 5000)
            if (plan !is ChapterPlan.No) {
                val out = Kit.apply(f, plan)
                try {
                    ChapterReader.readStrict(MemBytes(out))
                } catch (_: Over) {
                } catch (e: Throwable) {
                    throw AssertionError("reader after writer: $what", e)
                }
            }
        } catch (_: Over) {
        } catch (e: Throwable) {
            throw AssertionError("writer: $what", e)
        }
        assertTrue("$what took ${(System.nanoTime() - t) / 1_000_000} ms", System.nanoTime() - t < 3_000_000_000L)
        // and the safe entry points agree that nothing escapes
        ChapterReader.read(MemBytes(f))
        ChapterWriter.plan(MemBytes(f), list)
    }

    @Test fun truncated_at_every_early_byte_and_at_many_later_places() {
        for ((name, f) in samples()) {
            val cuts = (0..minOf(60, f.size)).toMutableList()
            val step = maxOf(1, f.size / 80)
            var c = 61
            while (c < f.size) { cuts.add(c); c += step }
            for (n in cuts) check("$name cut at $n", f.copyOf(n))
        }
    }

    @Test fun with_bits_flipped() {
        val rnd = Random(20261224)
        for ((name, f) in samples()) {
            repeat(400) { i ->
                val g = f.clone()
                repeat(1 + rnd.nextInt(6)) {
                    // half the flips land in the first 200 bytes, where the headers are
                    val at = if (rnd.nextBoolean()) rnd.nextInt(minOf(200, g.size)) else rnd.nextInt(g.size)
                    g[at] = (g[at].toInt() xor (1 shl rnd.nextInt(8))).toByte()
                }
                check("$name flip #$i", g)
            }
        }
    }

    @Test fun with_whole_bytes_replaced_by_extremes() {
        val rnd = Random(7)
        for ((name, f) in samples()) {
            repeat(300) { i ->
                val g = f.clone()
                repeat(1 + rnd.nextInt(3)) { g[rnd.nextInt(minOf(300, g.size))] = listOf(0, 0xFF, 0x7F, 0x80, 1)[rnd.nextInt(5)].toByte() }
                check("$name bytes #$i", g)
            }
        }
    }

    // ---- files that claim more than they are ----

    private fun hostile(what: String, size: Long, head: ByteArray, fill: (Long) -> Int) {
        val g = Ghost(size, head, fill)
        val t = System.nanoTime()
        try { ChapterReader.readStrict(g) } catch (_: Over) {}
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("$what read ${g.reads} times, ${g.bytesRead} bytes, $ms ms", g.reads <= 60_001 && g.bytesRead <= (96L shl 20) + 100_000 && ms < 5000)
        val w = Ghost(size, head, fill)
        val t2 = System.nanoTime()
        ChapterWriter.plan(w, listOf(Chapter(0, "A")))
        assertTrue("$what writer read ${w.reads} times, ${w.bytesRead} bytes", w.reads <= 200_001 && w.bytesRead <= (256L shl 20) + 100_000 && (System.nanoTime() - t2) / 1_000_000 < 8000)
        // the safe form returns, whatever the file was
        ChapterReader.read(Ghost(size, head, fill))
    }

    @Test fun a_terabyte_of_tiny_atoms() {
        val ftyp = Kit.box("ftyp", ByteArray(12))
        hostile("tiny atoms", 1L shl 40, ftyp) { p -> val i = ((p - 20) % 8).toInt(); intArrayOf(0, 0, 0, 8, 'f'.code, 'r'.code, 'e'.code, 'e'.code)[i] }
    }

    @Test fun a_terabyte_of_empty_elements_in_an_unknown_size_segment() {
        val head = Kit.el(0x1A45DFA3, Kit.str(0x4282, "matroska")) + Kit.idBytes(0x18538067) + Kit.bytes(0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)
        hostile("void elements", 1L shl 40, head) { p -> if ((p - head.size) % 2 == 0L) 0xEC else 0x80 }
    }

    @Test fun an_id3_tag_of_a_quarter_gigabyte_of_empty_frames() {
        val head = "ID3".toByteArray() + Kit.bytes(4, 0, 0) + Kit.synchsafe(256 shl 20)
        hostile("empty frames", 1L shl 40, head) { p -> val i = ((p - 10) % 10).toInt(); intArrayOf('T'.code, 'X'.code, 'X'.code, 'X'.code, 0, 0, 0, 0, 0, 0)[i] }
    }

    @Test fun a_terabyte_that_is_all_one_atom_with_a_huge_stsz_and_comment_counts() {
        val stsz = Kit.box("stsz", Kit.u32(0) + Kit.u32(0) + Kit.u32(0xFFFFFFFFL))
        val trak = Kit.box("trak", Kit.box("tkhd", Kit.u32(0) + ByteArray(8) + Kit.u32(2) + ByteArray(60)) + Kit.box("tref", Kit.box("chap", Kit.u32(2))))
        hostile("big counts", 1L shl 40, Kit.box("ftyp", ByteArray(12)) + Kit.box("moov", trak + Kit.box("trak", stsz)) + Kit.u32(0xFFFFFFFFL)) { 0xFF }
        val ogg = Kit.page(1, 0, 2, listOf(30), Kit.bytes(1) + "vorbis".toByteArray() + ByteArray(23))
        val comments = Kit.bytes(3) + "vorbis".toByteArray() + Kit.le32(0) + Kit.le32(-1)
        hostile("ogg counts", 1L shl 40, ogg + Kit.page(1, 1, 0, listOf(comments.size), comments)) { 0x41 }
    }

    @Test fun hostile_mp3_and_ogg_streams_of_endless_pages() {
        val ogg = Kit.page(1, 0, 2, listOf(30), Kit.bytes(1) + "vorbis".toByteArray() + ByteArray(23))
        // pages of another stream, one after another, forever
        val other = Kit.page(9, 0, 0, listOf(1), Kit.bytes(7))
        hostile("endless pages", 1L shl 40, ogg) { p -> other[((p - ogg.size) % other.size).toInt()].toInt() and 0xFF }
    }
}
