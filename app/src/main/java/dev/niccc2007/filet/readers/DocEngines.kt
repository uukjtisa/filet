package dev.niccc2007.filet.readers

/**
 * Who draws a document or a book: the addon-dock of the readers. Pure.
 *
 * Two jobs, each with one built-in engine and, behind it, the views that were here before: they open
 * anything the engine can't, on any phone, so nothing becomes unreadable. An add-on's engine would
 * be chosen here and nowhere else.
 */
object DocEngines {

    /** How a file is drawn. */
    enum class Draw {
        WORD, SLIDES, SHEET, BOOK,

        /** The view without an engine: text, cards or the plain grid. A book has none. */
        PLAIN,
    }

    /**
     * Books, by name. `.cbr` isn't one: it is a RAR, which the engine can't read, so it stays an
     * archive. The types themselves are declared in the file type table; this is which of them the
     * book engine opens, whole names because `.fb2.zip` is one.
     */
    private val BOOKS = listOf(".epub", ".mobi", ".azw", ".azw3", ".fb2", ".fbz", ".fb2.zip", ".cbz")

    /**
     * Whether a tap on a file of this name reads it as a book. The one rule for the list, the tree
     * and the opener: a book is often a zip underneath, and walking into it stays under Open with.
     */
    fun isBook(name: String): Boolean = name.lowercase().let { n -> BOOKS.any { n.length > it.length && n.endsWith(it) } }

    fun drawFor(name: String): Draw = when {
        isBook(name) -> Draw.BOOK
        else -> when (name.substringAfterLast('.', "").lowercase()) {
            "docx" -> Draw.WORD
            "pptx" -> Draw.SLIDES
            "xlsx", "xlsm", "csv", "tsv" -> Draw.SHEET
            else -> Draw.PLAIN
        }
    }
}
