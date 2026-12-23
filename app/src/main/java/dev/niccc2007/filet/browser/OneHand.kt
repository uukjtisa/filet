package dev.niccc2007.filet.browser

/**
 * One-handed mode: what it does, decided in one place.
 *
 * The mode moves the app's bars under the listing and starts every list page low, inside a band
 * that holds the page's own header at its foot. Four choices sit under it in Settings, drawn only
 * while it is on: what fills the space above lists ([ReachSpace]), which rows stay at the bottom
 * ([ReachBottom]), whether the bars slide away while a list scrolls, and whether it applies to a
 * phone held sideways. Everything that reads the mode reads it from here, so a page, a bar and the
 * drawer cannot disagree about whether it is on.
 *
 * Decision: the band holds a header, not nothing. The mode used to leave half the viewport empty
 * above a folder and nothing above any other page, so a folder started low and Bookmarks, New
 * files and the rest started at the top, out of reach. The band is now every list page's, and
 * what sits at its foot (the page's title, its details and its actions) is the first thing a thumb
 * reaches. Its height stays [ThumbReach]'s half, so the first row is as low as a folder's was.
 */
enum class ReachSpace(val label: String) {
    /** Half the viewport, the page's header at its foot; the rows start as low as they did. */
    HEADER("Header"),

    /** The same header at its own height, with no band above it; the rows start higher. */
    COMPACT("Compact"),

    /** Nothing above the list until a pull at its top brings the list down within reach. */
    PULL("Pull down");

    companion object {
        val DEFAULT = HEADER

        /** A stored name, or [DEFAULT] for nothing stored or a name that no longer exists. */
        fun of(stored: String?): ReachSpace = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}

/** Which of the app's rows stand under the listing in one-handed mode. */
enum class ReachBottom(val label: String) {
    /**
     * The tab strip goes: the open tabs are a count in the path bar, and the count slides the strip
     * itself in above the path bar until a tab is picked.
     */
    TABS_IN_PATH("Tabs in path bar"),

    /** As [TABS_IN_PATH], and the pane header folds into the top bar, its search a button there. */
    ONE_BAR("One bar"),

    /** Pane header, top bar and tab strip, all three, as the mode first drew them. */
    FOUR_ROWS("Four rows");

    companion object {
        val DEFAULT = TABS_IN_PATH

        fun of(stored: String?): ReachBottom = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}

/** Whether a pane kind starts low in one-handed mode. */
enum class ThumbBand {
    /** Its list starts under the band, like a folder's. */
    BAND,

    /** It has no list to bring down: the camera's viewfinder fills it. */
    NONE,
}

/**
 * Every pane kind's answer, exhaustive on purpose: a new kind does not compile until it says
 * whether it starts low. The mode once covered folders alone because nothing asked the other
 * twenty-one kinds.
 */
fun thumbPlan(kind: PaneKind): ThumbBand = when (kind) {
    PaneKind.FOLDER,
    PaneKind.HOME,
    PaneKind.ABOUT,
    PaneKind.BOOKMARKS,
    PaneKind.RECENT,
    PaneKind.SETTINGS,
    PaneKind.ACTIVITY,
    PaneKind.SCRIPTS,
    PaneKind.NEARBY,
    PaneKind.REMOTES,
    PaneKind.SHORTCUTS,
    PaneKind.HISTORY,
    PaneKind.PORTAL,
    PaneKind.MUSIC,
    PaneKind.STAGES,
    PaneKind.BIN,
    PaneKind.APPS,
    PaneKind.RESUME,
    PaneKind.CATEGORY,
    PaneKind.QR_MAKER,
    PaneKind.NETCHECK,
    PaneKind.TOOLS,
    -> ThumbBand.BAND

    // A viewfinder, not a list: there is nothing in it to bring within reach.
    PaneKind.SCAN -> ThumbBand.NONE
}

object OneHand {

