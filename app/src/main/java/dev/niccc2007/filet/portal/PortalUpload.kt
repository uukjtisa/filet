package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.transfer.HttpStatusException
import dev.niccc2007.filet.vfs.transfer.RateWindow
import dev.niccc2007.filet.vfs.transfer.RetryRule
import dev.niccc2007.filet.vfs.transfer.SlowRule
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** One file of a send as it goes up: its name, where its bytes are, its size, and where it came from. */
internal data class PortalItem(val name: String, val path: VPath, val size: Long, val origin: String)

/**
 * How a send's upload stands: the bytes gone ([done], a piece given up counted as gone, so the bar
 * ends full), the files with a piece on its way ([going]), the files every piece of which is up
 * ([up]), the files a piece of which no host took ([lost]), and how many pieces go at once.
 */
internal data class UploadProgress(
    val done: Long,
    val going: Map<Int, FileGoing>,
    val up: Set<Int>,
    val lost: Set<Int>,
    val atOnce: Int,
)

/**
 * The pieces of a send, uploaded: up to [PortalUpload.AT_ONCE] at a time, each tried on its hosts
 * in turn, a few times on each.
 *
 * Its own file so the send's front half (what is packed, and the list a link opens) can change
 * without touching how the bytes go up, and the other way round.
 *
 * Bugs identified here:
 * - A piece had one try per host, so one dropped connection failed it there. A drop, a timeout, a
 *   stall or a host busy for a moment is now tried again on the same host ([RetryRule], up to
 *   [HOST_TRIES]); a refusal (too large, not allowed) goes on to the next host at once.
 * - The upload swallowed a cancel as a failed try and went on to the next host, so Stop did nothing
 *   during a piece. A cancel cuts the connection ([PortalHttp.upload]) and ends the send.
 * - A connection that went half-dead blocked its write for a quarter of an hour: a send stuck on
 *   one file, or at 99%. Every piece is watched and cut when it stops moving ([PortalHttp.upload]).
 * - A host that took bytes at a trickle kept the piece for hours, since bytes were moving and
 *   nothing counted that as a failure, with other hosts on and idle. While another host is left
 *   to try, a piece is also watched for its rate ([SlowRule]); a host that is too slow is left for
 *   the next at once, and tried last for the rest of the send.
 * - Pieces went up one after another, so a send of a hundred photos paid a hundred request
 *   round trips and a hundred host answers in a row, with the connection idle between them. Every
 *   piece of a send goes at once up to [AT_ONCE]; a larger send keeps that many going, each lane
 *   taking the next piece as it finishes one.
 *
 * Decision: a fixed number at once, not one that adapts to how the hosts answer. A send of ten
 * goes as ten; a send of a thousand goes sixteen at a time. The alternative, lanes that grow and
 * shrink with refusals, is the 0.6.0 transfer scheduler's job across every way Filet sends, and
 * would be a second copy of it here.
 *
 * With lanes sharing one connection, a piece's rate is its share of the line, so the slow rule
 * measures the send's whole rate and holds each piece to its share of that ([bestBps] is the best
 * whole rate, a piece is held to it divided by the pieces going). Held to the best single rate, a
 * piece sharing the line sixteen ways read as a host too slow to wait for.
 *
 * Bug identified here: every piece of a send went to the same first host, sixteen at once. That
 * host answered one with 403 and then cut all sixteen connections in the same second; each cut
 * counted as a dropped connection and was tried again on the same host, so the row said "try 2"
 * with nothing up, and the send pushed gigabytes at a host that had already refused it. Three
 * rules now hold a send back:
 * - At most [PER_HOST] pieces go to one host at a time. A piece whose first host is full takes
 *   the next host in its order that has room, so sixteen at once means sixteen across the hosts
 *   on. A [lastResort] host (one that keeps files only a few hours) is never taken for room, only
 *   when every other host the piece fits on has been tried.
 * - A host that refuses ([DROP_CODES]: not allowed, too many requests) or cuts [CUTS] different
 *   pieces within [CUT_WINDOW_MS], while no other host lost one, is left for the rest of the send.
 *   Its pieces go straight to the next host, never a second try there. A cut on two hosts at once
 *   is the phone's own connection, and leaves both.
 * - The bytes thrown away by failed tries are capped per send ([budget]). Past it a failed piece
 *   is not tried again anywhere; its file is shown as failed, to be sent again by hand.
 */
