package dev.niccc2007.filet.browser

/**
 * Whether a double tap in a folder landed on nothing, which takes the folder up one.
 *
 * Decided from where the rows are, not from whether a row answered the tap. A row's own double
 * tap is a different gesture - the menu, or whatever the tap set gives it - and a row that lets a
 * tap through for any reason must still never send the folder up. So "empty" is a fact about the
 * list's layout: the tap is above the first row, below the last, or in a gap between them.
 *
 * Only the vertical position is read. A row is the width of the list, and a grid's tiles are
 * laid out in rows, so a tap beside the last tile of a short final row counts as on a row: that
 * strip is narrow, and treating it as a row means a tap aimed at a tile and landing just past it
 * never leaves the folder.
 */
object EmptyTap {
    /**
     * @param y where the tap landed, from the top of the list as drawn.
     * @param rows each visible row's top and bottom, on the same scale.
     */
    fun empty(y: Float, rows: List<LongRange>): Boolean = rows.none { y >= it.first && y < it.last }

    /**
     * A visible item's span from where the lazy list reports it: [offset] from the start of its
     * content, which a top padding pushes down by [viewportStart] (zero or negative).
     */
    fun span(offset: Int, size: Int, viewportStart: Int): LongRange {
        val top = (offset - viewportStart).toLong()
        return top..(top + size)
    }
}