    /**
     * Whether the mode applies now. Sideways a phone or a tablet is held in two hands and has its
     * own bar places (`LandscapeBar`), so the mode steps aside there unless "Sideways too" is on:
     * with the bars at the bottom of a landscape phone the list was about 250 dp tall. [sideways]
     * is `LandscapeBar.sideways`'s question, the window wider than tall, whatever the device.
     */
    fun on(mode: Boolean, sideways: Boolean, sidewaysToo: Boolean): Boolean = mode && (!sideways || sidewaysToo)

    /** What the bottom stack draws, from the mode and the chosen [ReachBottom]. */
    data class Stack(
        /** The tab strip as a row of its own, always. */
        val strip: Boolean,
        /** The open tabs as a count in the path bar, which slides the strip in. */
        val tabCount: Boolean,
        /** The menu button in the top bar, since the strip that carries it is gone. */
        val menuInBar: Boolean,
        /** Refresh in the top bar. It is in More and on both pulls whatever this says. */
        val refreshInBar: Boolean,
        /** Search in the top bar, for the pane header it replaces. */
        val searchInBar: Boolean,
    )

    fun stack(on: Boolean, bottom: ReachBottom): Stack = when {
        !on || bottom == ReachBottom.FOUR_ROWS -> Stack(strip = true, tabCount = false, menuInBar = false, refreshInBar = true, searchInBar = false)
        bottom == ReachBottom.TABS_IN_PATH -> Stack(strip = false, tabCount = true, menuInBar = true, refreshInBar = true, searchInBar = false)
        // One bar: Refresh leaves the bar to make room for Search.
        else -> Stack(strip = false, tabCount = true, menuInBar = true, refreshInBar = false, searchInBar = true)
    }

    /**
     * Whether a pane draws its own header row.
     *
     * One bar folds it into the top bar, but only while the top bar can say everything it does.
     * It comes back for what only it can show: the search field while searching, Home's edit row,
     * a split archive's Merge note, and two panes side by side, where each pane names its own
     * folder and carries its own focus dot.
     */
    fun paneHeaderShown(
        on: Boolean,
        bottom: ReachBottom,
        split: Boolean,
        searching: Boolean,
        homeEditing: Boolean,
        inArchive: Boolean,
    ): Boolean = !(on && bottom == ReachBottom.ONE_BAR) || split || searching || homeEditing || inArchive

    /**
     * The band's full height in dp, for a viewport [viewportDp] tall.
     *
     * [HEADER] is [ThumbReach]'s half, never less than the header it holds. [COMPACT] is the
     * header's own height. [PULL] is the half too: it is the height a pull opens it to, and the
     * band starts closed.
     */
    fun bandDp(on: Boolean, space: ReachSpace, viewportDp: Float, headerDp: Float): Float = when {
        !on -> 0f
        space == ReachSpace.COMPACT -> headerDp
        else -> maxOf(ThumbReach.gapDp(viewportDp, true), if (space == ReachSpace.HEADER) headerDp else 0f)
    }

    /**
     * Whether Filet's icon and name stand in the band's room above its header: when they are on,
     * the space is one that has room ([ReachSpace.COMPACT] is the header alone), and the room
     * holds them with [LOCKUP_MARGIN_DP] to spare. A short phone gets the empty room rather than a
     * mark squeezed against the header.
     */
    fun lockupFits(on: Boolean, space: ReachSpace, roomDp: Float, lockupDp: Float): Boolean =
        on && space != ReachSpace.COMPACT && roomDp >= lockupDp + LOCKUP_MARGIN_DP

    const val LOCKUP_MARGIN_DP = 16f

    /**
     * What a page's heading draws in its list item. There is no "nothing": see [headingShows].
     */
    enum class HeadingShows {
        /** The mode is off or the page has no band: the title, its controls and the seam. */
        WHOLE,

        /** The band has the title; the heading keeps its controls, under the band. */
        REST,

        /** The band has the title and there is nothing else: [HANDED_UP_HEADING_DP] of room. */
        ROOM,
    }

