package dev.niccc2007.filet.stream

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Which network drives something is being played from. Pictures of a drive's videos wait until it
 * is not, and one already being read stops, so they never take from the video or song being played.
 *
 * Bug identified here: only recent bytes counted. The stream server reads far ahead and then rests
 * until the player has used some, and at a low bitrate that rest is many seconds long, so a drive
 * in the middle of a film read as free. A [Stream] counts for as long as it is open, has more of
 * its file to read, and its player keeps taking.
 *
 * What it leaves free: a song read whole, which then plays for minutes with the drive idle, and a
 * paused video, whose player takes nothing.
 */
internal object DriveBusy {
    /** One file being streamed to a player. */
    class Stream internal constructor(internal val drive: String, @Volatile internal var last: Long) {
        /** Kept for the request after a seek, with nobody taking from it. */
        @Volatile var held = false

        fun moved(now: Long = now()) {
            last = now
        }
    }

    private val open: MutableSet<Stream> = ConcurrentHashMap.newKeySet()
    private val noted = ConcurrentHashMap<String, Long>()

    fun keyOf(path: VPath): String = path.scheme + "/" + path.segments.firstOrNull().orEmpty()

    fun opened(path: VPath, now: Long = now()): Stream = Stream(keyOf(path), now).also { open += it }

    /** Read to its end, or closed. */
    fun ended(stream: Stream) {
        open -= stream
    }

    /** A read for something shown moving that has no stream of its own: a preview's clips. */
    fun note(path: VPath, now: Long = now()) {
        noted[keyOf(path)] = now
    }

    /** How long until the drive holding [path] counts as free, if nothing more happens; 0 when it is. */
    fun waitMs(path: VPath, now: Long = now()): Long {
        val drive = keyOf(path)
        val clip = noted[drive]?.let { it + QUIET_MS - now } ?: 0L
        // is someone watching a movie on this drive
        val playing = open.filter { it.drive == drive && !it.held }.maxOfOrNull { it.last + TAKING_MS - now } ?: 0L
        return maxOf(clip, playing, 0L)
    }

    suspend fun awaitQuiet(path: VPath) {
        while (true) {
            val ms = waitMs(path)
            if (ms <= 0L) return
            // Looked at again within the wait: a stream may end long before it would run out.
            delay(ms.coerceAtMost(LOOK_MS))
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    // quiet for a second and a half. ok go
    const val QUIET_MS = 1_500L

    /**
     * A player that has taken nothing for this long is paused. Longer than one that plays may rest:
     * Media3 looks again only after each 1 MB it reads, which at 500 kbit/s is sixteen seconds and
     * at the 150 kbit/s of the leanest video about a minute. Ten seconds called those paused.
     */
    const val TAKING_MS = 60_000L
    private const val LOOK_MS = 500L
}
