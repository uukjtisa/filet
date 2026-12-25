package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.ActionGate
import dev.niccc2007.filet.vfs.Denial
import dev.niccc2007.filet.vfs.FileAction
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.ArchiveEntry
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import dev.niccc2007.filet.vfs.provider.ExtractOptions
import dev.niccc2007.filet.vfs.provider.ExtractPlan
import dev.niccc2007.filet.vfs.provider.ExtractPlanner
import dev.niccc2007.filet.vfs.provider.PlannedItem
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Extraction, in two halves: work out what will happen, then do exactly that.
 *
 * Bug identified in round 9: extracting an archive expected to produce
 * `<archive name>/contents` instead scattered the contents straight into the destination. He
 * asked for a confirmation showing what the result will look like BEFORE it runs.
 *
 * The design rule that follows from that, and the reason this file is split the way it is:
 * **[plan] produces an [ExtractPlan], the preview draws that value, and [run] walks that same
 * value.** The extractor does not re-derive the wrap or the strip. If it did, the preview would
 * be one implementation of the decision and the extraction another, and they would agree right
 * up until the archive that made them disagree - which nobody would notice until afterwards,
 * because by then the files are already on disk.
 *
 * Everything here goes through the VFS (rule R3), so an archive on a network share extracts
 * to an SD card with no branch per backend.
 */
