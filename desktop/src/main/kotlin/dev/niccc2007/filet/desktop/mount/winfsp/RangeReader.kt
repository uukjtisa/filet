package dev.niccc2007.filet.desktop.mount.winfsp

import java.io.IOException
import java.io.InputStream

/**
 * One open file, read from the share.
 *
 * Asked for in ranges that start at [FIRST] and double while the reading stays in order, so a player
 * looking at the end of a video costs one small request and a copy soon runs as one long one. What
 * was read lately is kept in [BLOCK]s: Windows reads a big file from several threads, and a piece
 * asked for a moment after the one behind it must not start the stream again.
 *
 * A lost connection is picked up where it stopped, for up to [patienceMs].
 */
internal class RangeReader(
    private val open: (from: Long, until: Long) -> InputStream,
    private val size: Long,
    private val patienceMs: Long = StreamUpload.PATIENCE_MS,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : AutoCloseable {
    private val blocks = object : LinkedHashMap<Long, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, ByteArray>) = this.size > KEPT
    }
    @Volatile private var stopped = false
    @Volatile private var stream: InputStream? = null
    private var at = 0L
    private var until = 0L
    private var ask = FIRST
    private var touched = now()

    /** Up to [length] bytes from [offset]; fewer only at the end of the file. */
    @Synchronized
    fun read(offset: Long, length: Int): ByteArray {
        val end = minOf(size, offset + length)
        if (offset >= end) return ByteArray(0)
        touched = now()
        val out = ByteArray((end - offset).toInt())
        var pos = offset
        while (pos < end) {
            val index = pos / BLOCK
            val block = blocks[index] ?: load(index)
            val from = (pos - index * BLOCK).toInt()
            val n = minOf((end - pos).toInt(), block.size - from)
            System.arraycopy(block, from, out, (pos - offset).toInt(), n)
            pos += n
        }
        return out
    }

    private fun load(index: Long): ByteArray {
        val start = index * BLOCK
        val giveUp = now() + patienceMs
        var wait = 200L
        while (true) {
            try {
                if (stream == null || start < at || start >= until || start - at > AHEAD) {
                    // Carrying straight on asks for twice as much; a jump starts small again.
                    ask = if (start == at && until > 0) minOf(ask * 2, MOST) else FIRST
                    drop()
                    at = start
                    until = minOf(size, start + ask)
                    stream = open(at, until)
                }
                while (at <= start) {
                    val index2 = at / BLOCK
                    val b = ByteArray(minOf(BLOCK, size - at).toInt())
                    fill(b)
                    blocks[index2] = b
                    at += b.size
                }
                if (at >= until) drop()
                return blocks.getValue(index)
            } catch (e: IOException) {
                drop()
                if (e is Refused && e.status != 401 && e.status != 503) throw e
                if (stopped || now() >= giveUp) throw e
                pause(wait)
                wait = minOf(wait * 2, 3_000L)
            }
        }
    }

    private fun fill(b: ByteArray) {
        val s = stream ?: throw IOException("Closed")
        var n = 0
        while (n < b.size) {
            val r = s.read(b, n, b.size - n)
            if (r < 0) throw IOException("The share sent less than it said")
            n += r
        }
    }

    private fun drop() { stream?.let { runCatching { it.close() } }; stream = null }

    /** The drive is going: whoever is waiting for the share stops waiting. Takes no lock, since they hold it. */
    fun stop() { stopped = true; stream?.let { runCatching { it.close() } } }

    /** Let go of a stream nobody has read from for a while: it keeps the phone awake. */
    @Synchronized
    fun rest(idleMs: Long) { if (stream != null && now() - touched >= idleMs) drop() }

    @Synchronized
    override fun close() { drop(); blocks.clear() }

    companion object {
        // quarter of a meg. it felt right
        const val BLOCK = 256L * 1024
        private const val KEPT = 48
        private const val AHEAD = 4L shl 20
        private const val FIRST = 1L shl 20
        private const val MOST = 256L shl 20
    }
}
