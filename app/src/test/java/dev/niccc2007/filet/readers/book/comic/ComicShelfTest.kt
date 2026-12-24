package dev.niccc2007.filet.readers.book.comic

import dev.niccc2007.filet.vfs.provider.ArchiveProvider.Held
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicShelfTest {
    private val folder = File(System.getProperty("java.io.tmpdir"), "shelf-" + System.nanoTime())
    private var shelf: ComicShelf? = null
    private val passed = Collections.synchronizedList(ArrayList<Int>())
    @Volatile private var begun = 0
    @Volatile private var left = CountDownLatch(1)

    @After fun tearDown() {
        shelf?.close()
        folder.deleteRecursively()
    }

    private fun bytes(i: Int) = ByteArray(1_000) { (i + it).toByte() }

    /** An archive of [count] pages, gone through as a solid one is. [broken] has none of its bytes, [breaks] ends it. */
    private fun shelf(count: Int, room: Long = 1_000_000, broken: Int = -1, breaks: Int = -1, held: CountDownLatch? = null): ComicShelf {
        val pages = ComicPages.of(List(count) { Held("p$it.jpg", 1_000) })
        return ComicShelf(folder, pages, room, ahead = 3) { visit ->
            begun++
            try {
                for (i in 0 until count) {
                    if (i == breaks) { visit("", null, IOException("it breaks off")); return@ComicShelf }
                    held?.await(5, TimeUnit.SECONDS)
                    val s: InputStream? = if (i == broken) null else ByteArrayInputStream(bytes(i))
                    if (!visit("p$i.jpg", s, if (s == null) IOException("damaged") else null)) return@ComicShelf
                    passed += i
                }
            } finally { left.countDown() }
        }.also { shelf = it }
    }

    private fun ComicShelf.read(i: Int) = page(i).use { it.readBytes() }

    @Test fun `pages come out as they went in, in one pass, and only a few ahead`() {
        val s = shelf(50)
        assertArrayEquals(bytes(0), s.read(0))
        // However long a busy computer takes to get there, and then a while to see that it goes no further.
        val until = System.nanoTime() + 5_000_000_000L
        while (passed.toList().size < 4 && System.nanoTime() < until) Thread.sleep(5)
        Thread.sleep(150)
        assertEquals("it rests a few pages on", listOf(0, 1, 2, 3), passed.toList())
        for (i in 1 until 20) assertArrayEquals(bytes(i), s.read(i))
        assertArrayEquals("far ahead", bytes(45), s.read(45))
        assertArrayEquals("and back to one it passed", bytes(30), s.read(30))
        assertEquals(1, begun)
    }

    @Test fun `it keeps to its room, and begins again for a page it had to let go`() {
        val s = shelf(40, room = 10_000)
        assertArrayEquals(bytes(39), s.read(39))
        Thread.sleep(50)
        assertTrue("${folder.list()?.size}", (folder.list()?.count { it != "part" } ?: 0) <= 10)
        assertArrayEquals(bytes(2), s.read(2))
        assertEquals(2, begun)
    }

    @Test fun `a page let go of and asked for just as the archive ends is not lost`() {
        val pages = ComicPages.of(List(12) { Held("p$it.jpg", 1_000) })
        var back: Thread? = null
        var got = ByteArray(0)
        val s = ComicShelf(folder, pages, room = 3_000, ahead = 3) { visit ->
            for (i in 0 until 12) if (!visit("p$i.jpg", ByteArrayInputStream(bytes(i)), null)) return@ComicShelf
            if (back == null) {
                // The archive is done with and the shelf not yet told: the moment a reader turns back.
                val t = Thread { got = shelf!!.read(2) }
                back = t
                t.start()
                // spin until the other thread falls asleep
                while (t.state != Thread.State.TIMED_WAITING) Thread.sleep(1)
            }
        }.also { shelf = it }
        assertArrayEquals(bytes(11), s.read(11))
        while (back == null) Thread.sleep(1)
        back!!.join(5_000)
        assertArrayEquals(bytes(2), got)
    }

    @Test fun `the pages furthest from the reader go first, and never one being waited for`() {
        val spot = IntArray(6) { it }
        val kept = (0 until 6).associateWith { 10L }
        assertEquals(listOf(5, 0), ComicShelf.toDrop(kept, spot, at = 2, held = emptySet(), room = 40))
        assertEquals(listOf(0, 4), ComicShelf.toDrop(kept, spot, at = 2, held = setOf(5), room = 40))
        assertEquals(emptyList<Int>(), ComicShelf.toDrop(kept, spot, at = 2, held = emptySet(), room = 60))
        assertEquals("by reading order, not the archive's", listOf(1), ComicShelf.toDrop(mapOf(0 to 10L, 1 to 10L), intArrayOf(0, 90), at = 0, held = emptySet(), room = 10))
    }

    @Test fun `a damaged page is blank and the rest are not`() {
        val s = shelf(10, broken = 4)
        assertEquals(0, s.read(4).size)
        assertArrayEquals(bytes(5), s.read(5))
    }

    @Test fun `an archive that breaks off gives every page before it`() {
        val s = shelf(10, breaks = 6)
        assertArrayEquals(bytes(5), s.read(5))
        assertEquals(0, s.read(8).size)
        assertArrayEquals(bytes(3), s.read(3))
    }

    @Test fun `one that can't be read at all says why`() {
        val s = shelf(10, breaks = 0)
        assertEquals("it breaks off", assertThrows(IOException::class.java) { s.read(0) }.message)
    }

    @Test fun `closing in the middle ends the pass, the wait and the folder`() {
        val hold = CountDownLatch(1)
        val s = shelf(10, held = hold)
        var threw = false
        val waiting = thread { try { s.read(5) } catch (_: IOException) { threw = true } }
        val end = System.nanoTime() + 10_000_000_000
        // waiting for it to be slow. ironic
        while (!s.slow.value && System.nanoTime() < end) Thread.sleep(20)
        assertTrue("a long wait is said", s.slow.value)
        s.close()
        waiting.join(2_000)
        assertTrue(threw)
        hold.countDown()
        assertTrue(left.await(3, TimeUnit.SECONDS))
        while (folder.exists() && System.nanoTime() < end) Thread.sleep(20)
        assertFalse("nothing is left behind", folder.exists())
        assertThrows(IOException::class.java) { s.read(1) }
    }

    @Test fun `several asked for at once all come`() {
        val s = shelf(60, room = 8_000)
        val bad = Collections.synchronizedList(ArrayList<Int>())
        listOf(50, 3, 27, 4, 59, 0).map { i -> thread { if (!runCatching { s.read(i) }.getOrNull().contentEquals(bytes(i))) bad += i } }.forEach { it.join(5_000) }
        assertEquals(emptyList<Int>(), bad)
    }
}
