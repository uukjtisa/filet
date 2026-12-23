package dev.niccc2007.filet.text.big

/**
 * Where the lines of a big file are, counted once in the background.
 *
 * Decision: one count per 64 KB block, not one offset per line. A file of thirteen million short
 * lines would need a hundred megabytes for the second; the first needs eight bytes per block (two
 * hundred and eighty longs for a 17.9 MB file, sixteen thousand for a gigabyte). Any line is found
 * by its block's count and one read of at most a block. That read is the price, paid only for the
 * line asked about, and it is also why a single line of seventeen megabytes costs nothing extra.
 *
 * Counting runs from the start; what is not counted yet is answered with null, and the editor
 * shows a point in the file (a percentage) instead of a line number until it is. Everything here
 * is about the file as opened; the document's lines, edits included, are [DocLines].
 */
class LineIndex(private val src: ByteSource, private val enc: BigEncoding) {

    private val blocks = ((src.size + BLOCK - 1) / BLOCK).toInt()

    /** Newlines before each block; [before] index b is valid once [counted] is at least b. */
    private val before = LongArray(blocks + 1)

    /** How many blocks have been counted, from the start. */
    @Volatile
    var counted: Int = 0
        private set

    val complete: Boolean get() = counted == blocks

    /** How far counting has got, in bytes. */
    val countedBytes: Long get() = minOf(src.size, counted.toLong() * BLOCK)

    /** Every newline in the file, once counting is done. */
    val newlines: Long? get() = if (complete) before[blocks] else null

    /**
     * Counts every block, calling [progress] with the bytes counted so far, until done or [stop]
     * says so. Run off the main thread; reading a gigabyte takes seconds.
     */
    fun run(stop: () -> Boolean = { false }, progress: (Long) -> Unit = {}) {
        val buf = ByteArray(BLOCK)
        // counting newlines until someone says stop
        while (counted < blocks && !stop()) {
            val b = counted
            val start = b.toLong() * BLOCK
            val n = src.readFully(start, buf, 0, minOf(BLOCK.toLong(), src.size - start).toInt())
            before[b + 1] = before[b] + enc.countNewlines(buf, 0, n, start)
            counted = b + 1
            progress(countedBytes)
        }
    }

    private var cachedBlock = -1
    private var cachedBytes = ByteArray(0)

    @Synchronized
    private fun blockBytes(b: Int): ByteArray {
        if (b == cachedBlock) return cachedBytes
        val start = b.toLong() * BLOCK
        val want = minOf(BLOCK.toLong(), src.size - start).toInt()
        val buf = ByteArray(want)
        val n = src.readFully(start, buf, 0, want)
        cachedBytes = if (n == want) buf else buf.copyOf(n)
        cachedBlock = b
        return cachedBytes
    }

    /** Newlines in the file before byte [at], or null when counting has not reached it. */
    fun newlinesBefore(at: Long): Long? {
        if (at <= 0) return 0
        if (at >= src.size) return newlines
        val b = (at / BLOCK).toInt()
        if (b >= counted) return null
        val bytes = blockBytes(b)
        val start = b.toLong() * BLOCK
        return before[b] + enc.countNewlines(bytes, 0, (at - start).toInt(), start)
    }

    /** Newlines in the file from [from] to [to], or null when counting has not reached [to]. */
    fun newlinesIn(from: Long, to: Long): Long? {
        val a = newlinesBefore(from) ?: return null
        val b = newlinesBefore(to) ?: return null
        return b - a
    }

    /**
     * Where line [line] (0 is the first) starts in the file, or null when counting has not
     * reached it or the file has fewer lines.
     */
    fun lineStart(line: Long): Long? {
        if (line <= 0) return 0
        val c = counted
        if (before[c] < line) return null
        // The block holding the line-th newline: the last b with before[b] < line.
        var lo = 0
        var hi = c - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (before[mid] < line) lo = mid else hi = mid - 1
        }
        val bytes = blockBytes(lo)
        val start = lo.toLong() * BLOCK
        val i = enc.afterNewline(bytes, 0, bytes.size, start, line - before[lo])
        return if (i < 0) null else start + i
    }

    companion object {
        const val BLOCK = 64 * 1024
    }
}
