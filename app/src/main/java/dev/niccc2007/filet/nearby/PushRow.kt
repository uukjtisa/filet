package dev.niccc2007.filet.nearby

/**
 * What the sending phone's own server has seen of a fast share it pushed, from one address.
 *
 * The push's own reply is one signal and can be lost - a slow answer, a reply that never makes
 * it back - while the other phone carries on and takes the files. Its requests to this phone's
 * server are a second signal that cannot be lost that way: a phone asking about the share holds
 * it, and a phone fetching its files took it.
 */
enum class FastSeen { ASKED, FETCHING }

/**
 * The other phone's answer to a push, told back once it was given: declined, or [taken] of [of].
 * Told again once the files are in: [got] of them arrived, and [stopped] when the taking ended
 * early. [got] is null until then. A decline the other phone made without anyone choosing it
 * carries [why] (an [OfferEnd]'s word); an older Filet sends none, and reads as declined.
 */
data class FastAnswer(
    val declined: Boolean,
    val taken: Int,
    val of: Int,
    val got: Int? = null,
    val stopped: Boolean = false,
    val why: String? = null,
)

/** The states a push row has before the other phone answers, beside the answers it sends. */
object PushReply {
    const val SENDING = "sending"
    /** Nothing at its address answered the connection: gone, asleep, or at another address. */
    const val UNREACHED = "unreached"
    /** The push went out and no reply came back in time. It may still have arrived. */
    const val UNANSWERED = "unanswered"
    /** Not sent: sharing was off when the push was asked for. */
    const val NONE = "none"
}

/** A push row's words, from the reply and what the server saw. Pure. */
object PushRow {
    /** What the server has seen from one address after a new request; fetching is never undone. */
    fun seen(prev: FastSeen?, fetching: Boolean): FastSeen =
        if (fetching || prev == FastSeen.FETCHING) FastSeen.FETCHING else FastSeen.ASKED

    /**
     * Bug identified here: the row read only the push's own reply, and any failure of it -
     * including a reply that timed out after the push had landed - read "No answer. Is Filet open
     * on it?" while the other phone was showing the pop-up or already taking the files. What the
     * server sees from that phone now outranks a reply that went missing.
     */
    fun detail(said: String?, seen: FastSeen?, paired: Boolean, told: FastAnswer? = null, quiet: Boolean = false): String = when {
        // What the other phone said once it answered outranks what was guessed before it did.
        told?.declined == true -> declined(told.why)
        // Bug identified here: the row stopped at "taking the files" and never said how it ended.
        // The other phone tells once its taking is over, and that is the last word.
        told?.got != null -> landed(told)
        told != null && told.taken < told.of -> "Accepted ${told.taken} of ${told.of}"
        seen == FastSeen.FETCHING -> "Answered: taking the files"
        told != null -> "Accepted"
        said == "blocked" -> "They are not taking pushes from this phone"
        // Bug identified here: a push nobody answered read "waiting" for as long as the dialogue
        // was open, long after the other phone had let it go. It ends as the other phone's does.
        quiet && waiting(said, seen) -> "No answer in 10 minutes"
        said == "accepted" -> "Sent: it arrives without asking"
        said == "held" -> "Waiting: their pop-ups are off"
        asked(said) || seen == FastSeen.ASKED -> "Sent: waiting for them to accept"
        said == PushReply.SENDING -> "Sending…"
        said == PushReply.UNANSWERED -> "Sent, no reply yet"
        said == PushReply.UNREACHED -> "Could not reach it. Is Filet open on it? Tap to try again"
        said == null -> if (paired) "Paired" else "Tap to send"
        else -> "No answer. Is Filet open on it?"
    }

    /**
     * A decline, by why it was made. [OfferEnd.DISMISSED] is a decline as much as the button: the
     * ask was closed without taking anything.
     */
    fun declined(why: String?): String = when (why) {
        OfferEnd.BLOCKED.word -> "They are not taking pushes from this phone"
        OfferEnd.EXPIRED.word -> "No answer in 10 minutes"
        OfferEnd.GONE.word -> "They lost touch with this phone"
        OfferEnd.REPLACED.word -> "Replaced by a newer send"
        OfferEnd.RESTARTED.word -> "Their Filet closed before answering"
        else -> "Declined"
    }

