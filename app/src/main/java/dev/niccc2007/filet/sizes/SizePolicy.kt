package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.Sizing

/**
 * What the size engine may do on each kind of backend, decided in one exhaustive `when`, so a new
 * [Sizing] does not compile until somebody has said what it allows. Section 2.8 of the plan.
 */
data class SizePolicy(
    /** The classes of work measured without being asked by hand. */
    val unasked: Set<SizeClass>,
    /** At most this many folders read at once on this backend. */
    val workers: Int,
    /** Whether records are checked against the folder's time when shown again. */
    val checked: Boolean,
    /** Whether records may be written to the database on disk. */
    val persisted: Boolean,
) {
    companion object {
        private val ALL = SizeClass.entries.toSet()

        /** Measured for nothing and kept nowhere: a device folder outside the volumes ([SizeWiring.outsideVolumes]). */
        val NEVER = SizePolicy(emptySet(), workers = 1, checked = false, persisted = false)

        fun of(sizing: Sizing): SizePolicy = when (sizing) {
            Sizing.LOCAL -> SizePolicy(ALL, workers = 2, checked = true, persisted = true)
            Sizing.TREE -> SizePolicy(setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE), workers = 1, checked = true, persisted = true)
            // The archive's whole listing is already in memory: nothing to pace and nothing to keep.
            Sizing.CONTAINER -> SizePolicy(setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE), workers = 1, checked = false, persisted = false)
            // A round trip per folder and somebody's data: only a measure started by hand.
            Sizing.REMOTE -> SizePolicy(setOf(SizeClass.EXPLICIT), workers = 1, checked = false, persisted = true)
            // A Locker name must not reach a plain database, and root's tree is not this app's to sweep.
            Sizing.PRIVATE -> SizePolicy(setOf(SizeClass.EXPLICIT, SizeClass.VISIBLE), workers = 1, checked = true, persisted = false)
        }
    }
}
