package dev.niccc2007.filet.vfs.transfer

/**
 * When a transfer that IS moving is moving too slowly to wait for, given somewhere else to send it.
 *
 * [StallRule] cuts a connection that has stopped. A host that takes bytes at a trickle never stops,
 * so it passed that rule for hours: a Portal piece went to 0x0.st at 3 to 4 kbit/s while the host
 * answered its own page with a server error, and the send showed "about 26 h left" with four other
 * hosts on. This rule is for the transfers that HAVE another place to go (a Portal piece and its
 * other hosts); a copy to one network drive has nowhere else, and is left to [StallRule].
 *
 * Slow is judged two ways, and either is enough:
 * - under [FLOOR_BPS], which no working host is, on any connection worth sending over;
 * - under a tenth of the best rate this send has seen ([BEHIND]), so a host at 100 KB/s is left when
 *   another just took a piece at 3 MB/s, and kept when every host is that slow (the phone's own
 *   connection is the limit then, and moving would only start the piece again).
 *
 * Never before [GRACE_MS], and only over a full [WINDOW_MS]: a connection starts slow (TCP's slow
 * start, TLS), and the first megabytes go into the phone's own send buffer at once, which reads as
 * fast. Never when the rest would be done within [WORTH_MS] even at this rate: leaving starts the
 * piece again from its first byte somewhere else.
 */
object SlowRule {

    /** How long a transfer runs before it can be called slow. */
    const val GRACE_MS = 20_000L

    /** The stretch the rate is measured over: the last this many milliseconds. */
    const val WINDOW_MS = 20_000L

    /** Slower than this is too slow, whatever else this send has seen: 16 KB a second. */
    const val FLOOR_BPS = 16L * 1024

    /** Slower than the best rate seen, divided by this, is too slow. */
    const val BEHIND = 10

    /** A transfer that would finish within this at its rate now is let finish. */
    const val WORTH_MS = 120_000L

    /**
     * Whether to leave a transfer [sinceStartMs] old that moved [recentBytes] in its last [recentMs]
     * and has [left] bytes to go, when the best rate this send has seen is [bestBps].
     */
    fun tooSlow(sinceStartMs: Long, recentBytes: Long, recentMs: Long, left: Long, bestBps: Long): Boolean {
        if (sinceStartMs < GRACE_MS || recentMs < WINDOW_MS || left <= 0) return false
        val bps = recentBytes * 1000 / recentMs
        if (bps >= maxOf(FLOOR_BPS, bestBps / BEHIND)) return false
        if (bps <= 0) return true
        return left * 1000 / bps > WORTH_MS
    }

    /** [bps] as words for the line that says why a host was left: "2 KB/s". */
    fun rate(bps: Long): String = when {
        bps >= 1024L * 1024 -> "%.1f MB/s".format(java.util.Locale.US, bps / (1024.0 * 1024))
        bps >= 1024 -> "${bps / 1024} KB/s"
        else -> "$bps B/s"
    }
}

/**
 * Bytes moved over the last [windowMs], from samples of a running count. Fed a sample every few
 * seconds by whoever watches the transfer; holds only the samples inside the window and one before
 * it, so it stays a handful of entries however long the transfer runs.
 */
class RateWindow(private val windowMs: Long = SlowRule.WINDOW_MS) {

    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** The running count is [count] at [now]. */
    fun add(now: Long, count: Long) {
        samples.addLast(now to count)
        // Keep one sample at or before the window's start, so the window is measured in full.
        while (samples.size > 2 && samples[1].first <= now - windowMs) samples.removeFirst()
    }

    /** How long the samples held span, up to the window: the `recentMs` of [SlowRule.tooSlow]. */
    fun spanMs(): Long {
        if (samples.size < 2) return 0
        return samples.last().first - samples.first().first
    }

    /** The bytes moved across [spanMs]. */
    fun bytes(): Long {
        if (samples.size < 2) return 0
        return samples.last().second - samples.first().second
    }

    /** The rate across [spanMs], in bytes a second; 0 before two samples. */
    fun bps(): Long {
        val span = spanMs()
        // bytes per second. basic math. still checked it twice
        return if (span <= 0) 0 else bytes() * 1000 / span
    }
}
