package dev.niccc2007.filet.portal

/**
 * The order a send's files are listed in its sheet.
 *
 * While it runs: the files on their way first, then the ones no host took, then the ones waiting,
 * then the ones up, each group in the send's own order. With sixteen going at once over a send of
 * a hundred, rows kept in the send's order put the moving ones further down the list as the send
 * went, and following them meant scrolling. Once it ends, the send's own order, which is the order
 * of the list a link opens.
 */
internal object PortalRows {
    fun order(count: Int, running: Boolean, going: Set<Int>, up: Set<Int>, failed: Set<Int>): List<Int> {
        val all = (0 until count).toList()
        if (!running) return all
        // A stable sort, so each group keeps the send's order.
        return all.sortedBy { i ->
            when (i) {
                in going -> 0
                in failed -> 1
                in up -> 3
                else -> 2
            }
        }
    }
}
