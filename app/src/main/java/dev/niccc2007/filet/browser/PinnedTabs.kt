package dev.niccc2007.filet.browser

/**
 * Pinned tabs: where a tab goes when it is pinned or unpinned, and where a dragged tab may land.
 *
 * Decision: pinned tabs sit together at the start of the strip, in the order they were pinned,
 * the way a browser keeps them. A drag moves a pinned tab only among the pinned ones and an
 * unpinned tab only among the rest. Letting either cross would make the order say something the
 * pin does not: a pinned tab among unpinned ones reads as unpinned, and the block would stop
 * being a place to look.
 *
 * Decision: a pinned tab is closed only on purpose, from its own hold menu. It has no close
 * button, Close all tabs keeps it, and Back with nothing left in it does not close it the way it
 * closes a page tab opened beside another. The point of the pin is that a stray tap cannot take
 * the tab away; a gesture that closes it by accident would undo exactly that.
 */
object PinnedTabs {

    /**
     * Where a tab moves when it is pinned or unpinned, given [others]: how many OTHER tabs are
     * pinned. Pinned, it joins the end of the pinned block; unpinned, it goes just after what is
     * left of it. Both are the same index, because a pinned tab moving out comes from inside the
     * block and an unpinned one moving in comes from after it.
     */
    fun placeOnPinChange(others: Int): Int = others.coerceAtLeast(0)

    /**
     * Where tab [from] lands when dropped at [to], with [pinned] tabs at the start of [count]:
     * clamped into its own block. Out-of-range input comes back as [from], a move of nothing.
     */
    fun clampMove(from: Int, to: Int, pinned: Int, count: Int): Int {
        if (from !in 0 until count || to !in 0 until count) return from
        val p = pinned.coerceIn(0, count)
        return if (from < p) to.coerceIn(0, p - 1) else to.coerceIn(p.coerceAtMost(count - 1), count - 1)
    }

    /** Which tabs Close all tabs keeps: the pinned ones, in their order. */
    fun <T> keptByCloseAll(tabs: List<T>, isPinned: (T) -> Boolean): List<T> = tabs.filter(isPinned)
}
