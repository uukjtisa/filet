package dev.niccc2007.filet.handlers

import java.io.IOException

/**
 * A camera's recording (`.m2ts`, `.mts`) as the plain transport stream it holds.
 *
 * Its packets are a broadcast's, 188 bytes from a 0x47, with four bytes of timing put before each.
 * Media3 reads a broadcast and not this, so Filet's player said the file was in a form it could not
 * read, under a preview of it that moved. The four bytes are left out here as the file is read, and
 * places are counted without them, so a jump and the length come out as the player expects.
 *
 * Known by its bytes and never by its name: a `.ts` can hold either.
 */
internal object CameraPackets {
    // 188. every video nerd knows this one
    const val PLAIN = 188
    const val TIMED = 192
    const val TIMING = TIMED - PLAIN

    /** How much of a file's start [isOne] is given: five packets, so that chance is ruled out. */
    const val HEAD = TIMED * 5

    fun isOne(head: ByteArray): Boolean {
        val whole = head.size / TIMED
        if (whole < 3 || (head[0].toInt() == SYNC && head[PLAIN].toInt() == SYNC && head[PLAIN * 2].toInt() == SYNC)) return false
        return (0 until whole).all { head[it * TIMED + TIMING].toInt() == SYNC }
    }

    /** Where the byte at [plain] of the plain stream is in the file. */
    fun inFile(plain: Long): Long = plain / PLAIN * TIMED + TIMING + plain % PLAIN

    /** How long the plain stream of a file of [file] bytes is; a last packet cut short counts for what it has. */
    fun plainLength(file: Long): Long = file / TIMED * PLAIN + (file % TIMED - TIMING).coerceAtLeast(0L)

    // look for the G. there's always a G
    private const val SYNC = 0x47
}

/**
 * One file read from any place, a camera's recording with its timing left out and any other just as
 * it is. Kept apart from Media3 so that it is a test; [CameraSource] is the thin layer between.
 */
internal class CameraReader(private val file: File, private val known: MutableMap<String, Kind>) {
    /** What the file is read through. */
    interface File {
        /** Opens it at [at], and gives how much there is from there, or [UNKNOWN]. */
        fun open(at: Long): Long

        /** As an InputStream: -1 at the end. */
        fun read(into: ByteArray, from: Int, most: Int): Int
    }

    /** What the start of a file showed, for a jump into it, which opens it somewhere else. */
    class Kind(val camera: Boolean, val length: Long)

    /** Asked for a place past the end. */
    class PastEnd : IOException("past the end")

    private var camera = false
    private var buffer = ByteArray(0)
    private var at = 0
    private var end = 0

    /** Bytes of the packet under way still to hand out; at 0 the next one's timing comes first. */
    private var left = 0
    private var over = false

    /**
     * Opens [name] at [place], counted in what is handed out, and gives how much there is from
     * there, or [UNKNOWN].
     */
    fun open(name: String, place: Long): Long {
        camera = false
        over = false
        at = 0
        end = 0
        val kind = known[name]
        if (kind == null) {
            val length = file.open(place)
            // Opened in the middle before its start was ever seen: read as it is.
            if (place != 0L) return length
            buffer = ByteArray(CameraPackets.HEAD)
            while (end < buffer.size) {
                val n = file.read(buffer, end, buffer.size - end)
                if (n < 0) break
                end += n
            }
            camera = CameraPackets.isOne(buffer.copyOf(end))
            known[name] = Kind(camera, length)
            left = 0
            return if (camera && length >= 0) CameraPackets.plainLength(length) else length
        }
        if (!kind.camera) return file.open(place)
        camera = true
        val whole = if (kind.length >= 0) CameraPackets.plainLength(kind.length) else UNKNOWN
        if (whole >= 0 && place > whole) throw PastEnd()
        if (place == whole) {
            over = true
            return 0L
        }
        file.open(CameraPackets.inFile(place))
        left = CameraPackets.PLAIN - (place % CameraPackets.PLAIN).toInt()
        return if (whole >= 0) whole - place else UNKNOWN
    }

    fun read(into: ByteArray, from: Int, most: Int): Int {
        if (most == 0) return 0
        if (over) return -1
        if (!camera) {
            if (at == end) return file.read(into, from, most)
            val n = minOf(most, end - at)
            System.arraycopy(buffer, at, into, from, n)
            at += n
            return n
        }
        var got = 0
        while (got < most) {
            if (left == 0) {
                if (!skipTiming()) break
                left = CameraPackets.PLAIN
            }
            // Waited for only while there is nothing to give yet.
            if (at == end && (got > 0 || !fill())) break
            val n = minOf(most - got, left, end - at)
            System.arraycopy(buffer, at, into, from + got, n)
            at += n
            left -= n
            got += n
        }
        return if (got > 0) got else -1
    }

    private fun skipTiming(): Boolean {
        var skip = CameraPackets.TIMING
        while (skip > 0) {
            if (at == end && !fill()) return false
            val n = minOf(skip, end - at)
            at += n
            skip -= n
        }
        return true
    }

    private fun fill(): Boolean {
        if (over) return false
        if (buffer.size < PIECE) buffer = ByteArray(PIECE)
        val n = file.read(buffer, 0, buffer.size)
        at = 0
        end = n.coerceAtLeast(0)
        if (n < 0) over = true
        return n > 0
    }

    companion object {
        const val UNKNOWN = -1L
        private const val PIECE = CameraPackets.TIMED * 128
    }
}
