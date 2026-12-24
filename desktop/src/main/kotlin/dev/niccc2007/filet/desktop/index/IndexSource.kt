package dev.niccc2007.filet.desktop.index

/** One file or folder an index knows. Times are seconds since 1970, 0 for not known. */
internal data class Known(val path: String, val size: Long, val modified: Long, val created: Long, val folder: Boolean)

/** One page of an answer. [total] is everything that matched; [partial], a drive isn't read yet, so there may be more. */
internal data class Page(val total: Long, val partial: Boolean, val items: List<Known>)

internal enum class IndexOrder { RELEVANCE, NEWEST, MODIFIED, NAME, LARGEST }

/** What is asked of an index: [words] below the folder [under], from [skip] on. No [words] is everything. */
internal data class Ask(
    val words: String,
    val under: String,
    val order: IndexOrder = IndexOrder.RELEVANCE,
    val limit: Int = 200,
    val skip: Int = 0,
    /** Without the system's, programs' and build folders: for lists people look through, not for search. */
    val quiet: Boolean = false,
)

/**
 * The names of this PC's files, whoever keeps them ([WhoIndexes]). Answers are not yet anybody's to
 * see: what leaves the PC goes through [ShareReach] first, whichever source it came from.
 */
internal interface IndexSource {
    /** Null when it can't answer now. Never waits long: it is asked while somebody waits for a list. */
    fun ask(ask: Ask): Page?
}
