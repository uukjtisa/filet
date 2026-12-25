package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.ActionGate
import dev.niccc2007.filet.vfs.Denial
import dev.niccc2007.filet.vfs.FileAction
import dev.niccc2007.filet.vfs.Progress
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.provider.ArchiveFormat
import dev.niccc2007.filet.vfs.provider.ArchiveKind
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.provider.ArchiveSource
import dev.niccc2007.filet.vfs.provider.ArchiveWriter
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.SplitSink
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What the clipboard holds and what pasting it should do. */
enum class PendingOp { COPY, MOVE }


/**
 * The outcome of a batch: partial success is the common case and must be reportable.
 *
 * [denials] are the failures that were REFUSALS rather than faults - a read-only share, an
 * archive, a host that said no. They are also listed in [failed], so a caller that only knows
 * how to report failures still reports them; a caller that can show a dialogue shows one.
 * Separating them is what lets a refusal read as an answer instead of an error.
 */
data class OpResult(
    val succeeded: Int,
    val failed: List<Pair<VPath, String>>,
    val denials: List<Denial> = emptyList(),
    /**
     * Where each item that succeeded ended up, by where it started. A paste renames on a clash
     * by default, so the destination folder plus the old name is a guess that is wrong exactly
     * when two files share a name; the clipboard follows a move by this map instead.
     */
    val landed: Map<VPath, VPath> = emptyMap(),
    /** What happened beyond the items, in words for the message that ends the job: "originals deleted". */
    val note: String? = null,
    /** What a delete moved to the bin instead of deleting, for its Undo. */
    val binned: List<dev.niccc2007.filet.bin.BinItem> = emptyList(),
    /** Files left where they were because their name was taken and Skip was the answer. Not failures. */
    val skipped: Int = 0,
) {
    val ok: Boolean get() = failed.isEmpty()

    /** The refusal to put in front of somebody. One dialogue, not one per file. */
    val denial: Denial? get() = denials.firstOrNull()
}

/**
 * The long-running file operations, with progress and honest partial results.
 *
 * Separate from the ViewModel because these are the parts that must keep working when the
 * screen is gone, and because a copy that reports "done" after failing on file 300 of 900 is
 * the single most damaging bug a file manager can have. Every batch returns what actually
 * succeeded and what did not.
 */
