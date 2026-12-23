package dev.niccc2007.filet.locker

/**
 * How long the password field waits after wrong tries.
 *
 * Decision: five free tries, then 30 s, 1 min, 5 min, 15 min, and an hour for every try after
 * that. Typos cost nothing; a person working through a list of guesses gets about thirty an hour
 * once the waits start, on top of each guess's own key stretching. The Locker is never erased for
 * wrong tries: the files are already unreadable without the password, and erasing would only hand
 * a thief a way to destroy them.
 *
 * Read off the wall clock, since the count has to survive Filet being closed. A clock moved back
 * past the last wrong try restarts the wait in full rather than ending it.
 */
object LockerAttempts {
    // five free mistakes
    const val FREE = 5
    private val WAITS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

    /** The wait that follows the [fails]th wrong try in a row, 0 for the free ones. */
    fun waitAfter(fails: Int): Long = if (fails < FREE) 0L else WAITS[minOf(fails - FREE, WAITS.size - 1)]

    /** Milliseconds left before another try, after [fails] wrong tries, the last at [lastFailAt]. */
    fun left(fails: Int, lastFailAt: Long, now: Long): Long {
        val wait = waitAfter(fails)
        if (wait == 0L) return 0L
        if (now < lastFailAt) return wait
        // sit in the corner until the timer ends
        return (lastFailAt + wait - now).coerceAtLeast(0L)
    }

    /** "0:27", "4:05", "1:00:00", for the line under the field. */
    fun clock(ms: Long): String {
        val s = (ms + 999) / 1000
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        val two = { n: Long -> n.toString().padStart(2, '0') }
        return if (h > 0) "$h:${two(m)}:${two(sec)}" else "$m:${two(sec)}"
    }
}
