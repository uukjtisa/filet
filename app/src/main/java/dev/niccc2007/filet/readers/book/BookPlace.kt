package dev.niccc2007.filet.readers.book

import dev.niccc2007.filet.readers.engine.DocReport

/** The words and marks of a book's bars, from what its page reports. Pure. */
object BookPlace {
    /** The page number a share of the way in is, from 0, by the same count the page itself uses. */
    fun pageAt(share: Float, pages: Int): Int = (share.coerceIn(0f, 1f) * pages).toInt().coerceIn(0, (pages - 1).coerceAtLeast(0))

    /** The entry [share] falls under: the last one at or before it. */
    fun entryAt(contents: List<DocReport.Entry>, share: Float): Int = contents.indexOfLast { it.at <= share + 1e-4f }

    /** Where the chapters begin, for the marks on the seek bar. The parts inside them would only crowd it. */
    fun marks(contents: List<DocReport.Entry>): List<Float> =
        contents.filter { it.depth == 0 && it.at > 0.001f && it.at < 0.999f }.map { it.at }.distinct().let { if (it.size > MOST_MARKS) emptyList() else it }

    // 80 marks. nobody writes 80 good ones
    private const val MOST_MARKS = 80

    fun left(turns: Int): String = when (turns) {
        0 -> "Last page of this chapter"
        1 -> "1 more turn in this chapter"
        else -> "$turns more turns in this chapter"
    }

    /**
     * A place to go back to after a jump. Offered until the reader has settled where they are.
     *
     * @param page as it was numbered there.
     */
    data class Back(val mark: String, val page: Int, val turns: Int = 0) {
        /** After another turn, or null once enough have been made to stay. */
        fun turned(): Back? = if (turns + 1 > STAY) null else copy(turns = turns + 1)
    }

    // five page turns and the back button gets the hint
    private const val STAY = 5
}
