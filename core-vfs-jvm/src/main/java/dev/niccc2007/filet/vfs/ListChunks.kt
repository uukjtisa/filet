package dev.niccc2007.filet.vfs

/**
 * How a large listing is broken into pieces on its way out of the provider.
 *
 * The pane no longer draws the pieces as they come: it draws a listing once, whole (the app's
 * `FolderFreshness.rowsAfter`), because a row that arrives later sorts above one already on
 * screen, and a big folder's rows changed places at every piece until the last one landed. The
 * pieces stay for what they still buy: each is a short hop to the IO threads, so a listing
 * abandoned for the next folder stops at the next piece instead of statting thousands more, and
 * a caller that only counts or accumulates can do so as they come.
 *
 * Below [WHOLE] a listing is one piece. The first piece is small and the rest wide, a shape left
 * from when the first rows were drawn early; it costs nothing now that nothing draws them.
 */
object ListChunks {

    /** At or below this many entries, one piece. */
    const val WHOLE = 400

    /** Enough to fill any view step with room to scroll into. */
    const val FIRST = 120

    /** Everything after the first. */
    const val REST = 400

    /**
     * Chunk sizes for [total] entries, in order, summing to exactly [total].
     *
     * A single-element list means no streaming.
     */
    fun plan(total: Int): List<Int> {
        if (total <= 0) return emptyList()
        if (total <= WHOLE) return listOf(total)
        val out = ArrayList<Int>()
        out += FIRST
        var left = total - FIRST
        // keep handing it over until it's all gone
        while (left > 0) {
            out += minOf(REST, left)
            left -= minOf(REST, left)
        }
        return out
    }

    /** Whether [total] entries are worth streaming. */
    fun streams(total: Int): Boolean = plan(total).size > 1
}
