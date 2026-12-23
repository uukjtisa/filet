package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.media.FrameReads
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Lets go of a player that reads from a drive.
 *
 * Android opens a file inside `setDataSource`, which off a drive can be waiting for the network,
 * and letting go of a player may wait for that. On the main thread the whole app would wait with
 * it, for as long as the drive stays silent. So its reads are stopped first, which ends that wait,
 * and the letting go is done apart.
 *
 * Counted in [reads] from the moment it is asked for, so a player about to start waits for this
 * one's decoder as it does for any other (`FrameReads.done`).
 */
internal class LetGo(private val reads: FrameReads, private val apart: Executor = POOL) {
    fun later(stop: () -> Unit, release: () -> Unit) {
        val going = reads.begin()
        // stop it. if it argues, ignore it
        runCatching(stop)
        try {
            apart.execute { going.use { runCatching(release) } }
        } catch (e: RuntimeException) {
            going.close()
        }
    }

    private companion object {
        val POOL: Executor = Executors.newCachedThreadPool { r -> Thread(r, "player-release").apply { isDaemon = true } }
    }
}
