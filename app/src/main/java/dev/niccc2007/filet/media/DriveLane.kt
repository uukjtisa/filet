package dev.niccc2007.filet.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * How pictures of videos on network drives take turns: a few at once on each drive and a few in
 * all, so one slow drive holds up neither another drive nor the phone's own videos.
 */
internal class DriveLane(
    private val perDrive: Int = 2,
    total: Int = 3,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val all = Semaphore(total)
    private val drives = ConcurrentHashMap<String, Semaphore>()

    /** [read] with a place on [drive], given back only once [read] is over. */
    suspend fun <T> place(drive: String, read: suspend () -> T): T =
        drives.computeIfAbsent(drive) { Semaphore(perDrive) }.withPermit { all.withPermit { read() } }

    /** Until when a drive that failed is left alone. */
    private val resting = ConcurrentHashMap<String, Long>()

    private fun restMs(drive: String): Long = resting[drive]?.let { (it - now()).coerceAtLeast(0L) } ?: 0L

    /** Ask every drive again at once: Refresh. */
    fun wake() = resting.clear()

    /**
     * [one] picture off [drive], after [quiet] and with a place of its own.
     *
     * Bug identified here: a drive that had been switched off was asked for every row there was, two
     * tries of many seconds each, and again on every scroll. After a failure the drive is left alone
     * for [REST_MS] by all but the row that met it, whose second try is still its own. The rows on
     * screen wait that out once and ask; one that finds the drive gone again stops asking.
     *
     * [first] is the file being looked at: it takes no turn and does not wait for the rest.
     */
    suspend fun <T> take(drive: String, first: Boolean, quiet: suspend () -> Unit, one: suspend () -> Try<T>): Try<T> {
        var met = false
        suspend fun noted(): Try<T> = one().also {
            if (it == Try.DriveFailed) {
                met = true
                resting[drive] = now() + REST_MS
            } else if (it != Try.GaveWay) resting -= drive
        }
        if (first) return ask(quiet) { noted() }
        var waited = false
        while (true) {
            // Looked at again with the place in hand: the drive may have failed while this waited.
            val end = ask(quiet) { place(drive) { if (!met && restMs(drive) > 0L) Try.Resting else noted() } }
            if (end != Try.Resting) return end
            if (waited) return Try.DriveFailed
            waited = true
            // let the drive breathe
            delay(restMs(drive))
        }
    }

    /** How one try at a picture ended. */
    sealed interface Try<out T> {
        data class Made<T>(val picture: T) : Try<T>

        /** The drive answered and this way of reading gave no picture. */
        data object None : Try<Nothing>

        /** The drive failed, which says nothing about the file. */
        data object DriveFailed : Try<Nothing>

        /** Not asked: it failed for another a moment ago. */
        data object Resting : Try<Nothing>

        /** Stopped so that something playing from the same drive has it. */
        data object GaveWay : Try<Nothing>
    }

    companion object {
        /**
         * [one] try, after [quiet]. A drive that failed is asked once more a moment later, and no
         * more than once: a drive that is gone must not be asked for as long as a row is looked at.
         * Having given way to playback is not a failure, and is waited out.
         */
        suspend fun <T> ask(quiet: suspend () -> Unit, one: suspend () -> Try<T>): Try<T> {
            var failed = false
            while (true) {
                quiet()
                val end = one()
                when (end) {
                    Try.GaveWay -> delay(BREATH_MS)
                    Try.DriveFailed -> {
                        if (failed) return end
                        failed = true
                        delay(RETRY_MS)
                    }
                    else -> return end
                }
            }
        }

        /**
         * [work] in [scope], and on a cancel [stop] called and [work] waited out before the cancel
         * goes on. Reads of a video block, and a blocked read does not see a cancel; without the
         * wait its place was given to another while it was still reading.
         */
        suspend fun <T> untilLetGo(scope: CoroutineScope, stop: () -> Unit, work: suspend () -> T): T {
            val job = scope.async { work() }
            return try {
                job.await()
            } catch (e: CancellationException) {
                stop()
                job.cancel()
                withContext(NonCancellable) { job.join() }
                throw e
            }
        }

        // try the slow drive again in a second and a half
        const val RETRY_MS = 1_500L

        /** How long a drive that failed is left alone. */
        const val REST_MS = 10_000L
        private const val BREATH_MS = 200L
    }
}
