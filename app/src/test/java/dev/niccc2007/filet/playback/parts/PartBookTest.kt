package dev.niccc2007.filet.playback.parts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is remembered of a film or a song, and when a repeated part goes back. */
class PartBookTest {

    private val file = listOf(Chapter(0, "Morning"), Chapter(41_000, "The boats"))

    @Test fun `chapters of the file and ours are one list, and only ours can be changed`() {
        val b = PartBook().added(20_000, "Mine", file, "Start")
        assertEquals(listOf("Morning" to false, "Mine" to true, "The boats" to false), b.shown(file).map { it.name to it.own })
        assertEquals(b, b.renamed(41_000, "x"))
        assertEquals("Ours", b.renamed(20_000, "  Ours ").shown(file)[1].name)
        assertEquals("an empty name changes nothing", b, b.renamed(20_000, "  "))
        assertEquals(PartBook(), b.without(20_000))
    }

    @Test fun `the first one of a file with none has something before it`() {
        assertEquals(listOf(0L to "Start", 5_000L to "Here"), PartBook().added(5_000, "Here", emptyList(), "Start").own.map { it.at to it.name })
        assertEquals(1, PartBook().added(0, "Here", emptyList(), "Start").own.size)
        assertEquals("not when the file has some", 1, PartBook().added(5_000, "Here", file, "Start").own.size)
    }

    @Test fun `after a Save they are in the file once, still ours, and Save rests until something changes`() {
        val b = PartBook().added(20_000, "Mine", file, "Start")
        assertTrue(b.unsaved(file))
        val into = b.toSave(file)
        assertEquals(listOf(0L, 20_000L, 41_000L), into.map { it.at })
        // Read back a few ms off, as a container of another unit gives them.
        val after = into.map { it.copy(at = it.at + 7) }
        val s = b.saved()
        assertFalse(s.unsaved(after))
        assertEquals(listOf(false, true, false), s.shown(after).map { it.own })
        val renamed = s.renamed(20_000, "Other")
        assertTrue(renamed.unsaved(after))
        assertEquals("the one written before goes", listOf("Morning", "Other", "The boats"), renamed.toSave(after).map { it.name })
        assertTrue("another program took them off", s.unsaved(file))
        assertEquals(listOf("Morning", "The boats"), s.without(20_000).toSave(after).map { it.name })
        assertTrue(s.without(20_000).unsaved(after))
    }

    @Test fun `it is kept and read back whole, and rubbish reads as nothing`() {
        val p = MediaPart(1_000, 9_000, "The drop")
        val b = PartBook().added(20_000, "Mine \"quoted\"", file, "Start").saved().favourited(p).copy(last = MediaPart(5, 900))
        assertEquals(b, PartBook.read(b.write()))
        for (bad in listOf(null, "", "x", "[]", """{"own":[{"n":"no time"}],"last":{"a":9,"b":3}}""")) assertTrue("$bad", PartBook.read(bad).empty)
    }

    @Test fun `a part is a favourite by its two ends, and once`() {
        val b = PartBook().favourited(MediaPart(1_000, 9_000, "A")).partNamed(MediaPart(1_000, 9_000), "B")
        assertEquals("B", b.favourites.single().name)
        assertTrue(b.isFavourite(MediaPart(1_000, 9_000)))
        assertTrue(b.favourited(MediaPart(1_000, 9_000)).favourites.isEmpty())
    }

    @Test fun `its ends keep apart and never cross`() {
        val p = MediaPart(10_000, 20_000)
        assertEquals(19_800, p.startingAt(50_000).from)
        assertEquals(0, p.startingAt(-5).from)
        assertEquals(10_200, p.endingAt(3, 60_000).to)
        assertEquals(60_000, p.endingAt(99_000, 60_000).to)
        assertEquals(MediaPart(45_000, 60_000), MediaPart.around(58_000, 60_000))
        assertEquals(MediaPart(0, 900), MediaPart.around(500, 900))
        assertNull(MediaPart.around(0, 100))
        assertNull("another file under this name", p.within(10_100))
        assertEquals(15_000L, p.within(15_000)!!.to)
    }

