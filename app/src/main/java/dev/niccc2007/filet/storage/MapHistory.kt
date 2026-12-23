package dev.niccc2007.filet.storage

/**
 * The walks of a drive Filet has kept, for Disk map's Changes: each finished walk's folder totals,
 * the last [KEEP] per drive. Changes compares the map as it is now with one of these.
 *
 * Only a walk that finished is kept. A stopped walk's totals are floors, and comparing against
 * floors would call every folder it never reached "grown".
 */
interface MapHistory {

    /** One kept walk. [at] is when it finished, epoch millis. */
    data class Kept(val id: Long, val root: String, val at: Long)

    /** Keeps a finished walk of [root] and drops the oldest past [KEEP]. */
    fun save(root: String, at: Long, totals: Map<String, Long>): Kept

    /** The kept walks of [root], newest first. */
    fun kept(root: String): List<Kept>

    /** The totals one kept walk recorded for [paths] (folders); a path it never saw is absent. */
    fun totals(id: Long, paths: Collection<String>): Map<String, Long>

    /** Every kept walk of [root] goes, as when a Locker locks. */
    fun forget(root: String)

    companion object {
        /** How many walks of each drive are kept. */
        const val KEEP = 5
    }
}

/** A Locker's history, and the reference for [MapDb]'s: in memory only. */
class MemoryMapHistory(private val clockIds: () -> Long = { System.nanoTime() }) : MapHistory {
    private val walks = LinkedHashMap<Long, Pair<MapHistory.Kept, Map<String, Long>>>()

    @Synchronized override fun save(root: String, at: Long, totals: Map<String, Long>): MapHistory.Kept {
        val k = MapHistory.Kept(clockIds(), root, at)
        walks[k.id] = k to totals.mapKeys { SizeMap.norm(it.key) }
        // keep the last few walks. forget the rest
        kept(root).drop(MapHistory.KEEP).forEach { walks.remove(it.id) }
        return k
    }

    @Synchronized override fun kept(root: String): List<MapHistory.Kept> =
        walks.values.map { it.first }.filter { it.root == root }.sortedByDescending { it.at }

    @Synchronized override fun totals(id: Long, paths: Collection<String>): Map<String, Long> {
        val t = walks[id]?.second ?: return emptyMap()
        return paths.mapNotNull { p -> t[SizeMap.norm(p)]?.let { p to it } }.toMap()
    }

    @Synchronized override fun forget(root: String) {
        walks.values.filter { it.first.root == root }.map { it.first.id }.forEach { walks.remove(it) }
    }
}

/**
 * What changed under a folder since a kept walk: the rule the Changes chip draws by. Pure, so
 * the order and the words are a test.
 */
object MapChanges {

    /** One row's change. [was] is null for an item the kept walk never saw: new since then. */
    data class Change(val path: String, val now: Long, val was: Long?) {
        // bigger than last time. it's always bigger
        val delta: Long get() = now - (was ?: 0L)
        val isNew: Boolean get() = was == null
    }

    /**
     * Each of [now] (row path to bytes now) against [was] (what the kept walk recorded for the
     * same paths), largest change first by size of the change, growth and shrinkage alike, then
     * by name. A row whose size did not move sorts last.
     */
    fun of(now: Map<String, Long>, was: Map<String, Long>): List<Change> =
        now.map { (p, b) -> Change(p, b, was[p]) }
            .sortedWith(compareByDescending<Change> { kotlin.math.abs(it.delta) }.thenBy { it.path })

    /** The right column: "+1.2 GB", "−300 MB", "same", or "new". [size] prints bytes. */
    fun label(c: Change, size: (Long) -> String): String = when {
        c.isNew -> "new"
        c.delta == 0L -> "same"
        c.delta > 0L -> "+" + size(c.delta)
        else -> "−" + size(-c.delta)
    }
}
