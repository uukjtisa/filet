package dev.niccc2007.filet.readers.book

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.PI

/** How a page is turned. */
enum class Turning(val label: String) {
    CURL("Curl"), SLIDE("Slide"), INSTANT("Instant"), SCROLL("Scroll");

    /** The same for pages that are pictures, which don't scroll. */
    val paged: Turning get() = if (this == SCROLL) SLIDE else this

    companion object {
        val PAGED = listOf(CURL, SLIDE, INSTANT)

        /** How comics turn: as [kept] for them, and until something is, as books do at [books]. */
        fun forComics(kept: String?, books: Turning): Turning = PAGED.firstOrNull { it.name == kept } ?: books.paged
    }
}

/**
 * What a finger on a book means, and where a turning page is. Pure.
 *
 * A turn goes from 0, nothing moved, to 1, the page is over. Forwards is 1 and back is -1, by the
 * order of reading: a book read from right to left turns the other way under the same finger.
 */
object TurnRule {
    /** Let go past this much of a turn, it goes on by itself; before it, the page falls back. */
    const val RELEASE = 0.22f

    /** The outer parts of the page that turn it when tapped. The middle shows the bars. */
    private const val SIDE = 0.34f

    /** Which way a tap at [x] of the width turns, or 0 for the bars. */
    fun tap(x: Float, backwards: Boolean): Int {
        val way = when { x < SIDE -> -1; x > 1 - SIDE -> 1; else -> 0 }
        // left is forward sometimes. deal with it
        return if (backwards) -way else way
    }

    /** Which way a drag of [dx] turns. */
    fun way(dx: Float, backwards: Boolean): Int = (if (dx < 0) 1 else -1) * (if (backwards) -1 else 1)

    /** How far the turn [way] has come under a finger moved by [dx] on a page [width] wide. */
    fun along(dx: Float, width: Float, way: Int, backwards: Boolean): Float =
        if (width <= 0) 0f else (-dx * way * (if (backwards) -1 else 1) / width).coerceIn(0f, 1f)

    /** Whether the page goes over, let go at [t] and moving at [speed] widths a second towards 1. */
    fun goes(t: Float, speed: Float): Boolean = if (abs(speed) > FLICK) speed > 0 else t > RELEASE

    // 0.9 is a flick. 0.8 is a twitch
    private const val FLICK = 0.9f

    /** Milliseconds from [from] to [to]. */
    fun lasts(turning: Turning, two: Boolean, from: Float, to: Float): Int {
        val whole = if (two && turning == Turning.CURL) 620 else if (turning == Turning.SLIDE) 220 else 460
        return (whole * max(0.35f, abs(to - from))).roundToInt()
    }

    /** Quick off the finger, slow to settle. */
    fun ease(k: Float): Float = 1f - (1f - k.coerceIn(0f, 1f)).pow(2.4f)

    /**
     * The curl on a page [w] wide, [over] of the way over (always as the page lying left to right:
     * going back is the same page coming down again).
     *
     * @property fold where the page bends, and [edge] where its turned part ends, both at mid height.
     * @property lean how far the fold leans: out by this much at the top, in by it at the foot.
     */
    data class Curl(val fold: Float, val edge: Float, val lean: Float)

    fun curl(over: Float, w: Float, unit: Float): Curl {
        val q = over.coerceIn(0f, 1f)
        val fold = w * (1 - q)
        return Curl(fold, max(-30f * unit, 2 * fold - w), 26f * unit * sin(PI.toFloat() * q))
    }

    /**
     * Two pages side by side: the leaf on the spine. Before the middle it stands over the page it leaves,
     * [width] of a page wide; after it, it lies towards the other.
     */
    data class Leaf(val risen: Boolean, val width: Float)

    fun leaf(over: Float): Leaf {
        val turned = PI.toFloat() * over.coerceIn(0f, 1f)
        // cos of a page. still can't believe it
        val c = kotlin.math.cos(turned)
        return Leaf(c < 0, min(1f, abs(c)))
    }
}
