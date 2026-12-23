package dev.niccc2007.filet.vfs.transfer

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Watches one transfer and calls [abort] once it stalls ([StallRule]). [abort] is what unblocks
 * the stuck call, `HttpURLConnection.disconnect` for an HTTP transfer, which makes the blocked
 * write or read throw; the caller then asks [stalled] to say why and throws [StalledException].
 *
 * Every byte that moves is reported through [moved], by hand or through [watching]. [answering]
 * says the last byte is out, which switches to the longer wait for the answer.
 *
 * Decision: one shared daemon thread checks every watch every few seconds, instead of a timer per
 * transfer. A send of two hundred Portal pieces makes two hundred watches, one at a time.
 */
class StallWatch(
    private val abort: () -> Unit,
    private val movingMs: Long = StallRule.MOVING_MS,
    private val answerMs: Long = StallRule.ANSWER_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    checkEveryMs: Long = CHECK_MS,
) : AutoCloseable {

    @Volatile private var last = clock()
    @Volatile private var phase = StallRule.Phase.MOVING

    /** True once this transfer was cut for stalling. */
    @Volatile var stalled = false
        private set

    private val task: ScheduledFuture<*> =
        TIMER.scheduleWithFixedDelay({ check() }, checkEveryMs, checkEveryMs, TimeUnit.MILLISECONDS)

    /** Some bytes moved. */
    fun moved() {
        last = clock()
    }

    /** The last byte is out; from here the wait is for the answer. */
    fun answering() {
        phase = StallRule.Phase.ANSWER
        last = clock()
    }

    /** Checks once now. The timer does this by itself; a test calls it with its own clock. */
    fun check() {
        if (stalled || !StallRule.stalled(phase, last, clock(), movingMs, answerMs)) return
        stalled = true
        task.cancel(false)
        runCatching(abort)
    }

    /** What to throw in place of the error the cut raised. */
    fun why(): StalledException = StalledException(
        if (phase == StallRule.Phase.ANSWER) "no answer for ${answerMs / 1000} s after the last byte"
        else "nothing moved for ${movingMs / 1000} s",
    )

    /** [out], reporting every write here. */
    fun watching(out: OutputStream): OutputStream = object : FilterOutputStream(out) {
        override fun write(b: Int) { out.write(b); moved() }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); moved() }
    }

    /** [input], reporting every read here. */
    fun watching(input: InputStream): InputStream = object : FilterInputStream(input) {
        override fun read(): Int = super.read().also { moved() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { moved() }
    }

    override fun close() {
        task.cancel(false)
    }

    companion object {
        // every 3 seconds, is it dead yet
        const val CHECK_MS = 3_000L

        private val TIMER = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "filet-stall-watch").apply { isDaemon = true }
        }
    }
}
