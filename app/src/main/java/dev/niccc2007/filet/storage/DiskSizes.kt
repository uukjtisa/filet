package dev.niccc2007.filet.storage

import dev.niccc2007.filet.browser.FolderBytes
import dev.niccc2007.filet.browser.FolderTotal
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The figures one folder is drawn and ordered by in Disk map, copied out of the walk at one
 * moment. Immutable, so anything may read it on any thread without the walk's lock. Pure.
 *
 * Bug identified here: Disk map read the walk's map from the main thread - once per row to sort
 * the folder, once per row for each share bar and once more per row for each folder total - and
 * every one of those reads took the lock the walk holds while it adds a folder. Four times a
 * second, on every tick of the walk, the whole list was sorted, recomposed and asked again, and a
 * frame that met the walk inside a large folder waited for it to finish the folder. That was the
 * lag. The figures are now copied out once per tick, off the main thread, under one hold of the
 * lock, and everything drawn reads the copy.
 */
class DiskSizes(
    /** The folder these are the figures of. */
    val folder: VPath,
    /** [folder]'s own total, which every row's share is of. Null until the walk reaches it. */
    val total: Long?,
    /** Whether [total] is final. */
    val settledHere: Boolean,
    /** Files under [folder] read so far. */
    val filesHere: Int,
    /** Files read by the whole walk so far. */
    val filesRead: Int,
    /** Whether the walk was still running when these were read. */
    val walking: Boolean,
    private val bytes: Map<VPath, Long>,
    private val settled: Set<VPath>,
    /**
     * With a filter in force, the file rows' sizes as the filter counts them: a file that does not
     * match counts 0. Null without a filter, when a file row's size is its own.
     */
    private val fileBytes: Map<VPath, Long>? = null,
    /** With a filter in force, how many matching files each row holds (a file row: 1 or 0); null without one. */
    private val matches: Map<VPath, Int>? = null,
) {

    /** How many files in [node] the filter in force matches, or null with no filter (G2). */
    fun matchesOf(node: VNode): Int? = matches?.get(node.path)

    /** A folder row's total, or a file row's own size. Null for a folder the walk has not reached. */
    fun sizeOf(node: VNode): Long? = when {
        node.isDir -> bytes[node.path]
        fileBytes != null -> fileBytes[node.path] ?: 0L
        else -> node.size.takeIf { it >= 0 }
    }

    /** How much of [folder] the row takes, from 0 to 1. */
    fun share(node: VNode): Float = DiskOrder.share(sizeOf(node), total)

    fun percent(node: VNode): String = DiskOrder.percent(sizeOf(node), total)

    /**
     * A folder row's total as the file list draws it: a `+` until the walk has finished the
     * folder. A folder finished before a Stop is as final as any; only the rest are floors.
     */
    fun totalOf(path: VPath): FolderTotal {
        // haven't counted that one. can't lie about it
        val b = bytes[path] ?: return FolderTotal.Unknown
        return when {
            path in settled -> FolderTotal.Settled(b)
            walking -> FolderTotal.Confirming(b)
            else -> FolderTotal.AtLeast(b)
        }
    }

    companion object {
        /**
         * The figures of [folder]'s rows counting only the files [q] matches (G2): a folder's are
         * what matches inside it, a file's its size when it matches and 0 when it does not, and
         * the whole is their sum. Read from the map's file table, so it is final: nothing walks.
         */
        fun filtered(files: MapFiles, q: FileQuery, folder: VPath, rows: List<VNode>, filesRead: Int): DiskSizes {
            val under = folder.toString()
            val query = q.copy(under = under)
            val dirs = rows.filter { it.isDir }
            val counts = files.bytesIn(query, dirs.map { it.path.toString() })
            val bytes = HashMap<VPath, Long>(dirs.size * 2)
            val matched = HashMap<VPath, Int>(rows.size * 2)
            var total = 0L
            var n = 0
            for (d in dirs) {
                val c = counts[d.path.toString()] ?: FileCount(0, 0L)
                bytes[d.path] = c.bytes
                matched[d.path] = c.files
                // The total is of [folder]'s own rows; a tree's rows further in are already in them.
                if (d.path.parent == folder) { total += c.bytes; n += c.files }
            }
            val own = HashMap<VPath, Long>()
            for (f in rows) {
                if (f.isDir) continue
                // Its own folder: in a tree the rows come from every folder open in place.
                val mf = MapFile(f.path.parent?.toString() ?: under, f.name, f.size.coerceAtLeast(0L), f.mtime, SizeKind.of(dev.niccc2007.filet.vfs.types.FileTypes.kindOf(f.extension)))
                val match = query.matches(mf)
                own[f.path] = if (match) mf.bytes else 0L
                matched[f.path] = if (match) 1 else 0
                if (match && f.path.parent == folder) { total += mf.bytes; n++ }
            }
            return DiskSizes(folder, total, true, n, filesRead, false, bytes, bytes.keys, own, matched)
        }

        /**
         * The figures for [rows] of [folder] out of [map]. Only folder rows are looked up; a file
         * row's size is its own. Called with the walk's lock held, so it does nothing else.
         */
        fun read(map: SizeMap, folder: VPath, here: String, dirs: List<Pair<VPath, String>>, walking: Boolean): DiskSizes {
            val bytes = HashMap<VPath, Long>(dirs.size * 2)
            val settled = HashSet<VPath>()
            for ((path, key) in dirs) {
                val b = map.bytes(key) ?: continue
                bytes[path] = b
                if (map.settled(key)) settled += path
            }
            return DiskSizes(
                folder = folder,
                total = map.bytes(here),
                settledHere = map.settled(here),
                filesHere = map.files(here),
                filesRead = map.filesRead,
                walking = walking,
                bytes = bytes,
                settled = settled,
            )
        }
    }
}

/**
 * Disk map's folder totals as the file list reads them. One for as long as the map is on, and
 * each row follows its own figure through [watch] - so a tick of the walk redraws only the rows
 * whose figure moved.
 *
 * The fault this replaces was a new reader on every tick. The reader is a static composition
 * local, so swapping it recomposed everything beneath it four times a second, and each row's
 * figure started over from nothing to ask again.
 */
class DiskTotals(private val sizes: StateFlow<DiskSizes?>) : FolderBytes {

    override suspend fun of(path: VPath): FolderTotal = sizes.value?.totalOf(path) ?: FolderTotal.Unknown

    /** Never asks for a walk of its own: the drive's walk is already reading everything. */
    override fun measure(path: VPath) = Unit

    override fun watch(path: VPath): Flow<FolderTotal> =
        sizes.map { it?.totalOf(path) ?: FolderTotal.Unknown }.distinctUntilChanged()
}
