package dev.niccc2007.filet.browser

/**
 * Swiping sideways to change the tab in the pane under your finger.
 *
 * ## What it switches, and why that was wrong the first time
 *
 * It was built first as "swipe to change which pane you are in", a gesture that belongs to a
 * two-pane layout showing only ONE pane at a time, where the other pane is somewhere to go.
 * Here both panes are visible at
 * once, so that gesture moved a focus ring between two things already in front of you and
 * changed nothing else - a gesture whose whole result is a highlight.
 *
 * The thing with somewhere to go is the TAB STRIP, and in a split each side is on its own
 * tab. So the swipe belongs to the pane it started in: that pane moves along the strip and
 * the other one is left exactly as it was.
 *
 * ## The conflict, which is the whole design problem
 *
 * Filet moves files by dragging them, and a one-finger horizontal swipe is therefore not free
 * the way it is in an app that does not. A gesture that sometimes eats a drag is worse than
 * no gesture at all, because the failure is silent: you drag a folder, nothing picks up, and
 * you cannot tell whether you were slow or the app was wrong.
 *
 * Two things keep them apart:
 *
 *  1. **A drag starts with a LONG PRESS**, and a press that has started one consumes the
 *     movement, which [owner] reads as the drag belonging to the row. [GRACE_MS] is the
 *     backstop behind that: a swipe has to have started moving within it.
 *  2. **It has to be mostly sideways.** [RATIO] of horizontal to vertical, or it is a scroll.
 *     A list being flicked up at a slight angle must never change tab.
 *
 * ## Distance OR flick, never distance AND speed
 *
 * The first version required both, and that is why it never fired once: a deliberate 70dp
 * push is slow by definition, so it failed the speed test, and a fast flick is short, so it
 * failed the distance test. Both halves of the gesture people actually make were rejected.
 *
 * It now commits on either: far enough at any speed, or a shorter flick that is quick. That
 * is what every pager on the platform does, and it is the only arrangement where the same
 * threshold does not have to describe two different hand movements.
 *
 * Pure, and tested, because every threshold here is wrong in a way you only find out about
 * with a file halfway into another folder.
 */
object PaneSwipe {

    /** How hard you have to swipe. */
    enum class Sensitivity(
        val id: String,
        val label: String,
        /** Far enough to commit on its own, however slowly it got there. */
        val distanceDp: Float,
        /** A flick: shorter than that, but it has to be quick. */
        val flickDp: Float,
        /** How quick, averaged over the movement rather than sampled at the end of it. */
        val speedDpPerSec: Float,
    ) {
        /** For a thumb that does not travel far. Fires on a short, unhurried push. */
        LIGHT("light", "Light", 52f, 22f, 280f),

        /** The default: about a third of a narrow pane, or a flick nobody makes by accident. */
        NORMAL("normal", "Normal", 84f, 38f, 560f),

        /** A long, deliberate push, for anyone who keeps catching it by mistake. */
        FIRM("firm", "Firm", 132f, 64f, 980f);

        companion object {
            fun of(id: String?): Sensitivity = entries.firstOrNull { it.id == id } ?: NORMAL
        }
    }

    /**
     * Should this gesture change tab?
     *
     * @param dx total horizontal travel in dp, signed.
     * @param dy total vertical travel in dp; the unsigned distance is what matters.
     * @param speedDpPerSec the AVERAGE horizontal speed over the movement.
     * @param sinceDownMs how long the finger had been down when it started moving.
     */
    fun fires(
        dx: Float,
        dy: Float,
        speedDpPerSec: Float,
        sinceDownMs: Long,
        sensitivity: Sensitivity,
    ): Boolean {
        // too slow. that wasn't a swipe
        if (sinceDownMs > GRACE_MS) return false
        val across = kotlin.math.abs(dx)
        if (across < kotlin.math.abs(dy) * RATIO) return false
        if (across >= sensitivity.distanceDp) return true
        return across >= sensitivity.flickDp &&
            kotlin.math.abs(speedDpPerSec) >= sensitivity.speedDpPerSec
    }

    /**
     * How far through the gesture this is, for the label that appears while you push.
     *
     * The label is the part that makes the gesture discoverable - a swipe nobody is told
     * about is a swipe nobody finds - so it starts showing at [HINT_AT] of the distance,
     * which is early enough to be a hint and late enough not to flash on every scroll.
     */
    fun progress(dx: Float, dy: Float, sensitivity: Sensitivity): Float {
        val across = kotlin.math.abs(dx)
        if (across < kotlin.math.abs(dy) * RATIO) return 0f
        val at = across / sensitivity.distanceDp
        if (at < HINT_AT) return 0f
        return at.coerceAtMost(1f)
    }