internal class PortalUpload(
    private val key: ByteArray,
    private val items: List<PortalItem>,
    private val plan: List<PlanPart>,
    /** Opens a file's bytes from an offset: [Vfs.openReadAt] for a real send. */
    private val open: suspend (VPath, Long) -> InputStream,
    /**
     * How the upload stands. Called at every piece's start, try and end, and every [showEvery]
     * bytes between; from the lanes' threads, one call at a time, never an older state after a newer.
     */
    private val onProgress: (UploadProgress) -> Unit,
    /** A host's upload: [PortalHttp.upload] for a real send, a fake in a test. */
    private val upload: suspend (host: PortalHost, length: Long, onAnswering: () -> Unit, body: (OutputStream) -> Unit) -> String,
    /** Milliseconds, for the rate: a monotonic clock for a real send, the test's own in a test. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** How often a piece's rate is looked at. */
    private val checkEveryMs: Long = 3_000,
    /** Hosts that failed a test just before this send: tried last from the first piece. */
    private val tired: Set<PortalHost> = emptySet(),
    /** Pieces going up at once. */
    private val atOnce: Int = AT_ONCE,
    /** Bytes between two progress calls while nothing else changes. */
    private val showEvery: Long = SHOW_EVERY,
    /**
     * Every try's outcome, in a line, with what it was waiting on when it ended: FiletLog for a
     * real send. A failed try used to leave nothing behind but "try 2" on the row.
     */
    private val log: (warn: Boolean, line: String) -> Unit = { _, _ -> },
    /** Pieces going to one host at once. */
    private val perHost: Int = PER_HOST,
    /** Hosts taken only once every other host a piece fits on has been tried. */
    private val lastResort: Set<PortalHost> = emptySet(),
    /** Bytes the send may throw away on failed tries before a failed piece stops being tried. */
    private val budget: Long = budgetFor(items.sumOf { it.size }),
    /**
     * Whether this network finds the other hosts by name, asked when [except]'s name is not found
     * ([notFound]): a real lookup for a send ([othersFound]), a fake in a test.
     */
    private val othersResolve: (except: PortalHost) -> Boolean = ::othersFound,
) {
    class Result(
        val parts: Map<Int, List<ManifestPart>>,
        val used: Map<Int, Set<PortalHost>>,
        val failed: Set<Int>,
        val refused: Map<PortalHost, Int>,
        /** The hosts left for refusing or cutting this send, with the Hosts card's line for it (HostTest.afterSend). */
        val benched: Map<PortalHost, String> = emptyMap(),
    )

    /** Everything the lanes share, read and written only while holding it. */
    private val lock = Any()

    /** The whole send's bytes gone: pieces up, pieces on their way, and pieces given up. */
    private var done = 0L
    private var shown = Long.MIN_VALUE / 2

    /** Each file's bytes gone, its pieces on their way, and its pieces up. */
    private val fileDone = LongArray(items.size)
    private val fileGoing = IntArray(items.size)
    private val fileUp = IntArray(items.size)
    private val lines = HashMap<Int, String>()
    /** Why each file's last host was left, beside [lines]: drawn as a line of its own. */
    private val whys = HashMap<Int, String>()
    private val pieces = IntArray(items.size).also { n -> plan.forEach { n[it.file]++ } }
    private val up = HashSet<Int>()
    private val failed = HashSet<Int>()
    private val refused = HashMap<PortalHost, Int>()

    /** The best whole rate this send has seen, in bytes a second: what "slow" is measured against. */
    private var bestBps = 0L

    /** Pieces on their way now: a piece's fair share of the line is the whole rate over this. */
    private val going = AtomicInteger()

    /** Hosts left in this send for being too slow. */
    private val slow = HashSet<PortalHost>()

    /** Tries made and tries failed over the whole send, for its last log line. */
    private var tries = 0
    private var failedTries = 0

    /** Pieces on their way to each host now; never more than [perHost]. */
    private val busy = HashMap<PortalHost, Int>()

    /** Bumped each time a host's place frees, for a piece waiting for one. */
    private val freed = MutableStateFlow(0L)

    /** Hosts left for the rest of the send, with why: a refusal, or connections cut together. */
    private val down = HashMap<PortalHost, String>()
    /** The same hosts, worded for the Hosts card, handed back in [Result.benched]. */
    private val benched = HashMap<PortalHost, String>()

    /** Recent cut connections: when, on which host, and which piece. */
    private val cuts = ArrayDeque<Triple<Long, PortalHost, PlanPart>>()

    /** Bytes thrown away by failed tries; past [budget], nothing failed is tried again. */
    private var wasted = 0L
    private var spent = false

    /** Pieces that can go at once: the limit, the pieces there are, and the room on the hosts. */
    private val lanes: Int = run {
        val hosts = plan.flatMap { it.hosts }.distinct()
        val roomy = hosts.filterNot { it in lastResort }.ifEmpty { hosts }
        minOf(atOnce, plan.size, perHost * maxOf(1, roomy.size)).coerceAtLeast(1)
    }

    suspend fun run(): Result {
        // Which piece of its file each part is, counted from 1, and where it goes in the file's list.
        val number = IntArray(plan.size)
        HashMap<Int, Int>().let { seen -> plan.forEachIndexed { i, p -> number[i] = (seen[p.file] ?: 0) + 1; seen[p.file] = number[i] } }
        val urls = arrayOfNulls<String>(plan.size)
        val hostOf = arrayOfNulls<PortalHost>(plan.size)
        val next = AtomicInteger()
        val began = clock()
        log(false, "send: ${items.size} files, ${plan.size} pieces, ${items.sumOf { it.size }} bytes, $lanes at once, $perHost a host, re-upload budget $budget bytes, hosts ${plan.flatMap { it.hosts }.distinct().joinToString { it.label }}")
        coroutineScope {
            repeat(lanes) {
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val i = next.getAndIncrement()
                        if (i >= plan.size) break
                        val part = plan[i]
                        val skip = synchronized(lock) {
                            // Past the budget nothing new starts: a send that keeps failing stops pushing.
                            if (spent) failed += part.file
                            (part.file in failed).also { if (it) { done += part.length; tell(true) } }
                        }
                        if (skip) continue
                        onePiece(part, number[i])?.let { (url, host) -> urls[i] = url; hostOf[i] = host }
                    }
                }
            }
        }
        synchronized(lock) {
            log(failed.isNotEmpty(), "send ended in ${clock() - began} ms: ${up.size} of ${items.size} files up, ${failed.size} failed, $tries tries ($failedTries failed, $wasted bytes thrown away), refused $refused, slow $slow, left $down")
        }
        val parts = HashMap<Int, MutableList<ManifestPart>>()
        val used = HashMap<Int, MutableSet<PortalHost>>()
        // In the plan's order, which is each file's own: a file's pieces join in the order they were cut.
        plan.forEachIndexed { i, part ->
            if (part.file in failed) return@forEachIndexed
            val url = urls[i] ?: return@forEachIndexed
            parts.getOrPut(part.file) { ArrayList() } += ManifestPart(url, part.length)
            hostOf[i]?.let { used.getOrPut(part.file) { HashSet() } += it }
        }
        return Result(parts, used, HashSet(failed), HashMap(refused), synchronized(lock) { HashMap(benched) })
    }

    /** One piece, on its hosts in turn: its address and the host that took it, or null once every host gave it up. */
    private suspend fun onePiece(part: PlanPart, k: Int): Pair<String, PortalHost>? {
        synchronized(lock) { fileGoing[part.file]++ }
        var leftWhy: String? = null
        var took: Pair<String, PortalHost>? = null
        val tried = HashSet<PortalHost>()
        try {
            while (true) {
                val (host, mayLeave) = takeHost(part, tried) ?: break
                tried += host
                going.incrementAndGet()
                val url = try {
                    onHost(host, part, k, mayLeave, leftWhy) { leftWhy = it }
                } finally {
                    going.decrementAndGet()
                    synchronized(lock) { busy[host] = (busy[host] ?: 1) - 1 }
                    freed.update { it + 1 }
                }
                if (url != null) { took = url to host; break }
                val stop = synchronized(lock) {
                    // A host left for being slow goes to the back at once; a refusal counts once.
                    refused[host] = (refused[host] ?: 0) + if (host in slow) PortalPlan.GIVE_UP else 1
                    spent
                }
                if (stop) break
            }
        } finally {
            // Stopped: nothing more is said, or a late call would put a stopped send back on screen.
            val live = currentCoroutineContext().isActive
            synchronized(lock) {
                fileGoing[part.file]--
                if (took == null) {
                    // Given up (or cancelled): what it sent is taken back, and the whole piece
                    // counts as gone, so the send's bar still ends full.
                    failed += part.file
                    done += part.length
                } else {
                    fileUp[part.file]++
                    if (fileUp[part.file] == pieces[part.file]) up += part.file
                }
                if (fileGoing[part.file] == 0) { lines.remove(part.file); whys.remove(part.file) }
                if (live) tell(true)
            }
        }
        return took
    }

    /**
     * The next host for [part] with a place free, and whether another is left after it; null when
     * none is left. Waits while every host it may take is full. Its own first host when that has
     * room, otherwise the next in its order that has; a [lastResort] host only when nothing else is.
     */
    private suspend fun takeHost(part: PlanPart, tried: Set<PortalHost>): Pair<PortalHost, Boolean>? {
        while (true) {
            val seen = synchronized(lock) {
                if (spent) return null
                val order = PortalPlan.tryOrder(part.hosts.filter { it !in tried && it !in down }, HashMap(refused), tired)
                if (order.isEmpty()) return null
                val pool = order.filterNot { it in lastResort }.ifEmpty { order }
                pool.firstOrNull { (busy[it] ?: 0) < perHost }?.let { h ->
                    busy[h] = (busy[h] ?: 0) + 1
                    return h to (order.size > 1)
                }
                freed.value
            }
            freed.first { it != seen }
        }
    }

    /**
     * A failed try on [host], weighed under the lock: the bytes it threw away against the budget,
     * and whether the host refused, cut pieces together, or cannot be found from this network
     * ([unfound]). Returns why the host is left, if it is.
     *
     * Bug identified here: a host this network's DNS cannot find (temp.sh on the network it was
     * checked on, 2026-12-05) failed as a dropped connection. Each piece tried it three times a
     * few seconds apart before the next host, and two such pieces left it saying it had dropped
     * the uploads. When the other hosts are found by name, a name not found is the host's and
     * this network's, and no retry will change it in this send, so the host is left at once,
     * with that said, and tried last by the sends that follow ([benched]). When no other host is
     * found either, the phone has lost its network, and the failure is weighed as a drop.
     */
    private fun weigh(host: PortalHost, part: PlanPart, e: Throwable?, thrown: Long, at: Long, unfound: Boolean = false): String? {
        wasted += thrown
        if (!spent && wasted > budget) {
            spent = true
            log(true, "re-upload budget spent: $wasted bytes thrown away by failed tries (budget $budget); nothing that fails from here is tried again")
        }
        down[host]?.let { return it }
        val refusal = e is HttpStatusException && e.code in DROP_CODES
        val why = when {
            unfound -> unfoundLine(host.label)
            refusal -> PortalProgress.leftRefused(host.label, (e as HttpStatusException).code)
            e == null || e is HttpStatusException && e.code < 500 && e.code != 408 -> null
            RetryRule.transient(e) -> {
                cuts.addLast(Triple(at, host, part))
                // too many drops in ten seconds means it's bad
                while (cuts.isNotEmpty() && at - cuts.first().first > CUT_WINDOW_MS) cuts.removeFirst()
                val mine = cuts.filter { it.second == host }.map { it.third }.distinct().size
                val elsewhere = cuts.any { it.second != host }
                if (mine >= CUTS && !elsewhere) PortalProgress.leftCut(host.label) else null
            }
            else -> null
        } ?: return null
        down[host] = why
        benched[host] = when {
            unfound -> UNFOUND
            refusal -> "Refused a send (${(e as HttpStatusException).code})"
            else -> "Cut a send's uploads"
        }
        log(true, "${host.label} left for the rest of this send: $why")
        return why
    }

    /**
     * [part] on [host], tried again while the failure is one a retry can get past; null once given
     * up. With [mayLeave], another host is left to try, so a host too slow to wait for is left, and
     * why is handed to [onLeft] for the next host's line.
     */
    private suspend fun onHost(
        host: PortalHost,
        part: PlanPart,
        k: Int,
        mayLeave: Boolean,
        leftWhy: String?,
        onLeft: (String) -> Unit,
    ): String? {
        val of = pieces[part.file]
        var attempt = 0
        while (true) {
            attempt++
            val label = PortalProgress.hostLabel(host.label, attempt)
            synchronized(lock) {
                lines[part.file] = PortalProgress.toHost(k, of, label)
                if (leftWhy != null) whys[part.file] = leftWhy
                tell(true)
            }
            val moved = AtomicLong()
            var tooSlowAt = -1L
            val began = clock()
            // When the last byte was handed to the connection: the host's answer is waited for from here.
            var answeringAt = -1L
            val sharingAtStart = going.get()
            val got = runCatching {
                coroutineScope {
                    val sending = async {
                        // Straight from where the file is, a network drive too: no copy first.
                        open(items[part.file].path, part.offset).use { input ->
                            upload(host, PortalCrypto.sealedSize(part.length), {
                                answeringAt = clock()
                                synchronized(lock) { lines[part.file] = PortalProgress.confirmingOn(host.label); tell(true) }
                            }) { out ->
                                PortalCrypto.seal(key, input, part.length, out) { n ->
                                    moved.addAndGet(n.toLong())
                                    synchronized(lock) {
                                        done += n
                                        fileDone[part.file] += n
                                        tell(false)
                                    }
                                }
                            }
                        }
                    }
                    // The rate, looked at every few seconds. Cancelling the upload cuts its
                    // connection (PortalHttp.upload), the same way Stop does.
                    val watching = launch {
                        val window = RateWindow()
                        while (true) {
                            delay(checkEveryMs)
                            val now = clock()
                            window.add(now, moved.get())
                            val bps = window.bps()
                            val sharing = going.get().coerceAtLeast(1)
                            val best = synchronized(lock) {
                                if (window.spanMs() >= SlowRule.WINDOW_MS) bestBps = maxOf(bestBps, bps * sharing)
                                bestBps
                            }
                            val left = part.length - moved.get()
                            if (mayLeave && SlowRule.tooSlow(now - began, window.bytes(), window.spanMs(), left, best / sharing)) {
                                log(true, "${host.label}: piece $k of $of of file ${part.file + 1} judged too slow at ${SlowRule.rate(bps)} with $sharing going; best whole rate ${SlowRule.rate(best)}, so the bar was ${SlowRule.rate(maxOf(SlowRule.FLOOR_BPS, best / sharing / SlowRule.BEHIND))}; ${moved.get()} of ${part.length} bytes handed over")
                                tooSlowAt = bps
                                sending.cancel()
                                break
                            }
                        }
                    }
                    try {
                        sending.await()
                    } finally {
                        watching.cancel()
                    }
                }
            }
            var leftFor: String? = null
            var stop = false
            if (got.isFailure || tooSlowAt >= 0) {
                // What this try sent is taken back: the next try starts the piece over.
                val back = moved.get()
                val live = currentCoroutineContext().isActive
                // Asked outside the lock: a name lookup can take a moment.
                val unfound = live && got.exceptionOrNull()?.let(::notFound) == true && othersResolve(host)
                synchronized(lock) {
                    done -= back
                    fileDone[part.file] -= back
                    if (live) {
                        leftFor = weigh(host, part, got.exceptionOrNull(), back, clock(), unfound)
                        stop = spent
                        tell(true)
                    }
                }
            }
            // A cancel is the end of the send, never a host's failure. The watch's own cut is not
            // a cancel of the send: this coroutine is still active after it.
            currentCoroutineContext().ensureActive()
            run {
                val end = clock()
                val e = got.exceptionOrNull()
                val ok = e == null && tooSlowAt < 0
                synchronized(lock) { tries++; if (!ok) failedTries++ }
                log(
                    !ok,
                    "${host.label}: piece $k of $of of file ${part.file + 1} (${part.length} bytes), try $attempt " +
                        (if (ok) "ok" else "FAILED") + " after ${end - began} ms; " +
                        "${moved.get()} bytes handed over" +
                        (if (answeringAt >= 0) ", last byte handed over at ${answeringAt - began} ms, then ${end - answeringAt} ms waiting for the answer" else ", the last byte was never handed over") +
                        "; $sharingAtStart going at the start, ${going.get()} now" +
                        (e?.let { "; ${it.javaClass.simpleName}: ${it.message}" + (it.cause?.let { c -> " (cause ${c.javaClass.simpleName}: ${c.message})" } ?: "") } ?: "") +
                        (if (tooSlowAt >= 0) "; left as too slow" else ""),
                )
            }
            got.getOrNull()?.let { url ->
                // A whole piece's rate counts too, times the pieces it shared the line with.
                val took = clock() - began
                // best speed so far. frame it
                if (took > 0) synchronized(lock) { bestBps = maxOf(bestBps, part.length * 1000 / took * going.get().coerceAtLeast(1)) }
                return url
            }
            if (tooSlowAt >= 0) {
                synchronized(lock) { slow += host }
                onLeft(PortalProgress.leftSlow(host.label, SlowRule.rate(tooSlowAt)))
                return null
            }
            // Left for the send, or the budget is gone: no second try here.
            leftFor?.let { onLeft(it); return null }
            if (stop) return null
            val e = got.exceptionOrNull() ?: return null
            val next = RetryRule.next(attempt, e, HOST_TRIES)
            if (next !is RetryRule.Next.Again) return null
            delay(next.afterMs)
            // Left while this piece waited to try again, or the budget went meanwhile.
            synchronized(lock) { if (spent) return null; down[host] }?.let { onLeft(it); return null }
        }
    }

    /** Hands the state on: always when [changed], otherwise once [showEvery] more bytes have gone. Called holding [lock]. */
    private fun tell(changed: Boolean) {
        if (!changed && done - shown < showEvery && done > shown - showEvery) return
        shown = done
        val moving = HashMap<Int, FileGoing>()
        lines.forEach { (file, line) -> moving[file] = FileGoing(fileDone[file].coerceIn(0, items[file].size), line, whys[file].orEmpty()) }
        onProgress(UploadProgress(done, moving, HashSet(up), HashSet(failed), lanes))
    }

    companion object {
        /** Tries of one piece on one host before the next host is asked. */
        const val HOST_TRIES = 3

        /** The Hosts card's line for a host left because this network cannot find it; HostTest says the same after a test. */
        const val UNFOUND = "Can't be found from this network"

        /** The sending sheet's line for the same, beside PortalProgress's other reasons a host is left. */
        fun unfoundLine(host: String): String = "$host can't be found from this network"

        /** Whether [e], or what caused it, is a host name the network's DNS did not find. */
        fun notFound(e: Throwable): Boolean =
            generateSequence(e) { it.cause.takeIf { c -> c !== it } }.take(8).any { it is java.net.UnknownHostException }

        /**
         * Whether this network finds another host than [except] by name: the first that resolves
         * ends the look. The system's own lookup, so its cache answers the hosts a send has
         * already reached.
         */
        fun othersFound(except: PortalHost): Boolean =
            PortalHost.offered.asSequence().filter { it != except }
                .any { h -> runCatching { java.net.InetAddress.getByName(h.domains.first()) }.isSuccess }

        /**
         * Pieces of one send going up at once. Every piece of a send of this many or fewer goes
         * together. Sixteen: enough that a send of many small files stops being a queue of round
         * trips, and few enough that one phone keeps a modest load on a free host. It is not
         * measured against each host's own limits; a host that refuses a piece sends it on to the
         * next host, as one at a time did.
         */
        const val AT_ONCE = 16

        /** Bytes between two progress calls while nothing else changes. */
        const val SHOW_EVERY = 512L * 1024

        /**
         * Pieces going to one host at a time. Litterbox cut sixteen at once from one phone; four
         * is what a browser opens to one server over HTTP/1.1 at the low end, and keeps a free
         * host's load from one sender modest.
         */
        const val PER_HOST = 4

        /** Answers that mean the host will not take this sender now: not allowed, too many requests, blocked. */
        val DROP_CODES = setOf(401, 403, 429, 451)

        /** Different pieces cut on one host within [CUT_WINDOW_MS] that leave it for the send. */
        const val CUTS = 2
        const val CUT_WINDOW_MS = 10_000L

        /**
         * Bytes a send may throw away on failed tries: a quarter of the send, at least 256 MB so a
         * small send can still try a large piece again, and at most 1 GB.
         */
        fun budgetFor(bytes: Long): Long = maxOf(256L shl 20, minOf(bytes / 4, 1L shl 30))
    }
}