class FileOperations(
    private val vfs: Vfs,
    private val ledger: JobLedger,
    /**
     * Starts work outside whatever screen asked for it, for Retry and Run again on an activity
     * row. Null in tests, which then offer neither.
     */
    private val relaunch: ((suspend () -> Unit) -> Unit)? = null,
    /**
     * Asked before a copy or move with the paths it reads and writes; what it hands back is
     * closed when the batch ends. The app holds the Locker open this way for a batch that touches
     * it, so a lock asked for half way through waits for the batch instead of failing the rest of
     * it. Null for a batch that needs nothing held, and always in tests.
     */
    private val holdOpen: (List<VPath>) -> AutoCloseable? = { null },
    /**
     * Told where each item of a move went, old path to new, once the batch ends: whatever keeps
     * paths of its own (the playlists) follows them. Null work in tests.
     */
    private val moved: (Map<VPath, VPath>) -> Unit = {},
    /**
     * Keeps the phone and its Wi-Fi awake for a copy or move that touches another device, with
     * its Activity row in the transfer notification, until what it hands back is closed. The app
     * supplies the transfer keep-alive; a test supplies nothing.
     */
    private val transferHold: (jobId: Long) -> AutoCloseable? = { null },
    /**
     * Where a delete goes first: every user delete asks it what it can take, moves that there,
     * and deletes for good only what it cannot. Null in tests and for a delete that must not
     * keep anything, which then deletes for good as before.
     */
    private val bin: dev.niccc2007.filet.bin.Bins? = null,
    /** Who answers a taken name (the app's dialogue); null in tests, where a taken name keeps both. */
    private val clashAsker: ClashAsker? = null,
    /**
     * Told about every path this class writes or removes.
     *
     * A callback rather than a Context, because what has to happen is an Android media-index
     * call and this class is the part that must keep working with no screen attached. The app
     * supplies [dev.niccc2007.filet.media.MediaAnnounce]; a test supplies nothing.
     *
     * Bug identified: a file Filet wrote was on the disk and absent from the gallery, because
     * the gallery reads MediaStore and MediaStore only learns of a file when an app announces
     * it. That is true of everything written here, and of everything deleted here too - an
     * unannounced delete leaves the gallery showing a thumbnail for a file that is gone.
     */
    private val announce: (List<VPath>) -> Unit = {},
) {

    /**
     * Whether [action] may be attempted on [path], asked before anything is touched.
     *
     * Costs nothing - it reads what the backend declares - and catches every refusal that is
     * knowable without a round trip: an archive, an APK, a volume with no write access. What it
     * cannot catch is a host that accepts the connection and refuses the individual write, which
     * is why [ActionGate.fromFailure] exists and why both produce the same [Denial].
     */
    private fun permit(action: FileAction, path: VPath): Denial? = vfs.permit(action, path)

    /** Work that follows a job without holding up its end (a bin's trim). */
    private val after = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** How long each stage of a delete took, for its one log line: a slow delete says where. */
    private class DeleteClock {
        private val began = System.nanoTime()
        private var last = began
        private val laps = ArrayList<Pair<String, Long>>()
        fun lap(what: String) {
            val now = System.nanoTime()
            laps += what to (now - last) / 1_000_000
            last = now
        }
        fun words(): String {
            val moves = laps.filter { it.first == "move" }.map { it.second }
            val rest = laps.filter { it.first != "move" }.joinToString(", ") { "${it.first} ${it.second}ms" }
            val m = if (moves.isEmpty()) "" else ", moves ${moves.sum()}ms (${moves.joinToString("/")})"
            return "$rest$m, total ${(System.nanoTime() - began) / 1_000_000}ms"
        }
    }

    /**
     * @param clashes what a taken name does: asked by default (Skip, Replace, Keep both), one
     *   question at a time, while everything without a clash goes on. The same [Clashes] goes into
     *   the Retry, so nothing answered is asked again.
     */
    suspend fun copy(items: List<VPath>, into: VPath, clashes: Clashes = Clashes.asking(clashAsker)): OpResult {
        permit(FileAction.CREATE_FILE, into)?.let { return refused(items, it) }
        return batch(items, "Copying", into, FileAction.CREATE_FILE, JobKind.COPY, { again -> copy(again, into, clashes) }, clashes = clashes) { src, prog, pending ->
            place(src, into, clashes, JobKind.COPY, pending, items, null) { s, i, name -> vfs.copy(s, i, name, prog).path }
        }
    }

    /**
     * A move needs BOTH ends: somewhere to put it, and permission to take it away.
     *
     * Checking only the destination is how a move across a boundary becomes a copy that reports
     * success and leaves the original behind - or worse, is attempted and half done. The source
     * check is per item because a selection can span volumes.
     */
    suspend fun move(items: List<VPath>, into: VPath, clashes: Clashes = Clashes.asking(clashAsker)): OpResult {
        permit(FileAction.CREATE_FILE, into)?.let { return refused(items, it) }
        items.firstNotNullOfOrNull { permit(FileAction.DELETE, it) }?.let { return refused(items, it) }
        // Run again only retries what failed: what moved is no longer where it was.
        return batch(items, "Moving", into, FileAction.CREATE_FILE, JobKind.MOVE, { again -> move(again, into, clashes) }, retryOnly = true, clashes = clashes) { src, prog, pending ->
            place(src, into, clashes, JobKind.MOVE, pending, items, null) { s, i, name ->
                when {
                    pending == null -> vfs.move(s, i, name, prog).path
                    // Into an archive the copy is only there once the archive is written, at the end
                    // of the batch. The original goes after that and never before.
                    i.scheme == ArchiveProvider.SCHEME && !sameArchive(s, i) ->
                        vfs.copy(s, i, name, prog).path.also { pending.removeAfter += s }
                    else -> vfs.move(s, i, name, prog).path
                }
            }
        }
    }

    /**
     * Copy each of [items] into the folder it already lives in.
     *
     * The name is worked out per item against what is in that folder AT THAT MOMENT, and the
     * result is added to the set as it goes - so duplicating three files in one gesture cannot
     * hand two of them the same name, which listing once up front would.
     */
    suspend fun duplicate(items: List<VPath>): OpResult {
        val parent = items.firstOrNull()?.parent ?: return OpResult(0, emptyList())
        permit(FileAction.CREATE_FILE, parent)?.let { return refused(items, it) }

        // Every long operation registers the coroutine it runs on, which is what puts a Stop
        // on its activity row. Stopping leaves whatever was done already and says so - these
        // all check for cancellation between items, so the row reports a real count rather
        // than pretending the work unwound itself.
        val id = ledger.start(
            "Copying ${items.size} item(s)", parent.name,
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = parent.toString(),
            kind = JobKind.COPY,
            from = parent.toString(),
            to = parent.toString(),
            totalItems = items.size,
            pausable = true,
        )
        val failed = ArrayList<Pair<VPath, String>>()
        val denials = ArrayList<Denial>()
        val made = ArrayList<VPath>()
        val taken = HashSet<String>()
        runCatching { vfs.list(parent).forEach { taken += it.name } }

        var done = 0
        // Bytes of the copies already finished; each copy counts from zero.
        var before = 0L
        for (src in items) {
            ledger.checkpoint(id)
            ledger.progress(id, (done + failed.size) / items.size.toFloat(), src.name, doneItems = done + failed.size, doneBytes = before)
            val name = dev.niccc2007.filet.browser.DuplicateName.of(src.name, taken)
            var moved = 0L
            runCatching {
                withContext(Dispatchers.IO) {
                    // moving a file should not be this hard
                    vfs.copy(src, parent, name) { p ->
                        moved = p.done
                        val within = if (p.total > 0) p.done.toFloat() / p.total else 0f
                        ledger.progress(
                            id, (done + failed.size + within) / items.size, p.currentName,
                            doneItems = done + failed.size, doneBytes = before + p.done,
                        )
                    }
                }
            }.onSuccess {
                done++
                before += moved
                taken += name
                made += parent.child(name)
            }.onFailure {
                failed += src to readable(it)
                ActionGate.fromFailure(FileAction.CREATE_FILE, parent, it, vfs.isRemote(parent))
                    ?.let { d -> denials += d }
            }
        }
        recordLanded(id, parent, made)
        report(id, done, failed)
        offerAgain(id) { duplicate(items) }
        announce(made)
        return OpResult(done, failed, denials)
    }

    /**
     * Tell the row what the work made, under the names it landed with, so its Open location
     * selects them (see JobLedger.landed). Only a single result is looked at, to know whether
     * it is a folder (Open folder) or a file (Open).
     */
    private suspend fun recordLanded(id: Long, into: VPath, made: Collection<VPath>) {
        if (made.isEmpty()) return
        val dir = if (made.size == 1) runCatching { vfs.stat(made.first())?.isDir == true }.getOrDefault(false) else true
        ledger.landed(id, into.toString(), made.map { it.toString() to dir })
    }

    /**
     * Put Retry or Run again on a finished row: the same work, started outside the screen that
     * asked, as a row of its own. Nothing when there is no way to start work - a test.
     */
    private fun offerAgain(id: Long, block: suspend () -> Unit) {
        val r = relaunch ?: return
        ledger.runAgainWith(id) { r(block) }
    }

    /** Everything refused for the same reason, before anything was touched. */
    private fun refused(items: List<VPath>, denial: Denial) =
        OpResult(0, items.map { it to denial.short }, listOf(denial))

    /** The same, for an operation that produces one thing rather than a batch. */
    private fun refused(item: VPath, denial: Denial) = refused(listOf(item), denial)

    /**
     * What a batch written at its end - into or out of an archive - leaves to do once it is
     * written, or to undo when it is not.
     */
    private class Pending {
        /** Originals of a move into an archive, deleted once it is written. */
        val removeAfter = ArrayList<VPath>()

        /** Files a move out of an archive is replacing, set aside, with the names they had. */
        val parked = ArrayList<Pair<VPath, String>>()
    }

    /**
     * [src] into [into] by [put] (a copy or a move, given the name to write under or null for its
     * own), with a taken name decided by [c]. Null when it was skipped.
     *
     * A folder onto a folder of one name merges and is never asked about: only files with one name
     * are. [siblings] are the items going into [into] in this job, so the question can name every
     * clash still ahead in that folder ("1 of 12") and offer the list of them.
     */
    private suspend fun place(
        src: VPath,
        into: VPath,
        c: Clashes,
        kind: JobKind,
        pending: Pending?,
        siblings: List<VPath>,
        merging: String?,
        put: suspend (VPath, VPath, String?) -> VPath,
    ): VPath? {
        val there = vfs.stat(into.child(src.name)) ?: return put(src, into, null)
        // Pasted into its own folder: a copy is a second one beside it, never a question about itself;
        // a move there has nothing to do.
        if (there.path == src) return if (kind == JobKind.MOVE) src else put(src, into, vfs.uniqueChild(into, src.name).name)
        val from = vfs.stat(src) ?: throw VfsException.NotFound(src)
        if (from.isDir && there.isDir) return merge(from, there.path, c, kind, pending, put)
        val ahead = siblings.dropWhile { it != src }.ifEmpty { listOf(src) }
        val choice = c.decide(
            ClashItem(from, there), c.job, kind, into, merging,
            beforeAsk = { ledger.waiting(c.job, Clashes.ASKING) },
        ) { Clashes.scan(vfs, into, ahead) }
        return when (choice) {
            CollisionChoice.KEEP_BOTH -> put(src, into, vfs.uniqueChild(into, src.name).name)
            CollisionChoice.OVERWRITE -> replace(src, into, there, pending, put)
            CollisionChoice.SKIP -> {
                c.skipped++
                // A move of a file that is there already has nothing left to do but take it away;
                // to the Bin, so a wrong "same" costs nothing.
                if (kind == JobKind.MOVE && pending == null && ClashRules.same(vfs, from, there)) toBin(from)
                null
            }
        }
    }

    /** [from]'s items into [dest], a folder of the same name: each one placed, its own clashes asked. */
    private suspend fun merge(
        from: VNode,
        dest: VPath,
        c: Clashes,
        kind: JobKind,
        pending: Pending?,
        put: suspend (VPath, VPath, String?) -> VPath,
    ): VPath {
        val children = vfs.list(from.path).map { it.path }
        val skippedBefore = c.skipped
        for (child in children) {
            ledger.checkpoint(c.job)
            place(child, dest, c, kind, pending, children, from.path.name, put)
        }
        // A move leaves nothing behind: the folder it emptied goes too, unless something in it was skipped.
        if (kind == JobKind.MOVE && c.skipped == skippedBefore) {
            if (pending == null) runCatching { if (vfs.list(from.path).isEmpty()) vfs.delete(from.path, recursive = true) }
            else if (dest.scheme == ArchiveProvider.SCHEME && !sameArchive(from.path, dest)) pending.removeAfter += from.path
        }
        return dest
    }

    /**
     * [src] in place of [there]. What is there goes to the Bin first where the place has one, and comes
     * back if the new one can't be written; elsewhere it is set aside under a hidden name and deleted only
     * once the new one is in. Never deleted first: a failed copy then lost both.
     */
    private suspend fun replace(
        src: VPath,
        into: VPath,
        there: VNode,
        pending: Pending?,
        put: suspend (VPath, VPath, String?) -> VPath,
    ): VPath {
        val name = there.path.name
        val inArchive = into.scheme == ArchiveProvider.SCHEME || src.scheme == ArchiveProvider.SCHEME
        val binned = if (inArchive) null else bin?.takeAside(there)
        if (binned != null) {
            return try {
                put(src, into, null)
            } catch (e: Throwable) {
                withContext(NonCancellable) { runCatching { bin?.restore(binned, CollisionChoice.SKIP) } }
                throw e
            }
        }
        // Set aside without telling the relocation listeners: a playlist must not follow a file being replaced.
        val aside = into.child(vfs.uniqueChild(into, ".$name.replaced").name)
        if (vfs.moveAside(there.path, aside) == null) vfs.rename(there.path, aside.name)
        // Out of an archive the batch can still fail after this item; the batch puts it back then.
        if (pending != null && src.scheme == ArchiveProvider.SCHEME && into.scheme != ArchiveProvider.SCHEME) {
            pending.parked += aside to name
            return put(src, into, null)
        }
        val landed = try {
            put(src, into, null)
        } catch (e: Throwable) {
            withContext(NonCancellable) { runCatching { vfs.moveAside(aside, there.path) ?: vfs.rename(aside, name) } }
            throw e
        }
        runCatching { vfs.delete(aside, recursive = true) }
        return landed
    }

    /** [n] into the Bin where its place has one; left where it is otherwise. */
    private suspend fun toBin(n: VNode) {
        bin?.takeAside(n)
    }

    /**
     * Deletes [items]: to the bin what it can take, and for good what it cannot or when [forGood]
     * (the delete question's "Delete permanently"). The same permission check either way - a bin
     * move is still a delete to the place the item leaves.
     */
    /**
     * [toBin]: what the delete question sent to the bin, or null when no question was shown. An
     * item in it is moved to the bin or left where it was, never deleted for good ([BinRules.fate]).
     */
    suspend fun delete(items: List<VPath>, forGood: Boolean = false, toBin: Set<VPath>? = null): OpResult {
        items.firstNotNullOfOrNull { permit(FileAction.DELETE, it) }?.let { return refused(items, it) }
        val b = bin
        if (b != null && !forGood) return deleteViaBin(b, items, toBin)
        val id = ledger.start(
            "Deleting ${items.size} item(s)",
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            kind = JobKind.DELETE,
            from = items.firstOrNull()?.parent?.toString().orEmpty(),
            totalItems = items.size,
            pausable = true,
        )
        if (items.isNotEmpty() && items.all { sameArchive(it, items.first()) }) return deleteInArchive(id, items)
        val failed = ArrayList<Pair<VPath, String>>()
        val removed = ArrayList<VPath>()
        var done = 0
        val denials = ArrayList<Denial>()
        for (p in items) {
            ledger.checkpoint(id)
            ledger.progress(id, done / items.size.toFloat(), p.name, doneItems = done + failed.size)
            runCatching { withContext(Dispatchers.IO) { vfs.delete(p, recursive = true) } }
                .onSuccess { done++; removed += p }
                .onFailure {
                    failed += p to readable(it)
                    ActionGate.fromFailure(FileAction.DELETE, p, it, vfs.isRemote(p))
                        ?.let { d -> denials += d }
                }
        }
        report(id, done, failed)
        // Retry only: what was deleted is gone, so there is nothing to run again.
        if (failed.isNotEmpty()) offerAgain(id) { delete(failed.map { it.first }) }
        // Announced even though it is gone - that is how the media index drops it, and an
        // unannounced delete is a thumbnail in the gallery for a file that no longer exists.
        announce(removed)
        return OpResult(done, failed, denials)
    }

    /**
     * The bin's half of [delete]: each item the bin can take is moved there; the rest, and only
     * those the delete question named as such, go for good. An item whose move fails at the last
     * moment (another mount under the same drive) is left where it was and reported, never
     * deleted - the question said it would be kept.
     */
    private suspend fun deleteViaBin(b: dev.niccc2007.filet.bin.Bins, items: List<VPath>, toBin: Set<VPath>?): OpResult {
        val clock = DeleteClock()
        val id = ledger.start(
            "Deleting ${items.size} item(s)",
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            kind = JobKind.DELETE,
            from = items.firstOrNull()?.parent?.toString().orEmpty(),
            totalItems = items.size,
            pausable = true,
        )
        // Planned once the job shows, not before: the plan walks every folder to check it against
        // the bin's cap, and a walk of a network folder left the delete invisible until it ended.
        ledger.progress(id, 0f, "Measuring", doneItems = 0)
        clock.lap("start")
        // Side by side: one round trip each on a network drive, and nothing depends on the order.
        val nodes = kotlinx.coroutines.coroutineScope {
            // ask about every file at once. sorry disk
            items.map { p -> async(Dispatchers.IO) { runCatching { vfs.stat(p) }.getOrNull() } }.awaitAll().filterNotNull()
        }
        clock.lap("stat")
        val plans = b.plan(nodes) { dev.niccc2007.filet.browser.humanSize(it) }.associateBy { it.node.path }
        clock.lap("plan")
        val binned = ArrayList<dev.niccc2007.filet.bin.BinItem>()
        val failed = ArrayList<Pair<VPath, String>>()
        val removed = ArrayList<VPath>()
        val denials = ArrayList<Denial>()
        var done = 0
        // One archive's members: copied out to the bin, then gone from the archive in one rewrite
        // (deleteInArchive ends the job itself). A member the archive kept is not deleted, so its
        // copy in the bin goes again.
        val zip = dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME
        if (items.isNotEmpty() && items.all { it.scheme == zip && sameArchive(it, items.first()) }) {
            for (p in items) plans[p]?.takeIf { it.toBin }?.let { pl -> runCatching { withContext(Dispatchers.IO) { b.moveIn(pl) } }.getOrNull()?.let { binned += it } }
            val r = deleteInArchive(id, items)
            val kept = r.failed.map { it.first.toString() }.toSet()
            binned.filter { it.original in kept }.forEach { b.purge(it) }
            return r.copy(binned = binned.filter { it.original !in kept })
        }
        for (p in items) {
            ledger.checkpoint(id)
            ledger.progress(id, done / items.size.toFloat(), p.name, doneItems = done + failed.size)
            val plan = plans[p]
            if (plan != null && plan.toBin) {
                val went = runCatching { withContext(Dispatchers.IO) { b.moveIn(plan) } }
                clock.lap("move")
                // Refused by the place itself: its reason, not the bin's (a file open on the PC, one
                // Windows keeps for itself). A delete for good would be refused the same way.
                went.exceptionOrNull()?.let { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failed += p to readable(e)
                    ActionGate.fromFailure(FileAction.DELETE, p, e, vfs.isRemote(p))?.let { d -> denials += d }
                    continue
                }
                val item = went.getOrNull()
                if (item == null) { failed += p to "it could not go to the bin, so it was left where it was"; continue }
                // A member of an archive was copied out; it still has to leave the archive.
                if (p.scheme == zip) {
                    val gone = runCatching { withContext(Dispatchers.IO) { vfs.delete(p, recursive = true) } }
                    if (gone.isFailure) { b.purge(item); failed += p to readable(gone.exceptionOrNull()!!); continue }
                }
                done++; binned += item
                continue
            }
            val fate = dev.niccc2007.filet.bin.BinRules.fate(toBin = false, asked = toBin?.let { p in it })
            if (fate == dev.niccc2007.filet.bin.BinRules.Fate.LEAVE) {
                failed += p to (plan?.refusal?.kept ?: "it could not go to the bin, so it was left where it was")
                continue
            }
            runCatching { withContext(Dispatchers.IO) { vfs.delete(p, recursive = true) } }
                .onSuccess { done++; removed += p }
                .onFailure {
                    failed += p to readable(it)
                    ActionGate.fromFailure(FileAction.DELETE, p, it, vfs.isRemote(p))?.let { d -> denials += d }
                }
        }
        report(id, done, failed)
        if (failed.isNotEmpty()) offerAgain(id) { delete(failed.map { it.first }, toBin = toBin) }
        announce(removed)
        // The limits hold after every move in: the oldest go first, a drive at a time. After the
        // job, not in it: reading a network bin whole is a request per item it holds, and the
        // folder's refresh and the Undo message waited for it.
        val tops = binned.map { it.top }.distinct()
        if (tops.isNotEmpty()) after.launch { for (top in tops) runCatching { b.trim(VPath.parse(top)) } }
        dev.niccc2007.filet.log.FiletLog.i("delete") { "${items.size} to the bin: ${clock.words()}, ${binned.size} in, ${failed.size} failed" }
        return OpResult(done, failed, denials, binned = binned)
    }

    /**
     * [items] deleted from one archive in one rewrite of it, all of them or none.
     *
     * Deleting twelve files from a 7z one at a time is twelve rewrites of the whole archive; and
     * stopped at the fifth, it leaves an archive that is neither the one there was nor the one
     * asked for.
     */
    private suspend fun deleteInArchive(id: Long, items: List<VPath>): OpResult {
        val archive = archiveName(items.first())
        var at: VPath? = null
        val written = runCatching {
            vfs.batch(items.first(), onCommit = { f -> ledger.progress(id, f, "Writing $archive", doneItems = items.size) }) {
                for ((i, p) in items.withIndex()) {
                    ledger.checkpoint(id)
                    ledger.progress(id, i / items.size.toFloat(), p.name, doneItems = i)
                    try {
                        vfs.delete(p, recursive = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        at = p
                        throw e
                    }
                }
            }
        }
        written.exceptionOrNull()?.let { cause ->
            if (cause is CancellationException) throw cause
            val r = nothingDone(id, items, archive, at, cause, "nothing was deleted", FileAction.DELETE, items.first())
            offerAgain(id) { delete(items) }
            return r
        }
        report(id, items.size, emptyList())
        announce(items)
        return OpResult(items.size, emptyList())
    }

    /**
     * Pack [items] into an archive at [dest], in [format].
     *
     * Streams entry by entry through the VFS, so the source can be an SD card over SAF and the
     * destination internal storage without either side being special-cased. The format writers
     * live in `core-vfs` beside the readers, because a writer that stores a member path the
     * reader normalises differently produces an archive Filet itself cannot browse.
     *
     * 7z is the one that cannot go straight out: its writer seeks back to build an index, so
     * it is built in the cache and moved into place. That is slower and uses the space twice,
     * which is why it is not the default.
     */
    suspend fun compress(
        items: List<VNode>,
        dest: VPath,
        format: ArchiveFormat,
        scratch: (String) -> VPath,
        options: ArchiveOptions = ArchiveOptions.NONE,
        /** Delete [items] once the archive reads back whole with every file in it. See [CompressCleanup]. */
        deleteOriginals: Boolean = false,
    ): OpResult {
        val into = dest.parent ?: dest
        permit(FileAction.CREATE_FILE, into)?.let { return refused(dest, it) }
        // With its coroutine, so the row can be stopped. Compressing is the longest thing
        // this app does - an LZMA2 pass over a folder of video is minutes - and it was the one
        // operation with no way to call it off short of killing the app.
        val id = ledger.start(
            "Compressing ${items.size} item(s)", dest.name,
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = dest.toString(),
            kind = JobKind.COMPRESS,
            from = items.firstOrNull()?.path?.parent?.toString().orEmpty(),
            to = dest.toString(),
            pausable = true,
        )
        // The writer reports each entry as it starts it, on the IO thread, which is where a
        // pause holds - between one member and the next.
        //
        // Bug identified here: that was the only report, with no fraction, so a compression ran
        // under a bar that slid back and forth for minutes and never said how far it had got or
        // how long was left. The total is known before the first byte is written - every member
        // is listed with its size first - and every member is read through [counted], so the bar
        // moves by bytes read, inside a large file as well as between files.
        var entries = 0
        var current = ""
        val counted = ReadCount()
        val report: () -> Unit = {
            val total = counted.total
            ledger.progress(
                id, if (total > 0) counted.read.get().toFloat() / total else null, current,
                doneItems = entries, doneBytes = counted.read.get(), totalBytes = total.takeIf { it > 0 },
            )
        }
        counted.onStep = report
        val onEntry: (String) -> Unit = { name ->
            ledger.holdIfPaused(id)
            entries++
            current = name
            report()
        }
        val failed = ArrayList<Pair<VPath, String>>()
        var count = 0
        var filesIn = 0
        // Every part of a split archive, so a failure removes all of them. See SplitPublish.
        val parts = SplitPublish(vfs)
        try {
            // Bug identified here: `ArchiveWriter.writeToPath` - the 7z branch below - ran on
            // whatever dispatcher the caller was on, and the view model launches into
            // viewModelScope, which is the main one. So compressing to 7z did the entire
            // LZMA2 pass on the thread that draws, and the app was unresponsive from the tap
            // until the archive existed. The progress row it was writing to the whole time
            // never got a frame to draw in.
            //
            // The stream branch beside it was already dispatched, which is why this survived
            // review: the two branches looked alike and only one of them was safe. Everything
            // in here is dispatched now rather than the one call, so the next branch added
            // cannot be wrong in the same way. The VFS calls do not need it - the providers
            // dispatch their own IO - but being inside it costs nothing and removes the
            // question.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val sources = ArrayList<ArchiveSource>(items.size * 4)
            for (node in items) {
                currentCoroutineContext().ensureActive()
                runCatching { collect(node, node.name, sources, counted) }
                    .onSuccess { count++ }
                    .onFailure { failed += node.path to readable(it) }
            }
            counted.total = sources.sumOf { if (it.isDir) 0L else it.size.coerceAtLeast(0L) }
            filesIn = sources.count { !it.isDir }
            report()
            val partBytes = options.splitBytes?.takeIf { it > 0 }
            val padding = partBytes?.let { SplitSink.paddingFor(counted.total, it) } ?: 3
            if (ArchiveWriter.needsRealFile(format, options)) {
                // 7z seeks back through what it has written to build its index, so it cannot
                // go straight down a VFS stream, and a split zip is a set of files zip4j opens
                // itself. Built in app-private scratch space, then copied into place - which is
                // also why neither is the default.
                val tmp = scratch(dest.name)
                val os = vfs.osPath(tmp)
                    ?: throw VfsException.Unsupported("Nowhere to build a ${format.label} on this device.")
                val zipSet = format.kind == ArchiveKind.ZIP && partBytes != null
                try {
                    ArchiveWriter.writeToPath(format, os, sources, options, onEntry)
                    // Off the caller's thread - see the note in `Vfs.copyNode`. An archive
                    // written to a mounted share is a socket write like any other.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        when {
                            zipSet -> parts.zipVolumes(tmp, dest)
                            partBytes != null -> parts.numbered(dest, partBytes, padding) { out ->
                                vfs.openRead(tmp).use { it.copyTo(out) }
                            }
                            else -> vfs.openWrite(dest).useWhole { out ->
                                vfs.openRead(tmp).use { it.copyTo(out) }
                            }
                        }
                    }
                } finally {
                    if (zipSet) parts.dropZipScratch(tmp) else runCatching { vfs.delete(tmp) }
                }
            } else {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (partBytes != null) {
                        // A stream split is the finished archive's bytes cut into parts, so it
                        // goes straight to the destination with no copy in scratch.
                        parts.numbered(dest, partBytes, padding) { out ->
                            ArchiveWriter.writeToStream(format, out, sources, options, onEntry)
                        }
                    } else {
                        vfs.openWrite(dest).useWhole { out ->
                            ArchiveWriter.writeToStream(format, out, sources, options, onEntry)
                        }
                    }
                }
            }
            }
        } catch (e: Throwable) {
            // A half-written archive is worse than none: it looks like a file and opens as
            // rubbish. Best effort, because the failure may be that the volume is full. A split
            // one is every part written so far.
            runCatching { vfs.delete(dest) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { parts.abandon() }
            ledger.fail(id, readable(e))
            // The half-written archive was removed, so the same work can simply be done again.
            offerAgain(id) { compress(items, dest, format, scratch, options, deleteOriginals) }
            return OpResult(count, failed + (dest to readable(e)))
        }
        if (!deleteOriginals) {
            report(id, count, failed)
            return OpResult(count, failed)
        }
        return deleteOriginals(id, items, dest, parts.written.firstOrNull() ?: dest, options, count, failed, filesIn)
    }

    /**
     * Compress's last step when its originals are to go: the archive read back with its password,
     * and [items] deleted through [delete] only when every file in it read back whole. Anything
     * less keeps them and says why. See [CompressCleanup].
     */
    private suspend fun deleteOriginals(
        id: Long,
        items: List<VNode>,
        dest: VPath,
        firstPart: VPath,
        options: ArchiveOptions,
        count: Int,
        failed: List<Pair<VPath, String>>,
        filesIn: Int,
    ): OpResult {
        val folder = dest.parent ?: dest
        val blocked = CompressCleanup.blocked(items.map { it.path }, folder, vfs.osPath(folder) != null)
        val report = if (blocked != null || failed.isNotEmpty()) null else vfs.osPath(firstPart)?.let { os ->
            ledger.progress(id, 0f, "Reading the archive back")
            try {
                dev.niccc2007.filet.vfs.provider.PartPaths.readBack(
                    os, options.password,
                    { f -> ledger.progress(id, f, "Reading the archive back") },
                    { false },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        val verdict = CompressCleanup.verdict(blocked, failed.size, filesIn, report)
        if (verdict is CompressCleanup.Verdict.Keep) {
            val note = "originals kept: ${verdict.why}"
            if (failed.isEmpty()) ledger.finish(id, "$count item(s), $note") else report(id, count, failed)
            return OpResult(count, failed, note = note)
        }
        report(id, count, failed)
        // Through the one delete: its permission check, an archive's members in one rewrite, the
        // media index told. Its own row in Activity, after this one.
        val gone = delete(items.map { it.path })
        val note = if (gone.ok) "originals deleted" else "${gone.failed.size} of the originals could not be deleted"
        return OpResult(count, failed, gone.denials, note = note)
    }

    /**
     * Walk a selection into a flat list of members.
     *
     * Folders are emitted before their contents and with an entry of their own, so an empty
     * folder survives the round trip - the one thing a flattened listing usually loses.
     */
    private suspend fun collect(node: VNode, entryPath: String, into: MutableList<ArchiveSource>, counted: ReadCount) {
        currentCoroutineContext().ensureActive()
        if (node.isDir) {
            into += ArchiveSource(entryPath, isDir = true, size = -1L, mtime = node.mtime)
            for (child in vfs.list(node.path)) collect(child, "$entryPath/${child.name}", into, counted)
            return
        }
        val path = node.path
        // Opened when the writer reaches it, which is already inside the dispatch above - but
        // named here too, because a lambda's thread is decided by whoever calls it and that is
        // not visible from where it is written.
        into += ArchiveSource(entryPath, isDir = false, size = node.size, mtime = node.mtime) {
            withContext(Dispatchers.IO) { counted.wrap(vfs.openRead(path)) }
        }
    }

    /**
     * A folder name in [into] that is not taken.
     *
     * Extracting twice used to merge the second archive into the first one's folder, which
     * silently overwrote same-named members. Numbering keeps both.
     */
    private suspend fun uniqueName(into: VPath, base: String): String {
        var n = 1
        while (n < 1000) {
            val candidate = if (n == 1) base else "$base ($n)"
            if (vfs.stat(into.child(candidate)) == null) return candidate
            n++
        }
        return "$base (${System.currentTimeMillis()})"
    }

    /** Copy everything under [archiveRoot] (a mounted archive path) out to [into]. */
    suspend fun extract(archiveRoot: VPath, into: VPath, label: String): OpResult {
        val id = ledger.start(
            "Extracting", label,
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = into.toString(),
            kind = JobKind.EXTRACT,
            from = archiveRoot.toString(),
            to = into.toString(),
            pausable = true,
        )
        val failed = ArrayList<Pair<VPath, String>>()
        var count = 0
        try {
            // The whole suffix, so a .tar.gz extracts into "photos" rather than
            // "photos.tar" - which reads as a step in unwrapping rather than the contents.
            val dest = into.child(uniqueName(into, Archives.baseName(label)))
            if (vfs.stat(dest) == null) vfs.create(dest, isDir = true)
            // One folder made: its row offers Open folder, and Open location beside it.
            ledger.landed(id, into.toString(), listOf(dest.toString() to true))
            // Bug identified here: every member was reported with no fraction, so extracting ran
            // under a bar that never said how far it had got. The members are counted first and
            // each copy reports its own bytes, so the bar moves inside a large member too.
            val children = vfs.list(archiveRoot)
            var before = 0L
            for ((i, child) in children.withIndex()) {
                ledger.checkpoint(id)
                ledger.progress(id, i.toFloat() / children.size.coerceAtLeast(1), child.name, doneItems = count + failed.size, doneBytes = before)
                var moved = 0L
                runCatching {
                    vfs.copy(child.path, dest, onProgress = { p ->
                        moved = p.done
                        val within = if (p.total > 0) p.done.toFloat() / p.total else 0f
                        ledger.progress(
                            id, (i + within) / children.size, p.currentName,
                            doneItems = count + failed.size, doneBytes = before + p.done,
                        )
                    })
                }
                    .onSuccess { count++ }
                    .onFailure { failed += child.path to readable(it) }
                before += moved
            }
        } catch (e: Throwable) {
            ledger.fail(id, readable(e))
            return OpResult(count, failed + (archiveRoot to readable(e)))
        }
        report(id, count, failed)
        return OpResult(count, failed)
    }

    /**
     * @param again the same operation over a list of items, for Retry and Run again.
     * @param retryOnly offer only Retry, over what failed - for an operation whose successes
     *   cannot be done twice.
     */
    /** [batchHeld], with whatever [holdOpen] holds for these paths held until it ends. */
    private suspend fun batch(
        items: List<VPath>,
        verb: String,
        into: VPath,
        action: FileAction,
        kind: JobKind,
        again: suspend (List<VPath>) -> OpResult,
        retryOnly: Boolean = false,
        clashes: Clashes? = null,
        each: suspend (VPath, ((Progress) -> Unit), Pending?) -> VPath?,
    ): OpResult {
        val held = holdOpen(items + into)
        try {
            return batchHeld(items, verb, into, action, kind, again, retryOnly, clashes, each)
        } finally {
            runCatching { held?.close() }
        }
    }

    private suspend fun batchHeld(
        items: List<VPath>,
        verb: String,
        into: VPath,
        action: FileAction,
        kind: JobKind,
        again: suspend (List<VPath>) -> OpResult,
        retryOnly: Boolean = false,
        /** A copy's or a move's answers to taken names; its [each] returns null for a skipped item. */
        clashes: Clashes? = null,
        /**
         * One item. The [Pending] is there only when the batch is written at its end - into an
         * archive, or a move out of one - and takes what has to wait for that.
         */
        each: suspend (VPath, ((Progress) -> Unit), Pending?) -> VPath?,
    ): OpResult {
        val id = ledger.start(
            "$verb ${items.size} item(s)", into.name,
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = into.toString(),
            kind = kind,
            from = items.firstOrNull()?.parent?.toString().orEmpty(),
            to = into.toString(),
            totalItems = items.size,
            pausable = true,
        )
        clashes?.let { it.job = id; it.count = items.size; it.skipped = 0 }
        // A copy over the network is the one the screen going off used to kill. Closed when
        // this batch ends however it ends, so the phone is let go with the last transfer.
        val keep = if (vfs.isRemote(into) || items.any { vfs.isRemote(it) }) runCatching { transferHold(id) }.getOrNull() else null
        try {
            return batchRun(id, items, into, action, kind, again, retryOnly, clashes, each)
        } finally {
            runCatching { keep?.close() }
        }
    }

    private suspend fun batchRun(
        id: Long,
        items: List<VPath>,
        into: VPath,
        action: FileAction,
        kind: JobKind,
        again: suspend (List<VPath>) -> OpResult,
        retryOnly: Boolean,
        clashes: Clashes?,
        each: suspend (VPath, ((Progress) -> Unit), Pending?) -> VPath?,
    ): OpResult {
        if (into.scheme == ArchiveProvider.SCHEME) {
            return intoArchive(id, items, into, action, again, retryOnly, each).withSkips(clashes)
        }
        if (kind == JobKind.MOVE && items.isNotEmpty() && items.all { sameArchive(it, items.first()) }) {
            return outOfArchive(id, items, into, action, again, each).withSkips(clashes)
        }
        val failed = ArrayList<Pair<VPath, String>>()
        // Both ends of every item: where it landed, and where it came from. The source matters
        // because a move leaves nothing behind and the index has to be told that too.
        val touched = ArrayList<VPath>()
        val at = LinkedHashMap<VPath, VPath>()
        val denials = ArrayList<Denial>()
        var done = 0
        // Bytes of the items already finished; the copy counts each item from zero.
        var before = 0L
        for (src in items) {
            ledger.checkpoint(id)
            var file = ""
            var moved = 0L
            runCatching {
                each(src, { p ->
                    // A pause holds when the next file inside a folder starts, so a folder of
                    // a thousand photos pauses within one photo rather than at the end of it.
                    if (p.currentName != file) {
                        file = p.currentName
                        ledger.holdIfPaused(id)
                    }
                    moved = p.done
                    val within = if (p.total > 0) (p.done.toFloat() / p.total) else 0f
                    ledger.progress(
                        id, (done + failed.size + within) / items.size, p.currentName,
                        doneItems = done + failed.size, doneBytes = before + p.done,
                    )
                }, null)
            }.onSuccess { landed ->
                // Null from a copy or a move is a Skip: left where it was, neither done nor failed.
                if (landed != null || clashes == null) {
                    done++
                    touched += src
                    landed?.let { touched += it; at[src] = it }
                }
            }.onFailure {
                failed += src to readable(it)
                // A host can accept the connection and still refuse one file. Declared
                // capabilities cannot know that, so it is caught on the way out instead.
                ActionGate.fromFailure(action, into, it, vfs.isRemote(into))
                    ?.let { d -> denials += d }
            }
            before += moved
        }
        recordLanded(id, into, at.values)
        report(id, done, failed, clashes?.skipped ?: 0)
        when {
            failed.isNotEmpty() -> offerAgain(id) { again(failed.map { it.first }) }
            !retryOnly -> offerAgain(id) { again(items) }
        }
        // Partial batches announce too: the items that succeeded were genuinely written, and
        // those are exactly the ones the gallery would otherwise be missing.
        announce(touched)
        if (kind == JobKind.MOVE && at.isNotEmpty()) moved(at)
        return OpResult(done, failed, denials, at, skipped = clashes?.skipped ?: 0)
    }

    /** An archive batch's result with the files its clashes skipped taken out of what it did. */
    private fun OpResult.withSkips(c: Clashes?): OpResult =
        if (c == null || c.skipped == 0) this else copy(succeeded = (succeeded - c.skipped).coerceAtLeast(0), skipped = c.skipped)

    /**
     * [items] into an archive: one rewrite of it, and all of them or none.
     *
     * The first item that fails stops the batch and the archive is left as it was - an archive
     * half-filled by a paste is neither the one there was nor the one asked for - and the report
     * names the item that stopped it. A Stop leaves it as it was too.
     */
    private suspend fun intoArchive(
        id: Long,
        items: List<VPath>,
        into: VPath,
        action: FileAction,
        again: suspend (List<VPath>) -> OpResult,
        retryOnly: Boolean,
        each: suspend (VPath, ((Progress) -> Unit), Pending?) -> VPath?,
    ): OpResult {
        val archive = archiveName(into)
        val landed = ArrayList<VPath>()
        val where = LinkedHashMap<VPath, VPath>()
        val pending = Pending()
        val removeAfter = pending.removeAfter
        var at: VPath? = null
        var before = 0L
        val written = runCatching {
            vfs.batch(into, onCommit = { f -> ledger.progress(id, f, "Writing $archive", doneItems = items.size) }) {
                for ((i, src) in items.withIndex()) {
                    ledger.checkpoint(id)
                    var file = ""
                    var moved = 0L
                    val to = try {
                        each(src, { p ->
                            if (p.currentName != file) {
                                file = p.currentName
                                ledger.holdIfPaused(id)
                            }
                            moved = p.done
                            val within = if (p.total > 0) (p.done.toFloat() / p.total) else 0f
                            ledger.progress(id, (i + within) / items.size, p.currentName, doneItems = i, doneBytes = before + p.done)
                        }, pending)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        at = src
                        throw e
                    }
                    to?.let { landed += it; where[src] = it }
                    before += moved
                }
            }
        }
        written.exceptionOrNull()?.let { cause ->
            if (cause is CancellationException) throw cause
            val r = nothingDone(id, items, archive, at, cause, "nothing was written", action, into)
            offerAgain(id) { again(items) }
            return r
        }
        // Written. Now, and only now, the originals of a move can go.
        val failed = ArrayList<Pair<VPath, String>>()
        val removed = ArrayList<VPath>()
        if (removeAfter.isNotEmpty() && removeAfter.all { sameArchive(it, removeAfter.first()) }) {
            // Out of another archive: its deletes are one rewrite of it too.
            runCatching { vfs.batch(removeAfter.first()) { removeAfter.forEach { vfs.delete(it, recursive = true) } } }
                .onSuccess { removed += removeAfter }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    removeAfter.forEach { failed += it to "copied in, but the original stayed: " + readable(e) }
                }
        } else {
            for (src in removeAfter) {
                runCatching { withContext(Dispatchers.IO) { vfs.delete(src, recursive = true) } }
                    .onSuccess { removed += src }
                    .onFailure { failed += src to "copied in, but the original stayed: " + readable(it) }
            }
        }
        val done = items.size - failed.size
        report(id, done, failed)
        if (!retryOnly) offerAgain(id) { again(items) }
        announce(landed + removed)
        return OpResult(done, failed, landed = where.filterKeys { k -> failed.none { it.first == k } })
    }

    /**
     * [items] moved out of one archive: copied out one by one, then taken out of it in one
     * rewrite, all of them or none.
     *
     * Bug identified here: each item's delete was a rewrite of its own, so moving twenty files
     * out of a large 7z rewrote all of it twenty times. Now the deletes wait for the batch. And
     * a move that fails part way, or is stopped, moves nothing: the archive is left as it was,
     * and the copies already made are removed again - every one of them is still in the archive,
     * so removing them loses nothing and the folder is not left holding half a move.
     */
    private suspend fun outOfArchive(
        id: Long,
        items: List<VPath>,
        into: VPath,
        action: FileAction,
        again: suspend (List<VPath>) -> OpResult,
        each: suspend (VPath, ((Progress) -> Unit), Pending?) -> VPath?,
    ): OpResult {
        val archive = archiveName(items.first())
        val landed = ArrayList<VPath>()
        val where = LinkedHashMap<VPath, VPath>()
        val pending = Pending()
        var at: VPath? = null
        var before = 0L
        val written = runCatching {
            vfs.batch(items.first(), onCommit = { f -> ledger.progress(id, f, "Writing $archive", doneItems = items.size) }) {
                for ((i, src) in items.withIndex()) {
                    ledger.checkpoint(id)
                    var file = ""
                    var moved = 0L
                    val to = try {
                        each(src, { p ->
                            if (p.currentName != file) {
                                file = p.currentName
                                ledger.holdIfPaused(id)
                            }
                            moved = p.done
                            val within = if (p.total > 0) (p.done.toFloat() / p.total) else 0f
                            ledger.progress(id, (i + within) / items.size, p.currentName, doneItems = i, doneBytes = before + p.done)
                        }, pending)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        at = src
                        throw e
                    }
                    to?.let { landed += it; where[src] = it }
                    before += moved
                }
            }
        }
        written.exceptionOrNull()?.let { cause ->
            // Run even when stopped: a Stop is the commonest way here, and a half move is what
            // it must not leave.
            withContext(NonCancellable + Dispatchers.IO) {
                // undo the copy. nothing happened here
                for (p in landed) runCatching { vfs.delete(p, recursive = true) }
                // The copies are gone, so the names are free for what they had replaced.
                for ((aside, name) in pending.parked) {
                    runCatching { vfs.rename(aside, name) }.onFailure {
                        dev.niccc2007.filet.log.FiletLog.w("ops", "a replaced file stayed set aside as " + aside.name)
                    }
                }
            }
            if (cause is CancellationException) throw cause
            val r = nothingDone(id, items, archive, at, cause, "nothing was moved", action, into)
            offerAgain(id) { again(items) }
            return r
        }
        // Moved, so what the move replaced can go.
        withContext(Dispatchers.IO) {
            // the parked ones can go now
            for ((aside, _) in pending.parked) runCatching { vfs.delete(aside, recursive = true) }
        }
        report(id, items.size, emptyList())
        announce(landed + items)
        recordLanded(id, into, where.values)
        return OpResult(items.size, emptyList(), landed = where)
    }

    /**
     * A whole-archive batch that changed nothing: every item reported, the one that stopped it
     * first, so the toast built from the first failure names it.
     */
    private fun nothingDone(
        id: Long,
        items: List<VPath>,
        archive: String,
        at: VPath?,
        cause: Throwable,
        nothing: String,
        action: FileAction,
        where: VPath,
    ): OpResult {
        val why = readable(cause)
        val reason = when {
            at == null -> "$archive could not be written: $why"
            items.size == 1 -> why
            else -> "${at.name}: $why, so $nothing"
        }
        ledger.fail(id, if (at != null && items.size == 1) "${at.name}: $why" else reason)
        val order = listOfNotNull(at) + items.filter { it != at }
        val denials = listOfNotNull(ActionGate.fromFailure(action, where, cause, vfs.isRemote(where)))
        return OpResult(0, order.map { it to reason }, denials)
    }

    private fun sameArchive(a: VPath, b: VPath): Boolean =
        a.scheme == ArchiveProvider.SCHEME && b.scheme == ArchiveProvider.SCHEME &&
            ArchiveProvider.split(a).first == ArchiveProvider.split(b).first

    private fun archiveName(p: VPath): String =
        ArchiveProvider.split(p).first.replace('\\', '/').substringAfterLast('/')

    private fun report(id: Long, done: Int, failed: List<Pair<VPath, String>>, skipped: Int = 0) {
        val skips = if (skipped > 0) ", $skipped skipped" else ""
        if (failed.isEmpty()) ledger.finish(id, "$done item(s)$skips")
        else ledger.fail(id, "${failed.size} failed, $done succeeded$skips")
    }

    companion object {

        fun readable(t: Throwable): String = dev.niccc2007.filet.vfs.provider.net.NetUnreachable.within(t)?.message
            // A damaged archive or member says which and what happened, in its own words.
            ?: generateSequence(t) { it.cause }.filterIsInstance<dev.niccc2007.filet.vfs.provider.ArchiveUnreadable>().firstOrNull()?.message
            ?: when (t) {
            is VfsException.NotFound -> "no longer exists"
            is VfsException.AlreadyExists -> "already exists there"
            // The other device's own words when it gave some: "open in another program".
            is VfsException.AccessDenied -> (t.cause as? dev.niccc2007.filet.vfs.RemoteRefusal)?.message ?: "permission denied"
            is VfsException.NotADirectory -> "not a folder"
            is VfsException.IsADirectory -> "is a folder"
            is VfsException.Unsupported -> t.what
            else -> t.message ?: t::class.simpleName ?: "failed"
        }
    }
}

/**
 * Pick a name that does not collide, the way a desktop does: `report (2).txt`.
 *
 * Refusing a paste because one of forty files collides is the behaviour every user hates;
 * silently overwriting is the behaviour that loses data. This is the third option.
 */
suspend fun Vfs.uniqueChild(dir: VPath, name: String): VPath {
    if (stat(dir.child(name)) == null) return dir.child(name)
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    for (i in 2..999) {
        val candidate = dir.child("$stem ($i)$ext")
        if (stat(candidate) == null) return candidate
    }
    throw VfsException.AlreadyExists(dir.child(name))
}

/**
 * Bytes read through the streams it hands out, for a progress bar that moves inside a file.
 * [onStep] is called at most once per [STEP] bytes, on whichever thread is reading.
 */
internal class ReadCount {
    val read = java.util.concurrent.atomic.AtomicLong(0)
    @Volatile var total: Long = 0
    @Volatile var onStep: () -> Unit = {}
    private val reported = java.util.concurrent.atomic.AtomicLong(0)

    fun wrap(input: java.io.InputStream): java.io.InputStream = object : java.io.FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }
        override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) add(it) }
    }

    private fun add(n: Long) {
        val now = read.addAndGet(n)
        val last = reported.get()
        if (now - last >= STEP && reported.compareAndSet(last, now)) onStep()
    }

    companion object {
        const val STEP = 512L * 1024
    }
}
