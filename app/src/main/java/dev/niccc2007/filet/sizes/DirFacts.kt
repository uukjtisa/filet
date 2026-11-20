package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.types.FileTypes

/**
 * What one listing of one folder says about its direct contents, and nothing deeper.
 *
 * The unit of work of the size engine is this, never a tree walk: a folder's total is arithmetic
 * over the facts of every folder beneath it, each read once and replaced alone when it changes.
 * See `docs/design/specs/filet-folder-sizes-plan.md`, section 2.2.
 *
 * Extensions are kept as written (lower-cased), not as kinds: the type table in `FileTypes`
 * decides what a kind is when the figures are read, so it stays the only place that does.
 */
data class DirFacts(
    /** Bytes in the folder's direct files. */
    val bytes: Long,
    /** Direct files, counted once per name. */
    val files: Int,
    /** Direct folders. */
    val folders: Int,
    /** Direct files that reported no size, which make every total above them a floor. */
    val unsized: Int = 0,
    /** Bytes and count per extension, the [EXT_CAP] largest by bytes and the rest under [OTHER]. */
    val exts: Map<String, ExtTally> = emptyMap(),
    /** Every direct file of [LARGE] bytes or more, largest first. */
    val large: List<LargeFile> = emptyList(),
    /** The folder's own modified time and inode when it was listed, to check it later by. */
    val mtime: Long = 0,
    val inode: Long = 0,
) {
    companion object {
        val EMPTY = DirFacts(0, 0, 0)

        /** Per-extension rows kept per folder; the rest are summed under [OTHER]. */
        const val EXT_CAP = 24

        /** The bucket for extensions past [EXT_CAP], and for files with none. */
        const val OTHER = ""

        /** The smallest file the large-file table keeps: 1 MiB. */
        const val LARGE = 1L shl 20

        /**
         * The facts of one listing.
         *
         * A file seen twice under one inode, size and time is a hard link and counted once,
         * which is all de-duplication can honestly do per folder; links across folders exist
         * only under root, since shared storage cannot hold them.
         */
        fun of(entries: List<Entry>, mtime: Long = 0, inode: Long = 0): DirFacts {
            var bytes = 0L
            var files = 0
            var folders = 0
            var unsized = 0
            val exts = HashMap<String, ExtTally>()
            val large = ArrayList<LargeFile>()
            val links = HashSet<Triple<Long, Long, Long>>()
            for (e in entries) {
                if (e.isDir) {
                    folders++
                    continue
                }
                if (e.inode != 0L && !links.add(Triple(e.inode, e.size, e.mtime))) continue
                files++
                val ext = FileTypes.extensionOf(e.name)
                if (e.size < 0) {
                    unsized++
                    exts.merge(ext, ExtTally(0, 1), ExtTally::plus)
                    continue
                }
                bytes += e.size
                exts.merge(ext, ExtTally(e.size, 1), ExtTally::plus)
                if (e.size >= LARGE) large += LargeFile(e.name, e.size, ext)
            }
            large.sortWith(compareByDescending<LargeFile> { it.bytes }.thenBy { it.name })
            return DirFacts(bytes, files, folders, unsized, capped(exts), large, mtime, inode)
        }

        /** The [EXT_CAP] largest extensions by bytes, ties by count then name, the rest folded. */
        fun capped(exts: Map<String, ExtTally>): Map<String, ExtTally> {
            if (exts.size <= EXT_CAP && OTHER !in exts) return exts
            val named = exts.filterKeys { it != OTHER }.entries
                .sortedWith(compareByDescending<Map.Entry<String, ExtTally>> { it.value.bytes }.thenByDescending { it.value.count }.thenBy { it.key })
            val keep = if (named.size > EXT_CAP) named.take(EXT_CAP - 1) else named
            val rest = named.drop(keep.size).fold(exts[OTHER] ?: ExtTally.ZERO) { acc, e -> acc + e.value }
            val out = LinkedHashMap<String, ExtTally>()
            for (e in keep) out[e.key] = e.value
            if (rest.count > 0) out[OTHER] = rest
            return out
        }
    }

    /** One row of a listing, as the engine needs it. [size] is -1 when the backend gave none. */
    data class Entry(
        val name: String,
        val isDir: Boolean,
        val size: Long,
        val mtime: Long = 0,
        val inode: Long = 0,
    )
}

data class ExtTally(val bytes: Long, val count: Int) {
    operator fun plus(o: ExtTally) = ExtTally(bytes + o.bytes, count + o.count)
    operator fun minus(o: ExtTally) = ExtTally(bytes - o.bytes, count - o.count)

    companion object {
        val ZERO = ExtTally(0, 0)
    }
}

data class LargeFile(val name: String, val bytes: Long, val ext: String)
