package dev.niccc2007.filet.text.big

/**
 * A big file being edited: a piece table over its bytes.
 *
 * The document is a run of pieces, each a range of either the file as it was opened or of the
 * bytes typed since ([added], append-only). Opening is one piece covering the whole file; an edit
 * splits the pieces at its two ends and puts its own between them. Nothing is ever copied out of
 * the file to edit it, so an edit costs what was typed, not what is in the file, and the file on
 * storage is untouched until a save writes the pieces out in order.
 *
 * Decision: pieces in a plain list with their end offsets beside it, not a balanced tree. Finding
 * an offset is a binary search; an edit shifts the list and the ends after it. Typing makes a
 * handful of pieces, and a Replace all over eighteen thousand matches makes thirty-six thousand,
 * which an array moves in well under a millisecond. A tree (VS Code's piece tree) wins only at
 * piece counts a phone's editing never reaches, and costs a rebalancing story to get right.
 *
 * Undo is exact because pieces never change what they point at: undoing an edit puts back the
 * very pieces it took out, and the bytes they name are still there in the file and the buffer.
 * The offsets here are bytes in the file's own encoding, after its byte order mark.
 */
/**
 * Every call is synchronized on the table: the screen edits on the main thread while a search, a
 * save or a window read walks it from another.
 */
class Pieces(private val original: ByteSource) {

    /**
     * A range of the original file ([add] false), of the added bytes, or of another source ([src]):
     * a big clip pasted from elsewhere, read where it is rather than copied into memory.
     */
    data class Piece(val add: Boolean, val start: Long, val len: Long, val src: ByteSource? = null) {
        /** Whether [next] carries straight on from this one in the same source. */
        fun continuedBy(next: Piece): Boolean = add == next.add && src === next.src && start + len == next.start
    }

    /** What an edit, an undo or a redo changed: [at], the bytes that were there, the bytes now. */
    data class Change(val at: Long, val oldLen: Long, val newLen: Long)

    private val pieces = ArrayList<Piece>()
    private var ends = LongArray(16)
    private val added = AddedBytes()

    /** One step of undo: the edits it made, in the order made. */
    private class Op(val at: Long, val removed: List<Piece>, val inserted: List<Piece>)
    private class Step(val ops: MutableList<Op>, var mergeable: Boolean, var lastEnd: Long)

    private val undos = ArrayList<Step>()
    // The pieces as last saved; null while that is the file as opened.
    private var saved: List<Piece>? = null
    private var changedAt = -1
    private var changedWas = false
    private val redos = ArrayList<Step>()
    private var grouping: Step? = null

    /** Bumped by every change; whatever a reader worked out before is stale once it moves. */
    var version: Int = 0
        private set

    init {
        if (original.size > 0) pieces += Piece(false, 0, original.size)
        rebuildEnds(0)
    }

    val length: Long get() = if (pieces.isEmpty()) 0 else ends[pieces.size - 1]

    val pieceCount: Int get() = pieces.size

    val canUndo: Boolean get() = undos.isNotEmpty()
    val canRedo: Boolean get() = redos.isNotEmpty()

    /**
     * Whether anything differs from the file as last saved, or as opened before any save. An undo
     * back to that point counts as unchanged.
     */
    val changed: Boolean
        get() {
            if (changedAt == version) return changedWas
            val mark = saved
            changedWas = if (mark != null) {
                mark != pieces
            } else {
                !(pieces.isEmpty() && original.size == 0L) &&
                    !(pieces.size == 1 && !pieces[0].add && pieces[0].src == null && pieces[0].start == 0L && pieces[0].len == original.size)
            }
            changedAt = version
            return changedWas
        }

    /** The document as it stands is now what the file holds: Save just wrote it. */
    @Synchronized
    fun markSaved() {
        saved = ArrayList(pieces)
        changedAt = -1
        seal()
    }

    /** The pieces as they stand, for a save or a search to walk in order. */
    @Synchronized
    fun pieces(): List<Piece> = ArrayList(pieces)

    /** Reads up to [len] bytes of the document at [at] into [dst]; how many (0 at the end). */
    @Synchronized
    fun read(at: Long, dst: ByteArray, off: Int, len: Int): Int {
        if (at >= length || len <= 0) return 0
        var k = indexOf(at)
        var pos = at
        var done = 0
        while (done < len && k < pieces.size) {
            val p = pieces[k]
            val begin = if (k == 0) 0L else ends[k - 1]
            val into = pos - begin
            val n = minOf((p.len - into), (len - done).toLong()).toInt()
            val got = readPiece(p, into, dst, off + done, n)
            if (got <= 0) break
            done += got
            pos += got
            if (got < n) break
            k++
        }
        return done
    }

    /** Reads the bytes of [p] from [into], filling exactly [n] unless the source ended. */
    @Synchronized
    fun readPiece(p: Piece, into: Long, dst: ByteArray, off: Int, n: Int): Int = when {
        p.src != null -> p.src.readFully(p.start + into, dst, off, n)
        p.add -> added.read(p.start + into, dst, off, n)
        else -> original.readFully(p.start + into, dst, off, n)
    }

