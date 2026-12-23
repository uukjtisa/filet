package dev.niccc2007.filet.text.big

import java.io.InputStream
import java.io.OutputStream

/**
 * A big file open for editing: the one object big-file mode's screen holds.
 *
 * It reads the first bytes for the encoding, then puts the rest behind a [BlockCache]; the
 * document ([doc]) is pieces over the file after its byte order mark, the line count ([index])
 * runs over the same bytes without the cache (so counting a gigabyte does not push out what is on
 * screen), and [lines] answers line numbers for the document as edited.
 *
 * [changedOnDisk] compares the file's stamp with the one taken at opening. The stamp is the
 * file's size and time (a server's modified time for a network drive), so a change that keeps
 * both, within one second on a server that reports whole seconds, is not seen; nothing better is
 * available without reading the whole file.
 */
class BigText(private val raw: ByteSource) {

    val enc: BigEncoding
    val doc: Pieces
    val index: LineIndex
    val lines: DocLines
    private val shown = BlockCache(raw)
    private var opened: String = raw.stamp()

    init {
        // the first bit tells me everything i need
        val head = ByteArray(minOf(4096L, raw.size).toInt())
        val n = raw.readFully(0, head, 0, head.size)
        enc = BigEncoding.of(head.copyOf(n))
        val skip = enc.bomBytes.size.toLong()
        doc = Pieces(Shifted(shown, skip))
        index = LineIndex(Shifted(raw, skip), enc)
        lines = DocLines(doc, index, enc)
    }

    /** Whether something else has changed the file since it was opened. */
    fun changedOnDisk(): Boolean = runCatching { raw.stamp() != opened }.getOrDefault(true)

    /** The part of the document around [at], for the editor. */
    fun window(at: Long, size: Int = 256 * 1024): Window = synchronized(doc) { Window.around(doc, enc, at, size) }

    /** Search through the document. */
    fun search(): BigSearch = BigSearch(doc, enc)

    /**
     * Writes the whole document, byte order mark first, to [out]; [progress] hears bytes written.
     * False when [stop] ended it early, which leaves [out] incomplete: the caller writes to a new
     * copy and swaps it in only after a whole write, so the file is never left half written.
     */
    fun save(out: OutputStream, progress: (Long) -> Unit = {}, stop: () -> Boolean = { false }): Boolean {
        out.write(enc.bomBytes)
        return write(doc.pieces(), out, progress, stop)
    }

    /** The bytes Save would write (byte order mark first), as a stream: for a save into an archive. */
    fun stream(): InputStream = PiecesInput(enc.bomBytes, doc.pieces())

    /** Bytes [from] until [to] of the document, written to [out]: Save selection as a file. */
    fun writeRange(from: Long, to: Long, out: OutputStream, progress: (Long) -> Unit = {}, stop: () -> Boolean = { false }): Boolean =
        write(doc.slice(from, to), out, progress, stop)

    /** The document as it stands is now the file: re-takes the file's stamp after our own save. */
    fun saved() {
        doc.markSaved()
        opened = runCatching { raw.stamp() }.getOrDefault(opened)
    }

    /** Bytes [from] until [to] as a source of their own, read through this document's pieces. */
    fun rangeSource(from: Long, to: Long): ByteSource = PiecesSource(doc.slice(from, to))

    private fun write(list: List<Pieces.Piece>, out: OutputStream, progress: (Long) -> Unit, stop: () -> Boolean): Boolean {
        val buf = ByteArray(1 shl 20)
        var written = 0L
        for (p in list) {
            var into = 0L
            while (into < p.len) {
                if (stop()) return false
                val n = doc.readPiece(p, into, buf, 0, minOf(buf.size.toLong(), p.len - into).toInt())
                if (n <= 0) throw java.io.IOException("the file ended before its pieces did")
                out.write(buf, 0, n)
                into += n
                written += n
                progress(written)
            }
        }
        return true
    }

    fun close() = raw.close()

    /** A list of pieces read in order as one source: a clip that stays where its bytes are. */
    private inner class PiecesSource(private val list: List<Pieces.Piece>) : ByteSource {
        private val ends = LongArray(list.size).also { var s = 0L; for ((i, p) in list.withIndex()) { s += p.len; it[i] = s } }
        override val size: Long = if (list.isEmpty()) 0L else ends.last()
        override fun stamp(): String = opened
        override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (offset >= size || len <= 0) return 0
            var k = ends.binarySearch(offset).let { if (it >= 0) it + 1 else -it - 1 }
            var pos = offset
            var done = 0
            while (done < len && k < list.size) {
                val begin = if (k == 0) 0L else ends[k - 1]
                val p = list[k]
                val n = minOf(p.len - (pos - begin), (len - done).toLong()).toInt()
                val got = doc.readPiece(p, pos - begin, dst, dstOff + done, n)
                if (got <= 0) break
                done += got
                pos += got
                k++
            }
            return done
        }
    }

    /** [head] then the pieces, as a stream. */
    private inner class PiecesInput(private val head: ByteArray, list: List<Pieces.Piece>) : InputStream() {
        private val src = PiecesSource(list)
        private var pos = -head.size.toLong()
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos < 0) {
                val n = minOf(len.toLong(), -pos).toInt()
                System.arraycopy(head, (head.size + pos).toInt(), b, off, n)
                pos += n
                return n
            }
            val n = src.read(pos, b, off, len)
            if (n <= 0) return -1
            pos += n
            return n
        }
    }

    /** [inner] seen from [skip] bytes in: the document without its byte order mark. */
    private class Shifted(private val inner: ByteSource, private val skip: Long) : ByteSource {
        override val size: Long get() = maxOf(0L, inner.size - skip)
        override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int = inner.read(offset + skip, dst, dstOff, len)
        override fun stamp(): String = inner.stamp()
    }

    companion object {
        /** Above this, a file opens in big-file mode. The normal editor holds the whole file. */
        const val MAX_WHOLE_BYTES = 12L * 1024 * 1024

        /**
         * A line longer than this opens in big-file mode at any size: the normal editor keeps a
         * line as one run and stops colouring it here, and its edits copy the whole line.
         */
        const val MAX_WHOLE_LINE = 1_000_000L

        /** Whether a file of [size] bytes whose longest line is [longestLine] bytes needs big-file mode. */
        fun wanted(size: Long, longestLine: Long): Boolean = size > MAX_WHOLE_BYTES || longestLine > MAX_WHOLE_LINE

        /** The longest line in the first [n] bytes of [b], in bytes, newline excluded. */
        fun longestLine(b: ByteArray, n: Int = b.size): Long {
            var best = 0L
            var run = 0L
            for (i in 0 until n) {
                if (b[i].toInt() == 0x0A) {
                    if (run > best) best = run
                    run = 0
                } else {
                    run++
                }
            }
            return maxOf(best, run)
        }
    }
}
