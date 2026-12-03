package dev.niccc2007.filet.portal

import android.content.Context
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.link.FiletLink
import dev.niccc2007.filet.link.PortalLink
import dev.niccc2007.filet.nearby.PushRules
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One item of a send, and how it went. [path] is where it came from; [folder] when it was a
 * folder, sent as a zip of [inside] files. [size] is -1 while a folder is still being counted.
 */
data class SentFile(
    val name: String,
    val path: String,
    val size: Long,
    val hosts: List<String>,
    val failed: Boolean,
    val folder: Boolean = false,
    val inside: Int = 0,
)

/** A file of a running send with a piece on its way: how much of it has gone, and to where. */
data class FileGoing(val done: Long, val line: String)

/** A Portal send as the Portal page lists it. [link] is empty while it runs and when it failed. */
data class PortalSend(
    val id: Long,
    val at: Long,
    val expires: Long,
    val link: String,
    val files: List<SentFile>,
    val running: Boolean = false,
    val error: String = "",
    val doneBytes: Long = 0,
    /** While it runs: what it is doing now, in a line. */
    val doing: String = "",
    /** While it runs: the files on their way (by their place in [files]), and the files that are up. */
    val going: Map<Int, FileGoing> = emptyMap(),
    val up: Set<Int> = emptySet(),
    /** Stopped by [Portal.cancel]: no link, kept in the list so it can be sent again. */
    val cancelled: Boolean = false,
    /** What it is called and the message with it, as the receiver sees them. */
    val name: String = "",
    val message: String = "",
    /** The picture, GIF or video shown beside the message. */
    val attachment: PortalAttachment? = null,
    /** Still being written in the send sheet: nothing has gone up, and nothing is saved. */
    val draft: Boolean = false,
    /** Everything went up packed into one zip, named this; empty when items went one by one. */
    val packed: String = "",
    /**
     * The list of files as sent (the manifest, unsealed), and the address it is at, so this phone
     * opens its own link from here instead of asking a host for it.
     */
    val manifest: String = "",
    val listAt: String = "",
    /** A draft's "Pack everything into one zip", kept while its sheet is away for a pick. */
    val oneZip: Boolean = false,
    /** A draft's picture is being copied in: Send waits for it. */
    val adding: Boolean = false,
    /** What the last check found ([Portal.checkSend]), null before one. */
    val report: PortalReport? = null,
) {
    val total: Long get() = files.sumOf { it.size.coerceAtLeast(0) }
    val failed: List<SentFile> get() = files.filter { it.failed }

    /** While it runs, how many of [files] are up: all of them once a packed send's zip is. */
    val upCount: Int get() = if (packed.isNotEmpty()) (if (0 in up) files.size else 0) else up.count { it < files.size }

    /** Its name, or for a send from before sends had names, what it holds. */
    val title: String get() = name.ifEmpty { files.singleOrNull()?.name ?: "${files.size} files" }
}

/**
 * Filet Portal: files sent over the internet. Each send is sealed with its own key, spread over
 * the free hosts that are on, and listed in a sealed manifest; the link carries the manifest's
 * address and the key. The other side opens the link in Filet, sees the files, and downloads.
 */
