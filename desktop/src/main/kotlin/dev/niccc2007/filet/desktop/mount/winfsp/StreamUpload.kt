package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.vfs.WriteResume
import java.io.IOException
import java.util.TreeMap

/** What [StreamUpload] needs from the share. [DavClient] in the app, a stand-in in tests. */
internal interface UploadIo {
    interface Out {
        fun write(b: ByteArray, off: Int, len: Int)
        fun finish(): Int
        fun refusal(): Int?
        fun cut()
    }
    fun put(rel: String, key: String, from: Long, total: Long?): Out
    fun partSize(rel: String, key: String): Long?
    /** Put the part in place as it is: every byte is there already. */
    fun commitPart(rel: String, key: String)
    fun dropPart(rel: String, key: String)
    fun sizeOf(rel: String): Long?
}

/**
 * One new file on its way to the share as a program writes it, with no copy of it on this PC.
 *
 * Explorer's "unreachable" was one lost connection ending a whole copy. Here a lost connection is
 * nobody's business but this class's: the share keeps what arrived ([dev.niccc2007.filet.webdav.DavResume]),
 * the last [REPLAY] bytes sent are kept in memory, and the upload carries on from whatever the share
 * says it has. The program writing only sees one write take longer. It is told of a failure when
 * [patienceMs] has passed without the share coming back, or when the share refuses.
 *
 * Windows writes a big file from several threads, so pieces can arrive a little out of order: up to
 * [AHEAD] bytes wait here for the piece before them. Anything wilder than that (writing a header
 * last, editing in the middle) isn't a stream, and [write] says so by returning false; the caller
 * then works on a local copy.
 */
