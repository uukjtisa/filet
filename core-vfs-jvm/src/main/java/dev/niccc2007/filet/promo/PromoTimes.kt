package dev.niccc2007.filet.promo

/** How a card was left. Only [NEVER] is for good. */
enum class Leave { LATER, NEVER }

/**
 * When the card for the maker's other apps comes, and what leaving it costs: the same on a phone and on a PC.
 */
object PromoTimes {
    const val DAY = 24L * 60 * 60 * 1000

    /** The first card waits this long after the app was first used with the card in it. */
    const val FIRST_AFTER = 3 * DAY

    /** Any way of leaving the card but "Don't show again" means this long until the next. */
    const val AGAIN_AFTER = 14 * DAY

    /** The screen must stay fit for the card this long, so it never lands on a thing still opening. */
    const val SETTLE_MS = 1_500L

    /**
     * Whether it is time, at [now], with the app first used with the card in it at [since] and the
     * earliest next time at [next] (0 when it was never left).
     */
    fun timeIsRight(now: Long, since: Long, next: Long, never: Boolean): Boolean {
        if (never || since <= 0L) return false
        return now >= maxOf(since + FIRST_AFTER, next)
    }

    /**
     * [next] as it can truly be at [now]: never further off than a full wait.
     *
     * A later time than that can only have been written while the clock was ahead of where it is
     * now, and left alone it would shut the card out until the clock caught up, which may be years.
     * Cut back once, it counts down from now like any other wait. The same goes for [since]: one in
     * the future restarts the three days rather than letting the first card come early or never.
     */
    fun repairedNext(next: Long, now: Long): Long = next.coerceAtMost(now + AGAIN_AFTER)

    fun repairedSince(since: Long, now: Long): Long = if (since > now) now else since

    /** The earliest next time after leaving at [now], or null when it never comes again. */
    fun nextAfter(how: Leave, now: Long): Long? = if (how == Leave.NEVER) null else now + AGAIN_AFTER

    /** The second button's words: the next page by name, and the first again from the last. */
    fun nextLabel(page: Int, names: List<String>): String {
        val to = PromoMotion.after(page, names.size)
        val name = names.getOrNull(to).orEmpty()
        return if (to == 0) "Back to $name" else "Next: $name"
    }
}
