package dev.niccc2007.filet.vfs.transfer

/**
 * When a transfer that is still connected has stopped moving.
 *
 * A socket write has no timeout of its own: `HttpURLConnection` applies its read timeout only to
 * reads, so a connection that went half-dead in the middle of an upload blocks the write until
 * TCP gives up retransmitting, which on Android is a quarter of an hour or more. That was a Portal
 * upload stuck on one file, a copy to a network drive stuck at 3% and a stray "Sending" row: each
 * was a write waiting on a peer that was gone. Every transfer is watched against these two limits
 * instead, and cut when it passes one, so it fails, and can be tried again, rather than hangs.
 */
object StallRule {

    /** No byte moved for this long while sending or receiving: the connection is gone. */
    const val MOVING_MS = 60_000L

    /**
     * Every byte is out and the other end has not answered for this long. Longer than [MOVING_MS]:
     * a host that takes a large file may check or store it before it answers.
     */
    const val ANSWER_MS = 120_000L

    enum class Phase {
        /** Bytes are going out or coming in. */
        MOVING,

        /** The last byte is out; waiting for the other end's answer. */
        ANSWER,
    }

    /** Whether a transfer in [phase] that last moved at [lastMoveAt] has stalled at [now]. */
    fun stalled(
        phase: Phase,
        lastMoveAt: Long,
        now: Long,
        movingMs: Long = MOVING_MS,
        answerMs: Long = ANSWER_MS,
    ): Boolean = now - lastMoveAt >= if (phase == Phase.MOVING) movingMs else answerMs
}

/** A transfer cut because it stopped moving. Retried like any dropped connection. */
class StalledException(message: String) : java.io.IOException(message)
