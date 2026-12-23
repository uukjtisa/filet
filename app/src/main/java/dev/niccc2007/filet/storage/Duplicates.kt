package dev.niccc2007.filet.storage

import dev.niccc2007.filet.identity.ContentPrint
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * How the map's tools read a file's bytes: from [from] on, as a stream the caller closes. The
 * paths are the map's own ([MapFile.path], a `VPath` printed).
 */
fun interface MapRead {
    suspend fun open(path: String, from: Long): InputStream

    companion object {
        /** Through the Vfs, on IO: a whole file, or from an offset where the backend can seek. */
        fun of(vfs: Vfs): MapRead = MapRead { path, from ->
            withContext(Dispatchers.IO) {
                val p = VPath.parse(path)
                if (from <= 0L) vfs.openRead(p) else vfs.openReadAt(p, from)
            }
        }
    }
}

/**
 * Copy names: "IMG_2041 (1).jpg" and "IMG_2041 - Copy.jpg" are IMG_2041.jpg copied. What a phone,
 * a browser's download and Windows' Explorer add to a name they would otherwise repeat.
 */
object DupNames {
    private val COPY = listOf(
        // "name (1)", "name(2)". Three digits at most: "Live (2009)" is a year, not a copy.
        Regex("""\s*\(\d{1,3}\)$"""),
        // Windows: "name - Copy", "name - Copy (2)".
        Regex("""\s+-\s+copy(\s*\(\d{1,3}\))?$""", RegexOption.IGNORE_CASE),
        // macOS: "name copy", "name copy 2".
        Regex("""\s+copy(\s+\d{1,3})?$""", RegexOption.IGNORE_CASE),
        Regex("""\s*\(copy\)$""", RegexOption.IGNORE_CASE),
    )

    /** [name] without what copying added, however many times it was copied. */
    fun original(name: String): String {
        val ext = MapFile.extOf(name)
        val dotted = if (ext.isEmpty()) "" else name.substring(name.length - ext.length - 1)
        var stem = name.dropLast(dotted.length)
        while (true) {
            val cut = COPY.firstNotNullOfOrNull { r -> r.find(stem)?.takeIf { it.range.first > 0 } } ?: break
            stem = stem.substring(0, cut.range.first)
        }
        return stem + dotted
    }

    /** Whether [name] carries a copy's mark. */
    fun isCopy(name: String): Boolean = original(name) != name

    /** What two names that are one name share: the original, ignoring case. */
    fun key(name: String): String = original(name).lowercase()

    /**
     * Names many unrelated files carry by convention: an album's cover, a track number, a page
     * called index. Two of them in two folders are two things, so they never make a group.
     */
    fun generic(name: String): Boolean {
        if (name.startsWith(".")) return true
        val stem = key(name).substringBeforeLast('.', key(name)).trim()
        if (stem.length <= 2) return true
        if (stem.length <= 3 && stem.all { it.isDigit() }) return true
        if (Regex("""^(track|disc|cd|part|page|img|image|photo|video|audio|file|new)[\s_-]*\d{0,3}$""").matches(stem)) return true
        return stem in GENERIC
    }

    private val GENERIC = setOf(
        "cover", "folder", "front", "back", "albumart", "albumartsmall", "thumb", "thumbs", "thumbnail",
        "index", "readme", "license", "licence", "changelog", "icon", "logo", "default", "untitled",
        "document", "data", "config", "settings", "manifest", "info", "metadata", "desktop", "notes",
    )
}

/** Which of a group stays, and why, in the words its row shows. */
data class DupPick(val keep: Int, val why: String)

/**
 * The copy that stays (J2), pure. Each rule narrows the copies still in the running; the reason
 * shown is the rule that left one.
 */
object DupKeep {
    /** Whether [folder] is a Download folder, or inside one. */
    fun inDownload(folder: String): Boolean =
        folder.split('/').any { it.equals("Download", ignoreCase = true) || it.equals("Downloads", ignoreCase = true) }

    /**
     * Same content: one outside Download (a download is the copy that came second), then the one
     * without a copy's mark in its name, then the oldest.
     */
    fun sameContent(copies: List<DupCopy>): DupPick {
        var left = copies.indices.toList()
        val outside = left.filter { !inDownload(copies[it].folder) }
        if (outside.isNotEmpty() && outside.size < left.size) {
            left = outside
            if (left.size == 1) return DupPick(left[0], "not in Download")
        }
        val named = left.filter { !DupNames.isCopy(copies[it].name) }
        if (named.isNotEmpty() && named.size < left.size) {
            left = named
            if (left.size == 1) return DupPick(left[0], "the original name")
        }
        return DupPick(oldest(copies, left), "oldest")
    }