    /** How the taking ended, in the row. */
    fun landed(told: FastAnswer): String {
        val got = told.got ?: 0
        return when {
            told.stopped && got == 0 -> "Stopped: nothing arrived"
            told.stopped -> "Stopped after $got of ${told.taken}"
            got == told.of -> if (got == 1) "Received" else "Received all $got"
            else -> "Received $got of ${told.of}"
        }
    }

    /** Whether the row shows as answered: the other phone has the offer or the files. */
    fun answered(said: String?, seen: FastSeen?, told: FastAnswer? = null, quiet: Boolean = false): Boolean =
        told?.declined != true && !(quiet && told == null && waiting(said, seen)) &&
            (told != null || seen != null || asked(said) || said == "accepted" || said == "held")

    /** Sent, and the other phone has not answered or taken anything yet. */
    private fun waiting(said: String?, seen: FastSeen?): Boolean =
        seen != FastSeen.FETCHING && (asked(said) || said == "held" || said == PushReply.UNANSWERED || seen == FastSeen.ASKED)

    /**
     * The answer a phone told back, or null for anything that is not one. "received" is the
     * second telling, once the files are in: [got] of [taken] arrived, [stopped] when it ended
     * early. A Filet too old to send it never does, and its row stays at "taking the files".
     */
    fun answerOf(answer: String?, taken: Int, of: Int, got: Int = 0, stopped: Boolean = false, why: String? = null): FastAnswer? = when {
        of <= 0 -> null
        answer == "declined" -> FastAnswer(true, 0, of, why = why?.take(20)?.ifEmpty { null })
        answer == "accepted" -> FastAnswer(false, taken.coerceIn(1, of), of)
        answer == "received" -> taken.coerceIn(1, of).let { t -> FastAnswer(false, t, of, got.coerceIn(0, t), stopped) }
        else -> null
    }

    /**
     * [next] told by a phone, over what it told before. The two tellings travel separately and can
     * arrive out of order, so a last word (declined, or the files in) is never taken back by an
     * earlier one arriving late.
     *
     * Bug identified here: the second telling replaced the first whichever came last, so an
     * "accepted" overtaken on the network by its own "received" put the row back at "taking the
     * files" for good.
     */
    fun merge(prev: FastAnswer?, next: FastAnswer): FastAnswer =
        if (prev != null && final(prev) && !final(next)) prev else next

    private fun final(a: FastAnswer) = a.declined || a.got != null

    /**
     * Whether the other phone is showing the question.
     *
     * Bug identified here: the other phone answers with its [PushAnswer] in lower case, "ask",
     * and this row looked for "asked". Every push that landed and put a card on the other phone's
     * screen fell through to "No answer. Is Filet open on it?" the moment it was sent. Both words
     * are read, so a Filet of either age is understood.
     */
    private fun asked(said: String?) = said == "ask" || said == "asked"
}

/** Addresses as they go into a link. Pure. */
object NetHost {
    /**
     * An address as a link's host and port. An IPv6 address is bracketed, and its interface
     * suffix dropped, which a link cannot carry.
     *
     * Bug identified here: links were made as `http://$host:$port`. Since Android 14 a looked-up
     * phone can come back with an IPv6 address first, and `http://fe80::1c2:8790` is not a link
     * to anything - the push failed before it left. It depended on which address the other phone
     * listed first, so it came and went, and only from the newer phone.
     */
    fun authority(host: String, port: Int): String {
        val h = plain(host)
        return (if (':' in h) "[$h]" else h) + ":" + port
    }

    /**
     * An address as one phone would know another by: an IPv4 address that arrived wrapped in
     * IPv6 (`::ffff:192.168.1.4`, as a dual-stack server sees it) is unwrapped, and an interface
     * suffix is dropped.
     */
    fun plain(address: String): String {
        val a = address.trim().removePrefix("/").substringBefore('%').removeSurrounding("[", "]")
        val v4 = a.removePrefix("::ffff:").removePrefix("::FFFF:")
        return if (v4 != a && v4.count { it == '.' } == 3) v4 else a
    }
}
