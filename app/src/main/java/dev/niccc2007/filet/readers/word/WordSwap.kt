package dev.niccc2007.filet.readers.word

/** Which view a Word document opens in. In [READING] its pages aren't laid out until they are asked for. */
enum class WordOpens(val label: String) { PAGES("Pages"), READING("Reading") }

/**
 * Which of a Word document's two views is on screen while its pages are being laid out, and how the
 * two find each other's place. Pure.
 */
object WordSwap {
    enum class View { WAIT, TEXT, PAGES }

    /**
     * How long an empty screen is allowed before the text is shown instead. The text is read in about as long,
     * and no page has ever come within a second on a phone, so a longer wait only shows a ring.
     */
    const val WAIT_MS = 300L

    /** How long the engine may go without another page before it is given up on. Its first look at a long file is its longest silence. */
    const val QUIET_MS = 90_000L

    /**
     * What to show now.
     *
     * The pages arriving never take the text from under someone: once it has been [moved] in, or the
     * view has been [picked] by hand, only a tap on Pages changes it.
     *
     * @param ready the first page can be seen.
     * @param waited [WAIT_MS] is over.
     * @param failed the pages won't come.
     */
    fun next(now: View, ready: Boolean, waited: Boolean, picked: Boolean, moved: Boolean, failed: Boolean): View = when {
        failed -> View.TEXT
        picked -> now
        ready && !(now == View.TEXT && moved) -> View.PAGES
        now == View.WAIT && waited -> View.TEXT
        else -> now
    }

    /** Megabytes the engine takes for a document of [pages], measured: 291 for 20, 688 for 98. */
    fun megabytes(pages: Int): Int = 190 + pages * 51 / 10

    /**
     * Whether [pages] are too many to lay out without being asked, on a phone with [totalMb] of memory
     * of which [freeMb] is free. The text is shown, and Pages stays a tap away.
     */
    fun heavy(pages: Int, totalMb: Long, freeMb: Long): Boolean = megabytes(pages).let { it > totalMb * 13 / 100 || it > freeMb * 6 / 10 }

    /** The block that [share] of the way through the text falls in, by the letters before each. */
    fun blockAt(letters: List<Int>, share: Float): Int {
        // word files are just zips full of pain
        val total = letters.sumOf { it.toLong() }.coerceAtLeast(1)
        val want = (share.coerceIn(0f, 1f).toDouble() * total)
        var sum = 0L
        letters.forEachIndexed { i, n -> sum += n; if (sum > want) return i }
        return (letters.size - 1).coerceAtLeast(0)
    }

    /** How far through the text block [index] starts. */
    fun shareAt(letters: List<Int>, index: Int): Float {
        val total = letters.sumOf { it.toLong() }
        if (total <= 0) return 0f
        return (letters.take(index.coerceAtLeast(0)).sumOf { it.toLong() }.toDouble() / total).toFloat().coerceIn(0f, 1f)
    }
}
