package dev.niccc2007.filet.storage

/**
 * Every file one walk of a drive saw: the folder it sits in, its name, bytes, last change and
 * kind. The [SizeMap] keeps totals and the largest files only, which answers "how big" but not
 * "which files": a filter by age, By type's extensions, the hints, duplicates and an export all
 * ask the second question, so the walk hands every folder's files here as well.
 *
 * Two keepers behind one surface. A drive's files go to a database ([MapDb]), because a phone
 * holds hundreds of thousands of them and the answers are queries. A Locker's go to
 * [MemoryMapFiles] and nowhere else: its names must not outlive the lock, so they are never
 * written to a plain file.
 */
interface MapFiles {

    /** A new walk starts: everything kept from the last one goes. */
    fun begin()

    /** The files directly inside [folder], as one walk step. */
    fun add(folder: String, files: List<MapFile>)

    /** [path] was deleted or moved away: the file, or a folder with everything inside it. */
    fun remove(path: String, isDir: Boolean)

    /** The files [q] matches, largest first. */
    fun files(q: FileQuery, limit: Int, offset: Int = 0): List<MapFile>

    /** How many files [q] matches, and their bytes. */
    fun count(q: FileQuery): FileCount

    /** The extensions among the files [q] matches, largest first. */
    fun extensions(q: FileQuery): List<ExtTally>

    /**
     * The bytes [q] matches inside each of [children] (folders directly under [FileQuery.under]),
     * and the bytes of the matching files that sit in [FileQuery.under] itself under the key "".
     * What a filtered map draws its rows and boxes from.
     */
    fun bytesIn(q: FileQuery, children: Collection<String>): Map<String, FileCount>

    /** Files of the same size, at least [min] bytes, under [FileQuery.under]: duplicate suspects. */
    fun sameSize(q: FileQuery, min: Long): List<List<MapFile>>
}

/** One file as the walk saw it. */
data class MapFile(val folder: String, val name: String, val bytes: Long, val mtime: Long, val kind: SizeKind) {
    val path: String get() = if (folder.endsWith("/")) folder + name else "$folder/$name"

    /** Lowercase, without the dot; empty for a name with none. See [extOf]. */
    val ext: String get() = extOf(name)

    companion object {
        /**
         * The extension as By type groups it: lowercase, after the last dot. A dot-file
         * (`.nomedia`) has none, and neither does a "name" longer than 10 letters after its dot,
         * which is a sentence rather than a type ("Report v2.final draft").
         */
        fun extOf(name: String): String {
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot == name.length - 1) return ""
            val e = name.substring(dot + 1)
            if (e.length > 10 || e.any { it == ' ' }) return ""
            return e.lowercase()
        }
    }
}

/**
 * Which files a question is about: those under [under] (the folder itself and everything below),
 * and of them only those changed before [changedBefore] (epoch millis), at least [atLeast] bytes,
 * of one of [kinds] and with extension [ext]. An empty or null part asks nothing.
 *
 * [only] names the files outright, by [MapFile.path], for a question the other parts cannot ask:
 * a hint's installers for apps already installed, or its thumbnail caches. Approximating those
 * with a kind ("every APK") would put files the hint did not mean under its name. [label] is what
 * the strip calls such a set; it narrows nothing itself.
 */
data class FileQuery(
    val under: String,
    val changedBefore: Long? = null,
    val atLeast: Long = 0,
    val kinds: Set<SizeKind> = emptySet(),
    val ext: String? = null,
    val only: Set<String>? = null,
    val label: String? = null,
) {
    /** Whether [f] is one of the files this asks about. The one rule both keepers apply. */
    fun matches(f: MapFile): Boolean {
        if (!inside(f.folder, under)) return false
        if (changedBefore != null && (f.mtime <= 0L || f.mtime >= changedBefore)) return false
        if (f.bytes < atLeast) return false
        if (kinds.isNotEmpty() && f.kind !in kinds) return false
        if (ext != null && f.ext != ext) return false
        if (only != null && f.path !in only) return false
        return true
    }

    /** True when the query narrows nothing beyond the folder. */
    val everything: Boolean get() = changedBefore == null && atLeast <= 0 && kinds.isEmpty() && ext == null && only == null

    companion object {
        /** Whether [folder] is [under] or below it. */
        fun inside(folder: String, under: String): Boolean {
            val u = SizeMap.norm(under)
            val f = SizeMap.norm(folder)
            if (f == u) return true
            val prefix = if (u.endsWith("/")) u else "$u/"
            return f.startsWith(prefix)
        }

        /**
         * The child of [under] that [folder] is in: its first path step below [under], or "" when
         * [folder] is [under] itself. Null when [folder] is not under it at all.
         */
        fun childOf(folder: String, under: String): String? {
            val u = SizeMap.norm(under)
            val f = SizeMap.norm(folder)
            if (f == u) return ""
            val prefix = if (u.endsWith("/")) u else "$u/"
            if (!f.startsWith(prefix)) return null
            val rest = f.substring(prefix.length)
            val cut = rest.indexOf('/')
            return prefix + if (cut < 0) rest else rest.substring(0, cut)
        }
    }
}

