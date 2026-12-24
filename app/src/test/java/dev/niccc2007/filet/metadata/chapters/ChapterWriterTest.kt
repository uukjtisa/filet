package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.metadata.chapters.Kit.Mp4Spec
import dev.niccc2007.filet.playback.parts.Chapter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterWriterTest {
    private val three = listOf(Chapter(0, "Start"), Chapter(5000, "The good part"), Chapter(12500, "Ending"))
    private fun no(p: ChapterPlan): String = (p as ChapterPlan.No).why

    // ---- MP4 ----

    @Test fun mp4_append_both_layouts_reads_back_and_leaves_the_rest_alone() {
        for (first in listOf(false, true)) {
            val old = Kit.mp4(Mp4Spec(moovFirst = first, extraUdta = true))
            val plan = Kit.plan(old, three)
            assertTrue(plan is ChapterPlan.Append)
            val new = Kit.apply(old, plan)
            assertEquals(three, Kit.read(new))
            // the old bytes are all there but the four of the old index's type
            val atoms = Kit.topLevel(new)
            assertEquals(1, atoms.count { it.first == "moov" })
            assertEquals(1, atoms.count { it.first == "free" })
            assertEquals("moov", atoms.last().first)
            val mdat = atoms.first { it.first == "mdat" }.second
            assertEquals(Kit.topLevel(old).first { it.first == "mdat" }.second, mdat)
            val diff = old.indices.filter { old[it] != new[it] }
            assertEquals((plan as ChapterPlan.Append).patchAt.toInt() until plan.patchAt.toInt() + 4, diff.first()..diff.last())
            // cut back to its old length with the patch undone, it is the old file
            val undone = new.copyOf(old.size).also { System.arraycopy("moov".toByteArray(), 0, it, plan.patchAt.toInt(), 4) }
            assertArrayEquals(old, undone)
            // the udta's other atom is still in the new index
            assertTrue(String(new, new.size - plan.tail.size, plan.tail.size, Charsets.ISO_8859_1).contains("keepme"))
        }
    }

    @Test fun mp4_again_replaces_and_empty_removes() {
        val old = Kit.mp4(Mp4Spec(chpl = three))
        val once = Kit.apply(old, Kit.plan(old, listOf(Chapter(0, "Only"))))
        assertEquals(listOf(Chapter(0, "Only")), Kit.read(once))
        val gone = Kit.apply(once, Kit.plan(once, emptyList()))
        assertEquals(emptyList<Chapter>(), Kit.read(gone))
        Kit.topLevel(gone)
    }

    @Test fun mp4_an_old_chapter_track_is_not_shown_after_a_write() {
        val old = Kit.mp4(Mp4Spec(track = listOf(Chapter(0, "T1"), Chapter(900, "T2"))))
        assertEquals(2, Kit.read(old).size)
        val new = Kit.apply(old, Kit.plan(old, three))
        assertEquals(three, Kit.read(new))
        val removed = Kit.apply(old, Kit.plan(old, emptyList()))
        assertEquals(emptyList<Chapter>(), Kit.read(removed))
    }

    @Test fun mp4_64_bit_atoms_and_a_moov_before_a_size_0_mdat_free_one() {
        val old = Kit.mp4(Mp4Spec(bigMdat = true, bigMoov = true))
        assertEquals(three, Kit.read(Kit.apply(old, Kit.plan(old, three))))
    }

    @Test fun mp4_names_are_cut_on_a_character_and_sorted() {
        val wide = "あ".repeat(100)      // 3 bytes each: 85 fit
        val emoji = "\uD83D\uDE00".repeat(70) // 4 bytes each: 63 fit
        val old = Kit.mp4()
        val out = Kit.read(Kit.apply(old, Kit.plan(old, listOf(Chapter(9000, emoji), Chapter(0, wide)))))
        assertEquals(listOf("あ".repeat(85), "\uD83D\uDE00".repeat(63)), out.map { it.name })
        assertEquals(listOf(0L, 9000L), out.map { it.at })
    }

    @Test fun mp4_255_chapters_fit_and_256_are_refused() {
        val old = Kit.mp4()
        val many = List(255) { Chapter(it * 1000L, "c$it") }
        assertEquals(many, Kit.read(Kit.apply(old, Kit.plan(old, many))))
        assertTrue(no(Kit.plan(old, many + Chapter(999_999, "x"))).contains("255"))
    }

    @Test fun mp4_refusals() {
        val frag = Kit.mp4() + Kit.box("moof", Kit.filler(20))
        assertTrue(no(Kit.plan(frag, three)).contains("fragments"))
        val mvex = Kit.mp4().let { f ->
            // a moov with an mvex inside it
            val ftyp = Kit.box("ftyp", ByteArray(12))
            ftyp + Kit.box("moov", Kit.box("mvhd", ByteArray(100)) + Kit.box("mvex", ByteArray(8)))
        }
        assertTrue(no(Kit.plan(mvex, three)).contains("fragments"))
        val two = Kit.mp4() + Kit.box("moov", Kit.box("mvhd", ByteArray(100)))
        assertTrue(no(Kit.plan(two, three)).contains("more than one"))
        val toEnd = Kit.box("ftyp", ByteArray(12)) + Kit.box("moov", Kit.box("mvhd", ByteArray(100))) + Kit.boxToEnd("mdat", Kit.filler(50))
        assertTrue(no(Kit.plan(toEnd, three)).contains("runs to its end"))
        val cmov = Kit.box("ftyp", ByteArray(12)) + Kit.box("moov", Kit.box("cmov", Kit.filler(40)))
        assertTrue(no(Kit.plan(cmov, three)).contains("compressed"))
        val noMoov = Kit.box("ftyp", ByteArray(12)) + Kit.box("mdat", Kit.filler(40))
        assertTrue(no(Kit.plan(noMoov, three)).contains("no index"))
        val cut = Kit.mp4().let { it.copyOf(it.size - 5) }
        assertTrue(no(Kit.plan(cut, three)).contains("damaged"))
    }

    @Test fun mp4_a_moov_over_64_mb_is_refused_without_reading_it() {
        val head = Kit.box("ftyp", ByteArray(12)) + Kit.u32(70L shl 20) + "moov".toByteArray()
        val ghost = Ghost((70L shl 20) + 20, head)
        val plan = ChapterWriter.plan(ghost, three)
        assertTrue(no(plan).contains("too large"))
        assertTrue("read ${ghost.bytesRead}", ghost.bytesRead < 1000)
    }

    // ---- MP3 ----

    private fun frames(major: Int) = Kit.frame(major, "TALB", Kit.text(3, "Album")) + Kit.frame(major, "APIC", Kit.filler(5000, 3)) + Kit.frame(major, "TPE1", Kit.text(0, "Artist"))

    @Test fun mp3_without_a_tag_gets_one_in_front() {
        val audio = Kit.audio(3000)
        val plan = Kit.plan(audio, three, durationMs = 20_000)
        val front = plan as ChapterPlan.Front
        assertEquals(0L, front.skip)
        val out = Kit.apply(audio, plan)
        assertEquals(three, Kit.read(out))
        assertArrayEquals(audio, out.copyOfRange(front.head.size, out.size))
        assertEquals(4, front.head[3].toInt())
    }

    @Test fun mp3_other_frames_are_kept_byte_for_byte_in_the_tags_own_version() {
        for (major in 3..4) {
            val kept = frames(major)
            val oldChaps = Kit.chap(major, "old", 0, 10, Kit.tit2(major, 0, "old")) + Kit.ctoc(major, "oldtoc", 3, listOf("old"))
            val audio = Kit.audio(2000)
            val old = Kit.tag(major, kept + oldChaps, padding = 10) + audio
            val out = Kit.apply(old, Kit.plan(old, three, 2000))
            assertEquals(major, out[3].toInt())
            assertEquals(three, Kit.read(out))
            // every kept frame is there as it was
            val head = out.copyOfRange(0, Id3Chapters.head(Guard(MemBytes(out)))!!.total.toInt())
            val s = String(head, Charsets.ISO_8859_1)
            assertTrue(s.contains(String(kept, Charsets.ISO_8859_1)))
            assertFalse(s.contains("oldtoc"))
            assertArrayEquals(audio, out.copyOfRange(head.size, out.size))
        }
    }

    @Test fun mp3_padding_is_reused_so_the_head_is_as_long_as_what_it_replaces() {
        val old = Kit.tag(4, frames(4), padding = 4000) + Kit.audio(2000)
        val plan = Kit.plan(old, three, 2000) as ChapterPlan.Front
        assertEquals(plan.skip, plan.head.size.toLong())
        val out = Kit.apply(old, plan)
        assertEquals(old.size, out.size)
        assertEquals(three, Kit.read(out))
    }

    @Test fun mp3_when_it_does_not_fit_the_tag_grows_with_room_for_the_next_edit() {
        val old = Kit.tag(3, frames(3), padding = 0) + Kit.audio(2000)
        val many = List(40) { Chapter(it * 1000L, "Chapter number $it") }
        val plan = Kit.plan(old, many, 40_000) as ChapterPlan.Front
        assertTrue(plan.head.size > plan.skip)
        val out = Kit.apply(old, plan)
        assertEquals(many, Kit.read(out))
        // and the next, shorter list now fits in place
        val again = Kit.plan(out, three, 40_000) as ChapterPlan.Front
        assertEquals(again.skip, again.head.size.toLong())
    }

    @Test fun mp3_removing_all_chapters() {
        val old = Kit.tag(4, frames(4) + Kit.chap(4, "a", 0, 10, Kit.tit2(4, 3, "x")), padding = 100) + Kit.audio(1000)
        val out = Kit.apply(old, Kit.plan(old, emptyList()))
        assertEquals(emptyList<Chapter>(), Kit.read(out))
        val none = Kit.audio(500)
        val same = Kit.plan(none, emptyList()) as ChapterPlan.Front
        assertEquals(0, same.head.size)
    }

    @Test fun mp3_end_times_are_the_next_start_and_the_duration() {
        val plan = Kit.plan(Kit.audio(10), three, durationMs = 30_000) as ChapterPlan.Front
        val v = ArrayBytes(plan.head)
        val ends = Id3Chapters.scan(v, 10, 4, 100).frames.filter { it.id == "CHAP" }.map { f ->
            val d = v.bytes(f.at + 10, f.size.toInt())!!
            val p = d.indexOf(0.toByte()) + 1
            d.u32(p + 4)
        }
        assertEquals(listOf(5000L, 12500L, 30000L), ends)
    }

    @Test fun mp3_duration_is_estimated_when_not_given() {
        val audio = Kit.audio(8000)
        assertEquals(8000L, Id3Chapters.estimateMs(Guard(MemBytes(audio)), 0))
        assertEquals(0L, Id3Chapters.estimateMs(Guard(MemBytes(Kit.filler(300))), 0))
    }

    @Test fun mp3_a_whole_tag_unsynchronised_v23_is_written_plain() {
        val kept = Kit.frame(3, "TXXX", Kit.bytes(0, 0xFF, 0xE0, 0xFF, 0x00, 0xFF))
        val old = Kit.tagUnsynced(3, kept) + Kit.audio(500)
        val out = Kit.apply(old, Kit.plan(old, three, 500))
        assertEquals(0, out[5].toInt() and 0x80)
        assertEquals(three, Kit.read(out))
        assertTrue(String(out, Charsets.ISO_8859_1).contains(String(kept, Charsets.ISO_8859_1)))
    }

    @Test fun mp3_extended_header_and_footer_are_dropped_and_the_audio_follows_the_new_head() {
        val ext = Kit.synchsafe(6) + Kit.bytes(1, 0)
        val old = Kit.tag(4, frames(4), flags = 0x40, ext = ext, footer = true, padding = 3000) + Kit.audio(1000)
        val plan = Kit.plan(old, three, 1000) as ChapterPlan.Front
        assertEquals(plan.skip, plan.head.size.toLong())
        assertEquals(0, plan.head[5].toInt() and 0x50)
        assertEquals(three, Kit.read(Kit.apply(old, plan)))
    }

    @Test fun mp3_old_or_broken_tags_are_refused() {
        assertTrue(no(Kit.plan(Kit.tag(2, Kit.filler(30)) + Kit.audio(100), three)).contains("old kind"))
        val broken = Kit.tag(4, Kit.frame(4, "TALB", Kit.text(3, "x")) + "TA!!".toByteArray() + Kit.filler(30)) + Kit.audio(100)
        assertTrue(no(Kit.plan(broken, three)).contains("damaged"))
    }

    // ---- everything else ----

    @Test fun others_say_so_in_one_sentence() {
        val mkv = Kit.mkv(Kit.info(), Kit.cluster())
        assertEquals("An MKV can't be given chapters here. They stay in Filet.", no(Kit.plan(mkv, three)))
        assertTrue(no(Kit.plan(Kit.mkv(Kit.info(), doctype = "webm"), three)).startsWith("A WebM"))
        assertTrue(no(Kit.plan(Kit.vorbis(listOf("A=b")), three)).startsWith("An Ogg file"))
        assertTrue(no(Kit.plan(Kit.flac(listOf("A=b")), three)).startsWith("A FLAC file"))
        assertTrue(no(Kit.plan(Kit.filler(300), three)).contains("can't be given chapters"))
    }

    @Test fun supports_by_extension() {
        for (n in listOf("a.mp4", "A.M4B", "x.y.m4a", "v.mov", "s.m4v", "t.MP3")) assertTrue(n, ChapterWriter.supports(n))
        for (n in listOf("a.mkv", "a.webm", "a.ogg", "a.opus", "a.flac", "a", "mp4", "a.mp4.txt")) assertFalse(n, ChapterWriter.supports(n))
    }
}
