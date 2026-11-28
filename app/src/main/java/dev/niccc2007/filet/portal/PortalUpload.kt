package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.transfer.RetryRule
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.OutputStream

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
            for (host in PortalPlan.tryOrder(part.hosts, refused)) {
                url = onHost(host, item, part, k, pieces[part.file] ?: 1)
                if (url != null) { used.getOrPut(part.file) { HashSet() } += host; break }
                refused[host] = (refused[host] ?: 0) + 1
            }
            if (url == null) failed += part.file
            else parts.getOrPut(part.file) { ArrayList() } += ManifestPart(url, part.length)
            done += part.length
        }
        return Result(parts, used, failed, refused)
    }

    /** [part] on [host], tried again while the failure is one a retry can get past; null once given up. */
    private suspend fun onHost(host: PortalHost, item: PortalItem, part: PlanPart, k: Int, of: Int): String? {
        val fileStart = starts[part.file]
        var attempt = 0
        while (true) {
            attempt++
            val label = if (attempt == 1) host.label else "${host.label} (try $attempt)"
            onState(part.file, PortalProgress.sending(item.name, k, of, label), done - fileStart)
            var moved = 0L
            val got = runCatching {
                // Straight from where the file is, a network drive too: no copy first.
                open(item.path, part.offset).use { input ->
                    upload(host, keepFor, PortalCrypto.sealedSize(part.length), {
                        onState(part.file, PortalProgress.confirming(item.name, host.label), done + moved - fileStart)
                    }) { out ->
                        PortalCrypto.seal(key, input, part.length, out) { n ->
                            moved += n
                            onBytes(part.file, done + moved, done + moved - fileStart)
                        }
                    }
                }
            }
            // A cancel is the end of the send, never a host's failure.
            currentCoroutineContext().ensureActive()
            got.getOrNull()?.let { return it }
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
