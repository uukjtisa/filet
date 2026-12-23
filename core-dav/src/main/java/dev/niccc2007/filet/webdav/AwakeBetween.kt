package dev.niccc2007.filet.webdav

/**
 * Keeps this device awake from the first byte of a transfer until a while after the last one ends.
 *
 * Bug identified here: the phone was held awake only while a file was arriving. A PC that maps the
 * share as a drive does not send file after file: Windows copies each file to its own disk first,
 * in full, and only then uploads it. Between two files there is nothing on the wire for as long as
 * that takes, which for a file of a few gigabytes is most of a minute, and the phone went to sleep
 * in the gap. The next file found nobody there, Explorer stopped the copy with "unreachable", and
 * Windows goes on giving that answer for a minute without asking again. Copies started from the
 * phone never met it, because there one job holds the phone for the whole copy.
 *
 * So an upload holds on for [AFTER_WRITE_MS] after it ends, and a download for [AFTER_READ_MS]: a
 * device reading asks for its next file at once. A request that moves no file holds nothing, or a
 * folder left open on a PC would keep the phone awake for good.
 *
 * @param acquire takes the hold; null where there is nothing to take.
 * @param later runs a block after a delay.
 */
internal class AwakeBetween(
    private val acquire: () -> AutoCloseable?,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val later: (Long, () -> Unit) -> Unit = ::afterDelay,
) {
    private var held: AutoCloseable? = null
    private var moving = 0
    private var until = 0L
    private var waiting = false

    /** A transfer begins. Close what it returns when the transfer ends; twice is harmless. */
    fun begin(lingerMs: Long): AutoCloseable {
        // awake or asleep. decide together
        synchronized(this) {
            moving++
            if (held == null) held = runCatching(acquire).getOrNull()
        }
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        return AutoCloseable { if (ended.compareAndSet(false, true)) end(lingerMs) }
    }

    private fun end(lingerMs: Long) {
        synchronized(this) {
            moving--
            until = maxOf(until, now() + lingerMs)
            if (waiting) return
            waiting = true
        }
        later(lingerMs, ::look)
    }

    private fun look() {
        val more = synchronized(this) {
            val left = until - now()
            // One still running arms this again when it ends.
            if (moving > 0 || held == null || left <= 0) {
                waiting = false
                if (moving == 0) letGo()
                return
            }
            left
        }
        later(more, ::look)
    }

    /** Sharing has stopped: there is no next file. */
    fun stop() = synchronized(this) {
        until = 0L
        if (moving == 0) letGo()
    }

    private fun letGo() {
        runCatching { held?.close() }
        held = null
    }

    companion object {
        // five minutes in case windows wants more
        const val AFTER_WRITE_MS = 5 * 60_000L
        const val AFTER_READ_MS = 30_000L

        private val clock by lazy {
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "filet-dav-awake").apply { isDaemon = true } }
        }

        private fun afterDelay(ms: Long, run: () -> Unit) {
            clock.schedule(run, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }
}