    /** The pieces that make up [from] until [to]: a copy that costs nothing whatever its size. */
    @Synchronized
    fun slice(from: Long, to: Long): List<Piece> {
        require(from in 0..to && to <= length) { "outside the document" }
        val out = ArrayList<Piece>()
        if (from == to) return out
        var k = indexOf(from)
        var pos = from
        while (pos < to && k < pieces.size) {
            val p = pieces[k]
            val begin = startOf(k)
            val a = pos - begin
            val b = minOf(p.len, to - begin)
            out += p.copy(start = p.start + a, len = b - a)
            pos = begin + b
            k++
        }
        return out
    }

    /**
     * Puts [inserted] (from [slice] of this document, or pieces over another source) in place of
     * [removeLen] bytes at [at]: a paste of any size, undone as one step.
     */
    @Synchronized
    fun insertPieces(at: Long, removeLen: Long, inserted: List<Piece>): Change {
        require(at in 0..length && removeLen >= 0 && at + removeLen <= length) { "outside the document" }
        val list = inserted.filter { it.len > 0 }
        val removed = splice(at, removeLen, list)
        val n = list.sumOf { it.len }
        record(Op(at, removed, list), false, at + n)
        version++
        return Change(at, removeLen, n)
    }

    /**
     * Replaces [removeLen] bytes at [at] with [insert]: typing is an insert, a delete is an empty
     * insert. [typing] lets a run of single edits at the same place undo as one step, as every
     * editor's undo does for a word typed or a run of backspaces.
     */
    @Synchronized
    fun replace(at: Long, removeLen: Long, insert: ByteArray, typing: Boolean = false): Change {
        require(at in 0..length && removeLen >= 0 && at + removeLen <= length) { "outside the document" }
        val inserted = if (insert.isEmpty()) emptyList() else listOf(Piece(true, added.append(insert), insert.size.toLong()))
        val removed = splice(at, removeLen, inserted)
        record(Op(at, removed, inserted), typing, at + insert.size)
        version++
        return Change(at, removeLen, insert.size.toLong())
    }

    /**
     * Replaces every range in [edits] (start, length, new bytes; sorted, not overlapping) in one
     * pass, and undoes as one step: Replace all.
     *
     * Bug avoided here: one [replace] per match moves the piece list once per match, so a Replace
     * all over a million matches is a million times a million moves and never finishes. This
     * builds the new list in a single walk of the old one and the matches together, and undo puts
     * the old list back whole.
     */
    @Synchronized
    fun replaceAll(edits: List<Triple<Long, Long, ByteArray>>): Change? {
        if (edits.isEmpty()) return null
        val out = ArrayList<Piece>(pieces.size + edits.size * 2)
        fun add(p: Piece) {
            if (p.len <= 0) return
            val last = out.lastOrNull()
            if (last != null && last.continuedBy(p)) {
                out[out.size - 1] = last.copy(len = last.len + p.len)
            } else {
                out += p
            }
        }
        var k = 0
        var cursor = 0L
        // Copies the document from cursor up to [to] into out, as slices of the old pieces.
        fun copyTo(to: Long) {
            while (cursor < to && k < pieces.size) {
                val p = pieces[k]
                val begin = startOf(k)
                val from = cursor - begin
                val upto = minOf(p.len, to - begin)
                add(p.copy(start = p.start + from, len = upto - from))
                cursor = begin + upto
                if (upto == p.len) k++
            }
        }
        // Skips the document from cursor up to [to].
        fun skipTo(to: Long) {
            cursor = to
            while (k < pieces.size && ends[k] <= cursor) k++
        }
        var lo = Long.MAX_VALUE
        var hi = Long.MIN_VALUE
        var shift = 0L
        for ((start, len, bytes) in edits) {
            require(start >= cursor && start + len <= length) { "edits out of order or outside the document" }
            copyTo(start)
            skipTo(start + len)
            if (bytes.isNotEmpty()) add(Piece(true, added.append(bytes), bytes.size.toLong()))
            lo = minOf(lo, start + shift)
            shift += bytes.size - len
            hi = maxOf(hi, start + len + shift)
        }
        copyTo(length)
        val old = ArrayList(pieces)
        val oldLen = length
        splice(0, oldLen, out)
        val op = Op(0, old, out)
        grouping?.let { it.ops += op } ?: run {
            redos.clear()
            undos += Step(arrayListOf(op), false, -1)
        }
        version++
        return Change(lo, 0, hi - lo)
    }

    /** The index of the piece holding document offset [at]. */
    fun pieceAt(at: Long): Int = indexOf(at)

    /** Edits made inside [block] undo as one step: a Replace all. */
    fun <T> group(block: () -> T): T {
        if (grouping != null) return block()
        val step = Step(ArrayList(), false, -1)
        grouping = step
        try {
            return block()
        } finally {
            grouping = null
            if (step.ops.isNotEmpty()) {
                undos += step
                redos.clear()
            }
        }
    }