    /**
     * Same name, other size: never picked, but one is better to keep. For a picture, a song or a
     * video the bigger (more of it was kept: resolution, bitrate); for anything else the newest.
     */
    fun sameName(copies: List<DupCopy>, kind: SizeKind): DupPick =
        if (kind == SizeKind.VIDEOS || kind == SizeKind.PICTURES || kind == SizeKind.AUDIO) {
            DupPick(copies.indices.maxWith(compareBy<Int> { copies[it].bytes }.thenByDescending { copies[it].path }), "better quality")
        } else {
            DupPick(copies.indices.maxWith(compareBy<Int> { copies[it].mtime }.thenByDescending { copies[it].path }), "newest")
        }

    /** The oldest of [among]; a file with no date goes last, a tie to the shorter path. */
    fun oldest(copies: List<DupCopy>, among: List<Int> = copies.indices.toList()): Int =
        among.minWith(compareBy<Int>({ copies[it].mtime <= 0L }, { copies[it].mtime }, { copies[it].path.length }, { copies[it].path }))
}

enum class DupKind { SAME, NAME, FOLDERS }

/** One copy in a group: a file, or for [DupKind.FOLDERS] a folder with its [files]. */
data class DupCopy(
    val path: String,
    val folder: String,
    val name: String,
    val bytes: Long,
    val mtime: Long,
    val isDir: Boolean = false,
    val files: Int = 0,
    /** A word for a copy that is not kept, said beside its date ("every file is also in the other"). */
    val note: String? = null,
)

/** Copies of one thing, the one that stays ([keep], [why]) and what the rest would free. */
data class DupGroup(
    val kind: DupKind,
    val title: String,
    val reason: String,
    val copies: List<DupCopy>,
    val keep: Int,
    val why: String,
    /** What the copies not kept hold; 0 for [DupKind.NAME], which is never picked. */
    val couldGo: Long,
) {
    val id: String get() = kind.name + ":" + copies[keep].path

    /** The copies picked when the list opens: all but the one kept, and none of a same-name group. */
    val picked: List<DupCopy> get() = if (kind == DupKind.NAME) emptyList() else copies.filterIndexed { i, _ -> i != keep }
}

/** What a search found, and how much it read. */
data class DupScan(val groups: List<DupGroup>, val checked: Int, val readWhole: Int) {
    val couldGo: Long get() = groups.sumOf { it.couldGo }

    fun count(kind: DupKind): Int = groups.count { it.kind == kind }

    /** The paths picked when the list opens. */
    val picks: Set<String> get() = groups.flatMap { g -> g.picked.map { it.path } }.toSet()

    companion object {
        val NONE = DupScan(emptyList(), 0, 0)
    }
}

/** How far a search has got, for the strip while it runs. */
data class DupProgress(val checked: Int, val printed: Int, val toPrint: Int, val readWhole: Int)

/**
 * The duplicate finder (J3). Four kinds of match, cheapest first, each only among what the last
 * one left:
 *
 * 1. **Size.** Two files of different sizes are never the same, and the map already knows every
 *    size ([MapFiles.sameSize]): nothing is read.
 * 2. **[ContentPrint]**: the length and a SHA-256 of the first and last 64 KiB. The same print
 *    Filet names a song's beats by, never a second hash of its own. For a file of 128 KiB or less
 *    it has read every byte, so it is the answer.
 * 3. **The whole file**, SHA-256, only for larger files whose prints matched. The print rules out
 *    nearly every stranger; reading both copies whole is what makes "the same content" a fact
 *    before anything is offered to delete.
 * 4. **Folders** by their contents: two folders with the same files, or one holding every file of
 *    the other. Built from the matches above, so a folder costs no read of its own.
 *
 * Beside those, **same name, other size**: the same name after a copy's mark is taken off, in
 * two places, at two sizes. Not the same file, so never picked; shown because it is usually an
 * old version or a worse copy.
 */
object Duplicates {
    /** An empty file is the same as every other empty file, and frees nothing. */
    const val MIN_BYTES = 1L

    /** A name shared by more files than this is a convention ("Track 01"), not a copy. */
    const val MAX_NAME_GROUP = 6

    // 5000 rows at a time or it falls over
    private const val PAGE = 5_000

