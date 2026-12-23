package dev.niccc2007.filet.storage

import dev.niccc2007.filet.browser.sortedBy
import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/**
 * The order of a folder in Disk map, and the share each row is of it. Pure.
 *
 * The list's own sort, not one of Disk map's: the normal ordering with the sizes on it, and Size
 * in the sort menu is how to get largest first. Bug identified here: Disk map forced largest first
 * whatever the sort said, so the sort menu was overruled without a word. What Disk map adds is that Size means the
 * measured total for a folder, where the plain list has no figure for one and sorts it by name.
 */
object DiskOrder {

    /**
     * [rows] in [spec]'s order, a folder's size being [sizeOf] it. A row with no figure yet goes
     * after every row that has one, whichever way Size runs, so the top of the list never fills
     * in from below as unread folders arrive. Any other key is the plain list's sort, unchanged.
     */
    fun sorted(
        rows: List<VNode>,
        spec: SortSpec,
        sizeOf: (VNode) -> Long?,
        dirLike: (VNode) -> Boolean = VNode::isDir,
    ): List<VNode> {
        val folderKey = if (spec.foldersFirst) spec.folderKey else null
        if (spec.key != SortKey.SIZE && folderKey != SortKey.SIZE) return rows.sortedBy(spec, dirLike)
        // The figure stands in for the size the comparator reads, and an unknown one is pushed
        // to the end of whichever direction its group runs in.
        val back = HashMap<VPath, VNode>(rows.size * 2)
        val stood = rows.map { n ->
            back[n.path] = n
            val folderSide = dirLike(n) && folderKey != null
            val descending = if (folderSide) spec.folderDescending ?: spec.descending else spec.descending
            val b = sizeOf(n) ?: if (descending) Long.MIN_VALUE else Long.MAX_VALUE
            n.copy(size = b)
        }
        return stood.sortedBy(spec) { dirLike(back.getValue(it.path)) }.map { back.getValue(it.path) }
    }

    /**
     * [sorted] put back into the order of [previous] while the walk runs, so rows do not jump as
     * each folder's figure grows. Rows still here keep their places; rows new since then follow
     * in [sorted]'s order. The order settles once, when the walk ends and this is no longer asked.
     */
    fun held(sorted: List<VNode>, previous: List<VPath>): List<VNode> {
        if (previous.isEmpty()) return sorted
        val at = HashMap<VPath, Int>(previous.size * 2)
        previous.forEachIndexed { i, p -> at[p] = i }
        val kept = sorted.filter { it.path in at }.sortedBy { at.getValue(it.path) }
        return kept + sorted.filter { it.path !in at }
    }

    /** Whether [spec] orders anything by size, the one order a walk can move. */
    fun bySize(spec: SortSpec): Boolean =
        spec.key == SortKey.SIZE || (spec.foldersFirst && spec.folderKey == SortKey.SIZE)

    /** [bytes] as a share of [total], from 0 to 1. Zero when either is missing. */
    fun share(bytes: Long?, total: Long?): Float {
        if (bytes == null || total == null || total <= 0) return 0f
        return (bytes.toDouble() / total).toFloat().coerceIn(0f, 1f)
    }

    /**
     * The share in words: whole percents, and `<1%` for something that is there but rounds to
     * nothing - a 40 MB folder on a 128 GB drive printed as `0%` reads as empty.
     */
    fun percent(bytes: Long?, total: Long?): String {
        if (bytes == null || total == null || total <= 0) return ""
        if (bytes <= 0) return "0%"
        val p = bytes * 100.0 / total
        // less than one percent. it doesn't matter. it matters to them
        return if (p < 1) "<1%" else "${Math.round(p).coerceAtMost(100)}%"
    }
}
