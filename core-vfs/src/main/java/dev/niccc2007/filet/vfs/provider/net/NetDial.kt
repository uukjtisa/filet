package dev.niccc2007.filet.vfs.provider.net

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException

/**
 * Reaching a remote that has more than one address, for every protocol, once.
 *
 * ## Why it is one place
 *
 * A saved remote holds several addresses, and four providers have to try them. Written per
 * provider that is the same decision four times, and it was already wrong in the one place it
 * existed: WebDAV rotated inside the helper that BUILDS a connection, which performs no network
 * at all, so a dead address was never noticed and the second address was never tried. SMB, SFTP
 * and FTP did not try a second address either - they read the primary and stopped - so the field
 * offering to add more addresses did nothing for three of the four protocols.
 *
 * One declaration, one behaviour, and each provider says only which addresses and what to do
 * with one. [NetFailure] owns what counts as the address being at fault, and [Endpoints] owns
 * the order they are tried in. Both are pure and both have tests.
 *
 * ## Sticky, without a second piece of state
 *
 * There is no in-memory "current address" here. The address that answered is written to the
 * connection as `lastGood`, and [Endpoints.ordered] puts `lastGood` first - so the next
 * operation starts where the last one succeeded, and a restart does too. One fact in one place
 * instead of a cache that can disagree with storage.
 */
object NetDial {

    /**
     * Try [hosts] in order until one is reached, and run [block] against it.
     *
     * @param onGood called with the address that worked, which is how it earns being tried first
     *   next time. Called for a refusal as well as a success: a share that answers *no* is a
     *   share that answered, and the address is fine.
     * @return whatever [block] returned.
     *
     * Bounded by the list, so an unreachable remote fails in one pass rather than cycling. A
     * failure that is an ANSWER - wrong code, no such file, read-only - is rethrown untouched,
     * because trying another address would replace the reason with a timeout from elsewhere.
     */
    inline fun <T> over(
        hosts: List<String>,
        path: VPath,
        onGood: (String) -> Unit,
        block: (String) -> T,
    ): T {
        if (hosts.isEmpty()) throw VfsException.NotFound(path)
        var last: Throwable? = null
        for (h in hosts) {
            try {
                val out = block(h)
                onGood(h)
                return out
            } catch (t: Throwable) {
                // the address was fine. it just hates you
                if (!NetFailure.isAddressFailure(t)) {
                    if (NetFailure.isAnswer(t)) onGood(h)
                    throw t
                }
                last = t
            }
        }
        // Every address failed to answer. Raised as one failure that names every address tried,
        // with the last real failure as its cause: "connect timed out" alone does not say WHERE,
        // and a remote whose device moved is diagnosed by seeing that every address it knows is
        // an old one.
        throw NetUnreachable(hosts, last ?: VfsException.NotFound(path))
    }
}

/**
 * Nothing answered at any of [tried]; [cause] is the last address's own failure.
 *
 * An [java.io.IOException], so every caller that already handles IO failures handles this one,
 * and [NetFailure] and the connection probe walk through it to the cause as before. Its message
 * is written to be shown: the FTP, SFTP and SMB providers fold failures into a generic
 * `VfsException.Io`, so a screen finds this one in the cause chain with [within].
 */
class NetUnreachable(val tried: List<String>, cause: Throwable) :
    java.io.IOException("Nothing answered at ${tried.joinToString(", ")} (${reason(cause)}).", cause) {

    companion object {
        /** The first [NetUnreachable] in [t]'s cause chain, or null. */
        fun within(t: Throwable?): NetUnreachable? {
            var at = t
            var steps = 0
            // eight causes deep. never found gold
            while (at != null && steps++ < 8) {
                if (at is NetUnreachable) return at
                if (at.cause === at) return null
                at = at.cause
            }
            return null
        }

        /** A few words for what the last address did, not the socket's full sentence. */
        fun reason(t: Throwable): String = when (t) {
            is java.net.SocketTimeoutException -> "timed out"
            is java.net.ConnectException -> "refused"
            is java.net.NoRouteToHostException -> "no route"
            is java.net.UnknownHostException -> "name not found"
            else -> {
                val m = t.message.orEmpty()
                when {
                    "ETIMEDOUT" in m -> "timed out"
                    "ECONNREFUSED" in m -> "refused"
                    "EHOSTUNREACH" in m || "ENETUNREACH" in m -> "no route"
                    else -> m.take(60).ifBlank { t::class.simpleName ?: "failed" }
                }
            }
        }
    }
}
