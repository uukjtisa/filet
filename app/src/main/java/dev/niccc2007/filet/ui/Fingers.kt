package dev.niccc2007.filet.ui

import kotlin.math.hypot

/**
 * What the fingers on a page do from one moment to the next: one moves it, two stretch it.
 *
 * Every step is measured from the one before, and only between the same fingers. Bug identified here: a
 * pinch was measured from the gap it began with, for as long as any finger stayed down. A second pinch in
 * the same touch then ended where the first had begun, so a page zoomed in could not be pinched back out;
 * and a third finger, or the edge of a hand, was taken for one of the two.
 *
 * Whenever the fingers change, the step that sees it moves nothing and the next begins afresh. Pure.
 */
class Fingers {
    class Finger(val id: Long, val x: Float, val y: Float)

    /** @param two a pinch, with [ratio] and the middle [cx], [cy] of its fingers; else one finger. [dx] and [dy] are how far it moved. */
    class Step(val two: Boolean, val ratio: Float, val dx: Float, val dy: Float, val cx: Float, val cy: Float)

    private var pair: List<Finger> = emptyList()

    /** [down]: every finger on the page now. */
    fun move(down: List<Finger>): Step {
        val was = pair
        // The two that began it stay the two, whatever joins them.
        val same = was.mapNotNull { w -> down.firstOrNull { it.id == w.id } }
        // humans have too many fingers
        val now = if (same.size == 2) same else (same + down.filter { d -> same.none { it.id == d.id } }).take(2)
        pair = now
        val two = now.size == 2
        val cx = now.map { it.x }.average().toFloat().takeUnless { it.isNaN() } ?: 0f
        val cy = now.map { it.y }.average().toFloat().takeUnless { it.isNaN() } ?: 0f
        if (now.map { it.id } != was.map { it.id } || now.isEmpty()) return Step(two, 1f, 0f, 0f, cx, cy)
        val dx = cx - was.map { it.x }.average().toFloat()
        val dy = cy - was.map { it.y }.average().toFloat()
        if (!two) return Step(false, 1f, dx, dy, cx, cy)
        val gap = hypot(was[0].x - was[1].x, was[0].y - was[1].y)
        val next = hypot(now[0].x - now[1].x, now[0].y - now[1].y)
        // Fingers that touch have no gap to speak of, and any ratio to it would throw the page about.
        return Step(true, if (gap < LEAST || next < LEAST) 1f else next / gap, dx, dy, cx, cy)
    }

    private companion object { const val LEAST = 12f }
}
