package dev.niccc2007.filet.vfs.transfer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Run [block], blocking network work, and call [cut] the moment the coroutine is cancelled.
 *
 * Cancelling a coroutine does not interrupt a blocked socket read or write: the cancel was only
 * seen at the next check between reads, which for a stalled connection is never. That was Stop
 * doing nothing on a Portal send and on a receive. [cut] is what unblocks it, for an HTTP transfer
 * `HttpURLConnection.disconnect`, which makes the blocked call throw.
 *
 * [cut] runs only for a cancel, never when [block] ends by itself, so it may drop what [block] was
 * writing. The error the cut makes the blocked call throw comes out as the cancel it is, so a
 * caller deciding whether to retry sees a cancel, not a dropped connection. Use it on a dispatcher
 * with more than one thread (Dispatchers.IO): the cut runs on another thread while [block] holds
 * this one.
 */
suspend fun <T> cutOnCancel(cut: () -> Unit, block: suspend () -> T): T = coroutineScope {
    val over = AtomicBoolean(false)
    val guard = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (over.compareAndSet(false, true)) runCatching(cut)
        }
    }
    try {
        block()
    } catch (e: Throwable) {
        if (e !is CancellationException && !isActive) throw CancellationException("cancelled").apply { initCause(e) }
        throw e
    } finally {
        over.set(true)
        guard.cancel()
    }
}