    /**
     * What a heading draws, from whether the band took its title ([banded], `bandTakesHeading`)
     * and whether it has anything besides the title ([rest]: actions, a button).
     *
     * Bug identified here (#79): a heading the band had taken with nothing else to draw returned
     * nothing, and its list item was 0 px tall. A lazy list counts a first item of no height as
     * already scrolled past, so at its top it reported index 1 and `canScrollBackward`; the up
     * chevron showed, and BackToTop's `Follow` read the list as away from its top and closed the
     * band, on arrival and again during a pull. The page came down a few pixels and sprang back.
     * Tools, Bookmarks and Network and root all led their lists with such a heading.
     */
    fun headingShows(banded: Boolean, rest: Boolean): HeadingShows = when {
        !banded -> HeadingShows.WHOLE
        rest -> HeadingShows.REST
        else -> HeadingShows.ROOM
    }

    /**
     * The room a heading keeps in its list in [HeadingShows.ROOM], in dp. Never 0 (see
     * [headingShows]). One dp of nothing is invisible and keeps a list's top a top; it is still a
     * whole pixel at the lowest density Android draws at.
     */
    const val HANDED_UP_HEADING_DP = 1f

    /** How open the band is on arriving somewhere: whole, except in [ReachSpace.PULL]. */
    fun bandOpensAtArrival(space: ReachSpace): Boolean = space != ReachSpace.PULL

    /**
     * Whether the band takes a pull at the top of the list. In [ReachSpace.PULL] the top pull
     * brings the list down instead of refreshing; refresh stays on the bottom pull, which is the
     * one a long listing is nearest anyway (see `EdgePull`).
     */
    fun topPullRefreshes(on: Boolean, space: ReachSpace): Boolean = !(on && space == ReachSpace.PULL)

    /**
     * The band's height after a scroll of [dy] px (positive: the finger moving down the screen)
     * that the band is offered.
     *
     * Before the list: a finger moving up closes the band before the list moves, so the rows
     * under it never scroll while the band still stands over them. After the list: only what the
     * list could not use, which is a pull at its top, opens it again. Returns the new height and
     * how much of [dy] the band used.
     */
    fun bandBefore(height: Float, dy: Float): Pair<Float, Float> {
        if (dy >= 0f || height <= 0f) return height to 0f
        // the header goes up but not off the screen
        val next = (height + dy).coerceAtLeast(0f)
        return next to (next - height)
    }

    fun bandAfter(height: Float, full: Float, dy: Float): Pair<Float, Float> {
        if (dy <= 0f || height >= full) return height to 0f
        val next = (height + dy).coerceAtMost(full)
        return next to (next - height)
    }

    /**
     * Where a band let go of mid-drag settles: by the fling when there is one (a flick down opens
     * it, up closes it), else to whichever end is nearer.
     */
    fun bandSettlesOpen(open: Float, velocity: Float, flingPx: Float = 600f): Boolean = when {
        velocity >= flingPx -> true
        velocity <= -flingPx -> false
        else -> open >= 0.5f
    }

    /**
     * Hiding the bars while a list scrolls: a scroll down the list hides them, a scroll back up
     * shows them, each only after [threshold] px of travel in one direction, so the small moves
     * of a reading thumb do not flicker them. [travel] carries the distance gone so far.
     */
    data class Hide(val hidden: Boolean = false, val travel: Float = 0f)

    // scroll down, bar leaves. scroll up, bar is back
    fun hideAfter(state: Hide, dy: Float, threshold: Float): Hide {
        if (dy == 0f) return state
        // The finger moving up the screen reads further down the list: toward hiding.
        val towardHide = dy < 0f
        if (towardHide == state.hidden) return state.copy(travel = 0f)
        val travel = if ((state.travel < 0f) == towardHide || state.travel == 0f) state.travel + dy else dy
        return if (kotlin.math.abs(travel) >= threshold) Hide(hidden = towardHide, travel = 0f) else Hide(state.hidden, travel)
    }

    /** The hide threshold, in dp of travel. */
    const val HIDE_AFTER_DP = 24f
}