class ExtractOperations(
    private val vfs: Vfs,
    private val ledger: JobLedger,
    /** Starts Retry outside the screen that asked. See [FileOperations]. Null in tests. */
    private val relaunch: ((suspend () -> Unit) -> Unit)? = null,
    /** Where a replaced file goes first (`Bins.takeAside`); null in tests, where it is written over. */
    private val bin: dev.niccc2007.filet.bin.Bins? = null,
    /** Who answers a taken name when the plan asks (`ExtractOptions.ask`); null keeps both. */
    private val clashAsker: ClashAsker? = null,
    /**
     * Files this has written, handed to whatever tells Android's media index about them.
     *
     * Defaulted to nothing so a test needs no scanner, and wired up in FiletApp exactly as
     * [FileOperations] is. It was missing here, which meant a picture extracted from a zip was
     * on the disk and absent from the gallery: everything Filet WRITES was announced, and
     * extraction is a write that went through its own class and so through its own gap.
     * The catch-up sweep of the time swept it up later, so it healed rather than staying broken -
     * which is precisely why nobody noticed.
     */
    private val announce: (List<VPath>) -> Unit = {},
) {

    /**
     * Read the archive and work out what extracting it into [into] would produce.
     *
     * @param archiveRoot the mounted archive, e.g. `zip:///…/photos.rar!/`.
     * @param label the archive's file name, which is where a wrap folder gets its name.
     */
    suspend fun plan(
        archiveRoot: VPath,
        into: VPath,
        label: String,
        options: ExtractOptions = ExtractOptions(),
    ): ExtractPlan {
        val entries = ArrayList<ArchiveEntry>()
        walk(archiveRoot, "", entries)
        return ExtractPlanner.plan(
            archiveName = label,
            entries = entries,
            existingPaths = existingUnder(into),
            // The destination's OWN volume, not the device. Extracting to an SD card has to ask
            // the SD card, and a null answer (a network share, some document providers) means
            // unknown rather than zero - the plan treats -1 as "do not block on this".
            freeBytes = runCatching { vfs.freeSpace(into) }.getOrNull() ?: -1L,
            options = options,
        )
    }

    /** Every entry in the archive, with paths relative to its root. */
    private suspend fun walk(root: VPath, prefix: String, out: MutableList<ArchiveEntry>) {
        currentCoroutineContext().ensureActive()
        // Bug identified here: an archive that could not be read at all planned as an empty one,
        // so Extract did nothing and said nothing. The top level's failure is the archive's, and
        // is thrown; a folder deeper down that fails is skipped, as before.
        val kids = runCatching { vfs.list(root) }.getOrElse { if (prefix.isEmpty()) throw it else return }
        for (node in kids) {
            val rel = if (prefix.isEmpty()) node.name else "$prefix/${node.name}"
            out += ArchiveEntry(rel, node.isDir, node.size.coerceAtLeast(0L))
            if (node.isDir) walk(node.path, rel, out)
        }
    }

    /**
     * What is already at the destination, as paths relative to it.
     *
     * Bounded on purpose. A collision check that walks an enormous destination turns opening
     * the preview into a job of its own, and the collisions that actually matter are shallow -
     * a tarbomb lands at the top level, and a wrap folder collides with a folder of the same
     * name. [SCAN_CAP] entries is far past any real case; beyond it the plan simply reports
     * fewer collisions rather than taking a minute to open.
     */
    private suspend fun existingUnder(into: VPath): Set<String> {
        val out = HashSet<String>()
        suspend fun rec(dir: VPath, prefix: String, depth: Int) {
            if (out.size >= SCAN_CAP || depth > SCAN_DEPTH) return
            currentCoroutineContext().ensureActive()
            val kids = runCatching { vfs.list(dir) }.getOrElse { return }
            for (node in kids) {
                if (out.size >= SCAN_CAP) return
                val rel = if (prefix.isEmpty()) node.name else "$prefix/${node.name}"
                out += rel
                if (node.isDir) rec(node.path, rel, depth + 1)
            }
        }
        rec(into, "", 0)
        return out
    }

    /**
     * Carry out [plan] exactly.
     *
     * Folders first and in path order, so a file is never written before the folder it goes in.
     * A failure on one entry is recorded and the rest continue: a partial extraction that says
     * which three files failed is far more useful than one that stops at the first and leaves
     * the folder half full with no account of it.
     */
    suspend fun run(archiveRoot: VPath, into: VPath, plan: ExtractPlan, label: String): OpResult {
        // Asked once, about the destination, before a single entry is written. Finding out
        // halfway through means a half-extracted folder to clean up by hand.
        vfs.permit(FileAction.CREATE_FILE, into)?.let {
            return OpResult(0, listOf(into to it.short), listOf(it))
        }
        // The coroutine goes in with it, which is what puts a Stop on the activity row. The
        // extractor already checks for cancellation between entries, so stopping leaves the
        // entries written so far and reports them rather than rolling back - a half-extracted
        // folder somebody can see and delete beats a silent undo of work they watched happen.
        val total = plan.items.count { !it.isDir }
        // Bytes to write, when the archive lists every size: progress then follows the bytes,
        // so one large file in a list of small ones no longer jumps the bar at its end.
        val writes = plan.items.filter { !it.isDir && it.collides != CollisionChoice.SKIP }
        val totalBytes = if (writes.isNotEmpty() && writes.all { it.size >= 0 }) writes.sumOf { it.size } else -1L
        var bytes = 0L
        val id = ledger.start(
            "Extracting", label,
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = into.toString(),
            kind = JobKind.EXTRACT,
            from = archiveRoot.toString(),
            to = into.toString(),
            totalItems = total,
            pausable = true,
        )
        val failed = ArrayList<Pair<VPath, String>>()
        val denials = ArrayList<Denial>()
        val written = ArrayList<VPath>()
        var done = 0
        val clashes = Clashes.asking(clashAsker).apply { job = id; count = total; doing = "Extracting"; source = label }
        // Retry runs the same plan: entries already written collide and follow the plan's own
        // choice for a collision, which is what the person picked the first time.
        val retry: () -> Unit = {
            relaunch?.let { r -> ledger.runAgainWith(id) { r { run(archiveRoot, into, plan, label) } } }
        }

        try {
            for (item in plan.items.sortedWith(compareByDescending(PlannedItem::isDir).thenBy(PlannedItem::path))) {
                ledger.checkpoint(id)
                val dest = childOf(into, item.path)

                if (item.isDir) {
                    runCatching { if (vfs.stat(dest) == null) vfs.create(dest, isDir = true) }
                        .onFailure { failed += dest to FileOperations.readable(it) }
                    continue
                }

                // SKIP is the only choice that declines to write. OVERWRITE and KEEP BOTH both
                // write - the difference is the path the plan already chose for them, which is
                // why there is no second decision here, unless the plan asks.
                if (item.collides == CollisionChoice.SKIP) continue
                var to = dest
                var replacing: VNode? = null
                if (item.collides != null) {
                    val there = runCatching { vfs.stat(dest) }.getOrNull()
                    val choice = when {
                        there == null || there.isDir -> null
                        plan.ask -> clashes.decide(
                            ClashItem(vfs.stat(childOf(archiveRoot, item.source)) ?: there, there, sameMember(archiveRoot, item, there)),
                            id, JobKind.EXTRACT, dest.parent ?: into, null,
                            beforeAsk = { ledger.waiting(id, Clashes.ASKING) },
                        ) { askedBeside(archiveRoot, into, plan, item) }
                        else -> item.collides
                    }
                    when (choice) {
                        CollisionChoice.SKIP -> { clashes.skipped++; continue }
                        CollisionChoice.KEEP_BOTH -> if (plan.ask) to = vfs.uniqueChild(dest.parent ?: into, dest.name)
                        CollisionChoice.OVERWRITE -> replacing = there
                        null -> Unit
                    }
                }

                fun show() = ledger.progress(
                    id,
                    if (totalBytes > 0) (bytes.toFloat() / totalBytes).coerceAtMost(1f)
                    else if (total > 0) done.toFloat() / total else null,
                    item.path,
                    doneItems = done + failed.size,
                    doneBytes = bytes,
                    totalBytes = totalBytes.takeIf { it > 0 },
                )
                show()
                val startBytes = bytes
                runCatching {
                    // The parent may be implicit: plenty of archives store no folder records.
                    dest.parent?.let { if (vfs.stat(it) == null) vfs.create(it, isDir = true) }
                    // Replace: what was there goes to the bin first, and comes back if the write fails.
                    val binned = replacing?.let { bin?.takeAside(it) }
                    val from = childOf(archiveRoot, item.source)
                    // Off the caller's thread - see the note in `Vfs.copyNode`.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        vfs.openRead(from).use { input ->
                            runCatching { vfs.openWrite(to) }.onFailure { e ->
                                binned?.let { b -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { bin?.restore(b, CollisionChoice.SKIP) } } }
                                throw e
                            }.getOrThrow().useWhole { output ->
                                val buf = ByteArray(64 * 1024)
                                var shown = bytes
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    output.write(buf, 0, n)
                                    bytes += n
                                    if (bytes - shown >= SHOW_EVERY) { shown = bytes; show() }
                                }
                            }
                        }
                    }
                }.onSuccess { done++; written += to }
                    .onFailure { bytes = startBytes + item.size.coerceAtLeast(0) }
                    .onFailure {
                        failed += dest to FileOperations.readable(it)
                        ActionGate.fromFailure(FileAction.CREATE_FILE, into, it, vfs.isRemote(into))
                            ?.let { d -> denials += d }
                    }
            }
        } catch (e: Throwable) {
            // Cancelled or failed half way, and the half that landed is real. Not announcing it
            // would leave exactly the files a person is most likely to go looking for invisible.
            announce(written)
            ledger.fail(id, FileOperations.readable(e))
            retry()
            return OpResult(done, failed + (archiveRoot to FileOperations.readable(e)), denials)
        }

        // Announced from the successes only, and after the loop rather than per file: a
        // thousand-file archive would otherwise wake the scanner a thousand times for a folder
        // it is about to be told about anyway.
        announce(written)
        landedTop(id, into, plan, failed.map { it.first }.toSet())

        val skips = if (clashes.skipped > 0) ", ${clashes.skipped} skipped" else ""
        if (failed.isEmpty()) {
            ledger.finish(id, "$done file(s)$skips")
        } else {
            ledger.fail(id, "${failed.size} failed, $done succeeded$skips")
            retry()
        }
        return OpResult(done, failed, denials, skipped = clashes.skipped)
    }

    /**
     * Whether an archive member holds what is on the disk already. Read whole only while small: the
     * end of a large compressed member costs the whole member, and a wrong "different" only asks.
     */
    private suspend fun sameMember(archiveRoot: VPath, item: PlannedItem, there: VNode): Boolean {
        if (item.size < 0 || item.size != there.size || item.size > SAME_CAP) return false
        val from = vfs.stat(childOf(archiveRoot, item.source)) ?: return false
        return ClashRules.same(vfs, from, there)
    }

    /** Every asked clash in [item]'s folder, for the list and for "Do this for all". */
    private suspend fun askedBeside(archiveRoot: VPath, into: VPath, plan: ExtractPlan, item: PlannedItem): List<ClashItem> {
        val folder = item.path.substringBeforeLast('/', "")
        return plan.items.filter { !it.isDir && it.collides != null && it.path.substringBeforeLast('/', "") == folder }
            .take(LIST_CAP)
            .mapNotNull { p ->
                val there = runCatching { vfs.stat(childOf(into, p.path)) }.getOrNull()?.takeIf { !it.isDir } ?: return@mapNotNull null
                // it was in the list. it's not in the zip
                val from = runCatching { vfs.stat(childOf(archiveRoot, p.source)) }.getOrNull() ?: return@mapNotNull null
                ClashItem(from, there, sameMember(archiveRoot, p, there))
            }
    }

    /** Walk a relative path down from [base], one segment at a time. */
    /**
     * The top level of what came out, under the names the plan chose (KEEP BOTH already renamed
     * them), for the row's Open location. A top-level item whose own write failed is left out;
     * a folder counts when anything under it was planned to be written.
     */
    private fun landedTop(id: Long, into: VPath, plan: ExtractPlan, failed: Set<VPath>) {
        val top = LinkedHashMap<String, Boolean>()
        for (item in plan.items) {
            if (item.collides == CollisionChoice.SKIP) continue
            val segs = item.path.split('/').filter { it.isNotEmpty() }
            val first = segs.firstOrNull() ?: continue
            val dir = segs.size > 1 || item.isDir
            top[first] = (top[first] ?: false) || dir
        }
        val made = top.entries.map { (name, dir) -> into.child(name) to dir }.filter { (p, _) -> p !in failed }
        ledger.landed(id, into.toString(), made.map { (p, dir) -> p.toString() to dir })
    }

    private fun childOf(base: VPath, relative: String): VPath =
        relative.split('/').filter { it.isNotEmpty() }.fold(base) { acc, seg -> acc.child(seg) }

    private companion object {
        const val SCAN_CAP = 20_000
        const val SCAN_DEPTH = 12

        /** How many bytes between two progress reports inside one file. */
        const val SHOW_EVERY = 512L * 1024

        /** The largest member read whole to call it the same file as the one there. */
        const val SAME_CAP = 4L * 1024 * 1024

        /** How many clashes of one folder the list shows; "Do this for all" still covers the rest. */
        const val LIST_CAP = 500
    }
}
