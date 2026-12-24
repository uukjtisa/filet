package dev.niccc2007.filet.promo

/** How a card was left. Only [NEVER] is for good. */
enum class Leave { LATER, NEVER }

/** Where the app is while the card might come: each flag is something the card must not cover. */
data class Scene(
    val onHome: Boolean,
    val fileOpen: Boolean = false,
    val question: Boolean = false,
    val picking: Boolean = false,
    val locker: Boolean = false,
)

/**
 * When the card for the maker's other apps comes, which pages it has, and what leaving it costs.
 *
 * Decision: every part is a pure function of what was stored and what is on screen, because the
 * cost of a wrong answer here is a card over somebody's work, and that cannot be argued about
 * after the fact. The card is cheap to show again in two weeks and expensive to show at the
 * wrong moment, so each doubt below is settled towards not showing it.
 */
object PromoRule {
    const val DAY = 24L * 60 * 60 * 1000

    /** The first card waits this long after the app was first used with the card in it. */
    const val FIRST_AFTER = 3 * DAY

    /** Any way of leaving the card but "Don't show again" means this long until the next. */
    const val AGAIN_AFTER = 14 * DAY

    /** The screen must stay fit for the card this long, so it never lands on a thing still opening. */
    const val SETTLE_MS = 1_500L

    /**
     * The pages, in order: what this phone does not have and cannot already be seen to have.
     *
     * Peek is left out only once its See button was tapped, since a phone can't tell whether a PC
     * has it. FDNT is left out once this phone has met one; Trawl while it is installed.
     */
    fun pages(fdntMet: Boolean, trawlHere: Boolean, peekSeen: Boolean): List<Product> =
        Product.entries.filter {
            when (it) {
                Product.FDNT -> !fdntMet
                Product.TRAWL -> !trawlHere
                Product.PEEK -> !peekSeen
            }
        }

    /** The FDNT page is not shown to a phone that has saved a place on one, or has said or shown it has one. */
    fun fdntMet(savedPlace: Boolean, saidOnPc: Boolean, startedFromPc: Boolean): Boolean =
        savedPlace || saidOnPc || startedFromPc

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

    /** Whether the screen is somewhere the card may come: Home, with nothing else asking for the person. */
    fun placeIsRight(s: Scene): Boolean = s.onHome && !s.fileOpen && !s.question && !s.picking && !s.locker

    /** The earliest next time after leaving at [now], or null when it never comes again. */
    fun nextAfter(how: Leave, now: Long): Long? = if (how == Leave.NEVER) null else now + AGAIN_AFTER

    /** The second button's words: the next page by name, and the first again from the last. */
    fun nextLabel(page: Int, pages: List<Product>): String {
        val to = PromoMotion.after(page, pages.size)
        val name = pages.getOrNull(to)?.label.orEmpty()
        return if (to == 0) "Back to $name" else "Next: $name"
    }

    /** The pages as a number, so a card up across a rotation can be put back. */
    fun encode(pages: List<Product>): Int = pages.fold(0) { m, p -> m or (1 shl p.ordinal) }

    fun decode(mask: Int): List<Product> = Product.entries.filter { mask and (1 shl it.ordinal) != 0 }
}
