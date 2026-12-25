package dev.niccc2007.filet.bin

import dev.niccc2007.filet.links.LinkPaths
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.ops.uniqueChild
import dev.niccc2007.filet.vfs.BinPaths
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.elevated.ClosedFolders
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The bin's settings, read when they are needed. */
data class BinSettings(
    /** Days an item is kept; [BinRules.KEEP_FOREVER] for ever. */
    val keepDays: Int = 30,
    /** Each drive's bin at most this share of the drive; 0 for no cap. */
    val capPercent: Int = 10,
    /** Keep at least this much free on a drive, clearing the bin's oldest first; 0 for none. */
    val guardBytes: Long = 1L shl 30,
    /** The Undo message says how much is still in the bin after a big delete. */
    val sayHolds: Boolean = true,
)

/**
 * The bin: one `.filet-bin` at the top of each drive, and the one place that moves things into it
 * and back out. Every user delete asks [plan] what the bin can take and goes through [moveIn];
 * the Bin page, Home's card, expiry and the limits read and clear it through the rest.
 *
 * An item goes in by a move in place on its own drive ([Vfs.moveAside]): instant, no copy, and
 * invisible to the relocation listeners, so the playlists and shortcuts see a delete. A drive that
 * cannot move in place has no bin, and [plan] says so before anything is pressed. An archive's
 * member is the one exception: it is copied out to the archive's own drive first, because a
 * member cannot be moved out of an archive without rewriting it, and the delete rewrites it anyway.
 *
 * A Locker's bin is the same layout inside the Locker, so what it holds stays encrypted; its
 * moves are index edits.
 */
