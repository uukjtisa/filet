package dev.niccc2007.filet.desktop.index

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.webdav.Hive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

class HiveListTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 2_000_000_000_000L
    private fun list() = HiveList(tmp.root) { now }
    private val all = VPath.of("local", "/D:")
    private val old = 1_600_000_000_000L

    /** What a device holds after following along: the pages applied the way the wire says. */
    private class Copy(val root: VPath) {
        val held = HashMap<String, Hive.Row>()
        var epoch: String? = null
        var cursor = 0L
        fun follow(l: HiveList, limit: Int = 7) {
            do {
                val p = l.since(root, epoch, cursor, limit)
                if (p.full) held.clear()
                p.gone.forEach(held::remove)
                p.rows.forEach { held[it.path] = it }
                epoch = p.epoch; cursor = p.cursor
            } while (p.more)
        }
    }

    @Test fun `a copy that follows along holds what the PC holds, in pages of any size`() {
        val l = list()
        val c = Copy(all)
        for (i in 1..100) l.put("/D:/a/$i.jpg", i.toLong(), old, old, first = true)
        l.commit()
        c.follow(l)
        assertEquals(100, c.held.size)
        l.put("/D:/a/5.jpg", 999, old + 5_000, old, first = false)
        for (i in 10..19) l.gone("/D:/a/$i.jpg")
        l.put("/D:/a/12.jpg", 1, old, old, first = false)
        l.commit()
        c.follow(l, limit = 2)
        assertEquals(91, c.held.size)
        assertEquals(999L, c.held.getValue("/D:/a/5.jpg").size)
        assertTrue("came back after it went", "/D:/a/12.jpg" in c.held)
    }

    @Test fun `a file found later is new today, whatever its own date, and an edit doesn't make one new`() {
        val l = list()
        l.put("/D:/first.pdf", 1, old, old + 1_000, first = true)
        l.put("/D:/copied.pdf", 1, old, old, first = false)
        now += 86_400_000
        l.put("/D:/copied.pdf", 2, now, old, first = false)
        l.commit()
        val rows = l.since(all, null, 0, 10).rows.associateBy { it.path }
        assertEquals(old + 1_000, rows.getValue("/D:/first.pdf").added)
        assertEquals(now - 86_400_000, rows.getValue("/D:/copied.pdf").added)
        assertEquals("one line for a file, the latest", 2, rows.size)
    }

    @Test fun `a share is told of its own folder only, and doesn't wait on the others' files`() {
        val l = list()
        for (i in 1..500) l.put("/D:/other/$i.jpg", 1, old, old, first = true)
        l.put("/D:/Pictures/mine.jpg", 1, old, old, first = true)
        l.put("/D:/Pictures2/not.jpg", 1, old, old, first = true)
        l.commit()
        val p = l.since(VPath.of("local", "/D:/Pictures"), null, 0, 5)
        assertEquals(listOf("/D:/Pictures/mine.jpg"), p.rows.map { it.path })
        assertFalse(p.more)
        assertTrue(p.full)
        assertFalse("a PC never says it is everything", p.complete)
    }

    @Test fun `it is the same list after a restart, and a line cut off by a crash is dropped`() {
        val c = Copy(all)
        list().apply { for (i in 1..50) put("/D:/$i.jpg", 1, old, old, first = true); commit(); c.follow(this); close() }
        File(tmp.root, HiveList.NAME).appendBytes(byteArrayOf(0, 0, 0, 9, 1, 2, 3))
        val l = list()
        assertEquals(50, l.size)
        l.put("/D:/new.jpg", 1, old, old, first = false)
        l.commit()
        val p = l.since(all, c.epoch, c.cursor, 10)
        assertFalse("goes on where it was", p.full)
        assertEquals(listOf("/D:/new.jpg"), p.rows.map { it.path })
    }

    @Test fun `written anew it keeps its numbers, and drops what no longer holds`() {
        val l = list()
        val c = Copy(all)
        for (i in 1..1_000) l.put("/D:/$i.jpg", 1, old, old, first = true)
        l.commit()
        c.follow(l, 5_000)
        val before = l.bytes
        for (round in 2..6) { for (i in 1..1_000) l.put("/D:/$i.jpg", round.toLong(), old, old, first = false); l.commit() }
        l.gone("/D:/7.jpg"); l.commit()
        assertTrue("${l.bytes} of $before", l.bytes < before * 3)
        val p = l.since(all, c.epoch, c.cursor, 5_000)
        assertFalse(p.full)
        assertEquals(999, p.rows.size)
        assertEquals(listOf("/D:/7.jpg"), p.gone)
    }

    @Test fun `removals are forgotten only with the list becoming another, and its first copy still ends`() {
        val l = list()
        val c = Copy(all)
        for (i in 1..30) l.put("/D:/stays$i.jpg", 1, old, old, first = true)
        l.commit(); c.follow(l)
        val was = l.epoch
        for (i in 1..20_001) { l.put("/D:/t$i.jpg", 1, old, old, first = false); l.gone("/D:/t$i.jpg") }
        l.commit()
        assertNotEquals(was, l.epoch)
        c.follow(l, limit = 5)
        assertEquals(30, c.held.size)
        val fresh = Copy(all)
        fresh.follow(l, limit = 5)
        assertEquals(c.held, fresh.held)
    }

    @Test fun `a whole reading finds out what went, what is shared no more, and leaves a drive that is away`() {
        val l = list()
        for (p in listOf("/D:/a/1.jpg", "/D:/a/2.jpg", "/D:/a/missed.jpg", "/D:/b/3.jpg", "/E:/4.jpg")) l.put(p, 1, old, old, first = true)
        l.commit()
        l.begin()
        l.put("/D:/a/1.jpg", 1, old, old, first = false)
        l.finish(read = listOf("/D:/a"), shared = listOf("/D:/a", "/E:")) { it != "/D:/a/missed.jpg" }
        assertEquals(listOf(true, false, true, false, true), listOf("/D:/a/1.jpg", "/D:/a/2.jpg", "/D:/a/missed.jpg", "/D:/b/3.jpg", "/E:/4.jpg").map(l::has))
        l.put("/D:/a/x/5.jpg", 1, old, old, first = false)
        l.goneUnder(listOf("/D:/a/x"))
        assertFalse(l.has("/D:/a/x/5.jpg"))
        assertEquals(listOf("/D:/a/missed.jpg"), l.find("/D:/a", listOf("MISS", "jpg"), 9).map { it.path })
    }

    @Test fun `a folder is one line however often what is in it changes, and goes when nothing listed is in it`() {
        val l = list()
        l.put("/D:/a", HiveList.FOLDER, old, old, first = true); l.put("/D:/a/1.jpg", 1, old, old, first = true); l.commit()
        val at = l.since(all, null, 0, 9).also { assertEquals(setOf(HiveList.FOLDER, 1L), it.rows.map { r -> r.size }.toSet()) }.cursor
        assertFalse(l.put("/D:/a", HiveList.FOLDER, old + 9_000, old, first = false))
        assertTrue(l.isFolder("/D:/a")); assertFalse(l.isFolder("/D:/a/1.jpg"))
        l.begin()
        l.finish(listOf("/D:/"), listOf("/D:/")) { it != "/D:/a" }
        assertEquals(setOf("/D:/a", "/D:/a/1.jpg"), l.since(all, l.epoch, at, 9).gone.toSet())
    }

    @Test fun `a file that was moved or renamed isn't new, one with the same name is`() {
        val l = list()
        l.put("/D:/a/one.jpg", 77, old, old, first = true); l.commit()
        l.gone("/D:/a/one.jpg")
        l.put("/D:/b/renamed.jpg", 77, old, old, first = false)
        l.put("/D:/a/one.jpg", 78, old, old, first = false)
        l.commit()
        val rows = l.since(all, null, 0, 9).rows.associateBy { it.path }
        assertEquals(old, rows.getValue("/D:/b/renamed.jpg").added)
        assertEquals(now, rows.getValue("/D:/a/one.jpg").added)
    }

    @Test fun `written anew in the middle of a reading it still knows what was seen`() {
        val l = list()
        for (i in 1..400) l.put("/D:/f$i", HiveList.FOLDER, old, old, first = true)
        l.begin()
        for (i in 1..400) l.keepFolder("/D:/f$i")
        for (round in 1..8) { for (i in 1..500) l.put("/D:/f1/$i.jpg", round.toLong(), old, old, first = false); l.commit() }
        assertTrue("it was written anew: ${l.bytes}", l.bytes < 200_000)
        l.finish(listOf("/D:/"), listOf("/D:/")) { true }
        assertEquals(900, l.size)
        val c = Copy(all); c.follow(l, limit = 100)
        assertEquals(900, c.held.size)
    }

    @Test fun `deleted, it is another list`() {
        val l = list()
        l.put("/D:/1.jpg", 1, old, old, first = true); l.commit()
        val was = l.epoch
        l.clear()
        assertEquals(0, l.size)
        assertNotEquals(was, l.epoch)
        assertTrue(l.since(all, was, 1, 10).full)
    }

    @Test fun `who waits hears of the next change, and of nothing after a while`() {
        val l = list()
        l.put("/D:/1.jpg", 1, old, old, first = true); l.commit()
        val at = l.since(all, null, 0, 10).cursor
        val began = System.nanoTime()
        l.await(l.epoch, at, 150)
        assertTrue((System.nanoTime() - began) / 1_000_000 >= 140)
        val t = thread { Thread.sleep(100); l.put("/D:/2.jpg", 1, old, old, first = false); l.commit() }
        l.await(l.epoch, at, 5_000)
        assertTrue((System.nanoTime() - began) / 1_000_000 < 3_000)
        t.join()
        l.await("another", at, 5_000)
        assertTrue("another list is news at once", (System.nanoTime() - began) / 1_000_000 < 3_000)
    }

    @Test fun `letters count alike on a PC's drive`() {
        val l = list()
        l.put("/D:/A/One.jpg", 1, old, old, first = true)
        assertFalse(l.put("/d:/a/one.JPG", 1, old, old, first = false))
        assertTrue(HiveList.under("/d:/a", "/D:/A/One.jpg"))
        assertFalse(HiveList.under("/D:/A", "/D:/AB/x"))
        assertTrue(HiveList.under("/D:/", "/D:/x"))
    }

    @Test fun `the list is without what belongs to Windows and to programs`() {
        for (p in listOf("/C:/Windows/Web/a.jpg", "/C:/Users/me/AppData/Local/x.png", "/D:/app/node_modules/a/b.png", "/D:/x/.git/a.zip", "/C:/Program Files/a/readme.txt")) assertTrue(p, Noise.on("/" + p.substring(1, 3), p))
        for (p in listOf("/D:/Windows pictures/a.jpg", "/D:/Backups/Windows/a.jpg", "/C:/Users/me/Documents/a.pdf", "/D:/a.jpg")) assertFalse(p, Noise.on("/" + p.substring(1, 3), p))
        assertFalse("what was shared by name", Noise.on("/C:/Users/me/AppData/Shots", "/C:/Users/me/AppData/Shots/a.png"))
        assertTrue("but not what is noise in it", Noise.on("/C:/Users/me/AppData", "/C:/Users/me/AppData/x/node_modules/a.png"))
        assertTrue(Noise.listed("a.JPG"))
        assertFalse(Noise.listed("a.dll"))
        assertFalse(Noise.listed("~\$letter.docx"))
    }
}
