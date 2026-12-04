package dev.niccc2007.filet.playback

/**
 * What the queue's edits mean for the playlist it came from. Pure: every rule here is an
 * off-by-one waiting to happen, and Apply changes a list somebody built by hand.
 *
 * Songs are compared by id (a track's id is its path's string, as a playlist's paths print).
 *
 * Decision: the playlist is never changed by an edit to the queue on its own. A queue is often
 * bent for one evening (a song pulled forward, one swiped away for tonight), and a playlist that
 * followed every such edit would lose the order it was built in. Apply is the only way across,
 * and songs leave or join the playlist only when that is ticked in Apply's dialogue.
 */
object QueueEdit {

    /**
     * How the queue differs from [list]: songs taken out of it since it started, songs added to
     * it, and whether the order moved.
     *
     * Taken out is measured against [baseline], the queue as it started, never against the
     * playlist: a playlist entry whose file is gone never reached the queue, and counting it as
     * taken out would have Apply delete it from a list nobody touched. [keeps] says which added
     * songs a playlist may hold (a Locker file may not).
     */
    data class Plan(val takenOut: List<String>, val added: List<String>, val reordered: Boolean) {
        val any: Boolean get() = reordered || takenOut.isNotEmpty() || added.isNotEmpty()

        /** Apply asks only when a song would leave or join the playlist; an order alone is applied at once. */
        val asks: Boolean get() = takenOut.isNotEmpty() || added.isNotEmpty()
    }

    fun plan(list: List<String>, baseline: List<String>, queue: List<String>, keeps: (String) -> Boolean = { true }): Plan {
        val inQueue = queue.toSet()
        val inList = list.toSet()
        return Plan(
            takenOut = baseline.filter { it !in inQueue && it in inList }.distinct(),
            added = queue.filter { it !in inList && keeps(it) }.distinct(),
            reordered = applied(list, queue, takeOut = emptySet(), add = emptyList()) != list,
        )
    }

    /**
     * The playlist after Apply.
     *
     * The songs in both take the queue's order, in the places those songs held in the playlist,
     * so a song not in the queue (taken out but kept, or a missing file that never reached it)
     * stays where it was rather than falling to the end. The songs in [takeOut] go. Each song in
     * [add] goes in after the queue's song before it, or first.
     */
    fun applied(list: List<String>, queue: List<String>, takeOut: Set<String>, add: List<String>): List<String> {
        val inQueue = queue.toSet()
        val inList = list.toSet()
        val both = queue.filter { it in inList }.distinct().iterator()
        val reordered = list.map { if (it in inQueue && both.hasNext()) both.next() else it }
        val out = reordered.filterNot { it in takeOut }.toMutableList()
        val adding = add.toSet()
        queue.forEachIndexed { at, id ->
            if (id !in adding || id in out) return@forEachIndexed
            val before = queue.subList(0, at).lastOrNull { it in out }
            out.add(if (before == null) 0 else out.indexOf(before) + 1, id)
        }
        return out
    }

    /** Whether the queue's Apply and Save chips show: it differs from how it started, and was not put away like this. */
    fun offered(queue: List<String>, baseline: List<String>, dismissed: List<String>?): Boolean =
        queue.isNotEmpty() && queue != baseline && queue != dismissed

    /**
     * Where the playing song is after the song at [from] is moved to [to]. The song that plays
     * keeps playing; only its number changes.
     */
    fun indexAfterMove(index: Int, from: Int, to: Int): Int = when {
        from == to -> index
        index == from -> to
        from < index && to >= index -> index - 1
        from > index && to <= index -> index + 1
        else -> index
    }
}
