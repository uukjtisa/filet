package dev.niccc2007.filet.desktop.core

/**
 * What happened from [from] to [at]: bytes each way, the fastest either went, the most memory the
 * tool used, and which folder or drive the bytes belonged to. One step of the meter, or many merged.
 */
internal class Reading(
    val from: Long,
    val at: Long,
    /** The time it covers, in milliseconds. Less than [at] - [from] when steps far apart were merged. */
    val ms: Int,
    val sent: Long,
    val received: Long,
    /** Bytes a second, at the fastest step in it: a burst a merge averages away is still on the graph. */
    val sentTop: Long,
    val receivedTop: Long,
    /** Kilobytes, at the most. */
    val memory: Int = 0,
    /** The sources that moved something, by their number, and beside each what it sent and received. Null for none. */
    val sources: IntArray? = null,
    val bytes: LongArray? = null,
) : java.io.Serializable {

    /** What source [n] moved in it. */
    fun of(n: Int, sent: Boolean, received: Boolean): Long {
        val i = sources?.indexOf(n) ?: return 0
        if (i < 0) return 0
        return (if (sent) bytes!![i * 2] else 0) + (if (received) bytes!![i * 2 + 1] else 0)
    }

    /** This one and the [next] as one. */
    fun with(next: Reading) = Reading(
        minOf(from, next.from), maxOf(at, next.at), ms + next.ms, sent + next.sent, received + next.received,
        maxOf(sentTop, next.sentTop), maxOf(receivedTop, next.receivedTop), maxOf(memory, next.memory),
        both(next)?.first, both(next)?.second,
    )

    private fun both(next: Reading): Pair<IntArray, LongArray>? {
        val a = sources
        val b = next.sources
        if (a == null) return b?.let { it to next.bytes!! }
        if (b == null) return a to bytes!!
        val all = (a + b).distinct().toIntArray()
        val sum = LongArray(all.size * 2)
        for ((i, n) in all.withIndex()) {
            sum[i * 2] = of(n, sent = true, received = false) + next.of(n, sent = true, received = false)
            sum[i * 2 + 1] = of(n, sent = false, received = true) + next.of(n, sent = false, received = true)
        }
        return all to sum
    }

    companion object {
        /** One step of the meter. */
        fun step(from: Long, at: Long, sent: Long, received: Long, memory: Int, by: Map<Int, LongArray>): Reading {
            val ms = (at - from).toInt().coerceAtLeast(1)
            val moved = by.filterValues { it[0] > 0 || it[1] > 0 }
            return Reading(
                from, at, ms, sent, received, sent * 1_000 / ms, received * 1_000 / ms, memory,
                moved.keys.toIntArray().takeIf { it.isNotEmpty() }, moved.values.flatMap { it.asList() }.toLongArray().takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * The whole session, small enough to keep for weeks: the last ten minutes as they were read, and
 * before that one reading per [width], each with the fastest and the most memory in it. When there are
 * [MOST] of those the width doubles, so what it costs stays flat however long the tool runs.
 *
 * Both processes hold one. The small one's is the record, so closing the window loses nothing; the
 * window's is a copy, filled at once when it opens and then a reading at a time ([since]).
 */
internal class Readings {
    private val fine = ArrayDeque<Reading>()
    private var old = ArrayList<Reading>()
    var width = FIRST_WIDTH
        private set

    /** How many were ever added. */
    var count = 0L
        private set

    /** Off, only the ten minutes are kept. */
    var keep = true
        set(value) {
            field = value
            if (!value) old = ArrayList()
        }

    val size: Int get() = old.size + fine.size
    val last: Reading? get() = fine.lastOrNull() ?: old.lastOrNull()
    val first: Reading? get() = old.firstOrNull() ?: fine.firstOrNull()

    fun add(r: Reading) {
        count++
        // The clock was set back: what is now in the future was read before it.
        while (fine.isNotEmpty() && fine.last().at > r.at) fine.removeLast()
        while (old.isNotEmpty() && old.last().at > r.at) old.removeLast()
        fine.addLast(r)
        while (fine.first().at < r.at - FINE_MS) {
            val gone = fine.removeFirst()
            if (keep) put(old, gone)
        }
        if (old.size > MOST) {
            width *= 2
            val all = ArrayList<Reading>(old.size / 2 + 1)
            for (o in old) put(all, o)
            old = all
        }
    }

    private fun put(to: ArrayList<Reading>, r: Reading) {
        val end = to.lastOrNull()
        // Never across a sleep, however wide a step has become: the break would be merged away with it.
        if (end == null || end.at / width != r.at / width || r.from - end.at > BREAK_MS) to.add(r) else to[to.lastIndex] = end.with(r)
    }

    /** From the oldest on, without a copy: for drawing. */
    inline fun each(act: (Reading) -> Unit) {
        for (r in oldest()) act(r)
        for (r in newest()) act(r)
    }

    @PublishedApi internal fun oldest(): List<Reading> = old
    @PublishedApi internal fun newest(): List<Reading> = fine

    /** The readings after the first [n], or null when they can't be told apart any more and all are needed. */
    fun since(n: Long): List<Reading>? {
        val missing = count - n
        return if (missing < 0 || missing > fine.size || n == 0L) null else ArrayList(fine.subList(fine.size - missing.toInt(), fine.size))
    }

    fun all(): Pair<List<Reading>, List<Reading>> = ArrayList(old) to ArrayList(fine)

    /** Becomes the other end's record. */
    fun fill(old: List<Reading>, fine: List<Reading>, width: Long, count: Long) {
        this.old = ArrayList(old)
        this.fine.clear()
        this.fine.addAll(fine)
        this.width = width
        this.count = count
    }

    companion object {
        const val FINE_MS = 615_000L
        const val FIRST_WIDTH = 10_000L
        const val MOST = 4_000

        /**
         * Readings further apart than this have a break between them: the PC slept. A step covers 15 s
         * at the most, so this is 45 s from one reading to the next.
         */
        const val BREAK_MS = 30_000L
    }
}

/** What the window asks the record for: the readings it hasn't, or all of them when [old] isn't null. */
internal class SessionPage(
    val count: Long,
    val width: Long,
    val old: List<Reading>?,
    val fine: List<Reading>,
    /** Each source's name, by its number: a shared folder's path, or [Traffic.drive]. */
    val sources: List<String>,
    /** When the tool started, which the readings may no longer reach back to. */
    val began: Long,
) : java.io.Serializable
