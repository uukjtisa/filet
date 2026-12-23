package dev.niccc2007.filet.locker

/**
 * How a Keep unlocked holds the Locker open. Names decided 2026-11-16.
 *
 * [IN_FILET] keeps it open across tabs and folders; Filet leaving the screen locks it, as the
 * screen turning off does (that stops Filet's screens too). [EVERYWHERE] keeps it open for the
 * time set even after Filet is closed; a phone restart always locks.
 */
enum class HoldMode { IN_FILET, EVERYWHERE }

/**
 * A Keep unlocked that is running, timed on the clock that counts from the phone's start
 * (`SystemClock.elapsedRealtime`), so changing the phone's clock neither ends it nor stretches it.
 */
data class Hold(val mode: HoldMode, val startedElapsed: Long, val endsElapsed: Long) {
    val totalMs: Long get() = (endsElapsed - startedElapsed).coerceAtLeast(0L)

    fun leftMs(nowElapsed: Long): Long = (endsElapsed - nowElapsed).coerceAtLeast(0L)

    /** How much of the time set is still left, 1 at the start and 0 at the end: the header's bar. */
    fun fraction(nowElapsed: Long): Float =
        if (totalMs == 0L) 0f else (leftMs(nowElapsed).toFloat() / totalMs).coerceIn(0f, 1f)
}

/** What could lock the Locker. */
enum class LockEvent {
    /** The pane went to another folder or tab. */
    LEFT_FOLDER,

    /** The last of Filet's screens stopped: another app, the home screen, or the screen off. */
    LEFT_FILET,

    /** A Keep unlocked ran out. */
    TIMER_UP,

    /** Lock was pressed: on the header, the card, or the notification. */
    LOCK_PRESSED,
}

/**
 * Whether [event] locks the Locker while [hold] runs, where [setting] is the switch for that
 * event ("Lock when you leave the Locker" for [LockEvent.LEFT_FOLDER], "Lock when Filet goes to
 * the background" for [LockEvent.LEFT_FILET]).
 *
 * Exhaustive over the events, so a new way to lock has to be decided here for both holds.
 */
object HoldRule {
    // does this lock it. ask the big when
    fun locks(event: LockEvent, hold: Hold?, setting: Boolean): Boolean = when (event) {
        LockEvent.LOCK_PRESSED, LockEvent.TIMER_UP -> true
        // Either hold is a promise not to lock on a tab or folder change; that is what it is for.
        LockEvent.LEFT_FOLDER -> hold == null && setting
        LockEvent.LEFT_FILET -> when (hold?.mode) {
            null -> setting
            // In Filet means while Filet is open: minimised, another app, or the screen off locks.
            HoldMode.IN_FILET -> true
            HoldMode.EVERYWHERE -> false
        }
    }
}

/**
 * The time left under the header's title, in the three forms the approved mock draws:
 * "12:57 minutes left", "1:23:23 hours left", "45 seconds left".
 *
 * Decision: plural from one hour on, as a clock time reads ("1:23:23 hours"), and the seconds
 * counted in words under a minute, because "0:45 minutes left" reads as a slip. Rounded up, so
 * the last second shows "1 second left" rather than "0 seconds left" before it locks.
 */
object TimeLeft {
    fun words(ms: Long): String {
        // round up so it never says 0 while it's open
        val s = (ms.coerceAtLeast(0L) + 999) / 1000
        val two = { n: Long -> n.toString().padStart(2, '0') }
        return when {
            s >= 3600 -> "${s / 3600}:${two(s % 3600 / 60)}:${two(s % 60)} hours left"
            s >= 60 -> "${s / 60}:${two(s % 60)} minutes left"
            s == 1L -> "1 second left"
            else -> "$s seconds left"
        }
    }
}
