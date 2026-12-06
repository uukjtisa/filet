package dev.niccc2007.filet.update

/**
 * When the live update watcher reads the release feed, and when what it finds is offered.
 *
 * Decision: it reads only while Filet is in front, every [EVERY_MS] and on each return to the
 * front at most once per [RESUME_GAP_MS], and stops when Filet leaves, so nothing outlives the
 * screen: no service and no scheduled job. It reads `releases.atom` with a conditional GET
 * ([ReleaseFeed.poll], an unchanged feed answers 304 with no body), never the REST API, whose 60
 * unsigned requests an hour are shared by every device behind the same router. Spending them on a
 * five-minute loop is what left every Filet on a network unable to check for updates after 0.6.0.
 */
object UpdateWatch {
    /** Between two reads while Filet stays in front. */
    const val EVERY_MS = 5L * 60L * 1000L

    /** The least time between a read and the one a return to the front makes. */
    const val RESUME_GAP_MS = 60L * 1000L

    /** Whether coming to the front at [now] reads the feed, the last read having been at [last] (0 for none). */
    fun readAtResume(now: Long, last: Long): Boolean =
        last <= 0L || now < last || now - last >= RESUME_GAP_MS

    /** How long to wait from [now] before the next read, the last having been at [last]. A clock set back waits one interval. */
    fun waitFor(now: Long, last: Long): Long =
        if (now < last) EVERY_MS else (last + EVERY_MS - now).coerceIn(0L, EVERY_MS)

    /**
     * Whether [tag], which the gate would offer under [state], is offered again: a release not
     * offered in this run, or one offered before an answer that has changed since (a "Later"
     * whose three hours ran out). The same release under the same answer is not put up every
     * five minutes. When the gate last asked GitHub ([ReminderState.lastCheckedAt]) is not an answer.
     */
    fun offerAgain(tag: String, state: ReminderState, offeredTag: String?, offeredState: ReminderState?): Boolean =
        tag != offeredTag || offeredState == null || state.copy(lastCheckedAt = 0L) != offeredState.copy(lastCheckedAt = 0L)
}
