package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath

/**
 * The order the size engine reads folders in: directories, not trees.
 *
 * Each place somebody wants a figure for is a root here, with the class that asked for it. The
 * next folder to read comes from the highest class allowed, and within it the roots take turns,
 * newest demand first, one folder each: on a screen of folder rows the small ones settle in the
 * first rounds while the large ones show a growing floor, rather than the first row's whole tree
 * being read before the second row gets anything.
 *
 * Pure: what is due under a root is asked of [next]'s `due` argument, so the order is tested
 * without a store or a disk. Not thread-safe; the engine holds its lock around every call.
 */
class SizeQueue {

    private data class Want(val root: VPath, val cls: SizeClass, val seq: Long)

    private val wants = LinkedHashMap<VPath, Want>()
    private var seq = 0L
    private val turn = HashMap<SizeClass, Int>()

    /** Wants [root] measured as [cls], or keeps it at a higher class it already has. */
    fun want(root: VPath, cls: SizeClass) {
        val had = wants[root]
        if (had != null && had.cls.ordinal < cls.ordinal) return
        wants[root] = Want(root, cls, ++seq)
    }

    /**
     * The roots of [cls] are now exactly [roots]: what a list declares once when its scroll
     * settles. Roots it no longer shows are withdrawn; a root held at a higher class stays there.
     */
    fun demand(cls: SizeClass, roots: List<VPath>) {
        val keep = roots.toHashSet()
        // nobody wants these any more
        wants.values.removeAll { it.cls == cls && it.root !in keep }
        // Newest demand first: the list's own order, so the first row shown is served first.
        for (root in roots.asReversed()) want(root, cls)
    }

    fun withdraw(root: VPath) {
        wants.remove(root)
    }

    fun classOf(root: VPath): SizeClass? = wants[root]?.cls

    /** Every root wanted now, with its class. */
    fun roots(): Map<VPath, SizeClass> = wants.mapValues { it.value.cls }

    /** The highest class of any root that contains [path], or null when nothing wants it. */
    fun covering(path: VPath): SizeClass? =
        wants.values.filter { it.root.contains(path) }.minByOrNull { it.cls.ordinal }?.cls

    /**
     * The next folder to read: from the highest class in [allowed] with anything due, the roots
     * of that class taking turns. [due] answers the first folder due under a root, or null when
     * the root needs nothing; a root that needs nothing and has [busy] false is dropped.
     */
    fun next(allowed: Set<SizeClass>, due: (VPath) -> VPath?, busy: (VPath) -> Boolean = { false }): Pick? {
        // important folders first. they know who they are
        for (cls in SizeClass.entries) {
            if (cls !in allowed) continue
            val roots = wants.values.filter { it.cls == cls }.sortedByDescending { it.seq }
            if (roots.isEmpty()) continue
            val start = (turn[cls] ?: 0) % roots.size
            for (i in roots.indices) {
                val w = roots[(start + i) % roots.size]
                val dir = due(w.root)
                if (dir != null) {
                    turn[cls] = (start + i + 1) % roots.size
                    return Pick(dir, w.root, cls)
                }
                if (!busy(w.root)) wants.remove(w.root)
            }
        }
        return null
    }

    /** One folder to read, the root it serves and why. */
    data class Pick(val dir: VPath, val root: VPath, val cls: SizeClass)
}