    /** Who a sideways drag belongs to. See [owner]. */
    enum class Owner { UNDECIDED, TABS, CHILD }

    /**
     * Decide, once, whether this drag is the tab swipe or belongs to something inside the pane.
     *
     * Bug identified here: the swipe watched every gesture on the Initial pass, ahead of every
     * child, and never asked whether one of them had taken it. So scrolling a chip row - the
     * Home categories, a sheet's grid, anything sideways - also counted as a swipe, and a long
     * enough scroll changed tab under the thing being scrolled. A list of exempt widgets was the
     * wrong fix, because every new sideways row would have to be remembered. The rule is
     * general: **the child gets the first claim**.
     *
     * The decision is made the moment the horizontal travel passes the platform's touch slop,
     * on the same event a horizontal scroller in the pane would use to start its own drag. The
     * scroller consumes that event in the Main pass, so by the Final pass the swipe can see it
     * was taken. Not consumed means nothing inside wanted it, and the swipe owns it for the rest
     * of the gesture.
     *
     * Decided once and never revisited. The vertical list underneath consumes as soon as a
     * swipe drifts more than a slop up or down, and re-reading consumption on every event would
     * let that drift take back a swipe that had already started. That is a slightly diagonal
     * thumb losing the gesture halfway.
     *
     * The vertical case is decided the same way: if the up-and-down travel passes the slop
     * before the sideways travel does, the drag started as a scroll and it never becomes a tab
     * swipe, however far sideways it ends up. [fires] also applies [RATIO] at lift, so a drag
     * has to be both decided as sideways at its start and mostly sideways overall.
     *
     * @param dx horizontal travel so far, in pixels.
     * @param dy vertical travel so far, in pixels.
     * @param slop the platform's touch slop, in pixels: the same threshold the children use.
     * @param consumed whether a child consumed the event this travel was read from.
     */
    fun owner(current: Owner, dx: Float, dy: Float, slop: Float, consumed: Boolean): Owner {
        if (current != Owner.UNDECIDED) return current
        val across = kotlin.math.abs(dx)
        val down = kotlin.math.abs(dy)
        return when {
            // A scroll started first. Even if it later swings sideways, it is not a tab swipe.
            down >= slop && down > across -> Owner.CHILD
            across < slop -> Owner.UNDECIDED
            consumed -> Owner.CHILD
            else -> Owner.TABS
        }
    }

    /** Which way a swipe goes: left moves on through the strip, right moves back. */
    fun stepFor(dx: Float): Int = if (dx < 0f) 1 else -1

    /**
     * The tab a swipe lands on, or null when there is none that way.
     *
     * It does NOT wrap. Wrapping means the last tab is one swipe from the first, so a stray
     * flick at the end of the strip throws you to the other end of it - and with two tabs,
     * every swipe in either direction does the same thing, which makes the gesture feel
     * broken rather than generous. Running out is information: it is why the hint says so.
     */
    fun nextTab(current: Int, step: Int, count: Int): Int? {
        // one tab. swipe where exactly
        if (count <= 1) return null
        val next = current + step
        return if (next in 0 until count) next else null
    }

    /**
     * Whether a swipe with no tab that way ([nextTab] null) opens a new Home tab there rather than
     * bouncing (#27): one pane, the setting on, and not inside a pick, whose tabs are its own
     * passing ones and are never saved. Any number of tabs: past the last one, or back past the
     * first. Pure, beside [nextTab], which it never changes.
     *
     * Bug identified here: it first fired only with exactly one tab in the strip, and pages
     * (Settings, Tools) open in tabs of their own, so a swipe past the end of a Home tab beside
     * Settings still said "No tab that way" and the feature never showed.
     */
    fun opensHome(count: Int, split: Boolean, picking: Boolean, on: Boolean): Boolean =
        on && count >= 1 && !split && !picking

    /** Where a swipe's new Home tab goes: before [current] for a swipe back, right after it otherwise. */
    fun homeAt(step: Int, current: Int): Int = if (step < 0) current.coerceAtLeast(0) else current + 1

    /**
     * How long after touching down a swipe can still begin.
     *
     * It was 220ms, under half the platform's 500ms long press, because the window was the only
     * thing keeping a swipe off a file being picked up - and a thumb that settled for a quarter
     * of a second before moving was simply ignored, which is much of why the gesture felt
     * unresponsive. Ownership does that job now: a press that has started a drag consumes the
     * movement, [owner] reads that as the child's, and the tabs never see it. So the window is
     * only a backstop, and can be the length of a hesitation rather than a reflex.
     */
    const val GRACE_MS = 350L

    /** How much more sideways than up-and-down it has to be. */
    const val RATIO = 1.8f

    /** Where the label starts to show, as a fraction of the distance needed. */
    const val HINT_AT = 0.45f
}
