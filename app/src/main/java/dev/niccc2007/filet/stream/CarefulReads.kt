package dev.niccc2007.filet.stream

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Reads of a network file for a picture or a moving preview: in blocks kept for the next read,
 * never waiting past a limit, and stopped at once by [cancel].
 *
 * Android's readers ask for a few bytes at a time and go back and forth between a video's index
 * and its pictures, and an index at the end of the file makes that two far places. Each jump is a
 * request on a drive, so what was read is kept. A reader waiting on a drive that has gone quiet
 * holds a decoder and a place in the queue, so a wait here always ends.
 *
 * Asked for by the one who opens a descriptor ([VfsFd.open]); without it a descriptor reads as it
 * always has, which is what other apps get.
 *
 * @param totalMs the longest the whole reading may take, 0 for no end.
 * @param readMs the longest one block may take.
 * @param allowed asked before each block; false ends the reading, as when the drive is no longer local.
 * @param yields asked before each block too; true ends the reading for now, so that something
 *   playing from the drive has it to itself. See [gaveWay].
 */
class CarefulReads(
    private val totalMs: Long,
    private val readMs: Long = 8_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val yields: () -> Boolean = { false },
    private val allowed: () -> Boolean = { true },
) {
    /** The drive failed, was too slow, or was stopped: the file itself has not been judged. */
    @Volatile var failed = false
        private set

    /** Ended by [yields] and not by the drive. */
    @Volatile var gaveWay = false
        private set

    @Volatile private var stopped = false
    @Volatile private var waiting: Future<*>? = null

    /**
     * When the first block was asked for. Not when this was made: between the two is the wait for
     * a decoder, and a busy phone would have spent the drive's time before asking it for anything.
     */
    private var began = NOT_YET

    fun cancel() {
        stopped = true
        failed = true
        waiting?.cancel(true)
    }

    /** Reads over [from], a file [size] long. Closed with it. */
    internal fun over(size: Long, from: RangeReads): Blocks = Blocks(size, from)

    internal inner class Blocks(private val size: Long, private val from: RangeReads) : AutoCloseable {
        // One thread, so a read given up on is finished before the stream is closed under it.
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "careful-read").apply { isDaemon = true } }
        private val kept = object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > KEEP
        }

        /** Up to [length] bytes from [offset] into [into]; fewer only at the end of the file. */
        fun read(offset: Long, into: ByteArray, length: Int): Int {
            var got = 0
            while (got < length && offset + got < size) {
                val at = offset + got
                val base = at - at % BLOCK
                val block = kept[base] ?: fetch(base).also { kept[base] = it }
                val n = minOf(block.size - (at - base).toInt(), length - got)
                if (n <= 0) break
                System.arraycopy(block, (at - base).toInt(), into, got, n)
                got += n
            }
            return got
        }

        private fun fetch(base: Long): ByteArray {
            if (failed) throw IOException("stopped")
            if (began == NOT_YET) began = clock()
            if (yields()) {
                gaveWay = true
                failed = true
                throw IOException("gave way")
            }
            val left = if (totalMs > 0) totalMs - (clock() - began) else readMs
            if (left <= 0 || !allowed()) {
                failed = true
                throw IOException("out of time")
            }
            // slow drive, slow life
            val task = worker.submit<ByteArray> {
                // read a block even if you want a byte
                val buf = ByteArray(minOf(BLOCK, size - base).toInt())
                val n = from.read(base, buf, buf.size)
                // Short of what the drive said is there is a broken connection, not the end.
                if (n < buf.size) throw IOException("cut short at ${base + n}")
                buf
            }
            waiting = task
            if (stopped) task.cancel(true)
            return try {
                task.get(minOf(left, readMs), TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                failed = true
                task.cancel(true)
                throw IOException("the drive did not answer", if (e is ExecutionException) e.cause else e)
            } finally {
                waiting = null
            }
        }

        override fun close() {
            runCatching { worker.execute { from.close() } }
            worker.shutdown()
        }
    }

    companion object {
        // 128 kb. big enough to not hate us
        const val BLOCK = 128L * 1024

        private const val NOT_YET = Long.MIN_VALUE

        /** Blocks kept: 6 MB, room for a video's index and the pictures around one moment. */
        const val KEEP = 48
    }
}
