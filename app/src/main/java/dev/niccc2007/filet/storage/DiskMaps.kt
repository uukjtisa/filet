package dev.niccc2007.filet.storage

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.types.FileTypes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The disk maps that exist right now, one per drive. Two panes on one drive share a walk, and a
 * drive walked once is not walked again when Disk map is turned off and on.
 */
class DiskMaps(
    private val vfs: Vfs,
    private val scope: CoroutineScope,
    /** Where each drive's files and kept walks live. Memory alone when null: the tests. */
    private val db: (() -> MapDb?)? = null,
) {

    /** A Locker's kept walks: in memory, and dropped at its lock with the map. */
    private val memoryHistory = MemoryMapHistory()

    private fun filesFor(root: VPath): MapFiles =
        if (LockerPaths.isPrivate(root)) MemoryMapFiles() else db?.invoke()?.files(root.toString()) ?: MemoryMapFiles()

    private fun historyFor(root: VPath): MapHistory =
        if (LockerPaths.isPrivate(root)) memoryHistory else db?.invoke() ?: memoryHistory

    private val maps = HashMap<String, DiskMap>()

    /** The map for the drive at [root], walking it if it has never been walked. */
    fun of(root: VPath): DiskMap = synchronized(maps) {
        maps.getOrPut(root.toString()) { DiskMap(root, vfs, scope, { filesFor(root) }, { historyFor(root) }).also { it.walk() } }
    }

    /** When [root] was last read whole, from its kept walks, or null if never; does not start a map. Not on the main thread. */
    fun lastMapped(root: VPath): Long? = runCatching { historyFor(root).kept(root.toString()).maxOfOrNull { it.at } }.getOrNull()

    /** The map already made for [root], without starting one. */
    fun existing(root: VPath): DiskMap? = synchronized(maps) { maps[root.toString()] }

    /**
     * Stops and drops the map of [root]: at a Locker's lock, whose map holds the names and sizes
     * of its files, which must not outlive the lock. Walked again from scratch at the next open.
     */
    fun forget(root: VPath) {
        // nobody mapped this. bye
        val gone = synchronized(maps) { maps.remove(root.toString()) } ?: return
        gone.stop()
        gone.read { it.clear() }
        // A Locker's keepers are memory, so this is quick on any thread.
        gone.files.begin()
        gone.history.forget(root.toString())
    }

    /**
     * [gone] were deleted or moved away: off every map that counted them, at once. A folder takes
     * everything inside it; a file comes off by its own size, which the list knew.
     */
    fun removed(gone: Collection<VNode>) {
        val all = synchronized(maps) { maps.values.toList() }
        for (m in all) m.removed(gone)
    }
}

/**
 * One drive's walk and what it found. The walk runs on its own and can be stopped; readers ask
 * through [read], which holds the same lock the walk holds around each folder, and redraw on
 * [revision].
 */
class DiskMap internal constructor(
    val root: VPath,
    private val vfs: Vfs,
    private val scope: CoroutineScope,
    filesOf: () -> MapFiles = { MemoryMapFiles() },
    historyOf: () -> MapHistory = { MemoryMapHistory() },
) {
    /**
     * Every file the walk saw, for the questions totals cannot answer (see [MapFiles]). Opened on
     * first use, which is the walk's own thread: a drive's keeper is a database. Read it off the
     * main thread.
     */
    val files: MapFiles by lazy(filesOf)

    /** This drive's kept walks, for Changes. Off the main thread, as [files]. */
    val history: MapHistory by lazy(historyOf)

    /** What has been gathered on this drive's map to delete together (MapBasket). */
    val basket = MapBasket()

    private val map = SizeMap(root.toString())
    private var job: Job? = null
    private var walker: StorageWalk? = null

    private val _revision = MutableStateFlow(0)

    /** Moves whenever the map changes, for anything drawn from it. */
    val revision: StateFlow<Int> = _revision

    private val _walking = MutableStateFlow(false)
    val walking: StateFlow<Boolean> = _walking

    /** Whether the last walk was stopped part way, so every figure is a floor until walked again. */
    @Volatile var stopped = false
        private set

    /** Folders that refused a listing, from the last walk. */
    val unreadable: Int get() = walker?.unreadable ?: 0

    /** Starts a walk from scratch, stopping one that is running. */
    fun walk() {
        job?.cancel()
        stopped = false
        synchronized(map) { map.clear() }
        val w = StorageWalk({ vfs.list(it) })
        walker = w
        _walking.value = true
        job = scope.launch(Dispatchers.IO) {
            try {
                val keep = files
                keep.begin()
                w.run(root, map, onFiles = keep::add) { _revision.update { it + 1 } }
                // Only a walk that finished is kept for Changes: a stopped one's totals are floors.
                if (!stopped) {
                    val totals = read { it.folderTotals() }
                    history.save(root.toString(), System.currentTimeMillis(), totals)
                }
            } finally {
                _walking.value = false
                _revision.update { it + 1 }
            }
        }
    }

    /** Stops the walk where it is. What it read stays, as floors. */
    fun stop() {
        if (job?.isActive == true) stopped = true
        job?.cancel()
    }

    /**
     * Reads the map under its lock. Short reads only: the walk waits while this runs, and so does
     * any other reader - keep it off the main thread.
     */
    fun <T> read(block: (SizeMap) -> T): T = synchronized(map) { block(map) }

    /**
     * The figures [folder] is drawn by, for the [rows] it lists, in one hold of the lock. The
     * paths are printed before the lock is taken, since that is most of the cost.
     */
    fun sizes(folder: VPath, rows: List<VNode>): DiskSizes {
        val dirs = rows.mapNotNull { r -> if (r.isDir) r.path to r.path.toString() else null }
        val here = folder.toString()
        return read { DiskSizes.read(it, folder, here, dirs, _walking.value) }
    }

    internal fun removed(gone: Collection<VNode>) {
        var changed = false
        read { m ->
            for (n in gone) {
                val p = n.path.toString()
                if (!p.startsWith(root.toString())) continue
                // you deleted it so the map deletes it
                if (n.isDir) m.remove(p) else m.removeFile(p, n.size.coerceAtLeast(0), SizeKind.of(FileTypes.kindOf(n.extension)))
                changed = true
            }
        }
        // Whatever went is out of the basket too: it can't be deleted again.
        if (changed) basket.gone(gone.map { it.path })
        // The file table is a database for a drive: off the caller's thread.
        if (changed) {
            val gone2 = gone.filter { it.path.toString().startsWith(root.toString()) }
            scope.launch(Dispatchers.IO) { for (n in gone2) files.remove(n.path.toString(), n.isDir) }
        }
        if (changed) _revision.update { it + 1 }
    }
}
