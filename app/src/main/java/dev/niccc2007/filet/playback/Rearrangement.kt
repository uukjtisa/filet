package dev.niccc2007.filet.playback

import dev.niccc2007.filet.browser.movedItem

/**
 * A playlist's Rearrange mode, as values: the order being made, the songs ticked to move
 * together, and every earlier order for Undo. Nothing is saved until Done; Cancel throws the
 * whole value away. Pure, so moving a group of ticked songs is tested rather than dragged.
 *
 * Songs are their ids (a path's string); a playlist holds each once.
 */
data class Rearrangement(
    val original: List<String>,
    val items: List<String> = original,
    val ticked: Set<String> = emptySet(),
    private val past: List<List<String>> = emptyList(),
) {
    val changed: Boolean get() = items != original
    val canUndo: Boolean get() = past.isNotEmpty()

    /**
     * How many songs were moved: the fewest that would have to be picked up to get from the
     * original to this order. Not the count of rows whose number changed: moving the last song
     * to the top renumbers every row but moves one song.
     */
    val moved: Int get() = items.size - longestKeptRun()

    /** The ticked songs, in the order they stand now. */
    val group: List<String> get() = items.filter { it in ticked }

    fun tick(id: String): Rearrangement = copy(ticked = if (id in ticked) ticked - id else ticked + id)
    fun untickAll(): Rearrangement = copy(ticked = emptySet())

    /** One song from [from] to [to], as a drag of one row ends. */
    fun move(from: Int, to: Int): Rearrangement = step(items.movedItem(from, to))

    /**
     * The songs in [ids] (in their present order) put down together at [slot], where [slot]
     * counts the songs that are not being moved: 0 is before the first of them, and anything at
     * or past their count is the end.
     */
    fun moveGroup(ids: Collection<String>, slot: Int): Rearrangement {
        val set = ids.toSet()
        val moving = items.filter { it in set }
        if (moving.isEmpty()) return this
        val rest = items.filterNot { it in set }
        // drop it in the gap
        val at = slot.coerceIn(0, rest.size)
        return step(rest.take(at) + moving + rest.drop(at))
    }

    fun tickedToTop(): Rearrangement = moveGroup(ticked, 0)
    fun tickedToBottom(): Rearrangement = moveGroup(ticked, Int.MAX_VALUE)

    fun reversed(): Rearrangement = step(items.reversed())

    /** A whole new order of the same songs, as a drag of several ends. Anything else is refused. */
    fun arranged(next: List<String>): Rearrangement =
        if (next.size == items.size && next.toSet() == items.toSet()) step(next) else this

    /**
     * Sorted once by [key], nulls last, ties kept in their present order. The list does not stay
     * sorted: a song added later still goes to the end.
     */
    fun <K : Comparable<K>> sortedBy(key: (String) -> K?): Rearrangement =
        step(items.sortedWith(compareBy<String, K?>(nullsLast<K>()) { key(it) }))

    fun undo(): Rearrangement = if (past.isEmpty()) this else copy(items = past.last(), past = past.dropLast(1))

    /** A change that is no change is not a step for Undo to take back. */
    private fun step(next: List<String>): Rearrangement = if (next == items) this else copy(items = next, past = past + listOf(items))

    companion object {
        /**
         * The rows while [lifted] carries [group] (which holds it, in list order): the others of
         * the group leave their places, so the one row that is moving stands for all of them.
         */
        fun <T> gathered(items: List<T>, group: List<T>, lifted: T): List<T> {
            val others = group.toSet() - setOf(lifted)
            return items.filterNot { it in others }
        }

        /** Put down: [group], in its order, where [lifted] stands in [rows]. */
        fun <T> spread(rows: List<T>, group: List<T>, lifted: T): List<T> =
            if (group.size <= 1) rows else rows.flatMap { if (it == lifted) group else listOf(it) }
    }

    private fun longestKeptRun(): Int {
        // Longest increasing run of original positions, by patience sorting.
        val where = original.withIndex().associate { (i, id) -> id to i }
        val tails = ArrayList<Int>()
        for (id in items) {
            val p = where[id] ?: continue
            var lo = 0
            var hi = tails.size
            // find the slot fast. fingers are impatient
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (tails[mid] < p) lo = mid + 1 else hi = mid
            }
            if (lo == tails.size) tails.add(p) else tails[lo] = p
        }
        return tails.size
    }
}

/** Sort by's choices in Rearrange mode. Each sorts once; the playlist does not stay sorted. */
enum class SongSort(val label: String, val detail: String) {
    TITLE("Title", "A to Z"),
    ARTIST("Artist", "A to Z"),
    ALBUM("Album", "A to Z"),
    LENGTH("Length", "shortest first"),
    ADDED("Date added", "newest first"),
}
