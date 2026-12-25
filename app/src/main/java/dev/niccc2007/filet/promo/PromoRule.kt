package dev.niccc2007.filet.promo

/** Where the app is while the card might come: each flag is something the card must not cover. */
data class Scene(
    val onHome: Boolean,
    val fileOpen: Boolean = false,
    val question: Boolean = false,
    val picking: Boolean = false,
    val locker: Boolean = false,
)

/**
 * Which pages the card for the maker's other apps has here, and where in the app it may come. When it comes
 * and what leaving it costs is [PromoTimes], which the PC tool's card reads too.
 *
 * Decision: every part is a pure function of what was stored and what is on screen, because the
 * cost of a wrong answer here is a card over somebody's work, and that cannot be argued about
 * after the fact. The card is cheap to show again in two weeks and expensive to show at the
 * wrong moment, so each doubt below is settled towards not showing it.
 */
object PromoRule {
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

    /** Whether the screen is somewhere the card may come: Home, with nothing else asking for the person. */
    fun placeIsRight(s: Scene): Boolean = s.onHome && !s.fileOpen && !s.question && !s.picking && !s.locker

    /** The second button's words on [page]. */
    fun nextLabel(page: Int, pages: List<Product>): String = PromoTimes.nextLabel(page, pages.map { it.label })

    /** The pages as a number, so a card up across a rotation can be put back. */
    fun encode(pages: List<Product>): Int = pages.fold(0) { m, p -> m or (1 shl p.ordinal) }

    fun decode(mask: Int): List<Product> = Product.entries.filter { mask and (1 shl it.ordinal) != 0 }
}
