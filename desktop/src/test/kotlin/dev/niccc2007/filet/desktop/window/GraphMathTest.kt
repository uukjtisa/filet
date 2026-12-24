package dev.niccc2007.filet.desktop.window

import dev.niccc2007.filet.desktop.GraphRange
import dev.niccc2007.filet.desktop.core.Reading
import dev.niccc2007.filet.desktop.core.Readings
import dev.niccc2007.filet.desktop.ui.shareOut
import dev.niccc2007.filet.desktop.window.GraphMath.Line
import dev.niccc2007.filet.desktop.window.GraphMath.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphMathTest {
    private val began = 1_700_000_000_000L
    private val hour = 3_600_000L
    private val now = began + 3 * hour

    @Test fun `a graph shows up to now, or where it was moved to, and never past either end`() {
        assertEquals(Span(began, now), GraphMath.span(GraphRange.SESSION, null, now, began))
        assertEquals(Span(now - 120_000, now), GraphMath.span(GraphRange.TWO, null, now, began))
        assertEquals("ten minutes of the whole session", Span(now - hour - 600_000, now - hour), GraphMath.span(GraphRange.SESSION, now - hour, now, began))
        assertEquals("before the first reading", Span(began, began + 600_000), GraphMath.span(GraphRange.TEN, began - hour, now, began))
        assertEquals("a session shorter than the range", Span(began + 40_000 - 600_000, began + 40_000), GraphMath.span(GraphRange.TEN, null, began + 40_000, began))
    }

    @Test fun `dragged to its right edge it goes on by itself, except out of the whole session`() {
        assertNull(GraphMath.hold(GraphRange.TWO, now - 1_000, now, began))
        assertEquals(now - 60_000, GraphMath.hold(GraphRange.TWO, now - 60_000, now, began))
        assertEquals(now, GraphMath.hold(GraphRange.SESSION, now + 5_000, now, began))
        assertEquals(began + 600_000, GraphMath.hold(GraphRange.TEN, began, now, began))
    }

    @Test fun `another range keeps the moment looked at in the middle`() {
        val end = now - hour
        val turned = GraphMath.turned(GraphRange.TEN, GraphRange.TWO, end, now, began)!!
        assertEquals(end - 300_000, turned - 60_000)
        assertNull("one that goes along goes on", GraphMath.turned(GraphRange.TEN, GraphRange.TWO, null, now, began))
        assertNull("the whole session has nothing to hold", GraphMath.turned(GraphRange.TEN, GraphRange.SESSION, end, now, began))
    }

    private fun readings(vararg steps: Reading) = Readings().apply { steps.forEach(::add) }
    private fun step(from: Long, at: Long, sent: Long, memory: Int = 0, by: Map<Int, LongArray> = emptyMap()) = Reading.step(from, at, sent, 0, memory, by)

    @Test fun `a sleep breaks the line, and a still minute doesn't`() {
        val r = readings(
            step(began, began + 10_000, 0), step(began + 10_000, began + 20_000, 0),
            step(began + hour, began + hour + 10_000, 0), step(began + hour + 10_000, began + hour + 20_000, 0),
        )
        assertEquals(2, GraphMath.runs(r, Span(began, began + hour + 30_000), 500f, Line.SENT).size)
        assertEquals(1, GraphMath.runs(r, Span(began, began + 30_000), 500f, Line.SENT).size)
        assertEquals("awake for forty seconds of it", 40_000L, GraphMath.awake(r))
        assertNull("nothing was read then", GraphMath.at(r, began + hour / 2))
        assertNotNull(GraphMath.at(r, began + 12_000))
    }

    @Test fun `the very first reading is a line from its start, not a point`() {
        val run = GraphMath.runs(readings(step(began, began + 40_000, 0)), Span(began, began + 40_000), 500f, Line.SENT).single()
        assertEquals(0f, run.first().x)
        assertTrue("${run.last().x}", run.last().x > 495f)
    }

    @Test fun `many readings on one pixel give its highest, and the mean for the fill`() {
        val r = readings(*Array(200) { i -> step(began + i * 500L, began + (i + 1) * 500L, if (i == 100) 5_000_000 else 500_000) })
        val run = GraphMath.runs(r, Span(began, began + 100_000), 10f, Line.SENT).single()
        assertTrue("${run.size} points on ten pixels", run.size <= 13)
        assertEquals(10_000_000f, GraphMath.highest(listOf(run)))
        assertTrue("the fill isn't lifted by one burst", run.maxOf { it.mean } < 1_600_000f)
        assertTrue("left to right", run.zipWithNext().all { (a, b) -> a.x <= b.x })
    }

    @Test fun `a line reaches both edges of its graph`() {
        val r = readings(*Array(40) { i -> step(began + i * 1_000L, began + (i + 1) * 1_000L, 1_000_000) })
        val run = GraphMath.runs(r, Span(began + 10_300, began + 20_300), 100f, Line.SENT).single()
        assertTrue(run.first().x < 0f)
        assertTrue(run.last().x > 100f)
    }

    @Test fun `where it went counts the part shown, and only the ways shown`() {
        val r = readings(
            step(began, began + 1_000, 9, by = mapOf(0 to longArrayOf(4, 5))),
            step(began + 1_000, began + 2_000, 9, by = mapOf(0 to longArrayOf(1, 0), 1 to longArrayOf(0, 8))),
        )
        val all = Span(began, began + 2_000)
        assertEquals(listOf(10L, 8L, 0L), GraphMath.where(r, all, 3, sent = true, received = true).asList())
        assertEquals(listOf(5L, 0L), GraphMath.where(r, all, 2, sent = true, received = false).asList())
        assertEquals(listOf(1L, 8L), GraphMath.where(r, Span(began + 1_000, began + 2_000), 2, sent = true, received = true).asList())
    }

    @Test fun `the top is a round figure over the line`() {
        assertEquals(1_000_000L, GraphMath.top(0f))
        assertEquals(50_000_000L, GraphMath.top(24_600_000f))
        assertEquals("25", GraphMath.half(50_000_000))
        assertEquals("0.5", GraphMath.half(1_000_000))
        assertEquals(250L * 1_024, GraphMath.memoryTop(208f * 1_024))
        assertEquals(100L * 1_024, GraphMath.memoryTop(0f))
        assertTrue(GraphMath.memoryTop(3_000f * 1_024) >= 3_000L * 1_024)
        assertEquals("24.6 MB/s", GraphMath.speed(24_600_000))
        assertEquals(listOf("41 s", "57 min", "2 h 57 min", "3 d 4 h"), listOf(41_000L, 57 * 60_000L, 177 * 60_000L, 76 * hour).map(GraphMath::lasted))
    }

    @Test fun `another day's time says which day`() {
        val zone = java.time.ZoneId.systemDefault()
        val noon = java.time.LocalDate.of(2026, 1, 8).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val today = GraphMath.clock(noon, now = noon + hour)
        assertTrue(GraphMath.clock(noon, now = noon + 24 * hour).endsWith(" $today"))
        assertTrue(GraphMath.clock(noon, now = noon + 24 * hour).length > today.length + 2)
    }

    @Test fun `height left over is shared out, each up to its most`() {
        assertEquals(listOf(0, 50, 50), shareOut(100, listOf(0f, 1f, 1f), listOf(9, 999, 999)))
        assertEquals("what one can't take goes to the rest", listOf(20, 80), shareOut(100, listOf(1_000f, 1f), listOf(20, 999)))
        assertEquals("nobody grows", listOf(0, 0), shareOut(100, listOf(0f, 0f), listOf(999, 999)))
        assertEquals("all full", listOf(10, 10), shareOut(100, listOf(1f, 1f), listOf(10, 10)))
        assertEquals("every pixel is given", 7, shareOut(7, listOf(1f, 1f, 1f), listOf(99, 99, 99)).sum())
    }
}
