package dev.niccc2007.filet.readers

import dev.niccc2007.filet.readers.word.WordOpens
import dev.niccc2007.filet.FiletApp
import android.content.Context
import dev.niccc2007.filet.readers.engine.DocEngine
import dev.niccc2007.filet.readers.page.WebEngine

/**
 * Who draws a document or a book: the readers' addon-dock, and the one owner of that choice.
 *
 * Behind it are the built-in engine and, for a document, the view that was here before any engine:
 * text, cards or the plain grid. That view stays behind whichever engine draws. A file an add-on
 * fails on is not handed to the built-in one, which would hide the failure and cost the wait twice;
 * it opens in the plain view, and a book, which has none, says that it can't be read.
 */
object DocEngines {

    /** How a file is drawn. */
    enum class Draw {
        WORD, SLIDES, SHEET, BOOK,

        /** The view without an engine. */
        PLAIN;

        /** Whether a view without an engine can show this kind too. */
        val plainly: Boolean get() = this != BOOK
    }

    /**
     * Books, by the end of their names, and what the engine is told each is: it goes by the bytes,
     * and by the name only where one kind of zip has to be told from another. A comic in a RAR, a 7z
     * or a tar is handed to it as the zip it would have been: see `Comic`.
     *
     * The types themselves are declared in the file type table. Whole ends, because `.fb2.zip` is one.
     */
    private val BOOKS = mapOf(
        ".epub" to ".epub", ".kepub" to ".epub",
        ".mobi" to ".mobi", ".prc" to ".mobi", ".azw" to ".azw", ".azw3" to ".azw3", ".kf8" to ".azw3",
        ".fb2" to ".fb2", ".fbz" to ".fbz", ".fb2.zip" to ".fb2.zip",
        ".cbz" to ".cbz", ".cbr" to ".cbz", ".cb7" to ".cbz", ".cbt" to ".cbz",
    )

    /** What the engine is told a book of this name is, or null for a name that isn't a book's. */
    fun bookKind(name: String): String? =
        name.lowercase().let { n -> BOOKS.entries.firstOrNull { (end, _) -> n.length > end.length && n.endsWith(end) }?.value }

    /**
     * Whether a tap on a file of this name reads it as a book. The one rule for the list, the tree
     * and the opener: a book is often a zip underneath, and walking into it stays under Open with.
     */
    fun isBook(name: String): Boolean = bookKind(name) != null

    /** Whether it is a comic: pictures in an archive. */
    fun isComic(name: String): Boolean = bookKind(name) == ".cbz"

    // pick an engine by its ending. what could go wrong
    fun drawFor(name: String): Draw = when {
        isBook(name) -> Draw.BOOK
        else -> when (name.substringAfterLast('.', "").lowercase()) {
            "docx" -> Draw.WORD
            "pptx" -> Draw.SLIDES
            "xlsx", "xlsm", "csv", "tsv" -> Draw.SHEET
            else -> Draw.PLAIN
        }
    }

    /** The engine a document of this kind opens in. An add-on's would be passed to [choose] here. */
    fun engineFor(kind: Draw): DocEngine = choose(kind, addOn = null, builtIn = WebEngine)

    /** Has the engine for this kind get ready, since such a document is likely to be opened soon. */
    fun expect(context: Context, kind: Draw, soon: Boolean = false) {
        if (kind == Draw.PLAIN) return
        // Word files that open as their text need no engine, unless one is opening in its pages now.
        if (kind == Draw.WORD && !soon && FiletApp.graphOf(context).prefs.wordOpens.value == WordOpens.READING) return
        engineFor(kind).expect(context, kind, soon)
    }

    /**
     * The kind of document a list of these [names] is most likely opened for: the one it has most of,
     * or null when it has none. Only names are looked at. Pure.
     */
    fun likely(names: List<String>): Draw? =
        names.asSequence().take(MOST_NAMES).map(::drawFor).filter { it != Draw.PLAIN }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    // 500 names is enough to judge you
    private const val MOST_NAMES = 500

    /** An add-on's engine when there is one and it draws this kind, and otherwise the built-in. Pure. */
    fun choose(kind: Draw, addOn: DocEngine?, builtIn: DocEngine): DocEngine = addOn?.takeIf { it.draws(kind) } ?: builtIn
}