data class FileCount(val files: Int, val bytes: Long) {
    operator fun plus(o: FileCount) = FileCount(files + o.files, bytes + o.bytes)

    companion object {
        val NONE = FileCount(0, 0L)
    }
}

/** One extension's share: By type's second level. */
data class ExtTally(val ext: String, val kind: SizeKind, val files: Int, val bytes: Long)

/**
 * The files of one walk in memory. A Locker's map uses it (nothing about a Locker is written to a
 * plain file), and the tests use it as the reference [MapDb] must agree with.
 */
class MemoryMapFiles : MapFiles {
    private val byFolder = LinkedHashMap<String, MutableList<MapFile>>()

    @Synchronized override fun begin() = byFolder.clear()

    @Synchronized override fun add(folder: String, files: List<MapFile>) {
        if (files.isEmpty()) return
        byFolder.getOrPut(SizeMap.norm(folder)) { ArrayList() }.addAll(files)
    }

    @Synchronized override fun remove(path: String, isDir: Boolean) {
        val p = SizeMap.norm(path)
        if (isDir) {
            byFolder.keys.filter { FileQuery.inside(it, p) }.forEach { byFolder.remove(it) }
        } else {
            val folder = p.substringBeforeLast('/').ifEmpty { "/" }
            val name = p.substringAfterLast('/')
            byFolder[folder]?.removeAll { it.name == name }
        }
    }

    @Synchronized private fun matching(q: FileQuery): List<MapFile> =
        byFolder.entries.filter { FileQuery.inside(it.key, q.under) }.flatMap { e -> e.value.filter(q::matches) }

    override fun files(q: FileQuery, limit: Int, offset: Int): List<MapFile> =
        matching(q).sortedWith(LARGEST).drop(offset).take(limit)

    override fun count(q: FileQuery): FileCount = matching(q).let { m -> FileCount(m.size, m.sumOf { it.bytes }) }

    override fun extensions(q: FileQuery): List<ExtTally> = tallyExtensions(matching(q))

    override fun bytesIn(q: FileQuery, children: Collection<String>): Map<String, FileCount> =
        tallyChildren(matching(q).map { it.folder to it.bytes }, q.under, children)

    override fun sameSize(q: FileQuery, min: Long): List<List<MapFile>> =
        matching(q).filter { it.bytes >= min }.groupBy { it.bytes }.values.filter { it.size > 1 }.sortedByDescending { it[0].bytes * (it.size - 1) }

    companion object {
        /** Largest first, then by path, so equal sizes never swap places between two reads. */
        val LARGEST: Comparator<MapFile> = compareByDescending<MapFile> { it.bytes }.thenBy { it.path }

        /** Shared by both keepers: one extension row per extension, largest first. */
        fun tallyExtensions(files: List<MapFile>): List<ExtTally> =
            files.groupBy { it.ext }.map { (ext, fs) ->
                // The kind most of its bytes are: an extension is one kind in practice, and a tie
                // goes to the first in SizeKind's order.
                val kind = fs.groupBy { it.kind }.maxWith(compareBy<Map.Entry<SizeKind, List<MapFile>>> { e -> e.value.sumOf { it.bytes } }.thenByDescending { -it.key.ordinal }).key
                ExtTally(ext, kind, fs.size, fs.sumOf { it.bytes })
            }.sortedWith(compareByDescending<ExtTally> { it.bytes }.thenBy { it.ext })

        /** Shared by both keepers: matching (folder, bytes) pairs summed into [under]'s children. */
        fun tallyChildren(rows: List<Pair<String, Long>>, under: String, children: Collection<String>): Map<String, FileCount> {
            val wanted = children.map { SizeMap.norm(it) }.toHashSet()
            val out = HashMap<String, FileCount>()
            for ((folder, bytes) in rows) {
                val child = FileQuery.childOf(folder, under) ?: continue
                if (child.isNotEmpty() && child !in wanted) continue
                out[child] = (out[child] ?: FileCount.NONE) + FileCount(1, bytes)
            }
            return out
        }
    }
}
