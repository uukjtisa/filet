package dev.niccc2007.filet.vfs.transfer

import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.CancellationException

/**
 * Whether a failed transfer is tried again, and after how long.
 *
 * Bug identified here: every network transfer in Filet failed for good on its first dropped
 * connection. A Wi-Fi blip in the middle of a Portal piece failed that piece on that host; one
 * timeout ended a whole Nearby receive, and the files after it never came. A drop, a timeout, a
 * stall or a server busy for a moment ([transient]) is now tried again with a growing wait; a
 * refusal (a full disk, no permission, a file too large for the host) is not, because asking again
 * gets the same answer. A cancel is never retried.
 */
object RetryRule {

    sealed interface Next {
        /** Try again after [afterMs]. */
        data class Again(val afterMs: Long) : Next

        data object GiveUp : Next
    }

    /**
     * What to do after attempt number [attempt] (the first is 1) failed with [e], when at most
     * [tries] attempts are allowed in all.
     */
    fun next(attempt: Int, e: Throwable, tries: Int, baseMs: Long = 1_000, capMs: Long = 15_000): Next {
        if (attempt >= tries || !transient(e)) return Next.GiveUp
        val wait = baseMs shl (attempt - 1).coerceIn(0, 20)
        return Next.Again(wait.coerceAtMost(capMs))
    }

    /** Whether [e], or anything it wraps, is a failure that asking again can get past. */
    fun transient(e: Throwable): Boolean {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth++ < 8) {
            when (t) {
                is CancellationException -> return false
                is VfsException.AccessDenied, is VfsException.NotFound, is VfsException.AlreadyExists,
                is VfsException.Unsupported, is VfsException.NotADirectory, is VfsException.IsADirectory -> return false
                is HttpStatusException -> return t.code == 408 || t.code == 429 || t.code >= 500
                is StalledException, is RestartTransfer -> return true
                is java.net.SocketTimeoutException, is java.net.SocketException,
                is java.net.UnknownHostException, is java.io.EOFException,
                is java.io.InterruptedIOException -> return true
            }
            // it said no for real. stop asking
            if (refusal(t.message)) return false
            if (dropped(t.message)) return true
            t = t.cause
        }
        return false
    }

    private fun refusal(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return "no space" in m || "enospc" in m || "read-only" in m || "permission denied" in m
    }

    private fun dropped(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return "unexpected end of stream" in m || "connection reset" in m || "broken pipe" in m ||
            "connection abort" in m || "timed out" in m || "timeout" in m
    }
}

/**
 * The other side could not continue a cut transfer where this side thought it stood, and the next
 * try should ask again how much it holds (or start from the first byte). Always retried.
 */
class RestartTransfer(message: String) : java.io.IOException(message)

/** An HTTP answer that was not a success, by its [code], so [RetryRule] can tell busy from refused. */
class HttpStatusException(val code: Int, message: String) : java.io.IOException(message)
