package dev.niccc2007.filet.nearby

/**
 * Who is tearing sharing down, and therefore what is still left to do.
 *
 * Bug identified here: stopping sharing was two functions that each called the other.
 * `NearbyManager.stop()` finished by telling the foreground service to stop, and the service's
 * stop branch began by telling the manager to stop - so one press of Stop set off a ping-pong
 * of service intents that never terminated. Every lap re-posted the ongoing notification, and
 * every lap called `server.stop()`.
 *
 * The visible damage was not the loop itself but what it did to the *next* start. A start
 * binds the socket and publishes a running state, and then the next `ACTION_STOP` still in the
 * queue pulls it straight back down. Sharing appears to come on and go off again, and no
 * amount of pressing Start helps, because each press feeds the same queue. Nothing was logged
 * and nothing threw: every individual call did exactly what it was written to do.
 *
 * So teardown stops being symmetrical. There is one place that stops the server, and only a
 * stop that came from the screen also has a service left to stop - the other two origins *are*
 * the service, and it stops itself directly rather than asking to be stopped.
 */
/** What ending a fast share ends with it, and when a closed one may end. Pure. */
object FastEnd {
    /**
     * Whether ending a fast share also stops sharing over this network: only when sharing was
     * switched on for a fast share ([startedForFast]) and no fast share is left running
     * ([running] counts the ones left).
     */
    fun stopsSharing(startedForFast: Boolean, running: Int): Boolean = startedForFast && running == 0

    /**
     * How long a phone that has not given its last word is waited for after it was last heard
     * from: the same ten minutes an unanswered push waits on the other phone ([PushRules.STALE_MS]).
     */
    const val WAIT_MS = PushRules.STALE_MS

    /**
     * How long a phone that took files and has not said it is done is waited for once its last
     * download ended. A Filet older than the done-taking word never says it, and neither does a
     * camera's browser; a gap between two of its files is seconds (RetryRule's longest wait is 15).
     */
    const val QUIET_MS = 60_000L

    /**
     * One phone a fast share went to, as the sending phone knows it: the push's own reply
     * ([said], null for a phone that came by the code instead), what it told back ([told]), what
     * the server saw of it ([seen]), its downloads running now ([active]), and when anything was
     * last heard from it or sent to it ([lastAt]).
     */
    data class Receiver(val said: String?, val told: FastAnswer?, val seen: FastSeen?, val active: Int, val lastAt: Long)

    /**
     * Whether [r] still holds a closed fast share open.
     *
     * Bug identified here: closing the fast share dialogue ended the share at once, so a phone
     * still taking the files got the next one refused and kept only part of the send. A closed
     * share now waits for every phone it went to: until that phone declines, says its taking is
     * done, or goes quiet for [WAIT_MS] (or [QUIET_MS] after a download, from a phone that never
     * says it is done). A download running now always holds it.
     */
    fun waitsOn(r: Receiver, now: Long): Boolean = when {
        r.active > 0 -> true
        r.told?.declined == true || r.told?.got != null -> false
        r.said == PushReply.UNREACHED || r.said == "blocked" || r.said == PushReply.NONE -> false
        r.told != null -> now - r.lastAt < WAIT_MS
        // they're busy fetching. leave them alone
        r.seen == FastSeen.FETCHING -> now - r.lastAt < QUIET_MS
        else -> now - r.lastAt < WAIT_MS
    }

    /** Whether a fast share closed with its dialogue can end now: no phone it went to still holds it. */
    fun drained(receivers: Collection<Receiver>, now: Long): Boolean = receivers.none { waitsOn(it, now) }
}

/**
 * Whether sharing has been idle long enough to stop itself: [minutes] with no request, and no
 * download or upload running.
 *
 * Bug identified here: the idle clock was stamped when a request arrived and when a file finished,
 * so a single download longer than the idle time (a long video at 30 minutes, the default) was
 * idle by the clock while it was still streaming, and sharing stopped under it.
 */
object ServerIdle {
    fun expired(minutes: Int, lastActivity: Long, now: Long, streaming: Int): Boolean =
        minutes > 0 && streaming <= 0 && now - lastActivity > minutes * 60_000L
}

/** Work running now, counted per key: a fast share's downloads, by share and phone. Thread-safe. */
class Running<K> {
    private val counts = HashMap<K, Int>()

    @Synchronized fun begin(key: K) {
        counts[key] = (counts[key] ?: 0) + 1
    }

    @Synchronized fun end(key: K) {
        val n = (counts[key] ?: 0) - 1
        // zero means nobody's here
        if (n > 0) counts[key] = n else counts.remove(key)
    }

    @Synchronized fun count(key: K): Int = counts[key] ?: 0

    @Synchronized fun total(): Int = counts.values.sum()

    @Synchronized fun snapshot(): Map<K, Int> = HashMap(counts)
}

enum class StopOrigin {
    /** The Stop sharing button in the app. The service is still up and has to be told. */
    SCREEN,

    /** The Stop action on the notification, handled inside the service. */
    SERVICE,

    /** The service's own idle watch, or its own failure to show a notification. */
    IDLE,
}

/**
 * Whether stopping from [origin] should send the foreground service a stop intent.
 *
 * True for exactly one origin. Anything reached from inside the service must answer false, or
 * the service asks itself to stop and the cycle is back - which is why this is a function with
 * a test rather than a condition written inline at three call sites.
 */
fun tellsTheService(origin: StopOrigin): Boolean = when (origin) {
    StopOrigin.SCREEN -> true
    StopOrigin.SERVICE, StopOrigin.IDLE -> false
}

/** The origins that are already running inside the service. */
val INSIDE_THE_SERVICE = setOf(StopOrigin.SERVICE, StopOrigin.IDLE)
