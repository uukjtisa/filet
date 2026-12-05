package dev.niccc2007.filet.storage

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * One thing in Disk map's basket: what was dropped or added, with the figures the map had for it
 * at that moment (a folder's total is its walk's, not re-read).
 */
data class BasketItem(
    val path: VPath,
    val name: String,
    val bytes: Long,
    val isDir: Boolean,
    val kind: SizeKind,
    /** Files inside a folder; 1 for a file. */
    val files: Int,
    /** Why it is here when that is not obvious ("a copy of IMG_2041.jpg"), from the tool that added it. */
    val note: String? = null,
)

/**
 * Disk map's basket: things gathered from anywhere on the map, to be looked over and sent to the
 * bin (or deleted for good) together. One per drive's map, so it outlives a turn of the map off
 * and on, and two panes on one drive share it.
 *
 * Decision: nothing is counted twice. A folder added takes the place of anything already in the
 * basket from inside it, and an item from inside a folder already in the basket is not added:
 * the total is what deleting the basket frees. Bug this avoids: a folder and its biggest file
 * both in the basket claimed the file's bytes twice in "Frees X".
 */
class MapBasket {
    private val _items = MutableStateFlow<List<BasketItem>>(emptyList())

    /** Newest first. */
    val items: StateFlow<List<BasketItem>> = _items

    /** How many were taken in by the last [add], for its message. */
    fun add(adding: List<BasketItem>): Int {
        var taken = 0
        _items.update { now ->
            val (next, n) = merged(now, adding)
            taken = n
            next
        }
        return taken
    }

    fun remove(path: VPath) = _items.update { now -> now.filterNot { it.path == path } }

    /** Takes out whatever went away from the drive, and anything that was inside it. */
    fun gone(paths: Collection<VPath>) = _items.update { now ->
        now.filterNot { i -> paths.any { g -> g == i.path || g.contains(i.path) } }
    }

    fun clear() = _items.update { emptyList() }

    fun has(path: VPath): Boolean = _items.value.any { it.path == path || it.path.contains(path) }

    companion object {
        /** [now] with [adding] put in front, nothing counted twice. Pure. */
        fun merged(now: List<BasketItem>, adding: List<BasketItem>): Pair<List<BasketItem>, Int> {
            var out = now
            var taken = 0
            for (a in adding) {
                // Already in, or inside a folder already in: nothing to add.
                if (out.any { it.path == a.path || (it.isDir && it.path.contains(a.path)) }) continue
                // A folder takes the place of what was in the basket from inside it.
                if (a.isDir) out = out.filterNot { a.path.contains(it.path) }
                out = listOf(a) + out
                taken++
            }
            return out to taken
        }

        fun total(items: List<BasketItem>): Long = items.sumOf { it.bytes.coerceAtLeast(0) }
    }
}