class Portal(
    private val context: Context,
    private val vfs: Vfs,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val received: VPath,
    private val ledger: JobLedger,
    private val files: dev.niccc2007.filet.data.AppFiles,
    private val selfName: () -> String,
) {
    private val _hosts = MutableStateFlow(readHosts())
    val hosts: StateFlow<Set<PortalHost>> = _hosts.asStateFlow()

    private val _keep = MutableStateFlow(prefs.getString(KEY_KEEP)?.toLongOrNull()?.takeIf { it in KEEPS } ?: 12 * HOUR)
    val keep: StateFlow<Long> = _keep.asStateFlow()

    /**
     * Decision: Scatter is on until it is switched off. It was off until switched on, so a send
     * made without touching it went whole to one host, which read as Scatter not working. Saved
     * as "1" or "0"; anything else, the empty value the off switch used to save included, reads
     * as on.
     */
    private val _scatter = MutableStateFlow(prefs.getString(KEY_SCATTER) != "0")
    val scatter: StateFlow<Boolean> = _scatter.asStateFlow()

    private val _sends = MutableStateFlow(readSends())
    val sends: StateFlow<List<PortalSend>> = _sends.asStateFlow()

    /** How each host did the last time a send used it: true answered, false refused. */
    private val _lastOutcome = MutableStateFlow(PortalRules.outcomesOf(prefs.getString(KEY_HOST_LAST)))
    val lastOutcome: StateFlow<Map<PortalHost, Boolean>> = _lastOutcome.asStateFlow()

    private val _tests = MutableStateFlow<Map<PortalHost, HostTest>>(emptyMap())

    /** Each host's last test, this run of Filet: what its row says, and who a send tries last. */
    val tests: StateFlow<Map<PortalHost, HostTest>> = _tests.asStateFlow()

    private val _testing = MutableStateFlow<Map<PortalHost, Long>>(emptyMap())

    /** The hosts being tested now, each with when its test began (wall clock, for its row's count). */
    val testing: StateFlow<Map<PortalHost, Long>> = _testing.asStateFlow()

    private val _testingAll = MutableStateFlow<Set<PortalHost>>(emptySet())

    /** The hosts a running Test all is waiting on; empty when none is running. */
    val testingAll: StateFlow<Set<PortalHost>> = _testingAll.asStateFlow()

    /** Each host's running test, so a second press joins it instead of starting another. */
    private val testJobs = java.util.concurrent.ConcurrentHashMap<PortalHost, Job>()

    /**
     * Test [host] now: upload [HostTest.NAME] to it, kept for the shortest time it offers, through
     * the same upload a send's piece goes through, and say how it went ([HostTest]). The result
     * counts as the host's last outcome too, the mark its row shows, since it is the newest word
     * on that host. A host already being tested is left to finish, and its test is returned.
     */
    fun test(host: PortalHost): Job {
        testJobs[host]?.takeIf { it.isActive }?.let { return it }
        _testing.update { it + (host to System.currentTimeMillis()) }
        val job = scope.launch(Dispatchers.IO) {
            try {
                val began = android.os.SystemClock.elapsedRealtime()
                val error = try {
                    val link = withTimeoutOrNull(HostTest.LIMIT_MS) {
                        upload(host, HOUR, HostTest.SIZE.toLong(), name = HostTest.NAME) { it.write(HostTest.TEXT) }
                    }
                    if (link == null) HostTest.TimedOut() else null
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
                val result = HostTest.of(System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime() - began, error)
                _tests.update { it + (host to result) }
                noteOutcomes(mapOf(host to result.ok))
            } finally {
                _testing.update { it - host }
            }
        }
        testJobs[host] = job
        return job
    }

    /**
     * Test every host at once, on or off: an off host that passes is one worth turning on. When
     * the last has answered, [onDone] gets what to say ([HostTest.summary]). A Test all already
     * running is left to finish.
     */
    fun testAll(onDone: (String) -> Unit) {
        if (_testingAll.value.isNotEmpty()) return
        val all = PortalHost.offered.toSet()
        _testingAll.value = all
        scope.launch {
            try {
                all.map { test(it) }.forEach { it.join() }
            } finally {
                _testingAll.value = emptySet()
            }
            onDone(HostTest.summary(_tests.value.filterKeys { it in all }, _hosts.value))
        }
    }

    private fun noteOutcomes(m: Map<PortalHost, Boolean>) {
        if (m.isEmpty()) return
        _lastOutcome.value = _lastOutcome.value + m
        prefs.putString(KEY_HOST_LAST, PortalRules.outcomesText(_lastOutcome.value))
    }

    /** Where shared-in files are copied: a send item under it came from another app. */
    private val sharedInRoot: VPath by lazy {
        files.vpath(dev.niccc2007.filet.data.FiletStore.dir(context, dev.niccc2007.filet.data.FiletStore.Area.RECEIVED))
    }

    /** Whether [path] is a copy of something shared in from another app, with no folder of its own here. */
    fun sharedIn(path: VPath): Boolean = sharedInRoot.contains(path) || path == sharedInRoot

    /** Where a send's items came from, for Open location. */
    fun placeOf(s: PortalSend): PortalPlace = PortalRules.place(s.files, ::sharedIn)

    /** Whether [path] is still where it was sent from: the link sheet's "Not there any more". */
    suspend fun exists(path: VPath): Boolean = withContext(Dispatchers.IO) { runCatching { vfs.stat(path) != null }.getOrDefault(false) }

    fun setHost(host: PortalHost, on: Boolean) {
        _hosts.value = if (on) _hosts.value + host else _hosts.value - host
        val (off, optedIn) = PortalHost.saved(_hosts.value)
        prefs.putString(KEY_HOSTS_OFF, off)
        prefs.putString(KEY_HOSTS_IN, optedIn)
    }

    fun setKeep(ms: Long) {
        _keep.value = ms
        prefs.putString(KEY_KEEP, ms.toString())
    }

    fun setScatter(on: Boolean) {
        _scatter.value = on
        prefs.putString(KEY_SCATTER, if (on) "1" else "0")
    }

    /** The hosts a send would use now: on, and keeping files exactly as long as asked. */
    fun usable(): List<PortalHost> = PortalHost.offered.filter { it in _hosts.value && it.keeps(_keep.value) }

    /** Read the sends again: a running one is kept as it is, and the list is drawn afresh. */
    fun reload() {
        val running = _sends.value.filter { it.running || it.draft }
        _sends.value = running + readSends().filter { s -> running.none { it.id == s.id } }
    }

    /** The sends still going, by id, so [cancel] and [delete] can reach them. */
    private val runningJobs = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    /**
     * Stop send [id] now. A piece going up is cut on the spot, not after it: its connection is
     * closed, which ends a write that would otherwise block for minutes. The send stays in the
     * list, marked cancelled, so it can be sent again. Nothing happens for a send that is not
     * running.
     */
    fun cancel(id: Long) {
        val job = runningJobs[id] ?: return
        update(id) { it.copy(running = false, cancelled = true, error = CANCELLED, doing = "", going = emptyMap()) }
        job.cancel()
    }

    /**
     * Remove send [id] from the list and from what is saved, whatever state it is in: running
     * (it is stopped first, as [cancel] does), stuck, failed or finished. The files already on
     * the hosts stay there until the hosts expire them; none of the hosts in use (Litterbox,
     * Uguu, tmpfile.link, pomf.lain.la) gives a way to take one down, and 0x0.st, which did,
     * stopped taking uploads on 2026-11-19. So the link keeps working until it expires, and
     * Delete says so.
     */
    fun delete(id: Long) {
        runningJobs.remove(id)?.cancel()
        synchronized(checking) { checking.remove(id) }?.cancel()
        drafts.remove(id)
        val gone = _sends.value.firstOrNull { it.id == id }
        _sends.value = _sends.value.filterNot { it.id == id }
        gone?.attachment?.let { a -> scope.launch(Dispatchers.IO) { runCatching { vfs.delete(VPath.of("local", a.path)) } } }
        saveSends()
    }

    /** Delete every send in [ids]. */
    fun delete(ids: Collection<Long>) = ids.forEach { delete(it) }

    /** Delete every expired send. */
    fun clearExpired() {
        val now = System.currentTimeMillis()
        delete(_sends.value.filter { PortalRules.shelf(it, now) == PortalShelf.EXPIRED }.map { it.id })
    }

    /** The old name for [delete], kept so callers written against it still work. */
    fun forget(id: Long) = delete(id)

    // ── sending ──

    /**
     * A hold on the Locker vaults [paths] are in (the Locker, or a backup being looked inside), so
     * a send from one goes on to the end when a lock is asked for, and the lock waits. Only those:
     * a send of ordinary files holds nothing, so Lock never waits on it. Empty, not null, when no
     * path is in a vault; null when one is locked, which means it cannot be sent now. Set where
     * the Locker is made.
     */
    @Volatile var lockerHold: ((paths: List<VPath>) -> AutoCloseable?)? = null

    /** Items picked to send, by draft id, until Send or Cancel in the send sheet. */
    private val drafts = java.util.concurrent.ConcurrentHashMap<Long, List<VNode>>()

    /**
     * Start a send of [nodes]: a draft the send sheet fills in (name, message, picture, one zip,
     * how long), with nothing gone up yet. Returns its id; [start] sends it, [discard] drops it.
     * Folders are counted in the background, so the sheet can say how many files and how big.
     */
    fun send(nodes: List<VNode>): Long {
        val id = System.currentTimeMillis()
        drafts[id] = nodes
        val draft = PortalSend(
            id, id, 0, "",
            nodes.map { SentFile(it.name + if (it.isDir) ".zip" else "", it.path.toString(), if (it.isDir) -1 else it.size, emptyList(), false, folder = it.isDir) },
            name = PortalRules.defaultName(nodes.map { it.name }),
            draft = true,
        )
        _sends.value = listOf(draft) + _sends.value
        if (nodes.any { it.isDir }) scope.launch(Dispatchers.IO) {
            nodes.forEachIndexed { i, n ->
                if (!n.isDir) return@forEachIndexed
                val (count, bytes) = runCatching { countFolder(n.path) }.getOrDefault(0 to 0L)
                _sends.value = _sends.value.map { s ->
                    if (s.id != id || !s.draft) s
                    else s.copy(files = s.files.mapIndexed { j, f -> if (j == i) f.copy(size = bytes, inside = count) else f })
                }
            }
        }
        return id
    }

    /** Drop draft [id]: nothing went up, so nothing is left anywhere. */
    fun discard(id: Long) {
        val s = _sends.value.firstOrNull { it.id == id } ?: return
        if (!s.draft) return
        drafts.remove(id)
        _sends.value = _sends.value.filterNot { it.id == id }
        s.attachment?.let { a -> scope.launch(Dispatchers.IO) { runCatching { vfs.delete(VPath.of("local", a.path)) } } }
    }

    /**
     * Keep what draft [id]'s sheet holds - its [name], [message] and [oneZip] - in the draft
     * itself. The sheet calls this before it steps aside for a pick: the sheet leaves the screen
     * while Filet's picker is up, and what was typed would go with it.
     */
    fun keepDraft(id: Long, name: String, message: String, oneZip: Boolean) {
        _sends.value = _sends.value.map {
            if (it.id == id && it.draft) it.copy(name = name, message = message, oneZip = oneZip) else it
        }
    }

    /**
     * Copy the picture, GIF or video at [uri] (from Filet's own picker over another app; see
     * [dev.niccc2007.filet.pick.FiletPick]) into Filet's own storage as draft [id]'s attachment.
     * Returns what went wrong, in a sentence, or null. Copied rather than kept as a uri, because a
     * picker's grant ends with the screen that asked for it and the send runs after.
     */
    suspend fun attach(id: Long, uri: android.net.Uri): String? = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val name = runCatching {
            cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "picture"
        attachFrom(id, name, cr.getType(uri).orEmpty()) { cr.openInputStream(uri) ?: error("unreadable") }
    }

    /**
     * The same, for a file picked in Filet's own window (`BrowserViewModel.pickPortalPicture`):
     * any place Filet can read, a share or a drive included.
     */
    suspend fun attach(id: Long, path: VPath): String? = withContext(Dispatchers.IO) {
        val type = dev.niccc2007.filet.handlers.knownMime(path.name.substringAfterLast('.', "")).orEmpty()
        attachFrom(id, path.name, type) { vfs.openRead(path) }
    }

    /** The one copy behind both doors: the type checked, the size capped, the old picture replaced. */
    private suspend fun attachFrom(id: Long, name: String, type: String, open: suspend () -> java.io.InputStream): String? {
        if (!PortalAttach.shown(type)) return "That is not a picture, GIF or video."
        setAdding(id, true)
        try {
            return copyAttachment(id, name, type, open)
        } finally {
            setAdding(id, false)
        }
    }

    private fun setAdding(id: Long, on: Boolean) {
        _sends.value = _sends.value.map { if (it.id == id && it.draft) it.copy(adding = on) else it }
    }

    private suspend fun copyAttachment(id: Long, name: String, type: String, open: suspend () -> java.io.InputStream): String? = withContext(Dispatchers.IO) {
        val target = files.portalAttachment("$id-" + name.replace(Regex("""[\/:*?"<>|]"""), "_").take(80))
        var total = 0L
        val ok = runCatching {
            open().use { input ->
                vfs.openWrite(target).use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > PortalAttach.MAX) error("too big")
                        o.write(buf, 0, n)
                    }
                }
            }
        }
        if (ok.isFailure) {
            runCatching { vfs.delete(target) }
            return@withContext if (total > PortalAttach.MAX) "That is over ${dev.niccc2007.filet.browser.humanSize(PortalAttach.MAX)}. Pick a smaller picture or a shorter clip."
            else "That could not be read."
        }
        val old = _sends.value.firstOrNull { it.id == id }?.attachment
        _sends.value = _sends.value.map { if (it.id == id && it.draft) it.copy(attachment = PortalAttachment(target.path, name, total, type)) else it }
        old?.let { if (it.path != target.path) runCatching { vfs.delete(VPath.of("local", it.path)) } }
        null
    }

    /** Take the picture off draft [id]. */
    fun detach(id: Long) {
        val a = _sends.value.firstOrNull { it.id == id }?.attachment ?: return
        _sends.value = _sends.value.map { if (it.id == id) it.copy(attachment = null) else it }
        scope.launch(Dispatchers.IO) { runCatching { vfs.delete(VPath.of("local", a.path)) } }
    }

    /**
     * Send draft [id] with its [name] and [message], packed into one zip when [oneZip]. The send
     * then shows on the Portal page as it runs.
     */
    fun start(id: Long, name: String, message: String, oneZip: Boolean) {
        val nodes = drafts.remove(id) ?: return
        val pack = oneZip && (nodes.size > 1 || nodes.any { it.isDir })
        val keepFor = _keep.value
        val hosts = usable()
        val named = name.trim().take(PortalManifest.MAX_NAME).ifEmpty { PortalRules.defaultName(nodes.map { it.name }) }
        _sends.value = _sends.value.map {
            if (it.id != id) it
            else it.copy(
                draft = false, running = true, name = named, message = message.trim().take(PortalManifest.MAX_MESSAGE),
                packed = if (pack) PortalRules.zipName(named) else "",
            )
        }
        run(id, nodes, keepFor, hosts, pack)
    }

    private fun run(id: Long, nodes: List<VNode>, keepFor: Long, hosts: List<PortalHost>, pack: Boolean) {
        // Hosts that failed a test just now start the send at the back.
        val tired = HostTest.tiredNow(_tests.value, System.currentTimeMillis())
        lateinit var job: Job
        job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val temps = ArrayList<VPath>()
            var jobId = -1L
            var keep: AutoCloseable? = null
            val fromLocker = nodes.any { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.path) }
            val hold = if (fromLocker) lockerHold?.invoke(nodes.map { it.path }) else null
            try {
                if (fromLocker && hold == null) error("The Locker is locked. Open it and send again.")
                if (hosts.isEmpty()) error("No host is on that keeps files that long. Turn one on, or keep files for less time.")
                val s0 = _sends.value.first { it.id == id }
                // A folder goes as a zip made first, because a host is told the size before the upload.
                val items: List<PortalItem>
                val counts: List<Int>
                if (pack) {
                    note(id, "Packing everything into ${s0.packed}")
                    val zip = files.portalStage("$id-one.zip", nodes.first().path)
                    temps += zip
                    val inside = vfs.openWrite(zip).buffered().use { zipAll(nodes, it) }
                    items = listOf(PortalItem(s0.packed, zip, vfs.stat(zip)?.size ?: 0L, ""))
                    counts = listOf(inside)
                } else {
                    val made = nodes.mapIndexed { i, n ->
                        if (n.isDir) {
                            note(id, "Packing ${n.name} into a zip")
                            val zip = files.portalStage("$id-${n.name}.zip", n.path)
                            temps += zip
                            val inside = vfs.openWrite(zip).buffered().use { zipFolder(n.path, it) }
                            PortalItem(n.name + ".zip", zip, vfs.stat(zip)?.size ?: 0L, n.path.toString()) to inside
                        } else {
                            val size = if (n.size >= 0) n.size else vfs.stat(n.path)?.size ?: 0L
                            PortalItem(n.name, n.path, size, n.path.toString()) to 0
                        }
                    }
                    items = made.map { it.first }
                    counts = made.map { it.second }
                }
                // The picture goes up as one more item, sealed the same way, and is listed apart.
                val att = s0.attachment?.takeIf { vfs.stat(VPath.of("local", it.path))?.size == it.size }
                val upload = items + listOfNotNull(att?.let { PortalItem(it.name, VPath.of("local", it.path), it.size, "") })
                val total = upload.sumOf { it.size }
                if (!pack) update(id) { s -> s.copy(files = items.mapIndexed { i, it -> SentFile(it.name, it.origin, it.size, emptyList(), false, folder = nodes[i].isDir, inside = counts[i]) }) }
                else update(id) { s -> s.copy(files = s.files.mapIndexed { i, f -> if (f.size < 0) f.copy(size = 0) else f }) }
                jobId = ledger.start(
                    title = "Sending ${s0.name.ifEmpty { if (items.size == 1) items.first().name else "${items.size} files" }}",
                    subtitle = "with Filet Portal",
                    source = "Portal",
                    cancel = job,
                    kind = JobKind.UPLOAD,
                    totalItems = upload.size,
                )
                keep = dev.niccc2007.filet.transfer.TransferKeepAlive.of(context).hold(jobId)
                val key = PortalCrypto.newKey()
                val plan = PortalPlan.plan(upload.map { it.size }, hosts, _scatter.value)
                var shown = -SHOW_EVERY
                var shownUp = -1
                val sent = PortalUpload(
                    key = key,
                    keepFor = keepFor,
                    items = upload,
                    plan = plan,
                    open = { path, offset -> vfs.openReadAt(path, offset) },
                    // Called one at a time by the lanes (PortalUpload.tell), so these counts are safe.
                    onProgress = { p ->
                        // Counted over the files sent, not the picture that goes with them.
                        val doing = PortalProgress.atOnce(p.atOnce, p.up.count { it < items.size }, items.size)
                        _sends.update { all ->
                            all.map { s ->
                                if (s.id != id || !s.running) s
                                else s.copy(
                                    doneBytes = p.done, going = p.going, up = p.up, doing = doing,
                                    // A file no host took says so on its row at once, not when the send ends.
                                    files = if (pack || p.lost.isEmpty()) s.files else s.files.mapIndexed { i, f -> if (i in p.lost && !f.failed) f.copy(failed = true) else f },
                                )
                            }
                        }
                        // Activity's card: every half megabyte, and whenever a file is up.
                        if (p.done - shown >= SHOW_EVERY || p.done < shown || p.done >= total || p.up.size != shownUp) {
                            shown = p.done
                            shownUp = p.up.size
                            val name = p.going.keys.minOrNull()?.let { upload[it].name } ?: doing
                            ledger.progress(jobId, if (total > 0) p.done.toFloat() / total else null, name, doneItems = p.up.size, doneBytes = p.done, totalBytes = total)
                        }
                    },
                    upload = { host, keep, length, onAnswering, body -> upload(host, keep, length, onAnswering, body = body) },
                    tired = tired,
                    log = { warn, line -> if (warn) dev.niccc2007.filet.log.FiletLog.w("Portal", line) else dev.niccc2007.filet.log.FiletLog.i("Portal", line) },
                ).run()
                val parts = sent.parts
                val used = sent.used
                val failed = sent.failed
                val refused = sent.refused
                val attAt = if (att != null) upload.lastIndex else -1
                val okFiles = items.indices.filter { it !in failed }
                if (okFiles.isEmpty()) error("No host took the files. Check the connection, or turn on another host.")
                val now = System.currentTimeMillis()
                val manifest = PortalManifest(
                    selfName(), now, PortalRules.expiresAt(now, keepFor),
                    okFiles.map { i -> ManifestFile(items[i].name, items[i].size, parts[i].orEmpty(), counts[i]) },
                    name = s0.name,
                    message = s0.message,
                    attachment = if (att != null && attAt !in failed) ManifestAttachment(att.name, att.size, att.type, parts[attAt].orEmpty()) else null,
                )
                note(id, "Sending the list of files")
                val sealed = PortalCrypto.sealBytes(key, manifest.json().toByteArray())
                // The list goes to two hosts, so a receiver asks both and the faster one answers.
                // One slow host was enough to leave the receive sheet on "Opening the list" for
                // most of a minute, for a list of a few hundred bytes.
                val lists = ArrayList<Pair<PortalHost, String>>()
                for (host in PortalPlan.listOrder(hosts, refused, tired)) {
                    val where = runCatching { upload(host, keepFor, sealed.size.toLong()) { it.write(sealed) } }.getOrNull()
                    // A cancel ends the send here too, rather than reading as every host refusing.
                    currentCoroutineContext().ensureActive()
                    if (where != null) lists += host to where
                    if (lists.size == 2) break
                }
                if (lists.isEmpty()) error("No host took the list of files, so there is no link. Try again.")
                val listHosts = lists.map { it.first }
                val link = PortalLink(lists[0].second, PortalCrypto.keyText(key), lists.getOrNull(1)?.second.orEmpty()).link().web()
                noteOutcomes(PortalRules.outcomes(hosts, used.values.flatten() + listHosts, refused))
                update(id) { s ->
                    s.copy(
                        // Every host used keeps files exactly this long (PortalHost.keeps), so this
                        // is when the whole send ends, not when its first piece does.
                        at = now, expires = PortalRules.expiresAt(now, keepFor), link = link, running = false, doing = "", going = emptyMap(),
                        manifest = manifest.json(), listAt = lists[0].second,
                        files = if (pack) s.files.map { f -> f.copy(hosts = used[0].orEmpty().map { h -> h.label }, failed = 0 in failed) }
                        else items.mapIndexed { i, it -> SentFile(it.name, it.origin, it.size, used[i].orEmpty().map { h -> h.label }, i in failed, folder = nodes[i].isDir, inside = counts[i]) },
                    )
                }
                val bad = items.indices.count { it in failed }
                ledger.finish(jobId, if (bad == 0) "Link ready on the Portal page" else "$bad of ${items.size} did not go · Portal page")
            } catch (e: Throwable) {
                val stopped = e is kotlinx.coroutines.CancellationException
                val why = if (stopped) CANCELLED else e.message ?: "could not be sent"
                update(id) { it.copy(running = false, cancelled = stopped, error = why, doing = "", going = emptyMap()) }
                if (jobId >= 0) { if (stopped) ledger.cancel(jobId) else ledger.fail(jobId, why) }
            } finally {
                runningJobs.remove(id)
                withContext(NonCancellable) { temps.forEach { runCatching { vfs.delete(it) } } }
                hold?.close()
                keep?.close()
            }
        }
        runningJobs[id] = job
        job.start()
    }

    /**
     * Send again, as a new send with its own link and the same name and message: the files of
     * [send] that failed, or [all] of them. Goes straight up: the sheet was filled in the first
     * time. The failed send leaves the list when [all].
     */
    fun resend(send: PortalSend, all: Boolean = false) {
        if (all) delete(send.id)
        scope.launch(Dispatchers.IO) {
            val nodes = (if (all) send.files else send.failed).mapNotNull { f -> runCatching { vfs.stat(VPath.parse(f.path)) }.getOrNull() }
            if (nodes.isEmpty()) return@launch
            val id = send(nodes)
            start(id, send.name, send.message, send.packed.isNotEmpty())
        }
    }

    /** How many files [root] holds, and their bytes, as the send sheet shows a folder. */
    private suspend fun countFolder(root: VPath): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        suspend fun walk(dir: VPath, depth: Int) {
            if (depth > 24) return
            for (kid in vfs.list(dir)) {
                if (kid.isDir) walk(kid.path, depth + 1) else { count++; bytes += kid.size.coerceAtLeast(0) }
            }
        }
        walk(root, 0)
        return count to bytes
    }

    /** Zip [root]'s files into [out]; returns how many went in. */
    private suspend fun zipFolder(root: VPath, out: java.io.OutputStream): Int = withContext(Dispatchers.IO) {
        ZipOutputStream(out).use { zos -> zipInto(zos, root, "", 0) }
    }

    /** Zip every item of [nodes] into one zip: a folder as its own folder in it, a file at the top. */
    private suspend fun zipAll(nodes: List<VNode>, out: java.io.OutputStream): Int = withContext(Dispatchers.IO) {
        ZipOutputStream(out).use { zos ->
            val taken = HashSet<String>()
            var count = 0
            for (n in nodes) {
                // Two items of the same name from different folders both go in, the second renamed.
                val name = PushRules.landName(n.name) { it in taken }.also { taken += it }
                if (n.isDir) count += zipInto(zos, n.path, "$name/", 0)
                else {
                    zos.putNextEntry(ZipEntry(name))
                    vfs.openRead(n.path).use { it.copyTo(zos) }
                    zos.closeEntry()
                    count++
                }
            }
            count
        }
    }

    private suspend fun zipInto(zos: ZipOutputStream, dir: VPath, prefix: String, depth: Int): Int = withContext(Dispatchers.IO) {
        if (depth > 24) return@withContext 0
        var count = 0
        for (kid in vfs.list(dir)) {
            val entry = prefix + kid.name
            if (kid.isDir) {
                count += zipInto(zos, kid.path, "$entry/", depth + 1)
            } else {
                zos.putNextEntry(ZipEntry(entry))
                vfs.openRead(kid.path).use { it.copyTo(zos) }
                zos.closeEntry()
                count++
            }
        }
        count
    }

    private suspend fun upload(
        host: PortalHost,
        keepFor: Long,
        length: Long,
        onAnswering: () -> Unit = {},
        name: String? = null,
        body: (java.io.OutputStream) -> Unit,
    ): String {
        val text = PortalHttp.upload(host.request(keepFor), name ?: randomName(host), length, onAnswering, body)
        return host.answer(text) ?: throw IOException("${host.label} ${HostTest.GAVE_NO_LINK}")
    }

    /** A name that says nothing: the host sees this and ciphertext, never the file's own name. */
    private fun randomName(host: PortalHost): String =
        PortalCrypto.keyText(PortalCrypto.newKey()).take(12).replace('-', 'x').replace('_', 'y') + host.pieceExt

    /**
     * What a running send is doing now. Shown, never saved: a send that stops is gone. An atomic
     * update, as every write to the list while a send runs: its lanes write from their own threads.
     */
    private fun note(id: Long, doing: String) {
        _sends.update { all -> all.map { if (it.id == id) it.copy(doing = doing, going = emptyMap()) else it } }
    }

    private fun update(id: Long, change: (PortalSend) -> PortalSend) {
        _sends.update { all -> all.map { if (it.id == id) change(it) else it } }
        saveSends()
    }

    // ── checking ──

    /** Checks running now, by send. */
    private val checking = HashMap<Long, Job>()

    /** Requests in flight over every check at once ([PortalCheck.AT_ONCE]). */
    private val checkGate = Semaphore(PortalCheck.AT_ONCE)

    /**
     * Check send [id]: ask each copy of its list of files and each of its pieces for their first
     * bytes ([PortalCheck]), filling its report as the answers come, and keep the report with it.
     * A send already being checked is left to finish.
     */
    fun checkSend(id: Long) {
        synchronized(checking) {
            if (checking[id]?.isActive == true) return
            val s = _sends.value.firstOrNull { it.id == id } ?: return
            if (s.link.isEmpty() || s.running || s.draft) return
            checking[id] = scope.launch(Dispatchers.IO) {
                try {
                    runCheck(s)
                } finally {
                    synchronized(checking) { checking.remove(id) }
                }
            }
        }
    }

    /** Check every live send. Expired ones are not checked: their row already says expired. */
    fun checkAll() {
        val now = System.currentTimeMillis()
        _sends.value.filter { PortalRules.shelf(it, now) == PortalShelf.LIVE }.forEach { checkSend(it.id) }
    }

    private suspend fun runCheck(s: PortalSend) {
        val began = System.currentTimeMillis()
        val clock = System.nanoTime()
        val link = FiletLink.parse(s.link)?.let { PortalLink.of(it) }
        if (link == null) {
            update(s.id) { it.copy(report = PortalReport(began, 0, false, emptyList(), emptyList(), emptyList(), failed = "This send's link is damaged, so it could not be checked.")) }
            return
        }
        val lists = link.lists.filter { PortalHost.anyOwns(it) }
        // The kept list is the one that was sealed, so its sealed size is known to the byte.
        val listSize = if (s.manifest.isNotEmpty()) PortalCrypto.sealedSize(s.manifest.toByteArray().size.toLong()) else -1L
        // The report is built here and published whole after each answer: answers arrive on many
        // threads, and a published copy another writer replaced is put right by the next one.
        val lock = Any()
        var report = PortalReport(began, 0, true, lists.map { null }, lists.map { hostOf(it) }, emptyList())
        fun publish(change: (PortalReport) -> PortalReport) {
            val now = synchronized(lock) { change(report).also { report = it } }
            _sends.update { list -> list.map { if (it.id == s.id) it.copy(report = now) else it } }
        }
        publish { it }
        coroutineScope {
            lists.forEachIndexed { i, url ->
                launch {
                    val c = probe(url, listSize)
                    publish { r -> r.copy(lists = r.lists.toMutableList().also { it[i] = c }) }
                }
            }
        }
        // Without a kept copy, the pieces are known only from a copy of the list that is there.
        val manifest = PortalManifest.of(s.manifest)
            ?: if (report.lists.any { it?.found == Found.THERE }) runCatching { look(link) }.getOrNull() else null
        if (manifest == null) {
            if (!report.listGone) publish { r -> r.copy(failed = "The list of files could not be opened, so its pieces were not checked.") }
        } else {
            fun blank(parts: List<ManifestPart>, name: String) = FileCheck(name, parts.map { hostOf(it.url) }, parts.map { null })
            publish { r ->
                r.copy(
                    files = manifest.files.map { blank(it.parts, it.name) },
                    attachment = manifest.attachment?.let { blank(it.parts, it.name) },
                )
            }
            fun FileCheck.answered(i: Int, c: PieceCheck) = copy(pieces = pieces.toMutableList().also { it[i] = c })
            coroutineScope {
                manifest.files.forEachIndexed { fi, f ->
                    f.parts.forEachIndexed { pi, p ->
                        launch {
                            val c = probe(p.url, PortalCrypto.sealedSize(p.length))
                            publish { r -> r.copy(files = r.files.toMutableList().also { it[fi] = it[fi].answered(pi, c) }) }
                        }
                    }
                }
                manifest.attachment?.parts?.forEachIndexed { pi, p ->
                    launch {
                        val c = probe(p.url, PortalCrypto.sealedSize(p.length))
                        publish { r -> r.copy(attachment = r.attachment?.answered(pi, c)) }
                    }
                }
            }
        }
        publish { r -> r.copy(running = false, ms = (System.nanoTime() - clock) / 1_000_000) }
        update(s.id) { it.copy(report = report) }
    }

    /** One piece's answer, at most [PortalCheck.AT_ONCE] at a time over every check. */
    private suspend fun probe(url: String, expected: Long): PieceCheck = checkGate.withPermit {
        val host = PortalHost.entries.firstOrNull { it.owns(url) }
            ?: return@withPermit PieceCheck(Found.NOT_SURE, "is not a Portal host")
        try {
            PortalCheck.verdict(host, PortalHttp.peek(url), expected)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            PortalCheck.failed(e)
        }
    }

    private fun hostOf(url: String): String = PortalHost.entries.firstOrNull { it.owns(url) }?.label ?: "a host"

    // ── sharing again ──

    /**
     * What Share again can do for [s] now ([PortalCheck.again]), or null when its last check found
     * nothing gone. Only what's gone needs every gone piece's file still on this phone and
     * unchanged since the send, and a host on that keeps the send's time.
     */
    suspend fun againFor(s: PortalSend): PortalCheck.Again? = withContext(Dispatchers.IO) {
        val r = s.report?.takeIf { it.anyGone && !it.running } ?: return@withContext null
        val m = PortalManifest.of(s.manifest)
        val (time, hosts) = againHosts(s)
        PortalCheck.again(
            r,
            listKept = m != null,
            lengths = m?.files?.map { f -> f.parts.map { it.length } }.orEmpty(),
            attachment = m?.attachment?.parts?.map { it.length }.orEmpty(),
            blocked = sourcesOf(s, m).map { it.second },
            attachmentBlocked = attachmentBlocked(s, m),
            hostsWhy = if (hosts.isEmpty()) "No host on keeps files ${keptLabel(time)}. Turn one on under Hosts, on the Portal page." else null,
        )
    }

    /**
     * The time Share again keeps new pieces for, and the hosts on that keep it: the send's own
     * time, or for a send whose time is not one of [KEEPS] (one shared again, or made before times
     * were exact) the shortest time that still outlasts it.
     */
    private fun againHosts(s: PortalSend): Pair<Long, List<PortalHost>> {
        val now = System.currentTimeMillis()
        fun on(t: Long) = PortalHost.offered.filter { it in _hosts.value && it.keeps(t) }
        val time = PortalRules.keptFor(s.at, s.expires)
            ?: if (s.expires == NO_END) NO_END
            else KEEPS.filter { it != NO_END && it >= s.expires - now }.let { fits -> fits.firstOrNull { on(it).isNotEmpty() } ?: fits.firstOrNull() }
            ?: (s.expires - now)
        return time to on(time)
    }

    /**
     * Per file of [m], where its bytes are now and null for why, or no place and why not. A file
     * counts as unchanged when its size is the same and it was not modified after the send.
     */
    private suspend fun sourcesOf(s: PortalSend, m: PortalManifest?): List<Pair<VPath?, String?>> {
        if (m == null) return emptyList()
        val sent = s.files.filterNot { it.failed }
        return m.files.mapIndexed { i, mf ->
            val f = sent.getOrNull(i)?.takeIf { s.packed.isEmpty() && sent.size == m.files.size }
            val name = "“${mf.name}”"
            var path: VPath? = null
            val why = when {
                s.packed.isNotEmpty() -> "Everything went in one zip made for the send, and that zip is not kept."
                f == null -> "Filet can't tell which file $name came from."
                f.folder -> "$name went as a zip made for the send, and that zip is not kept."
                f.path.isEmpty() || dev.niccc2007.filet.locker.LockerPaths.isPrivate(f.path) -> "$name is in the Locker."
                else -> {
                    val at = runCatching { VPath.parse(f.path) }.getOrNull()
                    val node = at?.let { runCatching { vfs.stat(it) }.getOrNull() }
                    when {
                        node == null -> "$name is not on this phone any more."
                        node.size != mf.size || node.mtime > s.at -> "$name has changed since it was sent."
                        else -> { path = at; null }
                    }
                }
            }
            path to why
        }
    }

    private suspend fun attachmentBlocked(s: PortalSend, m: PortalManifest?): String? {
        val a = s.attachment ?: return null
        if (m?.attachment == null) return null
        val node = runCatching { vfs.stat(VPath.of("local", a.path)) }.getOrNull()
        return if (node?.size == a.size) null else "The picture with the message is not on this phone any more."
    }

    /**
     * Share [s] again, as a new send with a new link. [onlyGone]: its gone pieces are sealed again
     * from their files at the same offsets, with the send's own key (every blob seals under its own
     * random nonce, so sealing the same bytes again is safe); they go up, and the list of files is
     * written again with their new addresses and sealed with the same key. The new send ends when
     * the old one does, since its other pieces are the old ones. Otherwise, everything again
     * ([resend]).
     *
     * Decision: an old link is never mended. It names where its list is, and every upload gets a
     * new address, so a mended list is a new link anyway.
     */
    fun shareAgain(s: PortalSend, onlyGone: Boolean) {
        if (!onlyGone) {
            resend(s, all = true)
            return
        }
        val id = System.currentTimeMillis()
        _sends.value = listOf(
            s.copy(
                id = id, at = id, link = "", running = true, report = null, error = "", cancelled = false,
                doneBytes = 0, doing = "Getting ready", going = emptyMap(), up = emptySet(), manifest = "", listAt = "",
            ),
        ) + _sends.value
        lateinit var job: Job
        job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var jobId = -1L
            var hold: AutoCloseable? = null
            try {
                val link = FiletLink.parse(s.link)?.let { PortalLink.of(it) } ?: error("This send's link is damaged.")
                val key = PortalCrypto.keyOf(link.key) ?: error("This send's link is damaged.")
                val old = PortalManifest.of(s.manifest) ?: error(PortalCheck.LIST_NOT_KEPT)
                val r = s.report ?: error("Check the send first.")
                val (time, hosts) = againHosts(s)
                if (hosts.isEmpty()) error("No host on keeps files ${keptLabel(time)}. Turn one on under Hosts, on the Portal page.")
                val sources = sourcesOf(s, old)
                fun order(length: Long) =
                    (hosts.filter { it.browserReads } + hosts.filterNot { it.browserReads }).filter { it.maxBytes >= PortalCrypto.sealedSize(length) }
                // One item per file with a gone piece, and the picture; each planned piece remembers
                // which file (-1 for the picture) and which of its pieces it replaces.
                val items = ArrayList<PortalItem>()
                val plan = ArrayList<PlanPart>()
                val replaces = ArrayList<MutableList<Pair<Int, Int>>>()
                fun add(fi: Int, name: String, path: VPath, size: Long, parts: List<ManifestPart>, checked: FileCheck?) {
                    val gone = parts.indices.filter { checked?.pieces?.getOrNull(it)?.found == Found.GONE }
                    if (gone.isEmpty()) return
                    val item = items.size
                    items += PortalItem(name, path, size, path.toString())
                    replaces.add(ArrayList())
                    var offset = 0L
                    parts.forEachIndexed { pi, p ->
                        if (pi in gone) {
                            plan += PlanPart(item, offset, p.length, order(p.length))
                            replaces[item].add(fi to pi)
                        }
                        offset += p.length
                    }
                }
                old.files.forEachIndexed { fi, f ->
                    val checked = r.files.getOrNull(fi)
                    if (checked == null || checked.gone == 0) return@forEachIndexed
                    val path = sources.getOrNull(fi)?.first ?: error(sources.getOrNull(fi)?.second ?: "A file of this send can't be read again.")
                    add(fi, f.name, path, f.size, f.parts, checked)
                }
                val att = s.attachment
                if (old.attachment != null && att != null && (r.attachment?.gone ?: 0) > 0) {
                    attachmentBlocked(s, old)?.let { error(it) }
                    add(-1, att.name, VPath.of("local", att.path), att.size, old.attachment.parts, r.attachment)
                }
                val goneBytes = plan.sumOf { it.length }
                jobId = ledger.start(
                    title = "Sharing ${s.title} again",
                    subtitle = "with Filet Portal",
                    source = "Portal",
                    cancel = job,
                    kind = JobKind.UPLOAD,
                    totalItems = items.size,
                )
                hold = dev.niccc2007.filet.transfer.TransferKeepAlive.of(context).hold(jobId)
                val fresh = HashMap<Pair<Int, Int>, String>()
                val newHosts = HashMap<Int, MutableSet<String>>()
                if (plan.isNotEmpty()) {
                    val sent = PortalUpload(
                        key = key,
                        keepFor = time,
                        items = items,
                        plan = plan,
                        open = { path, offset -> vfs.openReadAt(path, offset) },
                        // Only the count and the bytes: these items are the pieces gone again, not the
                        // send's files, so they are not placed on its rows.
                        onProgress = { p ->
                            val doing = PortalProgress.atOnce(p.atOnce, p.up.size, items.size)
                            val name = p.going.keys.minOrNull()?.let { items[it].name } ?: doing
                            ledger.progress(jobId, if (goneBytes > 0) p.done.toFloat() / goneBytes else null, name, doneItems = p.up.size, doneBytes = p.done, totalBytes = goneBytes)
                            _sends.update { all -> all.map { if (it.id == id && it.running) it.copy(doneBytes = p.done, doing = doing) else it } }
                        },
                        upload = { host, keepFor, length, onAnswering, body -> upload(host, keepFor, length, onAnswering, body = body) },
                        log = { warn, line -> if (warn) dev.niccc2007.filet.log.FiletLog.w("Portal", line) else dev.niccc2007.filet.log.FiletLog.i("Portal", line) },
                    ).run()
                    sent.failed.firstOrNull()?.let { error("No host took ${items[it].name}. Try again later.") }
                    sent.parts.forEach { (item, parts) ->
                        parts.forEachIndexed { k, p -> fresh[replaces[item][k]] = p.url }
                    }
                    sent.used.forEach { (item, used) ->
                        val fi = replaces[item].first().first
                        newHosts.getOrPut(fi) { HashSet() } += used.map { it.label }
                    }
                }
                val now = System.currentTimeMillis()
                val manifest = old.mended(fresh, now)
                val json = manifest.json()
                note(id, "Sending the list of files")
                val sealed = PortalCrypto.sealBytes(key, json.toByteArray())
                val lists = ArrayList<Pair<PortalHost, String>>()
                for (host in PortalPlan.listOrder(hosts, emptyMap())) {
                    val where = runCatching { upload(host, time, sealed.size.toLong()) { it.write(sealed) } }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    if (where != null) lists += host to where
                    if (lists.size == 2) break
                }
                if (lists.isEmpty()) error("No host took the list of files, so there is no link. Try again.")
                val newLink = PortalLink(lists[0].second, link.key, lists.getOrNull(1)?.second.orEmpty()).link().web()
                val sentNames = s.files.filterNot { it.failed }
                update(id) { x ->
                    x.copy(
                        at = now, expires = s.expires, link = newLink, running = false, doing = "", going = emptyMap(),
                        manifest = json, listAt = lists[0].second,
                        files = x.files.map { f ->
                            val fi = sentNames.indexOf(f).takeIf { s.packed.isEmpty() } ?: -1
                            val more = newHosts[fi].orEmpty() + if (s.packed.isNotEmpty()) newHosts[0].orEmpty() else emptySet()
                            if (more.isEmpty()) f else f.copy(hosts = (f.hosts + more).distinct())
                        },
                    )
                }
                ledger.finish(jobId, "New link ready on the Portal page")
            } catch (e: Throwable) {
                val stopped = e is kotlinx.coroutines.CancellationException
                val why = if (stopped) CANCELLED else e.message ?: "could not be sent"
                update(id) { it.copy(running = false, cancelled = stopped, error = why, doing = "", going = emptyMap()) }
                if (jobId >= 0) { if (stopped) ledger.cancel(jobId) else ledger.fail(jobId, why) }
            } finally {
                runningJobs.remove(id)
                hold?.close()
            }
        }
        runningJobs[id] = job
        job.start()
    }

    // ── receiving ──

    /**
     * Open the list of files [link] points at. Throws with a sentence to show.
     *
     * Only the list is fetched here (a few hundred bytes to a few KB), never a file. A send made
     * on this phone opens from the copy kept with it, with no host asked at all. Otherwise every
     * address the link has for the list is asked at once and the first answer wins: one slow host
     * held this sheet on "Opening the list of files" for most of a minute. [onAsking] is told
     * which hosts are being asked, for the sheet to say.
     */
    suspend fun look(link: PortalLink, onAsking: (List<String>) -> Unit = {}): PortalManifest = withContext(Dispatchers.IO) {
        val key = PortalCrypto.keyOf(link.key) ?: throw IOException("This link is damaged.")
        _sends.value.firstOrNull { it.listAt == link.manifest && it.manifest.isNotEmpty() }
            ?.let { own -> PortalManifest.of(own.manifest)?.let { return@withContext it } }
        val urls = link.lists.filter { PortalHost.anyOwns(it) }
        if (urls.isEmpty()) throw IOException("This link points somewhere Filet Portal does not use.")
        onAsking(urls.map { u -> PortalHost.entries.firstOrNull { it.owns(u) }?.label ?: "the host" })
        val sealed = firstAnswer(urls)
            ?: throw IOException("These files are gone: they expired, or the host took them down.")
        val plain = runCatching { PortalCrypto.openBytes(key, sealed) }.getOrElse {
            throw IOException("This link's key does not open these files. Ask for the link again.")
        }
        PortalManifest.of(String(plain)) ?: throw IOException("This send is from a newer Filet, or damaged.")
    }

    /**
     * The first copy of the list any of [urls] gives, or null when every one says it is gone.
     * Each is fetched on its own coroutine in Portal's scope, not this one: a blocking connection
     * does not stop for a cancel, and waiting for the loser would bring the slow host's wait back.
     * Throws the last failure when none answered and not every one said gone.
     */
    private suspend fun firstAnswer(urls: List<String>): ByteArray? {
        val tries = urls.map { u -> scope.async(Dispatchers.IO) { runCatching { PortalHttp.fetchBytes(u, MAX_MANIFEST) } } }
        val left = tries.toMutableList()
        var problem: Throwable? = null
        try {
            while (left.isNotEmpty()) {
                val (done, result) = kotlinx.coroutines.selects.select<Pair<kotlinx.coroutines.Deferred<Result<ByteArray?>>, Result<ByteArray?>>> {
                    left.forEach { d -> d.onAwait { d to it } }
                }
                left.remove(done)
                result.onSuccess { if (it != null) return it }.onFailure { problem = it }
            }
        } finally {
            left.forEach { it.cancel() }
        }
        problem?.let { throw IOException("The host did not answer: ${it.message ?: "no connection"}. Try again.", it) }
        return null
    }

    /**
     * The picture, GIF or video [manifest] carries, fetched and opened into the cache, or null.
     * Kept by the link's key, so opening the same link again shows it at once.
     */
    suspend fun attachment(link: PortalLink, manifest: PortalManifest): VPath? = withContext(Dispatchers.IO) {
        val a = manifest.attachment ?: return@withContext null
        val key = PortalCrypto.keyOf(link.key) ?: return@withContext null
        val ext = a.name.substringAfterLast('.', "").take(8).filter { it.isLetterOrDigit() }
        val out = files.portalIncoming(link.key.take(16).replace('-', 'x').replace('_', 'y') + if (ext.isNotEmpty()) ".$ext" else "")
        if (runCatching { vfs.stat(out)?.size }.getOrNull() == a.size) return@withContext out
        runCatching {
            vfs.openWrite(out).use { o ->
                for (p in a.parts) {
                    val wrote = PortalHttp.fetch(p.url) { input -> PortalCrypto.open(key, input, o) { } }
                    if (wrote != p.length) error("a part is the wrong size")
                }
            }
            out
        }.getOrElse { runCatching { vfs.delete(out) }; null }
    }

    /**
     * Download [manifest]'s files into [into] as one Activity job. A file that fails is removed and
     * named at the end; the rest still land.
     */
    fun download(link: PortalLink, manifest: PortalManifest, into: VPath = received) {
        val key = PortalCrypto.keyOf(link.key) ?: return
        lateinit var job: Job
        job = scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var id = -1L
            var keep: AutoCloseable? = null
            try {
                runCatching { if (vfs.stat(into) == null) vfs.create(into, isDir = true) }
                val there = runCatching { vfs.list(into).map { it.name }.toHashSet() }.getOrElse { hashSetOf() }
                val targets = manifest.files.map { f -> into.child(PushRules.landName(f.name) { it in there }.also { there += it }) }
                val total = manifest.total
                id = ledger.start(
                    title = if (targets.size == 1) "Receiving ${targets.first().name}" else "Receiving ${targets.size} files",
                    subtitle = "from ${manifest.from.ifEmpty { "a Filet" }} by Portal",
                    source = "Portal",
                    cancel = job,
                    opened = (targets.singleOrNull() ?: into).toString(),
                    kind = JobKind.RECEIVED,
                    to = into.toString(),
                    totalItems = targets.size,
                )
                // Names are settled before the first byte, so the row knows what it makes now.
                ledger.landed(id, into.toString(), targets.map { it.toString() to false })
                keep = dev.niccc2007.filet.transfer.TransferKeepAlive.of(context).hold(id)
                var done = 0L
                var shown = 0L
                val missed = ArrayList<String>()
                manifest.files.forEachIndexed { i, f ->
                    val target = targets[i]
                    val start = done
                    val ok = runCatching {
                        vfs.openWrite(target).use { out ->
                            for (p in f.parts) {
                                if (!isActive) error("stopped")
                                val wrote = PortalHttp.fetch(p.url) { input ->
                                    PortalCrypto.open(key, input, out) { n ->
                                        done += n
                                        if (done - shown >= SHOW_EVERY || done >= total) {
                                            shown = done
                                            ledger.progress(id, if (total > 0) done.toFloat() / total else null, target.name, doneItems = i, doneBytes = done, totalBytes = total)
                                        }
                                    }
                                }
                                if (wrote != p.length) throw IOException("a part is the wrong size")
                            }
                        }
                    }.isSuccess
                    if (!ok) {
                        if (!isActive) error("stopped")
                        runCatching { vfs.delete(target) }
                        missed += f.name
                        done = start + f.size
                    } else {
                        // Told to the media index once whole, or a picture that arrived by Portal
                        // is in no gallery and no category. See the same line in PushInbox.fetch.
                        dev.niccc2007.filet.FiletApp.graphOf(context).wrote(listOf(target))
                    }
                }
                val place = if (into == received) "Filet/Received" else into.name
                when {
                    missed.isEmpty() -> ledger.finish(id, place)
                    missed.size == targets.size -> ledger.fail(id, "None arrived: the host no longer has them, or the connection dropped")
                    else -> ledger.finish(id, "$place · did not arrive: ${missed.joinToString()}")
                }
            } catch (e: Throwable) {
                if (id >= 0) ledger.fail(id, e.message ?: "could not be downloaded")
            } finally {
                keep?.close()
            }
        }
        job.start()
    }

    /** Filet/Received, where Portal downloads land unless another folder is chosen. */
    val inbox: VPath get() = received

    // ── storage ──

    private fun readHosts(): Set<PortalHost> =
        PortalHost.on(prefs.getString(KEY_HOSTS_OFF), prefs.getString(KEY_HOSTS), prefs.getString(KEY_HOSTS_IN))

    private fun readSends(): List<PortalSend> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_SENDS) ?: return emptyList())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val fs = o.getJSONArray("files")
            PortalSend(
                o.getLong("id"), o.getLong("at"), o.getLong("exp"), o.optString("link"),
                (0 until fs.length()).map { j ->
                    val f = fs.getJSONObject(j)
                    val hs = f.optJSONArray("hosts") ?: JSONArray()
                    SentFile(
                        f.getString("n"), f.optString("path"), f.optLong("s"), (0 until hs.length()).map { hs.getString(it) }, f.optBoolean("bad"),
                        folder = f.optBoolean("dir"), inside = f.optInt("in"),
                    )
                },
                // A send that was running when Filet closed did not finish.
                running = false,
                error = o.optString("err").ifEmpty { if (o.optString("link").isEmpty()) "Stopped when Filet closed" else "" },
                cancelled = o.optBoolean("cancelled"),
                name = o.optString("nm"),
                message = o.optString("msg"),
                attachment = o.optJSONObject("att")?.let { a ->
                    PortalAttachment(a.optString("p"), a.optString("n"), a.optLong("s"), a.optString("t")).takeIf { it.path.isNotEmpty() }
                },
                packed = o.optString("zip"),
                manifest = o.optString("man"),
                listAt = o.optString("list"),
                report = PortalReport.of(o.optJSONObject("chk")),
            )
        }
    }.getOrDefault(emptyList())

    private fun saveSends() {
        val arr = JSONArray()
        _sends.value.filterNot { it.draft }.take(MAX_SENDS).forEach { s ->
            // A send with anything from the Locker in it is listed while Filet runs, and saved
            // without names, message or list: plain settings keep nothing of it.
            val locker = s.files.any { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.path) }
            arr.put(JSONObject().apply {
                put("id", s.id); put("at", s.at); put("exp", s.expires); put("link", s.link); put("err", s.error)
                if (s.cancelled) put("cancelled", true)
                if (!locker) {
                    if (s.name.isNotEmpty()) put("nm", s.name)
                    if (s.message.isNotEmpty()) put("msg", s.message)
                    if (s.packed.isNotEmpty()) put("zip", s.packed)
                    if (s.manifest.isNotEmpty()) put("man", s.manifest)
                    // A report names the files, so a Locker send's is not kept either.
                    s.report?.takeIf { !it.running }?.let { put("chk", it.json()) }
                }
                if (s.listAt.isNotEmpty()) put("list", s.listAt)
                s.attachment?.let { a -> put("att", JSONObject().put("p", a.path).put("n", a.name).put("s", a.size).put("t", a.type)) }
                put("files", JSONArray().apply {
                    s.files.forEach { f ->
                        val sealed = dev.niccc2007.filet.locker.LockerPaths.isPrivate(f.path)
                        val name = if (sealed) FROM_LOCKER else f.name
                        val path = if (sealed) "" else f.path
                        put(JSONObject().put("n", name).put("path", path).put("s", f.size).put("bad", f.failed).put("hosts", JSONArray(f.hosts)).apply {
                            if (f.folder) put("dir", true)
                            if (f.inside > 0) put("in", f.inside)
                        })
                    }
                })
            })
        }
        prefs.putString(KEY_SENDS, arr.toString())
    }

    companion object {
        /** The hosts on, as saved before [KEY_HOSTS_OFF]; read, never written. */
        const val KEY_HOSTS = "portal.hosts"
        const val KEY_HOSTS_OFF = "portal.hosts.off"
        /** The hosts off until switched on ([PortalHost.OPT_IN]) that are switched on. */
        const val KEY_HOSTS_IN = "portal.hosts.in"
        const val KEY_KEEP = "portal.keep"
        const val KEY_SCATTER = "portal.scatter"
        /** Holds every send's link, key included, so it never leaves the phone in an export. */
        const val KEY_SENDS = "portal.sends.v1"
        /** How each host did last time, as `id:1,id:0`. Hosts only, nothing private. */
        const val KEY_HOST_LAST = "portal.hosts.last"
        /** Where a send's picture is kept, under the app's own files. */
        private const val MAX_SENDS = 50
        /** A file from the Locker, as a saved send names it. */
        const val FROM_LOCKER = "A file from the Locker"
        private const val MAX_MANIFEST = 8L * 1024 * 1024
        private const val SHOW_EVERY = 512L * 1024

        /** What a cancelled send says where its link would be. */
        const val CANCELLED = "Cancelled"

        /**
         * The times offered, shortest first, and No end: every time a host keeps exactly
         * ([PortalHost.times]). A time no host on keeps is still offered, and the sheet says
         * which host to turn on for it.
         */
        val KEEPS = listOf(1 * HOUR, 3 * HOUR, 12 * HOUR, 1 * DAY, 3 * DAY, 7 * DAY, X0AT_KEEP, NO_END)

        fun keepLabel(ms: Long): String = when (ms) {
            NO_END -> "No end"
            1 * HOUR -> "1 hour"
            3 * HOUR -> "3 hours"
            12 * HOUR -> "12 hours"
            1 * DAY -> "1 day"
            3 * DAY -> "3 days"
            7 * DAY -> "7 days"
            X0AT_KEEP -> "2 to 3 months"
            else -> if (ms % DAY == 0L) "${ms / DAY} days" else "${ms / HOUR} hours"
        }

        /** The time as it follows "kept": "for 1 day", "with no end date". */
        fun keptLabel(ms: Long): String = if (ms == NO_END) "with no end date" else "for " + keepLabel(ms).lowercase()
    }
}
