package dev.niccc2007.filet.desktop.core

import kotlinx.coroutines.flow.first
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
    private var now = 1_700_000_000_000L
    private fun traffic(name: String? = null) = Traffic(name?.let { tmp.root.resolve(it) }, { now }) { day }
    private fun Traffic.after(ms: Long, quiet: Boolean = false) { now += ms; step(quiet) }
    private fun Traffic.all(): List<Reading> = page(0).let { it.old!! + it.fine }

    @Test fun `speed is over the last two seconds, and the file is named only while it moves`() {
        val t = traffic()
        repeat(4) { t.moved("Holiday.mp4", 500_000, out = true, source = "D:/Pictures"); t.after(500) }
        assertEquals(1_000_000, t.look().sentSpeed)
        assertEquals("Holiday.mp4" to true, t.look().let { it.moving to it.movingOut })
        assertTrue(t.busy())
        repeat(4) { t.after(500) }
        assertEquals(0, t.look().sentSpeed)
        assertNull(t.look().moving)
        assertFalse(t.busy())
        assertEquals("the day's figure stays", 2_000_000, t.look().sentToday)
    }

    @Test fun `what begins after a still time isn't spread over it`() {
        val t = traffic()
        t.moved("a", 1_000_000, out = true)
        // Nine still seconds, then the first bytes: the still part is closed without them.
        t.after(9_000, quiet = true)
        t.after(500)
        val (still, first) = t.all()
        assertEquals(0L, still.sent)
        assertEquals(1_000_000L to 2_000_000L, first.sent to first.sentTop)
    }

    @Test fun `a night asleep is a hole in the record, not a long reading`() {
        val t = traffic()
        t.after(10_000)
        t.after(8 * 3_600_000L)
        val (before, after) = t.all()
        assertTrue(after.from - before.at > Readings.BREAK_MS)
        assertTrue(after.ms <= 15_000)
    }

    @Test fun `a sleep of fifty seconds is one too, a slow step isn't`() {
        val t = traffic()
        t.after(10_000)
        t.after(20_000)
        t.after(60_000)
        val (a, b, c) = t.all()
        assertTrue(b.from - a.at <= Readings.BREAK_MS)
        assertTrue(c.from - b.at > Readings.BREAK_MS)
    }

    @Test fun `each folder and drive has its own figure`() {
        val t = traffic()
        val drive = Traffic.drive("Z:", "Living room phone")
        t.moved("a", 10, out = true, source = "D:/A")
        t.moved("b", 5, out = false, source = "D:/A")
        t.moved("c", 7, out = false, source = drive)
        t.after(500)
        assertEquals(mapOf("D:/A" to 15L, drive to 7L), t.look().today)
        assertEquals(10L to 12L, t.look().let { it.sentToday to it.receivedToday })
        val page = t.page(0)
        val r = page.fine.single()
        assertEquals(15L, r.of(page.sources.indexOf("D:/A"), sent = true, received = true))
        assertEquals(7L, r.of(page.sources.indexOf(drive), sent = false, received = true))
        assertEquals("Z: Living room phone", Traffic.nameOf(drive) { null })
        assertEquals("Z:", Traffic.driveAt(drive))
        assertEquals("A", Traffic.nameOf("D:/A") { null })
        assertEquals("Work", Traffic.nameOf("D:\\W") { "Work" })
        assertEquals("a whole drive", "E:", Traffic.nameOf("E:\\") { null })
    }

    @Test fun `it reads fast while something moves, and says when it has come to rest`() = kotlinx.coroutines.runBlocking {
        val t = Traffic()
        val job = kotlinx.coroutines.Job()
        t.run(kotlinx.coroutines.CoroutineScope(job + kotlinx.coroutines.Dispatchers.Default), watching = { true }, readMemory = { 4_096 })
        t.moved("a", 1_000, out = true)
        kotlinx.coroutines.withTimeout(4_000) { t.view.first { it.moving == "a" } }
        kotlinx.coroutines.withTimeout(6_000) { t.view.first { it.moving == null && it.sentToday == 1_000L } }
        val all = t.page(0).fine
        assertEquals(1_000L, all.sumOf { it.sent })
        assertEquals(4_096, all.last().memory)
        assertTrue("${all.size} readings", all.size in 4..14)
        job.cancel()
    }

    @Test fun `today's figures survive a restart and not midnight`() {
        traffic("t").apply { moved("a", 10, out = true, source = "D:/A b=c"); save() }
        assertEquals(10L, traffic("t").look().sentToday)
        assertEquals(mapOf("D:/A b=c" to 10L), traffic("t").look().today)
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
