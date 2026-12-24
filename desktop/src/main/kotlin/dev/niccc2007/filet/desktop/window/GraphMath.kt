package dev.niccc2007.filet.desktop.window

import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.GraphRange
import dev.niccc2007.filet.desktop.core.Reading
import dev.niccc2007.filet.desktop.core.Readings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The graphs' numbers, apart from their drawing. Times are the clock's, in milliseconds; speeds bytes a second. */
internal object GraphMath {
    /** The part of the session a graph shows. */
    data class Span(val from: Long, val to: Long) {
        val ms: Long get() = to - from
        /** Part of the way to [other], for the glide from one to the next. */
        fun toward(other: Span, part: Float) = if (part >= 1f) other else Span(from + ((other.from - from) * part).toLong(), to + ((other.to - to) * part).toLong())
    }

    /** What a line of a graph is made of. */
    enum class Line { SENT, RECEIVED, MEMORY }

    /** How much time fits across a graph that looks back. Of the whole session, ten minutes: a part has to be smaller than the whole. */
    fun wide(range: GraphRange, now: Long, began: Long): Long =
        if (range == GraphRange.SESSION) (now - began).coerceIn(LEAST, GraphRange.TEN.ms) else range.ms

    /** What a graph shows: up to now, or up to [end] when it was moved back to look. */
    fun span(range: GraphRange, end: Long?, now: Long, began: Long): Span {
        if (end == null && range == GraphRange.SESSION) return Span(minOf(began, now - LEAST), now)
        val wide = wide(range, now, began)
        val to = end?.coerceIn(minOf(now, began + wide), now) ?: now
        return Span(to - wide, to)
    }

    /**
     * Where a graph dragged to [end] stays, or null for up to now. At its right edge it goes on by
     * itself, except out of the whole session, where the right edge is still a part looked at.
     */
    fun hold(range: GraphRange, end: Long, now: Long, began: Long): Long? {
        val wide = wide(range, now, began)
        if (range != GraphRange.SESSION && end >= now - wide / 50) return null
        return end.coerceIn(minOf(now, began + wide), now)
    }

    /** The same moment in the middle after the range went from [was] to [to]; null for up to now. */
    fun turned(was: GraphRange, to: GraphRange, end: Long?, now: Long, began: Long): Long? {
        if (end == null || to == GraphRange.SESSION) return null
        return hold(to, end - wide(was, now, began) / 2 + wide(to, now, began) / 2, now, began)
    }

    /** One pixel's worth of a line: [high] for the line, [mean] for the fill under it. */
    class Point(val x: Float, val high: Float, val mean: Float)

    /**
     * The runs of a [line] over [span] on a graph [width] pixels wide, one point a pixel at most. A
     * run ends where the PC slept. The one reading past each edge is there too, so a line reaches them.
     */
    fun runs(readings: Readings, span: Span, width: Float, line: Line, source: Int? = null): List<List<Point>> {
        val runs = ArrayList<List<Point>>()
        if (width <= 0f) return runs
        val perPixel = span.ms / width.toDouble()
        var run = ArrayList<Point>()
        var pixel = Long.MIN_VALUE
        var high = 0f
        var sum = 0.0
        var ms = 0L
        var last: Reading? = null
        var before: Reading? = null
        var over = false

        fun x(at: Long) = ((at - span.from) / perPixel).toFloat()
        fun close() { if (pixel != Long.MIN_VALUE) run.add(Point(pixel + 0.5f, high, if (ms > 0) (sum / ms).toFloat() else high)); pixel = Long.MIN_VALUE }
        fun high(r: Reading): Float = when {
            line == Line.MEMORY -> r.memory.toFloat()
            source != null -> (r.of(source, sent = true, received = true) * 1_000f / r.ms)
            line == Line.SENT -> r.sentTop.toFloat()
            else -> r.receivedTop.toFloat()
        }
        fun mean(r: Reading): Double = when {
            line == Line.MEMORY -> r.memory.toDouble() * r.ms
            source != null -> r.of(source, sent = true, received = true) * 1_000.0
            line == Line.SENT -> r.sent * 1_000.0
            else -> r.received * 1_000.0
        }
        fun alone(r: Reading) { close(); run.add(Point(x(r.at), high(r), (mean(r) / r.ms).toFloat())) }
        fun take(r: Reading) {
            val p = Math.floor((r.at - span.from) / perPixel).toLong()
            if (p != pixel) { close(); pixel = p; high = 0f; sum = 0.0; ms = 0 }
            high = maxOf(high, high(r))
            sum += mean(r)
            ms += r.ms
        }

        readings.each { r ->
            if (over) return@each
            val broke = last?.let { r.from - it.at > Readings.BREAK_MS } == true
            if (r.at < span.from) { before = r; last = r; return@each }
            // Woken only after the part shown: nothing of what follows is on it.
            if (broke && r.from > span.to) { over = true; return@each }
            if (broke) {
                close()
                if (run.isNotEmpty()) runs.add(run)
                run = ArrayList()
                before = null
                // A session graph's first point: where the time it covers began, not where it ended.
                if (r.from > span.from) run.add(Point(x(r.from), high(r), (mean(r) / r.ms).toFloat()))
            } else if (last == null && r.from >= span.from) {
                run.add(Point(x(r.from), high(r), (mean(r) / r.ms).toFloat()))
            }
            before?.let { alone(it) }
            before = null
            if (r.at > span.to) { alone(r); over = true } else take(r)
            last = r
        }
        close()
        if (run.isNotEmpty()) runs.add(run)
        return runs
    }

