package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.transfer.RateWindow
import dev.niccc2007.filet.vfs.transfer.RetryRule
import dev.niccc2007.filet.vfs.transfer.SlowRule
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

/** One file of a send as it goes up: its name, where its bytes are, its size, and where it came from. */
internal data class PortalItem(val name: String, val path: VPath, val size: Long, val origin: String)

/**
 * The pieces of a send, uploaded: each tried on its hosts in turn, a few times on each.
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
 */
internal class PortalUpload(
    private val key: ByteArray,
    private val keepFor: Long,
    private val items: List<PortalItem>,
    private val plan: List<PlanPart>,
    /** Opens a file's bytes from an offset: [Vfs.openReadAt] for a real send. */
    private val open: suspend (VPath, Long) -> InputStream,
    /** What the send is doing now, on file [file], with [fileDone] of that file gone. */
    private val onState: (file: Int, doing: String, fileDone: Long) -> Unit,
    /** Every byte that went: the whole send's count, and the file's. Called often. */
    private val onBytes: (file: Int, sendDone: Long, fileDone: Long) -> Unit,
    /** A host's upload: [PortalHttp.upload] for a real send, a fake in a test. */
    private val upload: suspend (host: PortalHost, keepFor: Long, length: Long, onAnswering: () -> Unit, body: (OutputStream) -> Unit) -> String,
    /** Milliseconds, for the rate: a monotonic clock for a real send, the test's own in a test. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** How often a piece's rate is looked at. */
    private val checkEveryMs: Long = 3_000,
    /** Hosts that failed a test just before this send: tried last from the first piece. */
    private val tired: Set<PortalHost> = emptySet(),
) {
    class Result(
        val parts: Map<Int, List<ManifestPart>>,
        val used: Map<Int, Set<PortalHost>>,
        val failed: Set<Int>,
        val refused: Map<PortalHost, Int>,
    )

    private val starts = items.runningFold(0L) { at, it -> at + it.size }

    /** The whole send's count of bytes in pieces that are finished, gone or given up. */
    private var done = 0L

    /** The best rate this send has seen, in bytes a second: what "slow" is measured against. */
    private var bestBps = 0L

    /** Hosts left in this send for being too slow, and the words saying so for the next host. */
    private val slow = HashSet<PortalHost>()
    private var leftWhy: String? = null

    suspend fun run(): Result {
        val parts = HashMap<Int, MutableList<ManifestPart>>()
        val used = HashMap<Int, MutableSet<PortalHost>>()
        val failed = HashSet<Int>()
        val refused = HashMap<PortalHost, Int>()
        val pieces = plan.groupingBy { it.file }.eachCount()
        val piece = HashMap<Int, Int>()
        for (part in plan) {
            currentCoroutineContext().ensureActive()
            if (part.file in failed) { done += part.length; continue }
            val item = items[part.file]
            val k = (piece[part.file] ?: 0) + 1
            piece[part.file] = k
            var url: String? = null
            val order = PortalPlan.tryOrder(part.hosts, refused, tired)
            for ((i, host) in order.withIndex()) {
                url = onHost(host, item, part, k, pieces[part.file] ?: 1, mayLeave = i < order.lastIndex)
                if (url != null) { used.getOrPut(part.file) { HashSet() } += host; break }
                // A host left for being slow goes to the back at once; a refusal counts once.
                refused[host] = (refused[host] ?: 0) + if (host in slow) PortalPlan.GIVE_UP else 1
            }
            leftWhy = null
            if (url == null) failed += part.file
            else parts.getOrPut(part.file) { ArrayList() } += ManifestPart(url, part.length)
            done += part.length
        }
        return Result(parts, used, failed, refused)
    }

    /**
     * [part] on [host], tried again while the failure is one a retry can get past; null once given
     * up. With [mayLeave], another host is left to try, so a host too slow to wait for is left.
     */
    private suspend fun onHost(host: PortalHost, item: PortalItem, part: PlanPart, k: Int, of: Int, mayLeave: Boolean): String? {
        val fileStart = starts[part.file]
        var attempt = 0
        while (true) {
            attempt++
            val label = PortalProgress.hostLabel(host.label, attempt, leftWhy)
            onState(part.file, PortalProgress.sending(item.name, k, of, label), done - fileStart)
            val moved = AtomicLong()
            var tooSlowAt = -1L
            val began = clock()
            val got = runCatching {
                coroutineScope {
                    val going = async {
                        // Straight from where the file is, a network drive too: no copy first.
                        open(item.path, part.offset).use { input ->
                            upload(host, keepFor, PortalCrypto.sealedSize(part.length), {
                                onState(part.file, PortalProgress.confirming(item.name, host.label), done + moved.get() - fileStart)
                            }) { out ->
                                PortalCrypto.seal(key, input, part.length, out) { n ->
                                    val m = moved.addAndGet(n.toLong())
                                    onBytes(part.file, done + m, done + m - fileStart)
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
                            if (window.spanMs() >= SlowRule.WINDOW_MS && bps > bestBps) bestBps = bps
                            val left = part.length - moved.get()
                            if (mayLeave && SlowRule.tooSlow(now - began, window.bytes(), window.spanMs(), left, bestBps)) {
                                tooSlowAt = bps
                                going.cancel()
                                break
                            }
                        }
                    }
                    try {
                        going.await()
                    } finally {
                        watching.cancel()
                    }
                }
            }
            // A cancel is the end of the send, never a host's failure. The watch's own cut is not
            // a cancel of the send: this coroutine is still active after it.
            currentCoroutineContext().ensureActive()
            got.getOrNull()?.let { url ->
                // A whole piece's rate counts too: a fast host makes the slow ones stand out.
                val took = clock() - began
                if (took > 0) bestBps = maxOf(bestBps, part.length * 1000 / took)
                return url
            }
            if (tooSlowAt >= 0) {
                onBytes(part.file, done, done - fileStart)
                slow += host
                leftWhy = PortalProgress.leftSlow(host.label, SlowRule.rate(tooSlowAt))
                return null
            }
            onBytes(part.file, done, done - fileStart)
            val e = got.exceptionOrNull() ?: return null
            val next = RetryRule.next(attempt, e, HOST_TRIES)
            if (next !is RetryRule.Next.Again) return null
            delay(next.afterMs)
        }
    }

    companion object {
        /** Tries of one piece on one host before the next host is asked. */
        const val HOST_TRIES = 3
    }
}
