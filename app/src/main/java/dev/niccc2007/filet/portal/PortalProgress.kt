package dev.niccc2007.filet.portal

/**
 * What a running send says about itself: the time it has left, and the line naming what it is
 * doing now. Pure, so the wording and the arithmetic are tested off the device.
 */
object PortalProgress {
    /** Too early for the rate to mean anything: the first seconds are a connection being made. */
    const val SETTLE_MS = 3_000L

    /**
     * "about 40 s left", "about 3 min left", "about 1 h 20 min left", or null while there is no
     * honest figure: before [SETTLE_MS], before a byte has gone, or once it is done.
     *
     * Decision: from the average since the start, not the last few seconds. A send goes host by
     * host and piece by piece, with a pause at each new piece while it connects, so a recent rate
     * swings between zero and fast and the figure would jump on every piece. The average settles.
     */
    fun left(done: Long, total: Long, elapsedMs: Long): String? {
        // too early to guess the time left
        if (elapsedMs < SETTLE_MS || done <= 0 || done >= total) return null
        val ms = (total - done).toDouble() * elapsedMs / done
        val s = (ms / 1000).toLong().coerceAtLeast(1)
        return "about " + when {
            s < 10 -> "$s s"
            s < 60 -> "${(s + 4) / 5 * 5} s"
            s < 3600 -> "${(s + 30) / 60} min"
            else -> {
                // round it. nobody trusts the seconds anyway
                val m = (s + 30) / 60
                if (m % 60 == 0L) "${m / 60} h" else "${m / 60} h ${m % 60} min"
            }
        } + " left"
    }

    /**
     * Where a file on its way is going, under its name in the send's list: "piece 3 of 12 · to
     * x0.at"; a file in one piece leaves the count out.
     */
    fun toHost(piece: Int, pieces: Int, host: String): String =
        (if (pieces > 1) "piece $piece of $pieces · " else "") + "to $host"

    /**
     * The send's own line while its files go: "16 at once · 34 of 120 sent". Each file's host
     * is on its own row, so this says only how many go together and how far the send is.
     */
    fun atOnce(lanes: Int, up: Int, files: Int): String =
        (if (lanes > 1) "$lanes at once · " else "") + "$up of $files sent"

    /** The host as the line names it, with its try. Why the host before was left is [FileGoing.why], a line of its own. */
    fun hostLabel(host: String, attempt: Int): String = if (attempt == 1) host else "$host (try $attempt)"

    /** Why a host was left for the next: "0x0.st was too slow (2 KB/s)". */
    fun leftSlow(host: String, rate: String): String = "$host was too slow ($rate)"

    /** A host that refused this sender, left for the rest of the send: "Litterbox refused (403)". */
    fun leftRefused(host: String, code: Int): String = "$host refused ($code)"

    /** A host that cut several pieces together, left for the rest of the send. */
    fun leftCut(host: String): String = "$host dropped the uploads"

    /**
     * Every byte of a piece is out and the host has not answered yet. A host that stores a large
     * piece before it answers can take a minute, and a full bar with no word read as stuck at 99%.
     */
    fun confirmingOn(host: String): String = "waiting for $host to confirm"
}
