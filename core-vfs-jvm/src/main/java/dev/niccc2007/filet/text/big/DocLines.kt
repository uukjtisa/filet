package dev.niccc2007.filet.text.big

/**
 * Line numbers in the document as edited: the [LineIndex] of the file for the parts still as they
 * were, and the typed bytes counted directly.
 *
 * Every piece's newline count is kept beside the pieces and rebuilt when the document or the
 * count moves on. A piece of the original file is counted by the index (two block lookups); a
 * piece of typed bytes is read and counted once, and remembered by the piece, which never changes
 * what it points at. A piece the index has not reached yet makes every line after it unknown
 * (null), which is the honest answer while counting runs.
 */
class DocLines(private val doc: Pieces, private val index: LineIndex, private val enc: BigEncoding) {

    private var builtVersion = -1
    private var builtCounted = -1
    private var list: List<Pieces.Piece> = emptyList()

    /** Newlines before each piece; [known] pieces from the start have a count. */
    private var before = LongArray(1)
    private var known = 0
    private val addedCounts = HashMap<Pieces.Piece, Long>()

    @Synchronized
    private fun build() {
        if (builtVersion == doc.version && builtCounted == index.counted) return
        list = doc.pieces()
        before = LongArray(list.size + 1)
        known = 0
        for ((k, p) in list.withIndex()) {
            val n = count(p) ?: break
            before[k + 1] = before[k] + n
            known = k + 1
        }
        builtVersion = doc.version
        builtCounted = index.counted
    }

    private fun indexed(p: Pieces.Piece) = !p.add && p.src == null

    private fun count(p: Pieces.Piece): Long? =
        if (indexed(p)) index.newlinesIn(p.start, p.start + p.len)
        else addedCounts.getOrPut(p) { countIn(p, p.len) }

    /** Newlines in the first [upto] bytes of a piece the index does not cover, read 1 MB at a time. */
    private fun countIn(p: Pieces.Piece, upto: Long): Long {
        val buf = ByteArray(minOf(upto, CHUNK.toLong()).toInt().coerceAtLeast(1))
        var n = 0L
        var into = 0L
        while (into < upto) {
            val got = doc.readPiece(p, into, buf, 0, minOf(buf.size.toLong(), upto - into).toInt())
            if (got <= 0) break
            n += enc.countNewlines(buf, 0, got, into)
            into += got
        }
        return n
    }

    /** Every line in the document, or null while counting has not reached the end. */
    val lines: Long?
        get() {
            build()
            if (list.isEmpty()) return 1
            return if (known == list.size) before[known] + 1 else null
        }

    /** The line (0 is the first) that document offset [at] is on, or null if not counted yet. */
    fun lineAt(at: Long): Long? {
        build()
        if (list.isEmpty() || at <= 0) return 0
        val pos = minOf(at, doc.length)
        val k = if (pos >= doc.length) list.size - 1 else doc.pieceAt(pos)
        if (k > known) return null
        val p = list[k]
        val into = pos - doc.startOf(k)
        val within = when {
            into == 0L -> 0L
            indexed(p) -> index.newlinesIn(p.start, p.start + into) ?: return null
            else -> countIn(p, into)
        }
        return before[k] + within
    }

    /** Where line [line] (0 is the first) starts in the document, or null when not known. */
    fun lineStart(line: Long): Long? {
        build()
        if (line <= 0) return 0
        // The piece holding the line-th newline: the last k with before[k] < line.
        if (known == 0 || before[known] < line) return null
        var lo = 0
        var hi = known - 1
        // narrow it down. half and half and half
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (before[mid] < line) lo = mid else hi = mid - 1
        }
        val p = list[lo]
        val need = line - before[lo]
        val begin = doc.startOf(lo)
        if (indexed(p)) {
            val base = index.newlinesBefore(p.start) ?: return null
            val at = index.lineStart(base + need) ?: return null
            return begin + (at - p.start)
        }
        val buf = ByteArray(minOf(p.len, CHUNK.toLong()).toInt().coerceAtLeast(1))
        var left = need
        var into = 0L
        while (into < p.len) {
            val got = doc.readPiece(p, into, buf, 0, minOf(buf.size.toLong(), p.len - into).toInt())
            if (got <= 0) break
            val i = enc.afterNewline(buf, 0, got, into, left)
            if (i >= 0) return begin + into + i
            left -= enc.countNewlines(buf, 0, got, into)
            into += got
        }
        return null
    }

    private companion object {
        const val CHUNK = 1 shl 20
    }
}