    /** The highest point of [runs] that is on the graph. */
    fun highest(runs: List<List<Point>>): Float = runs.maxOfOrNull { run -> run.maxOfOrNull { it.high } ?: 0f } ?: 0f

    /** The graph's top: a round figure over the highest point, and never under 1 MB/s. */
    fun top(most: Float): Long {
        var unit = 1_000_000L
        while (true) {
            for (k in longArrayOf(1, 2, 5)) if (unit * k >= most) return unit * k
            unit *= 10
        }
    }

    /** The same for memory, in kilobytes: finer steps, since it moves within a small part of its size. */
    fun memoryTop(most: Float): Long = MEMORY_TOPS.firstOrNull { it * 1_024L >= most * 1.08f }?.let { it * 1_024L } ?: ((most / 512_000).toLong() + 1) * 512_000

    /** What each of [n] sources moved in [span]. */
    fun where(readings: Readings, span: Span, n: Int, sent: Boolean, received: Boolean): LongArray {
        val sum = LongArray(n)
        readings.each { r ->
            val s = r.sources
            if (s != null && r.at > span.from && r.from < span.to) for (i in s) if (i < n) sum[i] += r.of(i, sent, received)
        }
        return sum
    }

    /** The reading at [time], or null in a break. */
    fun at(readings: Readings, time: Long): Reading? {
        var best: Reading? = null
        readings.each { r -> if (best == null || distance(r, time) < distance(best!!, time)) best = r }
        return best?.takeIf { distance(it, time) <= NEAR_MS }
    }

    private fun distance(r: Reading, time: Long): Long = if (time < r.from) r.from - time else if (time > r.at) time - r.at else 0

    /** How long the tool has been awake in the session: a night asleep isn't part of it. */
    fun awake(readings: Readings): Long {
        var ms = 0L
        var last: Reading? = null
        readings.each { r ->
            val gap = last?.let { r.from - it.at } ?: 0
            ms += r.at - r.from + if (gap in 1..Readings.BREAK_MS) gap else 0
            last = r
        }
        return ms
    }

    fun speed(bytes: Long): String = when {
        bytes >= 10_000_000 && bytes % 1_000_000 == 0L -> "${bytes / 1_000_000} MB/s"
        bytes >= 1_000_000 -> "%.1f MB/s".format(java.util.Locale.ROOT, bytes / 1e6)
        else -> "${bytes / 1000} KB/s"
    }

    /** A speed on its way to another: always with its tenth, so the figure keeps its width while it counts. */
    fun counting(bytes: Float): String =
        if (bytes >= 1_000_000f) "%.1f MB/s".format(java.util.Locale.ROOT, bytes / 1e6) else "${(bytes / 1000).toInt()} KB/s"

    /** Half the top, beside its line: the unit is said once, at the top. */
    fun half(top: Long): String = (top / 2_000_000.0).let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }

    fun lasted(ms: Long): String {
        val s = ms / 1_000
        return when {
            s < 90 -> "$s s"
            s < 3_600 -> "${s / 60} min"
            s < 86_400 -> "${s / 3_600} h ${s % 3_600 / 60} min"
            else -> "${s / 86_400} d ${s % 86_400 / 3_600} h"
        }
    }

    /** The clock's time the way this PC writes it. */
    fun clock(at: Long, seconds: Boolean = false, now: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val then = Instant.ofEpochMilli(at).atZone(zone)
        val time = (if (seconds) WITH_SECONDS else SHORT).format(then)
        // A session runs past midnight: another day's time says which day.
        return if (then.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) time else DAY.format(then) + " " + time
    }

    private val DAY = DateTimeFormatter.ofPattern("EEE")
    private val SHORT = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val WITH_SECONDS = DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM)
    private val MEMORY_TOPS = longArrayOf(100, 150, 200, 250, 300, 400, 500, 750, 1_000)
    private const val LEAST = 2_000L
    private const val NEAR_MS = 6_000L
}
