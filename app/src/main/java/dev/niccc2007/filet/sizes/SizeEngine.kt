package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.browser.FolderTotal
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

/**
 * The one engine behind every folder size: rows, Details, the selection's total and Disk map read
 * what it keeps.
 *
 * It reads one folder at a time and never a tree: each listing replaces that folder's record in
 * the [store], which adds the difference to every folder above it. Readers run in parallel (up to
 * [SizePace.workers]); every change to the store goes through one lock, so the arithmetic never
 * sees two writers. A listing that took longer than a newer one for the same folder - the pane
 * listed it meanwhile - is dropped rather than written over the newer facts.
 *
 * A re-read replaces and never subtracts, so a file deleted while a measure runs cannot leave a
 * total short: the folder's next listing simply does not have it.
 */
class SizeEngine(
    private val store: SizeStore,
    private val lister: suspend (VPath) -> Listing,
    private val scope: CoroutineScope,
    private val pace: () -> SizePace = { SizePace(2, SizeClass.entries.toSet()) },
    /**
     * A folder's time and inode now, or null when it is gone: one stat that stands in for a
     * listing when a kept record is checked. Null when the backend cannot say, and then every
     * check is a listing.
     */
    private val stat: (suspend (VPath) -> DirCheck.Stat?)? = null,
    /** What each backend allows; a root its policy does not measure unasked is never queued so. */
    private val policy: (VPath) -> SizePolicy = { SizePolicy.of(dev.niccc2007.filet.vfs.Sizing.LOCAL) },
    /** Runs after each refresh of the watched figures: the kept store's write-behind. */
    private val onTick: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    /** How often watched figures are refreshed while work runs. */
    private val tickMs: Long = 250,
) {
    /** What reading one folder gave. */
    sealed interface Listing {
        data class Read(val entries: List<DirFacts.Entry>, val mtime: Long = 0, val inode: Long = 0) : Listing

        /** The folder is not there any more. */
        data object Gone : Listing

        /** The folder would not be listed: no permission, or the backend failed. */
        data object Refused : Listing
    }

    private val lock = Any()
    private val queue = SizeQueue()
    private val inFlight = HashSet<VPath>()
    private var seq = 0L

    /** Roots of a measure by hand: everything under them is listed again, never just checked. */
    private val forced = HashSet<VPath>()

    /** The sequence number of the last listing written for each folder this run. */
    private val applied = HashMap<VPath, Long>()

    private val watched = HashMap<VPath, MutableStateFlow<FolderTotal>>()

    /** Watched figures nobody collected at the last refresh: dropped if still so at the next. */
    private val quiet = HashSet<VPath>()
    private val wake = MutableStateFlow(0L)
    private val dirty = MutableStateFlow(0L)
    private val workers = ArrayList<Job>()

    /** Folders read by this engine, for the scoped re-measure test and the bench line. */
    @Volatile var reads = 0L
        private set

    // ── reading figures ──

    /**
     * [path]'s figure as it moves. Refreshed at most every [tickMs] while work runs, and
     * deduplicated, so a running measure moves a row a few times a second rather than per folder.
     */
    fun watch(path: VPath): StateFlow<FolderTotal> = synchronized(lock) {
        watched.getOrPut(path) { MutableStateFlow(stateOf(path)) }
    }

    /** [path]'s figure now. Never touches storage. */
    fun total(path: VPath): FolderTotal = synchronized(lock) { stateOf(path) }

    /** The bytes beneath [path] when its record is complete, for a size sort; null otherwise. */
    fun known(path: VPath): Long? = synchronized(lock) {
        store.get(path)?.sub?.takeIf { it.complete }?.bytes
    }

    // ── asking for work ──

    /** Rows on screen, counted, so two panes showing one folder keep it wanted until both let go. */
    private val shown = LinkedHashMap<VPath, Int>()

    /**
     * [path]'s row is on screen; the figure is wanted at [SizeClass.VISIBLE] until the returned
     * function runs. Rows call it once they have stayed put a moment, so a fling asks for nothing.
     */
    fun show(path: VPath): () -> Unit {
        synchronized(lock) {
            shown.remove(path)?.let { shown[path] = it + 1 } ?: run { shown[path] = 1 }
            declareShown()
        }
        poke()
        var released = false
        return {
            synchronized(lock) {
                if (!released) {
                    released = true
                    val n = (shown[path] ?: 1) - 1
                    if (n <= 0) shown.remove(path) else shown[path] = n
                    declareShown()
                }
            }
        }
    }

    /** Called holding [lock]. The newest row shown is served first. */
    private fun declareShown() {
        queue.demand(SizeClass.VISIBLE, shown.keys.reversed().filter { SizeClass.VISIBLE in policy(it).unasked })
    }

    /**
     * [path]'s Details are open: what is due beneath it is read, as a measure by hand, without
     * reading again what is already checked. See [remeasure] for the forced kind.
     */
    fun ask(path: VPath) {
        synchronized(lock) { queue.want(path, SizeClass.EXPLICIT) }
        poke()
    }

    /** Whether [path] is measured without being asked by hand: false for a network folder. */
    fun measuresUnasked(path: VPath): Boolean = SizeClass.VISIBLE in policy(path).unasked

    /**
     * What Details shows for [path]: the record mapped onto the sheet's own shape, with the
     * largest thing directly inside it. Null when nothing has been read there.
     */
    fun tally(path: VPath): Pair<dev.niccc2007.filet.browser.FolderTally, Long>? = synchronized(lock) {
        val r = store.get(path) ?: return null
        if (r.state == DirState.UNLISTED && r.sub.files == 0L && r.sub.bytes == 0L) return null
        var largestName: String? = r.facts.large.firstOrNull()?.name
        var largestBytes = r.facts.large.firstOrNull()?.bytes ?: 0L
        var largestIsDir = false
        for (name in store.children(path)) {
            val b = store.get(path.child(name))?.sub?.bytes ?: continue
            if (b > largestBytes) {
                largestName = name
                largestBytes = b
                largestIsDir = true
            }
        }
        val t = dev.niccc2007.filet.browser.FolderTally(
            files = r.sub.files,
            folders = r.sub.folders,
            bytes = r.sub.bytes,
            directFiles = r.facts.files,
            directFolders = r.facts.folders,
            largestName = largestName,
            largestBytes = largestBytes,
            largestIsDir = largestIsDir,
            unreadable = (r.sub.blocked + r.sub.unsized).toInt(),
            sharedLinks = 0,
        )
        t to r.listedAt
    }

    /** The roots of [cls] are now exactly [roots]; see [SizeQueue.demand]. */
    fun demand(cls: SizeClass, roots: List<VPath>) {
        val allowed = roots.filter { cls in policy(it).unasked }
        synchronized(lock) { queue.demand(cls, allowed) }
        poke()
    }

    /**
     * Reads [folder]'s subtree again, every folder in it, keeping the old figures on screen as
     * last known until each is replaced. Nothing outside the subtree is read.
     */
    fun remeasure(folder: VPath) {
        synchronized(lock) {
            store.uncheck(folder)
            queue.want(folder, SizeClass.EXPLICIT)
            forced += folder
        }
        poke()
    }

    /** Stops a measure started by hand. What was read stays; the rest stays last known. */
    fun stop(folder: VPath) {
        synchronized(lock) {
            if (queue.classOf(folder) == SizeClass.EXPLICIT) queue.withdraw(folder)
            forced.remove(folder)
        }
        poke()
    }

    /**
     * A listing somebody else already paid for - the pane on screen, the index crawl - offered so
     * the folder is not read twice. Newer than any read in flight for the same folder.
     */
    fun offer(dir: VPath, listing: Listing) {
        val mine = synchronized(lock) { ++seq }
        apply(dir, listing, mine)
    }

    /**
     * Filet wrote into, or removed from, each of [dirs]: each one that has a record is listed
     * again now, ahead of the queue, so the figure follows Filet's own work within a moment. A
     * folder copied in arrives as an unread folder and is measured when it is on screen.
     */
    fun touched(dirs: Collection<VPath>) {
        val due = synchronized(lock) { dirs.toSet().filter { store.get(it) != null } }
        if (due.isEmpty()) return
        scope.launch {
            for (dir in due) {
                val mine = synchronized(lock) { ++seq }
                val listing = try {
                    lister(dir)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                apply(dir, listing, mine)
            }
        }
    }

    /**
     * [from] was renamed or moved to [to] by Filet. A folder carries its records with it, so
     * nothing beneath is read again; both parents are listed again for their own files.
     */
    fun moved(from: VPath, to: VPath, isDir: Boolean) {
        if (isDir) synchronized(lock) { store.move(from, to) }
        touched(listOfNotNull(from.parent, to.parent))
        markDirty()
    }

    /** [path] and everything beneath it are gone from the engine: a forgotten drive or remote. */
    fun forget(path: VPath) {
        synchronized(lock) { store.remove(path) }
        markDirty()
    }

    // ── running ──

    /** Starts the readers. Idempotent. */
    fun start(maxWorkers: Int = 2) {
        synchronized(lock) {
            if (workers.any { it.isActive }) return
            workers.clear()
            repeat(maxWorkers) { i -> workers += scope.launch { work(i) } }
            workers += scope.launch { publish() }
        }
    }

    fun close() {
        synchronized(lock) { workers.forEach { it.cancel() } }
    }

    /** Wakes the readers to look for work again: demand changed, or the pace did. */
    fun poke() {
        wake.value = wake.value + 1
    }

    private suspend fun work(index: Int) {
        var seen = -1L
        while (scope.isActive) {
            val now = pace()
            val job = synchronized(lock) { pick(index, now) }
            if (job == null) {
                // Nothing for this reader: wait for a poke, or a second, whichever comes first, so
                // a change of pace is noticed without anybody having to say so.
                val w = wake.value
                // sleep a second unless somebody shouts
                if (w == seen) withTimeoutOrNull(1_000) { wake.first { it != w } }
                seen = wake.value
                continue
            }
            val started = clock()
            if (job.check && check(job)) continue
            val listing = try {
                lister(job.pick.dir)
            } catch (e: kotlinx.coroutines.CancellationException) {
                synchronized(lock) { inFlight.remove(job.pick.dir) }
                throw e
            } catch (_: Exception) {
                Listing.Refused
            }
            reads++
            synchronized(lock) { inFlight.remove(job.pick.dir) }
            apply(job.pick.dir, listing, job.seq)
            poke()
            val duty = if (job.pick.cls.urgent) now.urgentDuty else now.backgroundDuty
            val rest = SizePace.restMs(clock() - started, duty)
            if (rest > 0) delay(rest)
        }
    }

    /** [check] when a stat may stand in for the listing: a kept record nobody forced a re-read of. */
    private data class Task(val pick: SizeQueue.Pick, val seq: Long, val check: Boolean)

    /**
     * Checks [job]'s kept record with one stat. True when that settled it - unchanged and marked
     * checked, or gone - and false when the folder needs listing after all.
     */
    private suspend fun check(job: Task): Boolean {
        val dir = job.pick.dir
        val now = try {
            stat!!.invoke(dir)
        } catch (e: kotlinx.coroutines.CancellationException) {
            synchronized(lock) { inFlight.remove(dir) }
            throw e
        } catch (_: Exception) {
            return false
        }
        val verdict = synchronized(lock) {
            val record = store.get(dir) ?: return false
            DirCheck.decide(record, now, clock()).also { if (it == DirCheck.Verdict.KEEP) store.confirm(dir) }
        }
        return when (verdict) {
            DirCheck.Verdict.KEEP -> {
                synchronized(lock) { inFlight.remove(dir) }
                markDirty()
                poke()
                true
            }
            DirCheck.Verdict.GONE -> {
                synchronized(lock) { inFlight.remove(dir) }
                apply(dir, Listing.Gone, job.seq)
                poke()
                true
            }
            DirCheck.Verdict.RELIST -> false
        }
    }

    /** The next folder for reader [index] under [now]. Called holding [lock]. */
    private fun pick(index: Int, now: SizePace): Task? {
        if (index >= now.workers) return null
        // Background work runs on the first reader only, so it never takes more than one.
        val allowed = if (index == 0) now.allowed else now.allowed.filterTo(HashSet()) { it.urgent }
        forced.retainAll { queue.classOf(it) == SizeClass.EXPLICIT }
        val pick = queue.next(allowed, due = ::dueUnder, busy = { root -> inFlight.any { root.contains(it) } }) ?: return null
        inFlight += pick.dir
        val record = store.get(pick.dir)
        val check = stat != null && record != null && record.state == DirState.LISTED && !record.checked &&
            forced.none { it.contains(pick.dir) }
        return Task(pick, ++seq, check)
    }

    /** The first folder due a read under [root] that nobody is reading now. Called holding [lock]. */
    private fun dueUnder(root: VPath): VPath? {
        if (store.get(root) == null) return root.takeIf { it !in inFlight }
        return store.due(root, inFlight.size + 1).firstOrNull { it !in inFlight }
    }

    /** Writes one listing, unless a newer one for the same folder is already written. */
    private fun apply(dir: VPath, listing: Listing, mine: Long) {
        synchronized(lock) {
            val last = applied[dir]
            if (last != null && last > mine) return
            applied[dir] = mine
            val at = clock()
            when (listing) {
                is Listing.Read -> {
                    val depth = dir.segments.size
                    val chain = chainOf(dir, listing.inode)
                    val folders = listing.entries
                        .filter { it.isDir && LoopRule.descends(it.inode, chain, depth + 1) }
                        .map { it.name }
                    store.put(dir, DirFacts.of(listing.entries, listing.mtime, listing.inode), folders, at)
                }
                Listing.Gone -> store.remove(dir)
                Listing.Refused -> store.block(dir, at)
            }
        }
        markDirty()
    }

    /** The inodes of [dir] and every folder above it that has one. Called holding [lock]. */
    private fun chainOf(dir: VPath, own: Long): List<Long> {
        val out = ArrayList<Long>()
        if (own != 0L) out += own
        var at = dir.parent
        while (at != null) {
            store.get(at)?.facts?.inode?.takeIf { it != 0L }?.let { out += it }
            at = at.parent
        }
        return out
    }

    private fun markDirty() {
        dirty.value = dirty.value + 1
    }

    /** Moves the watched figures, at most once a tick. */
    private suspend fun publish() {
        var seen = -1L
        while (scope.isActive) {
            val d = dirty.value
            if (d == seen) {
                dirty.first { it != d }
                continue
            }
            seen = d
            refresh()
            runCatching { onTick() }
            delay(tickMs)
        }
    }

    /** Recomputes every watched figure now. */
    fun refresh() {
        synchronized(lock) {
            val drop = ArrayList<VPath>()
            for ((path, flow) in watched) {
                flow.value = stateOf(path)
                val unread = flow.subscriptionCount.value == 0 && !queueCovers(path)
                if (!unread) quiet.remove(path) else if (!quiet.add(path)) drop += path
            }
            // A figure nobody has collected for two refreshes is not kept moving; the next watch
            // makes it again. Two, so a watch whose collector has not started yet is not dropped.
            drop.forEach {
                watched.remove(it)
                quiet.remove(it)
            }
        }
    }

    private fun queueCovers(path: VPath) = queue.covering(path) != null

    /** Called holding [lock]. */
    private fun stateOf(path: VPath): FolderTotal {
        val record = store.get(path)
        val sub = record?.sub
        val running = queue.covering(path) != null && (record == null || sub!!.open > 0 || sub.unchecked > 0)
        val checked = sub != null && sub.unchecked == 0L
        return FolderState.of(record, checked, running, rechecks = policy(path).checked)
    }

    /** For tests: true when nothing is in flight and nothing allowed is due. */
    fun idle(): Boolean = synchronized(lock) {
        inFlight.isEmpty() && queue.roots().keys.none { root -> dueUnder(root) != null && queue.classOf(root) in pace().allowed }
    }
}
