package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.metadata.chapters.Kit.Mp4Spec
import dev.niccc2007.filet.playback.parts.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterReaderTest {
    private val three = listOf(Chapter(0, "Start"), Chapter(5000, "The good part"), Chapter(12500, "Ending"))

    private fun read(f: ByteArray) = Kit.read(f)

    // ---- MP4 ----

    @Test fun nero_list_version_1_and_0_moov_after_and_before_the_media() {
        for (v in 0..1) for (first in listOf(false, true)) {
            assertEquals("v$v first=$first", three, read(Kit.mp4(Mp4Spec(chpl = three, chplVersion = v, moovFirst = first))))
        }
    }

    @Test fun nero_list_in_64_bit_atoms_and_a_moov_that_runs_to_the_end() {
        assertEquals(three, read(Kit.mp4(Mp4Spec(chpl = three, bigMdat = true, bigMoov = true))))
        assertEquals(three, read(Kit.mp4(Mp4Spec(chpl = three, moovToEnd = true))))
    }

    @Test fun nero_times_are_100_ns_units() {
        val f = Kit.mp4(Mp4Spec(chpl = listOf(Chapter(1_234, "x"))))
        assertEquals(listOf(Chapter(1_234, "x")), read(f))
    }

    @Test fun quicktime_track_in_utf8_and_utf16_narrow_and_wide_offsets() {
        for (utf16 in listOf(false, true)) for (wide in listOf(false, true)) for (per in listOf(1, 2, 5)) {
            val names = listOf(Chapter(0, "Intro"), Chapter(5000, "Zażółć gęślą"), Chapter(12500, "End"))
            val f = Kit.mp4(Mp4Spec(track = names, utf16 = utf16, wide = wide, perChunk = per))
            assertEquals("utf16=$utf16 wide=$wide per=$per", names, read(f))
        }
    }

    @Test fun the_list_wins_over_a_track_and_an_empty_list_gives_way_to_it() {
        val track = listOf(Chapter(0, "T1"), Chapter(1000, "T2"))
        assertEquals(three, read(Kit.mp4(Mp4Spec(chpl = three, track = track))))
        assertEquals(track, read(Kit.mp4(Mp4Spec(chpl = emptyList(), track = track))))
    }

    @Test fun an_mp4_without_chapters_has_none() {
        assertEquals(emptyList<Chapter>(), read(Kit.mp4()))
        assertEquals(emptyList<Chapter>(), read(Kit.mp4(Mp4Spec(extraUdta = true))))
    }

    @Test fun a_truncated_moov_is_not_read() {
        val f = Kit.mp4(Mp4Spec(chpl = three))
        assertEquals(emptyList<Chapter>(), read(f.copyOf(f.size - 3)))
    }

    // ---- Matroska ----

    @Test fun mkv_chapters_before_the_clusters() {
        val f = Kit.mkv(Kit.info(), Kit.chapters(Kit.edition(Kit.atom(0, "A") + Kit.atom(5000, "B") + Kit.atom(12500, "C"))), Kit.cluster())
        assertEquals(listOf(Chapter(0, "A"), Chapter(5000, "B"), Chapter(12500, "C")), read(f))
    }

    @Test fun mkv_chapters_after_the_clusters_through_the_seek_head_and_by_walking() {
        val chap = Kit.chapters(Kit.edition(Kit.atom(0, "A") + Kit.atom(7000, "B")))
        val sh = Kit.seekHead(0x1043A770L to 0L).size
        val pos = sh + Kit.info().size + Kit.cluster().size * 3
        val withSeek = Kit.mkv(Kit.seekHead(0x1043A770L to pos.toLong()), Kit.info(), Kit.cluster(), Kit.cluster(), Kit.cluster(), chap)
        val plain = Kit.mkv(Kit.info(), Kit.cluster(), Kit.cluster(), chap)
        val want = listOf(Chapter(0, "A"), Chapter(7000, "B"))
        assertEquals(want, read(withSeek))
        assertEquals(want, read(plain))
    }

    @Test fun mkv_with_a_seek_head_reads_few_places() {
        val chap = Kit.chapters(Kit.edition(Kit.atom(0, "A")))
        val clusters = Array(200) { Kit.cluster(100) }
        val sh = Kit.seekHead(0x1043A770L to 0L).size
        val pos = sh + Kit.info().size + clusters.sumOf { it.size }
        val f = Kit.mkv(Kit.seekHead(0x1043A770L to pos.toLong()), Kit.info(), *clusters, chap)
        val src = MemBytes(f)
        assertEquals(listOf(Chapter(0, "A")), ChapterReader.read(src))
        assertTrue("reads ${src.reads}", src.reads < 40)
    }

    @Test fun mkv_default_edition_no_hidden_or_disabled_nested_flattened() {
        val shown = Kit.atom(1000, "parent", kids = Kit.atom(2000, "child") + Kit.atom(3000, "gone", hidden = true, kids = Kit.atom(3500, "under gone")))
        val e1 = Kit.edition(Kit.atom(0, "not this one"))
        val e2 = Kit.edition(shown + Kit.atom(4000, "off", enabled = false) + Kit.atom(5000, "last"), default = true)
        val hid = Kit.edition(Kit.atom(0, "hidden edition"), default = true, hidden = true)
        assertEquals(
            listOf(Chapter(1000, "parent"), Chapter(2000, "child"), Chapter(5000, "last")),
            read(Kit.mkv(Kit.chapters(hid, e1, e2), Kit.cluster())),
        )
        assertEquals(listOf(Chapter(0, "not this one")), read(Kit.mkv(Kit.chapters(hid, e1), Kit.cluster())))
        assertEquals(emptyList<Chapter>(), read(Kit.mkv(Kit.chapters(hid), Kit.cluster())))
    }

    @Test fun mkv_prefers_an_english_or_unmarked_name_and_reads_webm_and_unknown_sizes() {
        val twoNames = Kit.atom(0, "Kapitel", lang = "ger", extraNames = Kit.el(0x80, Kit.str(0x85, "Chapter") + Kit.str(0x437C, "eng")))
        val f = Kit.mkv(Kit.info(), Kit.chapters(Kit.edition(twoNames)), Kit.cluster(), unknownSegment = true, doctype = "webm")
        assertEquals(listOf(Chapter(0, "Chapter")), read(f))
    }

    @Test fun mkv_stops_at_an_unknown_size_cluster() {
        val f = Kit.mkv(Kit.info(), Kit.cluster(unknown = true), Kit.chapters(Kit.edition(Kit.atom(0, "A"))), unknownSegment = true)
        assertEquals(emptyList<Chapter>(), read(f))
    }

    // ---- ID3 ----

    private fun mp3(major: Int, frames: ByteArray, padding: Int = 0) = Kit.tag(major, frames, padding = padding) + Kit.audio(2000)

    @Test fun id3_chapters_in_both_versions_and_all_four_encodings() {
        for (major in 3..4) {
            val frames = Kit.chap(major, "a", 0, 5000, Kit.tit2(major, 0, "Latin é")) +
                Kit.chap(major, "b", 5000, 9000, Kit.tit2(major, 1, "Utf16 ż")) +
                Kit.chap(major, "c", 9000, 12000, Kit.tit2(major, 2, "Be ł")) +
                Kit.chap(major, "d", 12000, 20000, Kit.tit2(major, 3, "Utf8 ✓"))
            assertEquals(
                listOf(Chapter(0, "Latin é"), Chapter(5000, "Utf16 ż"), Chapter(9000, "Be ł"), Chapter(12000, "Utf8 ✓")),
                read(mp3(major, frames, 100)),
            )
        }
    }

    @Test fun id3_follows_the_table_of_contents_and_keeps_chapters_it_does_not_list() {
        val frames = Kit.chap(4, "x", 3000, 4000, Kit.tit2(4, 3, "second")) + Kit.chap(4, "y", 3000, 4000, Kit.tit2(4, 3, "third")) +
            Kit.chap(4, "w", 1000, 2000, Kit.tit2(4, 3, "first")) + Kit.chap(4, "z", 9000, 9500, Kit.tit2(4, 3, "stray")) +
            Kit.ctoc(4, "toc", 3, listOf("w", "x", "y"))
        // equal times keep the table's order, and a chapter outside it is still there
        assertEquals(listOf("first", "second", "third", "stray"), read(mp3(4, frames)).map { it.name })
    }

    @Test fun id3_nested_table_of_contents() {
        val frames = Kit.chap(4, "a", 0, 1, Kit.tit2(4, 3, "A")) + Kit.chap(4, "b", 10, 11, Kit.tit2(4, 3, "B")) +
            Kit.ctoc(4, "sub", 0, listOf("b")) + Kit.ctoc(4, "top", 3, listOf("a", "sub"))
        assertEquals(listOf("A", "B"), read(mp3(4, frames)).map { it.name })
    }

    @Test fun id3_extended_header_and_footer_are_skipped() {
        val frames = Kit.chap(4, "a", 100, 200, Kit.tit2(4, 3, "A"))
        val ext4 = Kit.synchsafe(6) + Kit.bytes(1, 0)
        val f4 = Kit.tag(4, frames, flags = 0x40, ext = ext4, footer = true) + Kit.audio(500)
        assertEquals(listOf(Chapter(100, "A")), read(f4))
        val ext3 = Kit.u32(6) + Kit.bytes(0, 0) + Kit.u32(0)
        val f3 = Kit.tag(3, Kit.chap(3, "a", 100, 200, Kit.tit2(3, 0, "A")), flags = 0x40, ext = ext3) + Kit.audio(500)
        assertEquals(listOf(Chapter(100, "A")), read(f3))
    }

    @Test fun id3_unsynchronised_whole_tag_v23_and_per_frame_v24() {
        val f3 = Kit.chap(3, "a", 0x00FFE000L, 0x00FFF000L, Kit.tit2(3, 0, "Late"))
        assertTrue("the data has to hold a false sync", Kit.unsync(f3).size > f3.size)
        assertEquals(listOf(Chapter(0x00FFE000L, "Late")), read(Kit.tagUnsynced(3, f3) + Kit.audio(500)))
        val raw = Kit.chap(4, "a", 0x00FFE000L, 0x00FFF000L, Kit.tit2(4, 0, "Late"))
        val body = raw.copyOfRange(10, raw.size)
        val f4 = Kit.frame(4, "CHAP", Kit.unsync(body), flag2 = 0x02)
        assertEquals(listOf(Chapter(0x00FFE000L, "Late")), read(Kit.tag(4, f4) + Kit.audio(500)))
    }

    @Test fun id3_big_pictures_are_not_read() {
        val apic = Kit.frame(4, "APIC", Kit.filler(300_000))
        val frames = apic + Kit.chap(4, "a", 0, 1, Kit.tit2(4, 3, "A") + Kit.frame(4, "APIC", Kit.filler(100_000)))
        val src = MemBytes(Kit.tag(4, frames, padding = 50) + Kit.audio(500))
        assertEquals(listOf(Chapter(0, "A")), ChapterReader.read(src))
        assertTrue("reads ${src.reads}", src.reads < 30)
    }

    @Test fun id3_v22_and_garbage_tags_have_none() {
        assertEquals(emptyList<Chapter>(), read(Kit.tag(2, Kit.filler(30))))
        assertEquals(emptyList<Chapter>(), read("ID3".toByteArray() + Kit.bytes(4, 0, 0, 0xFF, 0xFF, 0xFF, 0xFF) + Kit.filler(100)))
    }

    // ---- Ogg and FLAC ----

    @Test fun vorbis_and_opus_comments() {
        val lines = Kit.chapterLines(three) + "TITLE=Song"
        assertEquals(three, read(Kit.vorbis(lines)))
        assertEquals(three, read(Kit.opus(lines)))
    }

    @Test fun a_comment_packet_over_many_pages_and_other_streams_between() {
        val lines = listOf("COVER=" + "x".repeat(70_000)) + Kit.chapterLines(three)
        assertEquals(three, read(Kit.vorbis(lines, perPage = 20)))
    }

    @Test fun flac_comments_with_a_picture_before_them_and_an_id3_tag_before_the_file() {
        assertEquals(three, read(Kit.flac(Kit.chapterLines(three), picture = 200_000)))
        assertEquals(three, read(Kit.flac(Kit.chapterLines(three), lead = Kit.tag(4, Kit.tit2(4, 3, "x"), padding = 40))))
    }

    @Test fun chapter_comment_forms() {
        val lines = listOf("chapter002=00:01:00.5", "Chapter002name=Two", "CHAPTER1=0:0:0", "CHAPTER1NAME=One", "CHAPTER003=bad", "CHAPTER004NAME=orphan", "CHAPTER005=01:00:00.123456")
        assertEquals(listOf(Chapter(0, "One"), Chapter(60_500, "Two"), Chapter(3_600_123, "")), read(Kit.flac(lines)))
    }

    @Test fun time_text() {
        assertEquals(3_723_004L, VorbisChapters.parseTime("01:02:03.004"))
        assertEquals(62_000L, VorbisChapters.parseTime("01:02"))
        assertNull(VorbisChapters.parseTime("1:2:3:4"))
        assertNull(VorbisChapters.parseTime("a:b:c"))
        assertNull(VorbisChapters.parseTime("00:00:01."))
    }

    // ---- nothing at all ----

    @Test fun other_files_have_none() {
        assertEquals(emptyList<Chapter>(), read(ByteArray(0)))
        assertEquals(emptyList<Chapter>(), read(Kit.filler(5000)))
        assertEquals(emptyList<Chapter>(), read(Kit.audio(500)))
        assertEquals(emptyList<Chapter>(), read(Kit.bytes(0x89, 'P'.code, 'N'.code, 'G'.code)))
    }

    @Test fun mkvSecondEditionMarkedDefaultIsRead() {
        fun ed(def: Boolean, name: String) = Kit.el(0x45B9, Kit.uint(0x45BC, 1) + (if (def) Kit.uint(0x45DB, 1) else ByteArray(0)) + Kit.atom(1000, name))
        val f = Kit.mkv(Kit.info(), Kit.chapters(ed(false, "first"), ed(true, "second")), Kit.cluster())
        assertEquals("second", Kit.read(f).single().name)
    }

    @Test fun oneMalformedVorbisTimeCostsOnlyItsChapter() {
        val f = Kit.flac(listOf("CHAPTER001=00:00:01.000", "CHAPTER001NAME=a", "CHAPTER002=00:.5", "CHAPTER002NAME=b", "CHAPTER003=00:00:03.000", "CHAPTER003NAME=c"))
        assertEquals(listOf("a", "c"), Kit.read(f).map { it.name })
    }
}