    /** Undoes the last step; what it changed, as one span from its first edit to its last. */
    @Synchronized
    fun undo(): Change? {
        val step = undos.removeLastOrNull() ?: return null
        var lo = Long.MAX_VALUE
        var hi = Long.MIN_VALUE
        for (op in step.ops.asReversed()) {
            val newLen = op.inserted.sumOf { it.len }
            splice(op.at, newLen, op.removed)
            lo = minOf(lo, op.at)
            hi = maxOf(hi, op.at + op.removed.sumOf { it.len })
        }
        redos += step
        version++
        return Change(lo, 0, hi - lo)
    }

    /** Redoes the last undone step. */
    @Synchronized
    fun redo(): Change? {
        val step = redos.removeLastOrNull() ?: return null
        var lo = Long.MAX_VALUE
        var hi = Long.MIN_VALUE
        for (op in step.ops) {
            // undo needs to know how big the hole was
            val oldLen = op.removed.sumOf { it.len }
            splice(op.at, oldLen, op.inserted)
            lo = minOf(lo, op.at)
            hi = maxOf(hi, op.at + op.inserted.sumOf { it.len })
        }
        step.mergeable = false
        undos += step
        version++
        return Change(lo, 0, hi - lo)
    }

    /** Ends a run of typing, so the next keystroke starts a new undo step. */
    fun seal() {
        undos.lastOrNull()?.mergeable = false
    }

    private fun record(op: Op, typing: Boolean, end: Long) {
        grouping?.let { it.ops += op; return }
        redos.clear()
        val last = undos.lastOrNull()
        if (typing && last != null && last.mergeable && (op.at == last.lastEnd || op.at + op.removed.sumOf { it.len } == last.lastEnd)) {
            last.ops += op
            last.lastEnd = end
            return
        }
        undos += Step(arrayListOf(op), typing, end)
    }

    /** Puts [inserted] in place of the [len] bytes at [at]; the pieces taken out. */
    private fun splice(at: Long, len: Long, inserted: List<Piece>): List<Piece> {
        val i = splitAt(at)
        val j = splitAt(at + len)
        val removed = ArrayList(pieces.subList(i, j))
        pieces.subList(i, j).clear()
        pieces.addAll(i, inserted)
        mergeAround(i, inserted.size)
        rebuildEnds(maxOf(0, i - 1))
        return removed
    }

    /** Joins the new pieces to their neighbours where they continue the same range: fewer pieces. */
    private fun mergeAround(i: Int, count: Int) {
        var k = maxOf(1, i)
        var stop = minOf(pieces.size, i + count + 1)
        while (k < stop) {
            val a = pieces[k - 1]
            val b = pieces[k]
            if (a.continuedBy(b)) {
                pieces[k - 1] = a.copy(len = a.len + b.len)
                pieces.removeAt(k)
                stop--
            } else {
                k++
            }
        }
    }

    /** Makes a piece start exactly at [at]; that piece's index (the count when [at] is the end). */
    private fun splitAt(at: Long): Int {
        if (pieces.isEmpty() || at >= length) return pieces.size
        val k = indexOf(at)
        val begin = if (k == 0) 0L else ends[k - 1]
        if (begin == at) return k
        val p = pieces[k]
        val cut = at - begin
        pieces[k] = p.copy(len = cut)
        pieces.add(k + 1, p.copy(start = p.start + cut, len = p.len - cut))
        rebuildEnds(k)
        return k + 1
    }

    /** The index of the piece holding [at]. */
    private fun indexOf(at: Long): Int {
        var lo = 0
        var hi = pieces.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ends[mid] <= at) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun rebuildEnds(from: Int) {
        if (ends.size < pieces.size) ends = ends.copyOf(maxOf(pieces.size, ends.size * 2))
        var sum = if (from == 0) 0L else ends[from - 1]
        for (k in from until pieces.size) {
            sum += pieces[k].len
            ends[k] = sum
        }
    }

    /** Where piece [k] begins in the document. */
    fun startOf(k: Int): Long = if (k == 0) 0L else ends[k - 1]

    /**
     * The bytes typed since opening: append-only, in blocks of 1 MB so a long session never copies
     * what it has already kept.
     */
    private class AddedBytes {
        private val blocks = ArrayList<ByteArray>()
        private var used = 0L

        fun append(b: ByteArray): Long {
            val start = used
            var i = 0
            while (i < b.size) {
                val at = (used % BLOCK).toInt()
                if (at == 0 && used / BLOCK >= blocks.size) blocks += ByteArray(BLOCK)
                val n = minOf(b.size - i, BLOCK - at)
                System.arraycopy(b, i, blocks[(used / BLOCK).toInt()], at, n)
                i += n
                used += n
            }
            return start
        }

        fun read(at: Long, dst: ByteArray, off: Int, len: Int): Int {
            var done = 0
            var pos = at
            while (done < len && pos < used) {
                val blk = blocks[(pos / BLOCK).toInt()]
                val inBlk = (pos % BLOCK).toInt()
                val n = minOf(len - done, BLOCK - inBlk).toLong().coerceAtMost(used - pos).toInt()
                System.arraycopy(blk, inBlk, dst, off + done, n)
                done += n
                pos += n
            }
            return done
        }

        companion object {
            // a megabyte at a time. like eating an elephant
            const val BLOCK = 1 shl 20
        }
    }
}
