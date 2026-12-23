package dev.niccc2007.filet.webdav

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import dev.niccc2007.filet.log.FiletLog

/**
 * The one way Filet asks for the address of a service it heard: one lookup at a time, each with a
 * time limit, for every list that needs one (Nearby, network drives, Look for servers).
 *
 * Android before 14 looks up one service at a time for a client and refuses a second with
 * `FAILURE_ALREADY_ACTIVE`. The three lists each asked by themselves, on the same client, with
 * retries that raced each other.
 *
 * Bug identified here: a lookup of a service that had just gone can end with no answer at all, and
 * Android then holds the client's one place for it for good. Every later lookup was refused, in all
 * three lists, until Filet's process ended: a phone was heard on every round and never listed. An
 * unanswered lookup is given up on after [LIMIT_MS] now, and the next one goes out on a new client,
 * whose place is free.
 */
object NsdLookup {

    /** Longer than a phone asleep on Wi-Fi takes to answer, shorter than a round of Nearby's list. */
    const val LIMIT_MS = 4_000L

    private class Ask(val wanted: () -> Boolean, val info: NsdServiceInfo, val found: (NsdServiceInfo) -> Unit)

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val line = LookupLine<Ask>()
    private var client: NsdManager? = null

    /**
     * Looks [info] up for the list called [who] and hands over what was [found], on Android's own
     * thread. A lookup of the same service still in line is replaced. [wanted] is asked again when
     * its turn comes: a list that has closed takes nobody's time.
     */
    fun of(context: Context, who: String, info: NsdServiceInfo, wanted: () -> Boolean, found: (NsdServiceInfo) -> Unit) {
        val app = context.applicationContext
        val key = "$who ${info.serviceType} ${info.serviceName}"
        main.post {
            line.add(key, Ask(wanted, info, found))
            next(app)
        }
    }

    // one lookup at a time because android said so
    private fun next(app: Context) {
        val turn = line.next { it.wanted() } ?: return
        val limit = Runnable {
            // it never answers. so we stop waiting
            if (!line.end(turn, LookupLine.End.SILENT)) return@Runnable
            FiletLog.i("nsd") { "a lookup got no answer, going on with a new client" }
            client = null
            next(app)
        }
        fun over(how: LookupLine.End) = main.post {
            if (!line.end(turn, how)) return@post
            main.removeCallbacks(limit)
            // Refused although it was the only one: the place is held by one that never ended.
            if (how == LookupLine.End.REFUSED) client = null
            next(app)
        }
        // android won't time out so i do it
        main.postDelayed(limit, LIMIT_MS)
        val manager = client ?: fresh(app).also { client = it }
        if (manager == null) { over(LookupLine.End.FAILED); return }
        @Suppress("DEPRECATION")
        runCatching {
            manager.resolveService(turn.ask.info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    over(if (code == NsdManager.FAILURE_ALREADY_ACTIVE) LookupLine.End.REFUSED else LookupLine.End.FAILED)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    // A late answer is still an answer: the line has gone on, and the list may use it.
                    if (turn.ask.wanted()) runCatching { turn.ask.found(info) }.onFailure { FiletLog.w("nsd", "a found service was not taken", it) }
                    over(LookupLine.End.ANSWERED)
                }
            })
        }.onFailure { over(LookupLine.End.FAILED) }
    }

    /** A client of its own: Android keeps one for each context, so a new one needs a new context. */
    private fun fresh(app: Context): NsdManager? = runCatching {
        app.createConfigurationContext(app.resources.configuration).getSystemService(NsdManager::class.java)
    }.getOrNull()
}

/**
 * Whose turn it is to be looked up. One at a time; a service that gave no answer waits behind those
 * that did, so one dead record can't hold up the rest round after round. Pure; one thread only.
 */
class LookupLine<T> {

    enum class End { ANSWERED, FAILED, REFUSED, SILENT }

    class Turn<T>(val key: String, val ask: T, val tries: Int)

    private class Waiting<T>(val ask: T, val tries: Int)

    private val waiting = LinkedHashMap<String, Waiting<T>>()
    private val silent = HashSet<String>()
    private var now: Turn<T>? = null

    /** Puts [ask] in line, in place of an earlier one for the same [key]. */
    fun add(key: String, ask: T) {
        waiting[key] = Waiting(ask, 0)
    }

    /** The next one to look up, or null while one is running or nobody is waiting. */
    fun next(wanted: (T) -> Boolean): Turn<T>? {
        if (now != null) return null
        waiting.values.removeAll { !wanted(it.ask) }
        val key = waiting.keys.firstOrNull { it !in silent } ?: waiting.keys.firstOrNull() ?: return null
        val w = waiting.remove(key)!!
        return Turn(key, w.ask, w.tries).also { now = it }
    }

    /** [turn] is over. False when it already was. One that failed or was refused goes again, [TRIES] times in all. */
    fun end(turn: Turn<T>, how: End): Boolean {
        if (now !== turn) return false
        now = null
        if (how == End.SILENT) silent += turn.key else silent -= turn.key
        // failed. two more chances
        val again = (how == End.FAILED || how == End.REFUSED) && turn.tries + 1 < TRIES
        if (again) waiting.putIfAbsent(turn.key, Waiting(turn.ask, turn.tries + 1))
        return true
    }

    companion object {
        const val TRIES = 3
    }
}
