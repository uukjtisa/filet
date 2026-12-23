package dev.niccc2007.filet.bin

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A folder's bytes and files, for the bin's cap and its record. The size engine's figure when it
 * has one (no walk at all); otherwise one walk, stopped by [LIMIT] files so a delete question is
 * never held up by a tree of a million: past it the folder counts as what was read, a floor, which
 * is still enough to say it is bigger than a cap.
 */
object BinMeasure {
    // stop counting. it's a lot
    const val LIMIT = 200_000

    suspend fun of(vfs: Vfs, n: VNode, known: (VPath) -> Long?): Pair<Long, Int> {
        if (!n.isDir) return n.size.coerceAtLeast(0) to 1
        // Known: no walk. Its file count is unknown then (0), which the record says nothing about.
        known(n.path)?.let { return it to 0 }
        val stack = ArrayDeque<VPath>()
        stack.addLast(n.path)
        var bytes = 0L
        var files = 0
        while (stack.isNotEmpty() && files < LIMIT) {
            currentCoroutineContext().ensureActive()
            val d = stack.removeLast()
            // folder says no. next
            val kids = runCatching { vfs.list(d) }.getOrNull() ?: continue
            for (k in kids) {
                if (k.isDir) stack.addLast(k.path) else { bytes += k.size.coerceAtLeast(0); files++ }
            }
        }
        return bytes to files
    }
}
