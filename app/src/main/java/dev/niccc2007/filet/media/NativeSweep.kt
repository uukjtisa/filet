package dev.niccc2007.filet.media

import android.content.Context
import android.os.Build
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.index.CrawlResult
import dev.niccc2007.filet.index.FileIndex
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The native index sweep: after each pass of Filet's index, Android's own index (MediaStore) is
 * handed the files it is missing under the chosen folders. The rules are [NativeIndex]'s; this
 * reads the two indexes for them, sends through [MediaAnnounce.announceFound] (which drops echoes
 * of Filet's own writes), and writes one line in Activity's history when it sent something.
 *
 * Fed by [SweptIndex], which is the index every caller holds, so whatever runs a pass runs the
 * sweep after it: the launch pass, Index now, a folder walked into, a folder on screen changing,
 * the media store's own changes, the charging pass. No schedule, timer or wake-up of its own, and
 * nothing while the index is off or set to Manual ([wanted]).
 *
 * One sweep at a time, on its own lane, after the pass has returned: a pass never waits for it.
 * Requests that arrive while one runs are joined into the next.
 */
class NativeSweep(
    private val context: Context,
    /** Filet's own index, unwrapped: the sweep reads it and never runs a pass of it. */
    private val index: FileIndex,
    private val vfs: Vfs,
    private val prefs: Prefs,
    private val ledger: JobLedger,
    private val scope: CoroutineScope,
    /** The tops of this phone's volumes, for the standard folders. */
    private val drives: suspend () -> List<String>,
    /** The folder fast shares land in. */
    private val received: () -> String?,
    /** Filet's own working folders and files (`FeedExclusions.ownPaths`). */
    private val own: () -> Set<String>,
) {
    private val sp = context.getSharedPreferences("filet.nativeindex", Context.MODE_PRIVATE)
    private val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Paths read by passes and not swept yet; true where files too fresh to send may be looked at again. */
    private val waiting = LinkedHashMap<String, Boolean>()
    private val kick = Channel<Unit>(Channel.CONFLATED)

    /**
     * Per folder, what Filet's index held there at a sweep that found nothing to send, nothing
     * too fresh and nothing pending. While it holds the same, Android's index is not asked again:
     * walking into DCIM over and over would otherwise read every row the provider has there each
     * time. Kept while the process is, so the first sweep after a launch always asks.
     */
    private val calm = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        scope.launch(Dispatchers.IO) {
            // wake up and drain
            for (k in kick) runCatching { drain() }
        }
    }

    /** On, and the index kept up to date on its own: the same gate as the index's own passes. */
    fun wanted(): Boolean = prefs.indexEnabled.value && prefs.indexAuto.value && prefs.nativeSweep.value

    /**
     * A pass of the index has read [read]. Returns at once; the sweep runs after, on its lane.
     *
     * @param again whether files left alone for being too fresh are looked at once more when
     *   they have settled. A look that is itself such a second look passes false, so a file an
     *   app keeps writing is not chased for as long as the process lives.
     */
    fun after(read: Collection<VPath>, again: Boolean = true) {
        if (!wanted()) return
        val local = read.filter { it.scheme == "local" }.map { it.path }
        if (local.isEmpty()) return
        synchronized(waiting) { for (p in local) waiting[p] = (waiting[p] ?: false) || again }
        kick.trySend(Unit)
    }

    /** The folders it covers: the ones chosen in Settings, or the standard ones. */
    suspend fun folders(): List<String> =
        prefs.nativeFolders.value?.toList() ?: NativeIndex.defaults(drives(), received())

    private suspend fun drain() {
        while (true) {
            if (!wanted()) {
                synchronized(waiting) { waiting.clear() }
                return
            }
            val batch = synchronized(waiting) { LinkedHashMap(waiting).also { waiting.clear() } }
            if (batch.isEmpty()) return
            sweep(batch)
        }
    }

    private suspend fun sweep(batch: Map<String, Boolean>) {
        val scopes = NativeIndex.scopes(batch.keys.toList(), folders())
        if (scopes.isEmpty()) return
        val tried = sp.getStringSet(TRIED, emptySet())!!.toHashSet()
        val own = own()
        val now = System.currentTimeMillis()
        val sent = ArrayList<NativeIndex.Held>()
        val recheck = ArrayList<VPath>()
        for (s in scopes) {
            if (sent.size >= NativeIndex.LIMIT || !wanted()) break
            val held = ArrayList<NativeIndex.Held>()
            val inIndex = runCatching {
                index.entriesUnder(VPath.of("local", s)) { rel, dir, size, mtime ->
                    held += NativeIndex.Held("$s/$rel", dir, size, mtime)
                }
            }.getOrDefault(false)
            if (!inIndex || held.none { !it.isDir }) continue
            val print = fingerprint(held)
            if (calm[s] == print) continue
            val under = MediaCatchUp.rowsUnder(context, s) ?: continue
            val chain = NoMedia.chain(s) ?: continue
            val marked = chain.filter { p ->
                runCatching { vfs.stat(VPath.of("local", p + "/" + NoMedia.MARKER)) != null }.getOrDefault(false)
            }.toSet()
            val plan = NativeIndex.plan(
                held, under.rows, under.pending, marked, own, tried, now, modern, NativeIndex.LIMIT - sent.size,
            )
            if (plan.send.isEmpty() && plan.later == 0 && under.pending.isEmpty()) calm[s] = print else calm.remove(s)
            if (plan.later > 0 && batch.any { (r, a) -> a && (NativeIndex.under(s, r) || NativeIndex.under(r, s)) }) {
                recheck += VPath.of("local", s)
            }
            sent += plan.send
        }
        if (sent.isNotEmpty()) {
            MediaAnnounce.announceFound(context, sent.map { VPath.of("local", it.path) })
            // Remembered so a file the scanner refuses is not sent on every pass. Past the cap the
            // memory starts again from this sweep: what it forgets is sent at most once more.
            val keep = if (tried.size + sent.size > TRIED_MAX) HashSet() else tried
            for (h in sent) keep += h.key
            sp.edit().putStringSet(TRIED, keep).apply()
            val id = ledger.start(TITLE, kind = JobKind.INDEX)
            ledger.finish(id, line(sent))
        }
        if (recheck.isNotEmpty()) {
            scope.launch {
                // wait for it to settle, then wait more
                delay(NativeIndex.SETTLE_MS + 2_000)
                after(recheck, again = false)
            }
        }
    }

    private fun fingerprint(held: List<NativeIndex.Held>): Long {
        var f = held.size.toLong()
        for (h in held) f = f * 31 + h.path.hashCode() + h.size * 17 + h.mtime
        return f
    }

    /** The history line: how many, and the folders they were in. */
    private fun line(sent: List<NativeIndex.Held>): String {
        val n = sent.size
        val where = sent.map { NoMedia.shortPath(it.path.substringBeforeLast('/')) }.distinct()
        val shown = where.take(3).joinToString(", ") + if (where.size > 3) " and ${where.size - 3} more" else ""
        return "$n file${if (n == 1) "" else "s"} Android's index was missing, in $shown"
    }

    companion object {
        const val TITLE = "Sent to the native index"
        private const val TRIED = "sent"
        private const val TRIED_MAX = 5_000
    }
}

/**
 * Filet's index with the native index sweep run after each of its passes. Every caller holds
 * this one, so the sweep keeps exactly the index's schedule and cannot be left out of a new
 * kind of pass: a pass is [crawl] or [refreshFolders], and both report what they read.
 */
class SweptIndex(
    private val inner: FileIndex,
    private val read: (Collection<VPath>) -> Unit,
) : FileIndex by inner {

    override suspend fun crawl(roots: List<VPath>, budgetMs: Long, onProgress: (Long, VPath?) -> Unit): CrawlResult =
        inner.crawl(roots, budgetMs, onProgress).also { runCatching { read(roots) } }

    override suspend fun refreshFolders(dirs: Collection<VPath>): Int =
        inner.refreshFolders(dirs).also { runCatching { read(dirs) } }
}
