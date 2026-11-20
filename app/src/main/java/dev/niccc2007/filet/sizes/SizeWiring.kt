package dev.niccc2007.filet.sizes

import android.content.Context
import dev.niccc2007.filet.vfs.Sizing
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.CoroutineScope

/**
 * The size engine as the app holds it: reading through [Vfs], records kept in `filet-sizes.db`
 * where the backend allows, and each backend's [SizePolicy] deciding what is measured unasked.
 */
object SizeWiring {

    class Wired(val engine: SizeEngine, val kept: KeptSizeStore)

    fun of(context: Context, vfs: Vfs, scope: CoroutineScope, pace: () -> SizePace): Wired {
        val policy = { p: VPath -> SizePolicy.of(sizingOf(vfs, p)) }
        val kept = KeptSizeStore(SizeDb.open(context), keeps = { policy(it).persisted })
        val engine = SizeEngine(
            store = kept,
            lister = { lister(vfs, it, policy(it).checked) },
            scope = scope,
            pace = pace,
            stat = { p -> if (policy(p).checked) statOf(vfs, p) else null },
            policy = policy,
            onTick = { kept.flush() },
        )
        return Wired(engine, kept)
    }

    /** An unknown scheme is treated as remote: never measured unasked, never kept. */
    fun sizingOf(vfs: Vfs, p: VPath): Sizing = runCatching { vfs.sizing(p) }.getOrDefault(Sizing.REMOTE)

    /**
     * One folder's listing, with its own time and inode when [withTimes], so it can be checked
     * with one stat next time instead of read again.
     */
    suspend fun lister(vfs: Vfs, path: VPath, withTimes: Boolean): SizeEngine.Listing = try {
        val kids = vfs.list(path)
        val self = if (withTimes) runCatching { vfs.stat(path) }.getOrNull() else null
        listingOf(kids, mtime = self?.mtime ?: 0, inode = self?.inode ?: 0)
    } catch (e: VfsException.NotFound) {
        SizeEngine.Listing.Gone
    }

    /**
     * A listing as the engine reads it. Shared by the engine's own reads and the listings the
     * pane offers, so the two cannot count a folder differently. A listing with no times of its
     * own (the pane's) is re-checked by a listing rather than a stat the next time it is due.
     */
    fun listingOf(kids: List<dev.niccc2007.filet.vfs.VNode>, mtime: Long = 0, inode: Long = 0): SizeEngine.Listing.Read =
        SizeEngine.Listing.Read(
            kids.map { DirFacts.Entry(it.name, it.isDir, if (it.isDir) 0 else it.size, it.mtime, it.inode) },
            mtime = mtime,
            inode = inode,
        )

    suspend fun statOf(vfs: Vfs, path: VPath): DirCheck.Stat? {
        val node = vfs.stat(path) ?: return null
        if (!node.isDir) return null
        return DirCheck.Stat(node.mtime, node.inode)
    }
}