class Bins(
    private val vfs: Vfs,
    private val settings: () -> BinSettings,
    /** Bytes and files inside a folder, for the cap. The app asks the size engine first. */
    private val measure: suspend (VNode) -> Pair<Long, Int>,
    /** A drive top received its first item: remembered, so the Bin page reads it next time. */
    private val noteTop: (String) -> Unit = {},
    /** Told about every path the bin writes or removes, the app's one door (media, sizes). */
    private val wrote: (List<VPath>) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    /** Every drive top that has held something, kept across runs ([noteTop]'s list). */
    private val known: () -> Collection<String> = { emptyList() },
) {
    private var salt = (System.nanoTime() and 0xFFFFF).toInt()

    private val _revision = MutableStateFlow(0)

    /** Moves whenever any bin changes, for the Bin page and Home's card. */
    val revision: StateFlow<Int> = _revision

    private fun changed() = _revision.update { it + 1 }

    /** Read again: a pull on the Bin page, a drive that came back. */
    fun poke() = changed()

    /** What a delete of one item will do. */
    data class Plan(
        val node: VNode,
        /** The drive top whose bin takes it, or null when it is deleted for good. */
        val top: VPath?,
        val bytes: Long,
        val files: Int,
        val refusal: BinRules.Refusal?,
    ) {
        val toBin: Boolean get() = top != null && refusal == null
    }

    /**
     * What the bin can take of [items], asked before the delete question is drawn so each row
     * can say why it cannot. A cap is the drive's [BinSettings.capPercent] of its size; an item
     * bigger than that whole cap is refused, since the cap would clear it at once.
     *
     * Without [measure], folders are not walked: their size is unknown and they are not checked
     * against the cap. That is the delete question's first answer, so its button is live at once;
     * walking a folder on a network drive took long enough that the button sat dead.
     */
    suspend fun plan(items: List<VNode>, measure: Boolean = true, size: (Long) -> String): List<Plan> {
        val s = settings()
        val caps = HashMap<VPath, Long?>()
        return items.map { n ->
            val first = topOf(n.path)
            val top = if (first != null && first.scheme in NET) netTop(first, n.path) else first
            val (bytes, files) = when {
                !n.isDir -> n.size.coerceAtLeast(0) to 1
                measure -> runCatching { measure(n) }.getOrDefault(-1L to 0)
                else -> -1L to 0
            }
            if (top == null) {
                val why = if (first != null) "The server refused a bin folder" else noBinWhy(n.path)
                return@map Plan(n, null, bytes, files, BinRules.Refusal.NoBin(why))
            }
            val cap = caps.getOrPut(top) {
                val at = System.nanoTime()
                BinRules.capBytes(runCatching { vfs.totalSpace(top) }.getOrNull(), s.capPercent).also {
                    val ms = (System.nanoTime() - at) / 1_000_000
                    if (ms >= 1_000) dev.niccc2007.filet.log.FiletLog.i("delete") { "the drive's size took ${ms}ms" }
                }
            }
            if (bytes >= 0 && !BinRules.fits(bytes, cap)) {
                return@map Plan(n, top, bytes, files, BinRules.Refusal.TooBig(cap!!, s.capPercent, driveWords(top), size))
            }
            Plan(n, top, bytes, files, null)
        }
    }

    /**
     * [plan] as far as the paths alone say, asking no drive anything: an item in a place with no
     * bin is turned down, and every other one counts as going to it. What the delete question
     * shows the moment it opens.
     */
    fun planNow(items: List<VNode>): List<Plan> = items.map { n ->
        val top = topOf(n.path)
        Plan(
            n, top,
            bytes = if (n.isDir) -1L else n.size.coerceAtLeast(0),
            files = if (n.isDir) 0 else 1,
            refusal = if (top == null) BinRules.Refusal.NoBin(noBinWhy(n.path)) else null,
        )
    }

    /**
     * Moves [p]'s item into its drive's bin. Null when it could not go at the last moment (another
     * mount under the same drive): the item is left where it was, never deleted. Throws
     * [VfsException.AccessDenied] when the place refused the item itself, with its reason.
     *
     * The record is written first and the item moved after it, as freedesktop.org's Trash does:
     * a move without a record would leave a file in the bin nobody can name, while a record
     * without its file is dropped the next time the bin is read.
     */
    suspend fun moveIn(p: Plan): BinItem? {
        val top = p.top ?: return null
        val at = now()
        val id = BinItem.heldId(at, salt++, p.node.name, p.node.isDir)
        val inArchive = p.node.path.scheme == ArchiveProvider.SCHEME
        val item = BinItem(
            id = id,
            top = top.toString(),
            original = p.node.path.toString(),
            deletedAt = at,
            bytes = p.bytes.coerceAtLeast(0),
            isDir = p.node.isDir,
            files = p.files,
            archive = if (inArchive) archiveOf(p.node.path).toString() else null,
        )
        return try {
            val checked = ensure(top)
            try {
                writeRecord(top, item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Its folders were made earlier in this run and have gone since (emptied by hand,
                // or another phone's clean-up): made again, and the record written once more.
                synchronized(ensured) { ensured -= top }
                ensure(top)
                writeRecord(top, item)
            }
            val dest = filesDir(top).child(id)
            if (inArchive) {
                // deleted but not really. you're welcome
                vfs.copy(p.node.path, filesDir(top), rename = id)
            } else if (vfs.moveAside(p.node.path, dest) == null) {
                // Folders taken on trust from earlier in this run may be gone: made again, tried once more.
                val again = !checked && run { synchronized(ensured) { ensured -= top }; ensure(top); vfs.moveAside(p.node.path, dest) != null }
                if (!again) {
                    // no file, no paperwork
                    runCatching { vfs.delete(infoDir(top).child(id)) }
                    return null
                }
            }
            noteTop(top.toString())
            if (!inArchive) wrote(listOf(p.node.path))
            changed()
            item
        } catch (e: CancellationException) {
            throw e
        } catch (e: VfsException.AccessDenied) {
            // The place refused the item itself (open in another program, kept by the system): that
            // is why it stays, and it would refuse a delete for good the same way, so it is said.
            runCatching { vfs.delete(infoDir(top).child(id)) }
            throw e
        } catch (e: Exception) {
            runCatching { vfs.delete(infoDir(top).child(id)) }
            null
        }
    }

    /**
     * What [top]'s bin holds, newest first. A record whose item is gone is dropped; an item with
     * no record is left alone (a bin from another tool, or a write cut short) and not shown.
     */
    suspend fun list(top: VPath): List<BinItem> {
        val info = runCatching { vfs.list(infoDir(top)) }.getOrNull() ?: return emptyList()
        val present = runCatching { vfs.list(filesDir(top)).map { it.name }.toHashSet() }.getOrDefault(hashSetOf())
        val out = ArrayList<BinItem>()
        for (r in info) {
            if (r.isDir) continue
            val item = runCatching {
                withContext(Dispatchers.IO) { vfs.openRead(r.path).use { it.readBytes().decodeToString() } }
            }.getOrNull()?.let(BinItem::decode)
            if (item == null || item.id != r.name) continue
            if (item.id !in present) {
                runCatching { vfs.delete(r.path) }
                continue
            }
            out += item.copy(top = top.toString())
        }
        return out.sortedByDescending { it.deletedAt }
    }

    /** One drive's bin as the Bin page shows it: [items] null when it could not be read now. */
    data class Shelf(val top: VPath, val items: List<BinItem>?)

    /**
     * Every bin in [tops], read side by side. A network drive that does not answer within
     * [waitMs] is left unread ("Not loaded", with Load) rather than holding up the rest; a local
     * one is always read.
     */
    suspend fun read(tops: List<VPath>, waitMs: Long = 4_000): List<Shelf> = kotlinx.coroutines.coroutineScope {
        tops.distinct().map { t ->
            async(kotlinx.coroutines.Dispatchers.IO) {
                // remote bins take forever. don't wait up
                val items = if (vfs.isRemote(t)) kotlinx.coroutines.withTimeoutOrNull(waitMs) { runCatching { list(t) }.getOrNull() } else list(t)
                Shelf(t, items)
            }
        }.awaitAll()
    }

    /** What to do when a restored item's name is taken. */

    /** Whether restoring [i] would meet a name already there. */
    suspend fun clashes(i: BinItem): Boolean =
        i.archive == null && runCatching { vfs.stat(VPath.parse(i.original)) }.getOrNull() != null

    /**
     * Puts [i] back where it was: a folder that is gone is made again, a taken name follows
     * [clash] (Replace sends what is there now to the bin, so a restore never loses anything).
     * An archive member is written back into its archive. Returns where it landed, or null when
     * skipped.
     */
    suspend fun restore(i: BinItem, clash: CollisionChoice = CollisionChoice.KEEP_BOTH): VPath? {
        val top = VPath.parse(i.top)
        val held = filesDir(top).child(i.id)
        val target = VPath.parse(i.original)
        val parent = target.parent ?: throw VfsException.NotFound(target)
        val landed: VPath
        if (i.archive != null) {
            vfs.copy(held, parent, rename = target.name)
            vfs.delete(held, recursive = true)
            landed = target
        } else {
            makeFolders(parent)
            var dest = target
            if (vfs.stat(target) != null) {
                when (clash) {
                    CollisionChoice.SKIP -> return null
                    CollisionChoice.KEEP_BOTH -> dest = vfs.uniqueChild(parent, target.name)
                    CollisionChoice.OVERWRITE -> {
                        val there = vfs.stat(target)!!
                        val plan = plan(listOf(there)) { "" }.first()
                        if (!plan.toBin || moveIn(plan) == null) vfs.delete(target, recursive = true)
                    }
                }
            }
            landed = vfs.moveAside(held, dest)?.path ?: vfs.move(held, parent, rename = dest.name).path
        }
        runCatching { vfs.delete(infoDir(top).child(i.id)) }
        wrote(listOf(landed))
        changed()
        return landed
    }

    /**
     * [n] into its drive's bin with no Activity row of its own: what a copy, a move or an extract
     * replaces, so a Replace never loses the file that was there. Null where its place has no bin
     * or it could not go; the caller then sets it aside itself.
     */
    suspend fun takeAside(n: VNode): BinItem? = try {
        plan(listOf(n), measure = false) { "" }.firstOrNull()?.takeIf { it.toBin }?.let { moveIn(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Deletes [i] for good. */
    suspend fun purge(i: BinItem) {
        val top = VPath.parse(i.top)
        runCatching { vfs.delete(filesDir(top).child(i.id), recursive = true) }
        runCatching { vfs.delete(infoDir(top).child(i.id)) }
        changed()
    }

    /** Clears what is past its time in [tops]. Returns how many went. */
    suspend fun expire(tops: List<VPath>): Int {
        val keep = settings().keepDays
        var n = 0
        for (t in tops) for (i in BinRules.expired(list(t), keep, now())) { purge(i); n++ }
        return n
    }

    /**
     * [path] taken away as a delete with the bin takes it, for a caller with no dialogue (a
     * script's `fs.delete`): into its drive's bin when the bin can take it, else deleted for good,
     * which is what the delete dialogue would have said on its row. True when it went to the bin.
     * No Activity row: a script that deletes a thousand files would otherwise leave a thousand.
     */
    suspend fun deleteOne(path: VPath): Boolean {
        val node = vfs.stat(path)
        val p = node?.let { plan(listOf(it)) { b -> b.toString() }.firstOrNull() }
        if (node == null || p == null || !p.toBin) {
            vfs.delete(path, recursive = true)
            wrote(listOf(path))
            return false
        }
        val item = moveIn(p) ?: throw java.io.IOException("${node.name} could not go to the bin, so it was left where it was")
        if (path.scheme == ArchiveProvider.SCHEME) {
            // A member was copied out; it still has to leave its archive.
            try {
                vfs.delete(path, recursive = true)
            } catch (e: Exception) {
                purge(item)
                throw e
            }
        }
        runCatching { trim(VPath.parse(item.top)) }
        return true
    }

    /** Clears [top]'s oldest until it is under its cap and the drive keeps its guard free. */
    suspend fun trim(top: VPath): Int {
        val s = settings()
        val items = list(top)
        if (items.isEmpty()) return 0
        val cap = BinRules.capBytes(runCatching { vfs.totalSpace(top) }.getOrNull(), s.capPercent)
        val free = runCatching { vfs.freeSpace(top) }.getOrNull()
        val gone = BinRules.trim(items, cap, free, s.guardBytes)
        for (i in gone) purge(i)
        return gone.size
    }

    /**
     * The Locker [lockerRoot]'s item [i] taken out of it, decrypted, into Internal storage's bin:
     * the release the Locker's bin offers. The Locker's copy goes once the bin has it.
     */
    suspend fun releaseToBin(i: BinItem, internalTop: VPath): BinItem? {
        val lockerTop = VPath.parse(i.top)
        val held = filesDir(lockerTop).child(i.id)
        val at = now()
        val id = BinItem.heldId(at, salt++, i.name, i.isDir)
        val out = i.copy(id = id, top = internalTop.toString(), original = internalTop.child("Download").child(i.name).toString(), deletedAt = at)
        ensure(internalTop)
        writeRecord(internalTop, out)
        return try {
            vfs.copy(held, filesDir(internalTop), rename = id)
            purge(i)
            noteTop(internalTop.toString())
            changed()
            out
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { vfs.delete(infoDir(internalTop).child(id)) }
            null
        }
    }

    /** Where each network drive's bin was found to be, for this run. */
    private val netFound = HashSet<VPath>()

    /**
     * Where a network drive's bin goes: the highest folder on the item's way down that takes one.
     *
     * Bug identified here: the bin was always made at the connection's own top. Filet's own
     * server (Filet Desktop, and a phone hosting its folders) serves every share under
     * `/a/<code>/` and refuses anything above it, so the bin's folders were never made, each item
     * was "left where it was", and nothing on those drives could be deleted. Rename and move never
     * touch the bin, which is why they kept working. A server that does take a bin at its top
     * still gets it there, since that is tried first.
     *
     * Only found places are remembered: a server that was away gets asked again on the next delete.
     */
    private suspend fun netTop(top: VPath, item: VPath): VPath? {
        val ways = netTops(top, item)
        synchronized(netFound) { ways.firstOrNull { it in netFound }?.let { return it } }
        // A bin this drive has held before, from an earlier run: taken without asking the server.
        // The folders above a share refuse a bin, and asking each of them again after every start
        // was a round of failed requests before the first delete.
        val held = known().mapNotNullTo(HashSet()) { runCatching { VPath.parse(it) }.getOrNull() }
        ways.firstOrNull { it in held }?.let { c -> synchronized(netFound) { netFound += c }; return c }
        val clock = System.nanoTime()
        val tried = ArrayList<String>()
        try {
            for ((level, c) in ways.withIndex()) {
                val at = System.nanoTime()
                val takes = runCatching { vfs.stat(binDir(c)) }.getOrNull()?.isDir == true ||
                    runCatching { vfs.create(binDir(c), isDir = true) }.isSuccess
                tried += "level $level ${(System.nanoTime() - at) / 1_000_000}ms"
                if (takes) {
                    synchronized(netFound) { netFound += c }
                    return c
                }
            }
            return null
        } finally {
            val ms = (System.nanoTime() - clock) / 1_000_000
            if (ms >= 1_000) dev.niccc2007.filet.log.FiletLog.i("delete") { "finding the bin's place took ${ms}ms: ${tried.joinToString(", ")}" }
        }
    }

    /**
     * A bin's folders, made where missing. Once per bin per run: on a network drive each check is a
     * round trip, and four of them before every item was most of a delete's time. A record that
     * can't be written, or an item that can't be moved in, makes them again ([moveIn]). True when
     * they were checked now.
     */
    private suspend fun ensure(top: VPath): Boolean {
        if (synchronized(ensured) { top in ensured }) return false
        for (d in listOf(binDir(top), filesDir(top), infoDir(top))) {
            if (vfs.stat(d) == null) runCatching { vfs.create(d, isDir = true) }
        }
        val marker = binDir(top).child(NOMEDIA)
        if (vfs.stat(marker) == null) runCatching { vfs.create(marker, isDir = false) }
        synchronized(ensured) { ensured += top }
        return true
    }

    private val ensured = HashSet<VPath>()

    private suspend fun writeRecord(top: VPath, i: BinItem) = withContext(Dispatchers.IO) {
        vfs.openWrite(infoDir(top).child(i.id)).useWhole { it.write(BinItem.encode(i).encodeToByteArray()) }
    }

    private suspend fun makeFolders(dir: VPath) {
        val missing = ArrayList<VPath>()
        var d: VPath? = dir
        while (d != null && vfs.stat(d) == null) { missing += d; d = d.parent }
        for (m in missing.asReversed()) runCatching { vfs.create(m, isDir = true) }
    }

    companion object {
        const val DIR = BinPaths.DIR
        private const val FILES = "files"
        private const val INFO = "info"

        /** Android's own marker, so a gallery never shows what the bin holds. See NoMedia. */
        private const val NOMEDIA = ".nomedia"

        /**
         * The top whose bin [path] is in, as text, or null when it is in no bin: the path up to
         * the bin's folder. For paths held as text, as the Disk map holds them.
         */
        fun binTopOf(path: String): String? {
            val at = path.indexOf(BinPaths.SEGMENT)
            return if (at < 0) null else path.substring(0, at)
        }

        /**
         * The id of the thing in a bin's `files/` that [path] is, or is inside; null for the
         * bin's records (`info/`), its own folders, and anything outside a bin.
         */
        fun itemIdOf(path: String): String? {
            val mark = BinPaths.SEGMENT + FILES + "/"
            val at = path.indexOf(mark)
            if (at < 0) return null
            return path.substring(at + mark.length).substringBefore('/').takeIf { it.isNotEmpty() }
        }

        fun binDir(top: VPath) = top.child(DIR)
        fun filesDir(top: VPath) = binDir(top).child(FILES)
        fun infoDir(top: VPath) = binDir(top).child(INFO)

        private val NET = setOf("smb", "dav", "ftp", "sftp")

        /**
         * The drive top whose bin takes [p], or null where there is no bin. Local drives by
         * [LinkPaths.driveOf] (the one "which drive is this on" for the bin), a network
         * connection's own top, a Locker's top; an archive member goes to its archive's drive.
         * The top itself has nothing above it to delete, and a path already in a bin is deleted
         * for good from there.
         */
        fun topOf(p: VPath): VPath? {
            if (BinPaths.inBin(p)) return null
            return when {
                p.scheme == ArchiveProvider.SCHEME -> topOf(archiveOf(p))
                // In Android/data and obb a rename can't leave the app's own folder (its own mount,
                // and its own quota project): the bin is in that folder (ClosedFolders.binTopFor).
                p.scheme == "local" && ClosedFolders.isUnder(p.path) ->
                    ClosedFolders.binTopFor(p.path)?.let { VPath.of("local", it) }
                p.scheme == "local" -> LinkPaths.driveOf(p).takeIf { it.segments.isNotEmpty() && it != p }
                p.scheme in NET -> if (p.segments.size >= 2) VPath.of(p.scheme, "/" + p.segments[0]) else null
                p.scheme == LockerPaths.SCHEME -> LockerPaths.idOf(p)?.let { LockerPaths.rootOf(it) }?.takeIf { it != p }
                else -> null
            }
        }

        /**
         * The folders a network drive's bin may go in for [item], highest first: the connection's
         * [top], then each folder down to the item's own folder. Never the item itself, and
         * nothing outside [top].
         */
        fun netTops(top: VPath, item: VPath): List<VPath> {
            val down = ArrayList<VPath>()
            var d = item.parent
            while (d != null && d.segments.size >= top.segments.size) {
                down += d
                if (d == top) break
                d = d.parent
            }
            return if (down.lastOrNull() == top) down.asReversed() else emptyList()
        }

        /** The archive file a member [p] is inside, as a local path. */
        fun archiveOf(p: VPath): VPath = VPath.of("local", ArchiveProvider.split(p).first.replace('\\', '/'))

        /** Why a path with no bin has none, in words for its row. */
        fun noBinWhy(p: VPath): String = when {
            BinPaths.inBin(p) -> "Already in the bin"
            p.scheme == "local" || p.scheme == "root" -> "Android's own folders have no bin"
            p.scheme == "saf" -> "A folder reached through Android's picker has no bin"
            p.scheme == "peer" -> "Another phone's files have no bin here"
            else -> "This place has no bin"
        }

        /** The drive's name on a refusal: "SD card", "Internal storage", a connection's id. */
        fun driveWords(top: VPath): String = when {
            top.scheme == "local" && ClosedFolders.isUnder(top.path) -> top.name
            top.scheme == "local" && top.segments.getOrNull(1) == "emulated" -> "Internal storage"
            top.scheme == "local" -> "SD card"
            top.scheme == LockerPaths.SCHEME -> "Locker"
            else -> "network drive"
        }
    }
}
