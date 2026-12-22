package dev.niccc2007.filet.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class TrafficTest {
    @get:Rule val tmp = TemporaryFolder()

    private var day = LocalDate.of(2026, 1, 5)
    private fun traffic(name: String? = null) = Traffic(name?.let { tmp.root.resolve(it) }) { day }

    @Test fun `speed is over the last two seconds, and the file is named only while it moves`() {
        val t = traffic()
        repeat(4) { t.moved("Holiday.mp4", 500_000, out = true, folder = "D:/Pictures"); t.step() }
        assertEquals(1_000_000, t.look().sentSpeed)
        assertEquals("Holiday.mp4", t.look().moving)
        repeat(4) { t.step() }
        assertEquals(0, t.look().sentSpeed)
        assertNull(t.look().moving)
        assertEquals("the day's figure stays", 2_000_000, t.look().sentToday)
    }

    @Test fun `it asks to go on until the graph is flat, then stops`() {
        val t = traffic()
        t.moved("a", 10, out = false)
        repeat(Traffic.SAMPLES) { assertTrue(t.step()) }
        assertFalse(t.step())
        assertTrue(t.look().received.all { it == 0L })
    }

    @Test fun `each folder has its own figure, and a drive has none`() {
        val t = traffic()
        t.moved("a", 10, out = true, folder = "D:/A")
        t.moved("b", 5, out = false, folder = "D:/A")
        t.moved("c", 7, out = false)
        t.step()
        assertEquals(mapOf("D:/A" to 15L), t.look().folderToday)
        assertEquals(15L, t.look().folderGraph.getValue("D:/A").last())
        assertEquals(10L to 12L, t.look().let { it.sentToday to it.receivedToday })
    }

    @Test fun `today's figures survive a restart and not midnight`() {
        traffic("t").apply { moved("a", 10, out = true, folder = "D:/A b=c"); save() }
        assertEquals(10L, traffic("t").look().sentToday)
        assertEquals(mapOf("D:/A b=c" to 10L), traffic("t").look().folderToday)
        val open = traffic("t")
        day = day.plusDays(1)
        assertEquals("started the next day", 0L, traffic("t").look().sentToday)
        open.moved("b", 3, out = true)
        assertEquals("running through midnight", 3L, open.look().sentToday)
    }

    @Test fun `a file of figures that is not one costs only the figures`() {
        tmp.root.resolve("t").writeText("day=2026-01-05\nsent=lots\nreceived=-4\n")
        assertEquals(0L to 0L, traffic("t").look().let { it.sentToday to it.receivedToday })
    }

    @Test fun `a file belongs to the innermost shared folder`() {
        val shared = listOf("D:\\Pictures", "D:\\Pictures\\2026", "D:\\Pic")
        assertEquals("D:\\Pictures\\2026", Traffic.folderOf("D:/Pictures/2026/a.jpg", shared))
        assertEquals("D:\\Pictures", Traffic.folderOf("d:/pictures/b.jpg", shared))
        assertNull(Traffic.folderOf("D:/Picturesque/c.jpg", shared))
        assertEquals("a whole drive", "E:\\", Traffic.folderOf("E:/x/y", listOf("E:\\")))
    }
}
