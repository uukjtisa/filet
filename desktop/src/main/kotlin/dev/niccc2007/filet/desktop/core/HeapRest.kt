package dev.niccc2007.filet.desktop.core

/**
 * Gives back the memory a busy hour took, once the tool is at rest.
 *
 * Bug identified here: the heap grows while files move and Java hands it back only in a full
 * collection, which a tool with nothing to do never comes to. After a day with a few copies the
 * process held 111 MB of heap with 15 MB in use, for good, which presented as memory that only ever
 * grew. Measured on it: 209 MB before collecting, 125 MB after.
 *
 * One collection is about a tenth of a second here, and is made only when it returns something and
 * nobody waits for anything. `-XX:-ShrinkHeapInSteps` (the build file) lets one do it; without that
 * Java gives the heap back over four.
 */
internal object HeapRest {
    /** Whether a collection now is worth it. [quietMs] is how long nothing has moved, [sinceMs] how long since the last one. Pure. */
    fun worth(taken: Long, used: Long, quietMs: Long, sinceMs: Long): Boolean =
        taken - used >= WASTED && quietMs >= QUIET_MS && sinceMs >= SINCE_MS

    /** Looks once; true when it collected. */
    fun look(quietMs: Long, sinceMs: Long): Boolean {
        val r = Runtime.getRuntime()
        if (!worth(r.totalMemory(), r.totalMemory() - r.freeMemory(), quietMs, sinceMs)) return false
        System.gc()
        return true
    }

    const val LOOK_MS = 30_000L
    private const val WASTED = 32L * 1024 * 1024
    private const val QUIET_MS = 20_000L
    private const val SINCE_MS = 5 * 60_000L
}
