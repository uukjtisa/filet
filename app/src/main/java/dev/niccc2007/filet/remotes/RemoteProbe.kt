package dev.niccc2007.filet.remotes

import dev.niccc2007.filet.vfs.VfsException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * What happened when a saved remote was actually dialled, in words a person can act on.
 *
 * ## Why this exists
 *
 * The Remotes screen said nothing about whether a share worked, and its own comment admitted
 * why: nothing polled it, so "connected" would have been a guess dressed as a fact. That was
 * the honest choice given no probe - but the consequence is that five completely different
 * failures all presented as one silent nothing, and the one thing a reader needs to know is
 * WHICH of the five it is, because each has a different fix:
 *
 * | What it is | What to do about it |
 * |---|---|
 * | nothing at that address | check the PC is awake and on this network |
 * | something there, wrong port | check the port, or that the service is running |
 * | the password was refused | check the user, password, or domain |
 * | no such share | check the share name |
 * | it answered | nothing |
 *
 * Telling them apart is a classification over a throwable, which is exactly the shape that is
 * wrong at a call site and right as one tested function - the same reasoning as `NetFailure`
 * next door, which answers a different question about the same exceptions.
 */
object RemoteProbe {

    /**
     * @param ok true only when the share answered and could be listed.
     * @param label two or three words, for a pill.
     * @param detail one sentence naming what to change. Empty when there is nothing to do.
     */
    data class Verdict(
        val ok: Boolean,
        val label: String,
        val detail: String,
        /** A Filet share turned the request away for want of a sign-in: the form shows its fields. */
        val needsSignIn: Boolean = false,
    )

    val WORKING = Verdict(true, "reachable", "")

    /**
     * Classify a failure from listing a remote's root.
     *
     * Ordered most specific first, and that order is the content: an `AccessDenied` wrapped in
     * an `IOException` has to be read as the refusal it is rather than as the IO error it is
     * also technically true to call. Anything unrecognised keeps its own message rather than
     * being flattened into "failed" - a message nobody wrote for this screen is still more
     * useful than a word that was.
     */
    fun verdictFor(t: Throwable?): Verdict {
        val v = classified(t)
        // Which addresses were tried, when every one failed: the reason alone does not say WHERE,
        // and "every address it tried is an old one" is the whole diagnosis of a moved device.
        val tried = dev.niccc2007.filet.vfs.provider.net.NetUnreachable.within(t)?.tried
        if (v.ok || tried.isNullOrEmpty() || v.detail.contains(tried.first())) return v
        return v.copy(detail = (v.detail + " Tried " + tried.joinToString(", ") + ".").trim())
    }

    /**
     * The add form's Test: [verdictFor], with the refusals a first sign-in meets put in words.
     *
     * A refused sign-in with no account is almost always Windows 11, which turns guests away
     * unless that is changed on the PC; an empty password is refused by Windows over the network
     * whatever the account. Both read as "check the password" otherwise, which sends the reader
     * after the wrong thing.
     */
    fun tried(t: Throwable?, anonymous: Boolean, smb: Boolean, filet: Boolean = false): Verdict {
        val v = verdictFor(t)
        if (v.ok || v.label != "refused") return v
        val said = dev.niccc2007.filet.vfs.provider.net.SmbPlace.chain(t)
        return when {
            // A Filet share with a sign-in answers a request without one, or with a wrong one, by
            // asking (HTTP 401), which arrives here as an unauthenticated refusal.
            filet && unauthenticated(t) -> v.copy(
                detail = if (anonymous) "This share asks for a user name and password."
                else "This share refused that user name and password.",
                needsSignIn = true,
            )
            "STATUS_ACCOUNT_RESTRICTION" in said -> v.copy(
                detail = "The PC refused an account with an empty password. Windows does not let " +
                    "one sign in over the network: give the account a password, or use another.",
            )
            anonymous && smb -> v.copy(
                detail = "The PC turned away a sign-in with no account. Windows 11 does this " +
                    "unless it is changed on the PC: sign in with the PC's user name and " +
                    "password instead.",
            )
            anonymous -> v.copy(
                detail = "The server turned away a sign-in with no account. Sign in with a user " +
                    "name and password instead.",
            )
            else -> v
        }
    }

    /** Whether [t] or a cause of it is a refusal for want of a sign-in. */
    fun unauthenticated(t: Throwable?): Boolean =
        generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(8)
            .any { it is dev.niccc2007.filet.vfs.VfsException.AccessDenied && it.unauthenticated }

    /** What a working Test found: the shared folders at a whole server's top, else what is inside. */
    fun connected(count: Int, serverTop: Boolean): String = "Connected · " + when {
        serverTop && count == 0 -> "no shared folders"
        serverTop -> "$count shared folder" + if (count == 1) "" else "s"
        count == 0 -> "the folder is empty"
        else -> "$count item" + if (count == 1) "" else "s"
    }

    private fun classified(t: Throwable?): Verdict {
        if (t == null) return WORKING
        // Walked, because every provider wraps: sshj, smbj and the HTTP client all put their
        // own exception around the socket's.
        var at: Throwable? = t
        var steps = 0
        while (at != null && steps++ < DEPTH) {
            classify(at)?.let { return it }
            val next = at.cause
            if (next === at) break
            at = next
        }
        val message = t.message?.takeIf { it.isNotBlank() }
        return Verdict(false, "did not answer", message ?: "Filet could not reach this share.")
    }

    // turn a java tantrum into a sentence
    private fun classify(t: Throwable): Verdict? = when (t) {
        // ── it answered, and said no ──
        is VfsException.AccessDenied -> Verdict(
            false,
            "refused",
            "The share is there and the sign-in was refused. Check the user, the password, " +
                "and the domain if it is a work machine.",
        )

        is VfsException.NotFound -> Verdict(
            false,
            "no such share",
            "The device answered but has nothing at that name. Check the share name, or the " +
                "folder inside it this remote starts in.",
        )

        // ── nothing answered ──
        is UnknownHostException -> Verdict(
            false,
            "unknown name",
            "That name does not resolve on this network. An IP address works where a name " +
                "does not.",
        )

        is ConnectException -> Verdict(
            false,
            "refused the port",
            "Something is at that address but nothing is listening on that port. Check the " +
                "port, and that the service is actually running on the other device.",
        )

        is NoRouteToHostException -> Verdict(
            false,
            "no route",
            "That address is not reachable from this network. Both devices have to be on the " +
                "same Wi-Fi.",
        )

        is SocketTimeoutException -> Verdict(
            false,
            "timed out",
            "Nothing answered in time. The other device may be asleep, or a firewall is " +
                "dropping it silently.",
        )

        // Generic, and LAST among the IO exceptions, because every one above is also an
        // IOException and matching this first would swallow all of them.
        is IOException -> if (t.message?.contains("ECONNRESET") == true) {
            Verdict(
                false,
                "dropped",
                "The connection was closed partway. On SMB this is usually a server that " +
                    "refuses the protocol version Filet offered.",
            )
        } else {
            null
        }

        else -> null
    }

    // dig eight causes deep then give up
    private const val DEPTH = 8

    /** Labels that mean nothing answered at all; see [aboutReaching]. */
    private val NOT_REACHED = setOf("unknown name", "refused the port", "no route", "timed out", "did not answer")

    /**
     * Whether [v] is about reaching the device rather than about what it said, so its line offers
     * Network check. A refused sign-in or a missing share did answer: the network did its part.
     */
    fun aboutReaching(v: Verdict): Boolean = !v.ok && v.label in NOT_REACHED
}
