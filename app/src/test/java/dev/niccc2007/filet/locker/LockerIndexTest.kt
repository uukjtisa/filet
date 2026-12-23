package dev.niccc2007.filet.locker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Locker's index: its tree, where things go back to, and what survives a save. */
class LockerIndexTest {

    private fun sample() = LockerIndex().apply {
        put(LockerIndex.Entry("/Trips", dir = true, origin = "local:///storage/emulated/0/DCIM/Trips"))
        put(LockerIndex.Entry("/Trips/a.jpg", dir = false, blob = "b1", size = 10))
        put(LockerIndex.Entry("/Trips/Day 2", dir = true))
        put(LockerIndex.Entry("/Trips/Day 2/b.jpg", dir = false, blob = "b2", size = 20))
        put(LockerIndex.Entry("/note.pdf", dir = false, blob = "b3", size = 5, origin = "local:///storage/emulated/0/Download/note.pdf"))
        put(LockerIndex.Entry("/made here.txt", dir = false, blob = "b4", size = 1))
    }

    @Test fun `a folder lists only its own entries`() {
        val i = sample()
        assertEquals(setOf("Trips", "note.pdf", "made here.txt"), i.children("/").map { it.name }.toSet())
        assertEquals(setOf("a.jpg", "Day 2"), i.children("/Trips").map { it.name }.toSet())
        assertEquals(listOf("b.jpg"), i.children("/Trips/Day 2/").map { it.name })
    }

    @Test fun `a file inside a folder that came in goes back under that folder`() {
        val i = sample()
        assertEquals("local:///storage/emulated/0/DCIM/Trips/Day 2/b.jpg", i.originOf("/Trips/Day 2/b.jpg"))
        assertEquals("local:///storage/emulated/0/Download/note.pdf", i.originOf("/note.pdf"))
        assertNull(i.originOf("/made here.txt"))
    }

    @Test fun `a move takes everything inside along and keeps where it came from`() {
        val i = sample()
        i.put(LockerIndex.Entry("/Old", dir = true))
        i.move("/Trips", "/Old/Trips 2024")
        assertNull(i.get("/Trips/a.jpg"))
        assertEquals("b2", i.get("/Old/Trips 2024/Day 2/b.jpg")?.blob)
        assertEquals("local:///storage/emulated/0/DCIM/Trips/Day 2/b.jpg", i.originOf("/Old/Trips 2024/Day 2/b.jpg"))
    }

    @Test fun `removing a folder hands back every blob inside it`() {
        val i = sample()
        assertEquals(setOf("b1", "b2"), i.remove("/Trips").toSet())
        assertNull(i.get("/Trips/Day 2"))
        assertEquals(6L, i.bytes())
    }

    @Test fun `a folder cannot go inside itself, and nothing lands on something`() {
        val i = sample()
        assertTrue(runCatching { i.move("/Trips", "/Trips/Day 2/Trips") }.isFailure)
        assertTrue(runCatching { i.move("/note.pdf", "/made here.txt") }.isFailure)
        // a file in a folder that never was
        assertTrue(runCatching { i.put(LockerIndex.Entry("/Nowhere/x", dir = false)) }.isFailure)
    }

    @Test fun `what is saved is what is read back, the history included`() {
        val i = sample()
        i.note(LockerIndex.Event("note.pdf", "Download", 7, released = false))
        i.note(LockerIndex.Event("a.jpg", "DCIM/Trips", 9, released = true))
        val back = LockerIndex.decode(i.encode())
        assertEquals(i.files().toSet(), back.files().toSet())
        assertEquals(i.originOf("/Trips/Day 2/b.jpg"), back.originOf("/Trips/Day 2/b.jpg"))
        assertEquals(listOf("a.jpg", "note.pdf"), back.history().map { it.name })
    }

    @Test fun `the history keeps the newest`() {
        val i = LockerIndex()
        repeat(LockerIndex.HISTORY + 5) { i.note(LockerIndex.Event("f$it", "", it.toLong(), false)) }
        assertEquals(LockerIndex.HISTORY, i.history().size)
        assertEquals("f${LockerIndex.HISTORY + 4}", i.history().first().name)
    }

    @Test fun `the count and bytes are kept through every change`() {
        val i = sample()
        assertEquals(4, i.count())
        assertEquals(36L, i.bytes())
        i.put(LockerIndex.Entry("/note.pdf", dir = false, blob = "b9", size = 50))
        assertEquals(4, i.count())
        assertEquals(81L, i.bytes())
        i.move("/Trips", "/Moved")
        assertEquals(4, i.count())
        assertEquals(81L, i.bytes())
        i.remove("/Moved")
        assertEquals(2, i.count())
        assertEquals(51L, i.bytes())
        assertEquals(i.files().size, i.count())
    }

    @Test fun `replaying the changes rebuilds the same index`() {
        val i = LockerIndex()
        i.drain()
        i.put(LockerIndex.Entry("/A", dir = true))
        i.put(LockerIndex.Entry("/A/x.jpg", dir = false, blob = "b1", size = 3))
        i.put(LockerIndex.Entry("/A b", dir = true))
        i.move("/A", "/A b/A")
        i.note(LockerIndex.Event("x.jpg", "DCIM", 4, released = false))
        i.put(LockerIndex.Entry("/y.txt", dir = false, blob = "b2", size = 1))
        i.remove("/y.txt")
        val ops = LockerIndex.decodeOps(LockerIndex.encodeOps(i.drain()))
        val again = LockerIndex()
        ops.forEach { again.apply(it) }
        assertEquals(i.encode().toList(), again.encode().toList())
        assertEquals(listOf("A"), again.children("/A b").map { it.name })
        assertTrue(i.drain().isEmpty())
    }

    @Test fun `a folder named so it sorts before its parent's children still reads back`() {
        // "/a b" sorts between "/a" and "/a/x", so a reader taking the paths in sorted order would
        // meet "/a b/c" before... nothing goes wrong only if folders are placed shallowest first.
        val i = LockerIndex()
        i.put(LockerIndex.Entry("/a", dir = true))
        i.put(LockerIndex.Entry("/a b", dir = true))
        i.put(LockerIndex.Entry("/a b/c", dir = false, blob = "b", size = 2))
        i.put(LockerIndex.Entry("/a/x", dir = false, blob = "c", size = 3))
        val back = LockerIndex.decode(i.encode())
        assertEquals(listOf("c"), back.children("/a b").map { it.name })
        assertEquals(listOf("x"), back.children("/a").map { it.name })
        assertEquals(5L, back.bytes())
    }
}
