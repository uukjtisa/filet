package dev.niccc2007.filet.promo

import kotlin.math.abs

/**
 * The numbers behind the card's motion, apart from the drawing so each can be tested.
 *
 * Time here is seconds on the card's own arrival clock; positions are in pages, 0 for the page
 * in front and 1 for the one just off to the right.
 */
object PromoMotion {
    /** From 0 to 1 over [takes] seconds from [from] on, quick at first. */
    fun came(clock: Float, from: Float, takes: Float): Float {
        val t = 1f - ((clock - from) / takes).coerceIn(0f, 1f)
        return 1f - t * t * t
    }

    /** The mark's size past its own and back, 0 before [from] and 1 at rest. */
    fun pop(clock: Float, from: Float, takes: Float): Float {
        val t = ((clock - from) / takes).coerceIn(0f, 1f) - 1f
        return (1f + 2.6f * t * t * t + 1.6f * t * t).coerceAtLeast(0f)
    }

    /** Whether a drag released with [fall] of the screen gone and [speed] px/s downward sends the card away. */
    fun sendsAway(fall: Float, speed: Float): Boolean = fall > 0.16f || speed > 1_600f

    /** How much of a finger's upward pull the card follows: a little, so it feels held. */
    fun pullGive(fall: Float, by: Float): Float = if (fall <= 0f && by < 0f) 0.25f else 1f

    /** The turn of a page [off] pages from the front, in degrees. */
    fun turn(off: Float): Float = off * -26f

    /** The size of a page [off] pages from the front. */
    fun size(off: Float): Float = 1f - 0.12f * abs(off).coerceAtMost(1f)

    /** The width of the dot for page [n] when the pages are at [at]: the one in front is long. */
    fun dot(n: Int, at: Float): Float = 1f - abs(n - at).coerceIn(0f, 1f)

    /** The page the Next button goes to: the one after, and the first after the last. */
    fun after(page: Int, count: Int): Int = if (count <= 0) 0 else (page + 1) % count
}