internal class StreamUpload(
    private val io: UploadIo,
    private val rel: String,
    private val patienceMs: Long = PATIENCE_MS,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    val key: String = WriteResume.newKey()

    /** Every byte below this has been taken, in order. */
    var next = 0L
        private set
    var finished = false
        private set
    private var total: Long? = null
    private var failed: IOException? = null
    @Volatile private var stopped = false

    @Volatile private var out: UploadIo.Out? = null
    private var begun = false
    private val ahead = TreeMap<Long, ByteArray>()
    private var aheadBytes = 0L
    private val replay = ArrayDeque<Pair<Long, ByteArray>>()
    private var replayBytes = 0L

    /** The size the program says the file will have. The upload completes by itself on reaching it. */
    @Synchronized
    fun expect(size: Long): Boolean {
        if (finished || size < next) return false
        if (size == total) return true
        val declared = begun && total != null
        total = size
        // What was promised to the share is no longer true. The part stays and is continued under the new size.
        if (declared && out != null) drop()
        if (begun && next == size) complete()
        return true
    }

    /** False when [data] doesn't follow on, and the file has to be worked on locally instead. */
    @Synchronized
    fun write(offset: Long, data: ByteArray): Boolean {
        failed?.let { throw it }
        if (finished || offset < next) return false
        if (offset > next) {
            if (aheadBytes + data.size > AHEAD) return false
            ahead.put(offset, data)?.let { aheadBytes -= it.size }
            aheadBytes += data.size
            return true
        }
        send(data)
        while (true) {
            val (at, piece) = ahead.firstEntry() ?: break
            if (at > next) break
            ahead.remove(at)
            aheadBytes -= piece.size
            // Overlapping pieces are two writes to one place, which is an edit and not a stream.
            if (at < next) { ahead[at] = piece; aheadBytes += piece.size; return false }
            send(piece)
        }
        return true
    }

    /** Whether pieces are still waiting for one before them. */
    val gaps: Boolean @Synchronized get() = ahead.isNotEmpty()

    /** The program is done with the file: what has been written is all of it. */
    @Synchronized
    fun finish() {
        failed?.let { throw it }
        if (finished) return
        val size = total
        if (size != null && size > next) {
            val rest = size - next
            // A size set and nothing (or little) written: the rest reads as zeros. A large rest is a
            // copy whose program died half-way, and what it did write is kept rather than padded.
            if (rest <= ZEROS) { while (next < size) send(ByteArray(minOf(size - next, 1L shl 20).toInt())) }
            else { drop(); total = next; complete() }
        } else {
            complete()
        }
    }

    /** Nobody wants it: the share is told to drop what arrived. */
    @Synchronized
    fun abort() {
        if (finished) return
        out?.cut()
        out = null
        // Dropped again when there was nothing to drop: told at once, the share can hear this before
        // the upload it is about, and would then keep what arrives for hours.
        if (begun) for (i in 0 until 4) {
            val gone = runCatching { io.dropPart(rel, key) }.exceptionOrNull() ?: break
            if (stopped || (gone as? Refused)?.status != 404) break
            pause(150)
        }
        failed = failed ?: IOException("Stopped")
        forget()
    }

    /** The drive is going: whoever is waiting for the share stops waiting. Takes no lock, since they hold it. */
    fun stop() { stopped = true; out?.cut() }

    private fun send(data: ByteArray) {
        replay.addLast(next to data)
        replayBytes += data.size
        while (replay.size > 1 && replayBytes - replay.first().second.size >= REPLAY) replayBytes -= replay.removeFirst().second.size
        // Counted as sent from here: a connection that drops half-way through this piece leaves part
        // of it on the share, and [resume] sends whatever the share doesn't have, this piece included.
        next += data.size
        persist { out?.write(data, 0, data.size) ?: resume() }
        if (total == next) complete()
    }

    private fun complete() {
        persist {
            if (finished) return@persist
            if (out == null) resume()
            val o = out ?: return@persist
            val status = o.finish()
            out = null
            if (status !in 200..299) throw Refused(status)
            done()
        }
    }

    private fun done() { finished = true; forget() }

    private fun forget() { out = null; replay.clear(); replayBytes = 0; ahead.clear(); aheadBytes = 0 }

    private fun drop() { out?.cut(); out = null }

    /**
     * Run [step], and again for as long as the only thing wrong is the connection.
     *
     * A share that answers with a refusal is believed at once, except a 401 (the sign-in's nonce
     * grew old; the client has the new one) and a 416 (the part isn't what we thought; it is asked
     * again), which are tried again like a dropped connection.
     */
    private fun persist(step: () -> Unit) {
        val until = now() + patienceMs
        var wait = 200L
        while (true) {
            try {
                return step()
            } catch (e: IOException) {
                val status = (e as? Refused)?.status ?: out?.refusal()
                drop()
                // A share too old to continue a file of unknown size says 416 to it every time.
                val final = e is Lost || (status != null && status !in AGAIN) || (status == 416 && total == null)
                if (final || stopped || now() >= until) {
                    val why = if (status != null && e !is Lost) Refused(status) else e
                    failed = why
                    throw why
                }
                pause(wait)
                wait = minOf(wait * 2, 3_000L)
            }
        }
    }

    /** Open the way again, and send everything up to [next] that the share doesn't have. */
    private fun resume() {
        val size = total
        val have = if (begun) io.partSize(rel, key) else null
        begun = true
        val kept = replay.firstOrNull()?.first ?: next
        // No part means nothing arrived, or that all of it did and only the answer was lost. Sending it
        // again settles that when it is all still here. When it isn't, a part this long can only be gone
        // because the share finished the file: it keeps a cut one for hours.
        if (have == null && kept > 0) {
            if (io.sizeOf(rel) != next) throw Lost("The part on the share is gone")
            return done()
        }
        val from = have ?: 0L
        if (from > next) throw Lost("The share has more of this file than was sent")
        if (from < kept) throw Lost("Too much of this file was lost with the connection")
        if (size != null && from == size && size > 0) {
            io.commitPart(rel, key)
            return done()
        }
        val o = io.put(rel, key, from, size)
        out = o
        resend(o, from)
    }

    /**
     * Everything taken so far, written to [sink], and the share told to drop it: the program is
     * editing rather than streaming, so the file is worked on here from now on.
     */
    @Synchronized
    fun takeBack(readPart: (Long) -> java.io.InputStream, sink: (Long, ByteArray, Int) -> Unit) {
        val have = if (begun && !finished) { drop(); io.partSize(rel, key) ?: 0L } else 0L
        val kept = replay.firstOrNull()?.first ?: next
        if (have < kept) throw Lost("Too much of this file was lost with the connection")
        if (kept > 0) readPart(kept).use { input ->
            val buf = ByteArray(1 shl 18)
            var at = 0L
            while (at < kept) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), kept - at).toInt())
                if (n < 0) throw Lost("The part on the share ended early")
                sink(at, buf, n)
                at += n
            }
        }
        for ((at, piece) in replay) sink(at, piece, piece.size)
        for ((at, piece) in ahead) sink(at, piece, piece.size)
        abort()
    }

    private fun resend(o: UploadIo.Out, from: Long) {
        for ((at, piece) in replay) {
            val end = at + piece.size
            if (at >= next || end <= from) continue
            val skip = maxOf(0L, from - at).toInt()
            o.write(piece, skip, piece.size - skip)
        }
    }

    private class Lost(message: String) : IOException(message)

    companion object {
        /** More than the two ends of a connection can be holding between them when it drops. */
        const val REPLAY = 32L shl 20
        const val AHEAD = 32L shl 20
        const val ZEROS = 64L shl 20
        // two minutes. then i stop believing
        const val PATIENCE_MS = 120_000L
        private val AGAIN = setOf(401, 408, 416, 429, 503)
    }
}
