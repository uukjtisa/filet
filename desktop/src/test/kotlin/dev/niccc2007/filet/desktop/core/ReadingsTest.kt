package dev.niccc2007.filet.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingsTest {
    private val t0 = 1_700_000_000_000L
    private fun step(at: Long, ms: Long = 500, sent: Long = 0, received: Long = 0, memory: Int = 0, by: Map<Int, LongArray> = emptyMap()) =
        Reading.step(at - ms, at, sent, received, memory, by)

    @Test fun `ten minutes stay as read, older ones are merged and keep their burst`() {
        val r = Readings()
        // Half an hour of half seconds, with one burst five minutes in.
        for (i in 1..3_600) r.add(step(t0 + i * 500L, sent = if (i == 600) 40_000_000 else 1_000_000, memory = if (i == 700) 300_000 else 90_000))
        assertTrue("${r.size} kept", r.size < 1_400)
        var sum = 0L
        var top = 0L
        var memory = 0
        r.each { sum += it.sent; top = maxOf(top, it.sentTop); memory = maxOf(memory, it.memory) }
        assertEquals("not a byte lost", 3_599L * 1_000_000 + 40_000_000, sum)
        assertEquals("the burst, in bytes a second", 80_000_000L, top)
        assertEquals(300_000, memory)
        assertEquals(10_000L, r.width)
    }

    @Test fun `a session of weeks costs no more than one of a day`() {
        val r = Readings()
        // Forty days, ten seconds at a time.
        for (i in 1..345_600L) r.add(step(t0 + i * 10_000, ms = 10_000, sent = 10))
        assertTrue("${r.size} kept", r.size <= Readings.MOST + 70)
        var sum = 0L
        r.each { sum += it.sent }
        assertEquals(3_456_000L, sum)
        assertEquals("from the first to the last", 40L * 86_400_000, r.last!!.at - r.first!!.from)
    }

    @Test fun `a sleep is still a break when the steps are wide`() {
        val r = Readings()
        var at = t0
        // Four days, asleep for two minutes in every hour.
        for (i in 1..34_560) { at += if (i % 360 == 0) 130_000 else 10_000; r.add(step(at, ms = 10_000)) }
        assertTrue("wider than a sleep: ${r.width}", r.width >= 40_000)
        var breaks = 0
        var last = 0L
        r.each { if (last > 0 && it.from - last > Readings.BREAK_MS) breaks++; last = it.at }
        assertEquals(96, breaks)
    }

    @Test fun `without the history the last ten minutes stay and nothing older`() {
        val r = Readings()
        for (i in 1..200) r.add(step(t0 + i * 10_000L, ms = 10_000))
        r.keep = false
        assertTrue(r.last!!.at - r.first!!.at <= Readings.FINE_MS)
        for (i in 201..400) r.add(step(t0 + i * 10_000L, ms = 10_000))
        assertTrue(r.last!!.at - r.first!!.at <= Readings.FINE_MS)
    }

    @Test fun `a clock set back takes the readings from after it with it`() {
        val r = Readings()
        for (i in 1..10) r.add(step(t0 + i * 1_000L))
        r.add(step(t0 + 3_500))
        assertEquals(t0 + 3_500, r.last!!.at)
        var last = 0L
        r.each { assertTrue(it.at >= last); last = it.at }
    }

    @Test fun `each source's bytes are its own through a merge`() {
        val a = step(t0 + 500, sent = 5, received = 2, by = mapOf(0 to longArrayOf(5, 0), 3 to longArrayOf(0, 2)))
        val b = step(t0 + 1_000, sent = 7, by = mapOf(3 to longArrayOf(7, 0)))
        val m = a.with(b)
        assertEquals(5L, m.of(0, sent = true, received = true))
        assertEquals(9L, m.of(3, sent = true, received = true))
        assertEquals(2L, m.of(3, sent = false, received = true))
        assertEquals(0L, m.of(1, sent = true, received = true))
        assertEquals("one that moved nothing adds nothing", 5L, a.with(step(t0 + 1_500)).of(0, sent = true, received = true))
    }

    @Test fun `a window's copy is the record, whether it follows along or comes back late`() {
        val record = Readings()
        val copy = Readings()
        fun follow() {
            val new = record.since(copy.count)
            if (new != null) new.forEach(copy::add) else record.all().let { (old, fine) -> copy.fill(old, fine, record.width, record.count) }
        }
        fun same() {
            val a = ArrayList<Long>(); record.each { a += it.at; a += it.sent }
            val b = ArrayList<Long>(); copy.each { b += it.at; b += it.sent }
            assertEquals(a, b)
            assertEquals(record.count, copy.count)
        }
        for (i in 1..2_000) {
            record.add(step(t0 + i * 500L, sent = i.toLong()))
            if (i % 3 == 0) follow()
        }
        follow()
        same()
        assertNotNull(record.since(record.count - 5))
        assertNull("never seen any: all of them", record.since(0))
        for (i in 2_001..9_000) record.add(step(t0 + i * 500L, sent = i.toLong()))
        assertNull("away for an hour: all of them", record.since(copy.count))
        follow()
        same()
    }
}