    /**
     * Searches [under] and everything below it. [whole] false stops at the print (stage 2): the
     * hints' count, which must not read gigabytes to show a chip. Runs on IO, and stops when
     * its coroutine is cancelled.
     */
    suspend fun scan(
        files: MapFiles,
        under: String,
        read: MapRead,
        whole: Boolean = true,
        progress: (DupProgress) -> Unit = {},
        /** Every file under [under], when the caller has already read them. */
        known: List<MapFile>? = null,
    ): DupScan = withContext(Dispatchers.IO) {
        val all = (known ?: everything(files, under)).filter { it.bytes >= MIN_BYTES }
        val bySize = files.sameSize(FileQuery(under), MIN_BYTES)
        val toPrint = bySize.sumOf { it.size }
        var printed = 0
        var readWhole = 0
        progress(DupProgress(all.size, 0, toPrint, 0))
        val prints = HashMap<String, String>()
        for (g in bySize) {
            for (f in g) {
                currentCoroutineContext().ensureActive()
                printOf(read, f)?.let { prints[f.path] = it }
                printed++
                if (printed % 64 == 0) progress(DupProgress(all.size, printed, toPrint, readWhole))
            }
        }
        var content = group(bySize) { prints[it.path] }
        if (whole) {
            val fulls = HashMap<String, String>()
            for (g in content) {
                for (f in g) {
                    currentCoroutineContext().ensureActive()
                    if (f.bytes <= 2L * ContentPrint.SPAN) {
                        // The print read every byte of it.
                        prints[f.path]?.let { fulls[f.path] = it }
                    } else {
                        wholeOf(read, f)?.let { fulls[f.path] = it }
                        readWhole++
                        progress(DupProgress(all.size, printed, toPrint, readWhole))
                    }
                }
            }
            content = group(content) { fulls[it.path] }
        }
        progress(DupProgress(all.size, printed, toPrint, readWhole))
        assemble(all, content).copy(checked = all.size, readWhole = readWhole)
    }

    /** Every file under [under], a page at a time. */
    private fun everything(files: MapFiles, under: String): List<MapFile> {
        val out = ArrayList<MapFile>()
        var offset = 0
        while (true) {
            val page = files.files(FileQuery(under), PAGE, offset)
            out += page
            if (page.size < PAGE) break
            offset += PAGE
        }
        return out
    }

    /** [groups] split further by [key], keeping the parts of two or more; a file with no key drops. */
    fun group(groups: List<List<MapFile>>, key: (MapFile) -> String?): List<List<MapFile>> =
        groups.flatMap { g -> g.mapNotNull { f -> key(f)?.let { it to f } }.groupBy({ it.first }, { it.second }).values }
            .filter { it.size > 1 }

    /**
     * The groups, pure: [content] (files that hold the same bytes) as SAME groups and the folders
     * they make, [all] for the same-name groups and for what each folder holds.
     */
    fun assemble(all: List<MapFile>, content: List<List<MapFile>>): DupScan {
        val folders = folderGroups(all, content)
        // A file group inside a folder group is said by the folder group; counted twice it would
        // promise twice the space.
        val covered = folders.map { g -> g.copies.map { it.path }.toSet() }
        val same = content.filter { g -> covered.none { pair -> g.all { it.folder in pair } } }.map { sameGroup(it) }
        val named = nameGroups(all)
        val ordered = (same + folders).sortedWith(compareByDescending<DupGroup> { it.couldGo }.thenBy { it.id }) +
            named.sortedWith(compareByDescending<DupGroup> { g -> g.copies.maxOf { it.bytes } }.thenBy { it.id })
        return DupScan(ordered, all.size, 0)
    }

    private fun copyOf(f: MapFile) = DupCopy(f.path, f.folder, f.name, f.bytes, f.mtime)

    private fun sameGroup(files: List<MapFile>): DupGroup {
        val copies = files.sortedBy { it.path }.map(::copyOf)
        val pick = DupKeep.sameContent(copies)
        val marked = copies.count { DupNames.isCopy(it.name) }
        val reason = "Same content · ${copies.size} copies" + when (marked) {
            0 -> ""
            1 -> ", 1 of them a copy name"
            else -> ", $marked of them copy names"
        }
        return DupGroup(DupKind.SAME, copies[pick.keep].name, reason, copies, pick.keep, pick.why, copies[0].bytes * (copies.size - 1))
    }

    /** Same name after a copy's mark, two or more sizes; never the conventional names. */
    fun nameGroups(all: List<MapFile>): List<DupGroup> =
        all.asSequence()
            .filter { !DupNames.generic(it.name) }
            .groupBy { DupNames.key(it.name) }
            .values
            .filter { g -> g.size in 2..MAX_NAME_GROUP && g.map { it.bytes }.distinct().size > 1 }
            .map { g ->
                val copies = g.sortedBy { it.path }.map(::copyOf)
                val kind = g.groupBy { it.kind }.maxBy { it.value.size }.key
                val pick = DupKeep.sameName(copies, kind)
                DupGroup(
                    DupKind.NAME, DupNames.original(copies[pick.keep].name), "Same name, other size · not the same file",
                    copies, pick.keep, pick.why, 0L,
                )
            }

