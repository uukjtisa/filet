package dev.niccc2007.filet.storage

import kotlin.math.abs
import kotlin.math.min

/**
 * Where Disk map's pull-down goes: its three stops (folded, half, full view) and what a drag and a
 * release do. Pure, in dp and dp per millisecond, the finger's downward direction positive.
 *
 * Decision: the drawer follows the finger and stays where it is let go, except near the bottom,
 * where it catches on full view and holds. Bug identified here: with free resizing alone, a pull all
 * the way down ended exactly at full height, counted as no move, and never became full view; and the
 * grip could be dragged past the point where full view begins. Full view is a state, not a height.
 */
object DrawerStops {
    /** At or under this height the drawer is folded: the one-line named bar. */
    const val FOLDED_DP = 30f
    /** Past this share of full view's height, a drag catches on full view. */
    const val CATCH = 0.85f
    /** A caught drag lets go of full view only when pulled back under this share. */
    const val LET_GO = 0.78f
    /** A release faster than this is a flick and travels on to the next stop. */
    const val FLICK_DP_PER_MS = 1.1f
    /** Let go under this height and the drawer folds: too short to be useful. */
    const val FOLD_UNDER_DP = 60f
    /** Let go this close to a stop and the drawer settles on it. */
    const val SETTLE_DP = 40f
    /** The half stop: no taller than this, so the list keeps the room it needs below. */
    const val HALF_MAX_DP = 250f

    // half open drawers are a lifestyle
    fun half(full: Float): Float = min(HALF_MAX_DP, full * 0.5f)

    /**
     * How far a finger on the grip has moved, in dp, from where it went down, both read on the
     * screen ([downRootPx], [nowRootPx]: root pixels).
     *
     * Bug identified here: the pull was measured in the grip's own coordinates, and the grip sits
     * under the boxes, so it moved with the height the pull set. Each frame the drawer's own growth
     * was taken off the finger's travel: the height chased about half the finger and shook between
     * frames, so a pull was jittery and barely moved. On the screen, the grip's movement drops out.
     */
    fun moved(downRootPx: Float, nowRootPx: Float, density: Float): Float = (nowRootPx - downRootPx) / density

    /**
     * How far full view's boxes stop short of their room while the selection bar stands at the foot,
     * in dp. The bar ([barFoot]: its height from the pane's foot with its gaps) covers what lies under
     * the boxes first: the docked basket ([reserve]), the grip row ([grip]) and the legend ([legend]).
     * Only what it needs beyond those is taken from the boxes, so none is under it.
     *
     * Bug identified here: only the basket was counted as coverable, and the bar's room was the lists'
     * inset, which adds 36 dp of breathing room under a last row. Picking took about 87 dp off full
     * view on a phone where the bar fits over the legend, the grip and the basket with room to spare.
     */
    fun squeeze(barFoot: Float, reserve: Float, grip: Float, legend: Float): Float =
        (barFoot - reserve - grip - legend).coerceAtLeast(0f)

    /** The height under the finger: where the drag started plus how far it moved, within 0 and [full]. */
    fun follow(start: Float, moved: Float, full: Float): Float = (start + moved).coerceIn(0f, full)

    /** Whether a drag at [height] holds full view, given whether it [was] holding it. */
    fun caught(was: Boolean, height: Float, full: Float): Boolean =
        if (was) height >= full * LET_GO else height >= full * CATCH

    /** The stop a release goes to: from [height], at [velocity], [caught] on full view or not. */
    fun release(height: Float, velocity: Float, full: Float, caught: Boolean): Float {
        if (caught) return full
        val stops = listOf(0f, half(full), full)
        // flicked it. go all the way
        if (abs(velocity) > FLICK_DP_PER_MS) {
            return if (velocity > 0) stops.firstOrNull { it > height + 8f } ?: full
            else stops.lastOrNull { it < height - 8f } ?: 0f
        }
        if (height < FOLD_UNDER_DP) return 0f
        return stops.firstOrNull { abs(it - height) <= SETTLE_DP } ?: height
    }

    /** How long a snap takes: quicker for short moves, never longer than 420 ms. */
    fun snapMillis(distance: Float): Int = min(420f, 200f + abs(distance) * 0.4f).toInt()

    /** The glide onto full view once a drag catches. */
    const val CATCH_MILLIS = 160
}