    @Test fun `letting go of the end plays the last moments, and of the beginning the beginning`() {
        val p = MediaPart(10_000, 20_000)
        assertEquals(10_000, p.heardAfter(PartEnd.FROM))
        assertEquals(18_500, p.heardAfter(PartEnd.TO))
        assertEquals("a part shorter than that is played whole", 10_000, MediaPart(10_000, 10_900).heardAfter(PartEnd.TO))
        assertEquals(MediaPart(12_000, 20_000), p.moved(PartEnd.FROM, 12_000, 60_000))
        assertEquals(MediaPart(10_000, 12_000), p.moved(PartEnd.TO, 12_000, 60_000))
    }

    @Test fun `a finger has the nearer handle, and two on one spot can be drawn apart`() {
        assertEquals(PartEnd.FROM, PartBar.grabbed(104f, 100f, 200f, 40f))
        assertEquals(PartEnd.TO, PartBar.grabbed(170f, 100f, 200f, 40f))
        assertNull(PartBar.grabbed(150f, 100f, 200f, 40f))
        assertEquals(PartEnd.FROM, PartBar.grabbed(95f, 100f, 100f, 40f))
        assertEquals(PartEnd.TO, PartBar.grabbed(105f, 100f, 100f, 40f))
        assertEquals("at the bar's beginning only the end can go anywhere", PartEnd.TO, PartBar.grabbed(0f, 0f, 0f, 40f))
        assertEquals("and at its end only the beginning", PartEnd.FROM, PartBar.grabbed(299f, 300f, 300f, 40f))
    }

    @Test fun `the bar is cut at each chapter, and never into crumbs`() {
        assertEquals(listOf(50f, 75f), PartBar.cuts(listOf(0L, 50_000L, 75_000L), 100_000, 100f, 5f))
        assertEquals(listOf(50f), PartBar.cuts(listOf(1_000L, 50_000L, 52_000L, 99_000L), 100_000, 100f, 5f))
        assertTrue(PartBar.cuts((0 until 5_000).map { it * 1_000L }, 5_000_000, 300f, 5f).size <= 60)
        assertTrue(PartBar.cuts(listOf(0L, 5L), 0, 100f, 5f).isEmpty())
    }

    @Test fun `it goes back at its end, sooner the faster it plays`() {
        val p = MediaPart(0, 10_000)
        assertEquals(0, PartLoop.waitMs(9_995, p, 1f))
        assertEquals(0, PartLoop.waitMs(12_000, p, 1f))
        assertEquals(880, PartLoop.waitMs(9_000, p, 1f))
        assertEquals("twice the speed, half the time", 380, PartLoop.waitMs(9_000, p, 2f))
        assertEquals(1_000, PartLoop.waitMs(0, p, 1f))
        assertTrue(PartLoop.waitMs(9_900, p, 1f) in 1..92)
        // Followed step by step it lands at the end, whatever the speed.
        for (speed in listOf(.25f, 1f, 1.7f, 3f)) {
            var at = 0.0
            var n = 0
            while (true) { val w = PartLoop.waitMs(at.toLong(), p, speed); if (w == 0L) break; at += w * speed; n++ }
            assertTrue("$speed: $at", at > 10_000 - 9 * speed - 2 && at <= 10_000)
            assertTrue("few looks: $n", n < 60)
        }
    }

    @Test fun `Previous goes to the beginning first, and then one back`() {
        val all = PartBook().shown(file + Chapter(90_000, "Sunset"))
        assertEquals(41_000L, PartBook.before(all, 60_000))
        assertEquals(0L, PartBook.before(all, 42_000))
        assertEquals(0L, PartBook.before(all, 300))
        assertEquals(90_000L, PartBook.after(all, 60_000))
        assertNull(PartBook.after(all, 95_000))
        assertNull(PartBook.before(emptyList(), 5))
        assertEquals(-1, PartBook.chapterAt(listOf(ShownChapter(9_000, "a", false)), 0))
    }
}
