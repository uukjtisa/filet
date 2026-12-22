package dev.niccc2007.filet.stream

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * When each network drive was last read for something playing. Pictures of a drive's videos wait
 * until it has been quiet for a moment, so they never take from the video or song being played.
 *
 * Told by the reading and not by the player: a song is read whole in a second and then plays for
 * minutes with the drive idle, and a folder's pictures need not wait for it to end.
 */
internal object DriveBusy {
    private val last = ConcurrentHashMap<String, Long>()

    private fun keyOf(path: VPath) = path.scheme + "/" + path.segments.firstOrNull().orEmpty()

    fun note(path: VPath, now: Long = now()) {
        last[keyOf(path)] = now
    }

    /** How long until the drive holding [path] counts as quiet; 0 when it is. */
    fun waitMs(path: VPath, now: Long = now()): Long =
        last[keyOf(path)]?.let { (it + QUIET_MS - now).coerceIn(0L, QUIET_MS) } ?: 0L

    suspend fun awaitQuiet(path: VPath) {
        while (true) {
            val ms = waitMs(path)
            if (ms <= 0L) return
            delay(ms)
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    const val QUIET_MS = 1_500L
}
