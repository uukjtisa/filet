package dev.niccc2007.filet.vfs.provider.net

import dev.niccc2007.filet.vfs.Abortable
import dev.niccc2007.filet.vfs.Resumable
import dev.niccc2007.filet.vfs.transfer.StallWatch
import kotlinx.coroutines.CancellationException
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection

/**
 * One request body streamed as it is written, over a connection that is already open and has its
 * length set. What WebDAV and a peer phone upload through, in place of spilling the whole file to
 * the cache first (WebDAV) or holding it in memory (a peer, which ran out of memory on a large
 * file).
 *
 * - **Watched:** a write or the wait for the answer that stops moving is cut ([StallWatch]),
 *   because `HttpURLConnection` has no write timeout and a half-dead connection otherwise blocks
 *   until TCP gives up, a quarter of an hour later.
 * - **Abortable:** [abort] cuts the connection without finishing the body, so the other side sees
 *   a short body and keeps nothing (or keeps its resumable part). It is how a cancel or a failed
 *   read ends an upload; closing would have finished it.
 * - [answer] checks the response code after the last byte, and throws for one that is not a
 *   success.
 */
internal open class HttpUpload(
    private val http: HttpURLConnection,
    private val answer: (code: Int) -> Unit,
) : OutputStream(), Abortable {

    private val watch = StallWatch(abort = { runCatching { http.disconnect() } })
    private val out = BufferedOutputStream(watch.watching(http.outputStream), BUFFER)

    @Volatile private var aborted = false
    private var finished = false

    override fun write(b: Int) = guard { out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) = guard { out.write(b, off, len) }
    override fun flush() = guard { out.flush() }

    override fun close() {
        if (finished) return
        finished = true
        try {
            guard { out.close() }
            watch.answering()
            val code = guard { http.responseCode }
            answer(code)
        } finally {
            watch.close()
            runCatching { http.disconnect() }
        }
    }

    override fun abort() {
        aborted = true
        finished = true
        watch.close()
        runCatching { http.disconnect() }
    }

    /** Turns the error a cut raises into why it was cut. */
    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        when {
            aborted -> throw CancellationException("upload aborted").apply { initCause(e) }
            watch.stalled -> throw watch.why().apply { initCause(e) }
            else -> throw e
        }
    }

    companion object {
        const val BUFFER = 64 * 1024
    }
}

/** An [HttpUpload] that continues a cut one from [startAt]; [discard] drops the other side's part. */
internal class ResumableUpload(
    http: HttpURLConnection,
    answer: (code: Int) -> Unit,
    override val startAt: Long,
    private val drop: () -> Unit,
) : HttpUpload(http, answer), Resumable {
    override fun discard() {
        runCatching(drop)
    }
}