    /**
     * Folders by their files (stage 4). A folder whose every file has a copy is a candidate; the
     * folders holding a copy of each of them hold it whole. The same files both ways is one folder
     * twice (the oldest stays); more on one side is one folder inside the other (the bigger stays,
     * since it lacks nothing). Only the files directly in each folder are compared, and a folder
     * is never matched with one inside it.
     */
    fun folderGroups(all: List<MapFile>, content: List<List<MapFile>>): List<DupGroup> {
        val idOf = HashMap<String, Int>()
        content.forEachIndexed { i, g -> g.forEach { idOf[it.path] = i } }
        val byFolder = all.groupBy { it.folder }
        val idsOf = byFolder.mapValues { (_, fs) -> fs.mapNotNull { idOf[it.path] }.toSet() }
        val holders = HashMap<Int, MutableSet<String>>()
        for ((folder, ids) in idsOf) for (id in ids) holders.getOrPut(id) { HashSet() } += folder
        val used = HashSet<String>()
        val out = ArrayList<DupGroup>()
        val candidates = byFolder.entries
            .filter { (_, fs) -> fs.size >= 2 && fs.all { it.path in idOf } }
            .sortedWith(compareByDescending<Map.Entry<String, List<MapFile>>> { e -> e.value.sumOf { it.bytes } }.thenBy { it.key })
        for ((a, aFiles) in candidates) {
            if (a in used) continue
            val ids = idsOf.getValue(a)
            var common: Set<String> = holders.getValue(ids.first())
            // only folders they all share
            for (id in ids) common = common intersect holders.getValue(id)
            val others = common.filter { b -> b != a && b !in used && !FileQuery.inside(b, a) && !FileQuery.inside(a, b) }
            if (others.isEmpty()) continue
            val equal = others.filter { b -> idsOf.getValue(b) == ids && byFolder.getValue(b).size == aFiles.size }
            val b = equal.minOrNull() ?: others.maxWith(compareBy<String> { byFolder.getValue(it).size }.thenByDescending { it })
            val bFiles = byFolder.getValue(b)
            used += a
            used += b
            val copy = { folder: String, fs: List<MapFile>, note: String? ->
                DupCopy(
                    folder, folder.substringBeforeLast('/', ""), folder.substringAfterLast('/'),
                    fs.sumOf { it.bytes }, fs.filter { it.mtime > 0 }.minOfOrNull { it.mtime } ?: 0L,
                    isDir = true, files = fs.size, note = note,
                )
            }
            if (b in equal) {
                val copies = listOf(copy(a, aFiles, null), copy(b, bFiles, null)).sortedBy { it.path }
                val keep = DupKeep.oldest(copies)
                out += DupGroup(
                    DupKind.FOLDERS, copies[keep].name, "Folders · the same ${aFiles.size} files",
                    copies, keep, "oldest", copies[1 - keep].bytes,
                )
            } else {
                val extra = bFiles.size - aFiles.size
                val why = "holds all ${aFiles.size} of the other's files" + if (extra > 0) ", plus $extra" else ""
                val copies = listOf(copy(b, bFiles, null), copy(a, aFiles, "every file is also in the other"))
                out += DupGroup(
                    DupKind.FOLDERS, copies[0].name, "Folders · one holds everything in the other",
                    copies, 0, why, copies[1].bytes,
                )
            }
        }
        return out
    }

    /** The [ContentPrint] of [f], read from its two ends; null when it cannot be read. */
    suspend fun printOf(read: MapRead, f: MapFile): String? {
        val span = ContentPrint.SPAN
        val headLen = minOf(span.toLong(), f.bytes).toInt()
        val head = readRange(read, f.path, 0L, headLen) ?: return null
        if (head.size != headLen) return null
        val tailFrom = maxOf(0L, f.bytes - span)
        val tail = if (tailFrom == 0L) head else readRange(read, f.path, tailFrom, (f.bytes - tailFrom).toInt()) ?: return null
        return ContentPrint.of(f.bytes, head, tail)
    }

    /** SHA-256 of all of [f]; null when it cannot be read or is not the size the map says. */
    suspend fun wholeOf(read: MapRead, f: MapFile): String? = attempt {
        withContext(Dispatchers.IO) {
            read.open(f.path, 0L).use { s ->
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    total += n
                }
                // A file that changed since the walk is not the file the map compared.
                if (total != f.bytes) null else md.digest().joinToString("") { "%02x".format(it) }
            }
        }
    }

    private suspend fun readRange(read: MapRead, path: String, from: Long, n: Int): ByteArray? = attempt {
        withContext(Dispatchers.IO) {
            read.open(path, from).use { s ->
                val buf = ByteArray(n)
                var got = 0
                while (got < n) {
                    val r = s.read(buf, got, n - got)
                    if (r < 0) break
                    got += r
                }
                if (got == n) buf else buf.copyOf(got)
            }
        }
    }

    /** [block]'s answer, or null when it fails; a cancellation still cancels. */
    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
