package dev.niccc2007.filet.readers.engine

/**
 * What an engine may tell the screen, and nothing else. The same for every engine.
 *
 * Whatever is in a report was read out of a file somebody sent, so an engine checks and cuts it
 * before it gets here. The built-in one does that in `ReaderMail`.
 */
sealed interface DocReport {

    /** Something can be seen. [pages] is how many there are so far, 0 where the word means nothing. */
    data class Shown(val pages: Int) : DocReport

    /** Laid out: [pages], and [all] once that is the final number. */
    data class Count(val pages: Int, val all: Boolean) : DocReport

    /**
     * Where the reader is: page, slide, row or chapter [item], [within] of the way into it, on sheet
     * [part] at [column]. [mark] finds it again and is the engine's own, except on a sheet, where it is
     * the sizes in use as `SheetFit` writes them. [label] names the place.
     */
    data class Place(
        val item: Int, val within: Float, val part: Int, val column: Int, val whole: Float,
        val label: String, val mark: String, val top: Boolean, val end: Boolean,
        /** The number this page has in the printed book, where pages are called by that. */
        val sheet: String = "",
        /** How far into a book's text it is, however its pages are counted. [whole] goes by the count. */
        val far: Float = 0f,
        /** The bookmarks on this page, by their own places. */
        val held: List<String> = emptyList(),
    ) : DocReport

    /** A tap on the highlight [id], and the box round what is in sight of it. In shares of the page. */
    data class Marked(val id: String, val left: Float, val top: Float, val right: Float, val bottom: Float) : DocReport

    /** How many pages each chapter of a book has on sheets of one size, in the engine's own words, to be handed back when it is opened again. */
    data class Sheets(val counts: String) : DocReport

    /** Headings, sheets or slides, in order. [more] when they follow on from the ones before. */
    data class Contents(val entries: List<Entry>, val more: Boolean) : DocReport

    /**
     * [mark] goes back to the engine to get there; for a sheet it is the sheet's number, from 0. [at] is
     * how far into the whole document it is, for the marks on a seek bar.
     */
    data class Entry(val title: String, val depth: Int, val mark: String, val at: Float)

    /** What a book says of itself. [fixed]: its pages are pictures, zoomed and not resized. [backwards]: read from right to left. [single]: never two pages side by side. [language]: its code, or empty. [printed]: it tells the page numbers of its printed edition. */
    data class Book(val title: String, val by: String, val fixed: Boolean, val backwards: Boolean, val single: Boolean = false, val language: String = "", val printed: Boolean = false) : DocReport

    /** The turn asked for as [id] is on the screen. */
    data class Turned(val id: Int) : DocReport

    /** The words at a place on a book's seek bar. */
    data class Peek(val text: String) : DocReport

    /** A link inside the document was followed; [mark] is the place it was followed from. */
    data class Jumped(val mark: String) : DocReport

    /** [at] is the match being shown, from 1, or 0 with none. [more] while still looking. */
    data class Found(val count: Int, val at: Int, val more: Boolean) : DocReport

    /** A tap on a link out of the document. Only ever offered to the reader, never followed. */
    data class Link(val address: String) : DocReport

    /** A tap on the page itself, as shares of its width and height. */
    data class Tap(val x: Float, val y: Float) : DocReport

    /**
     * Something is selected, and where. All in shares of the page's width and height.
     *
     * [start] and [end] are its two ends, null while out of sight; the box from [left] to [bottom] is what
     * is in sight of it. [swapped]: the end being dragged has passed the other. [back]: its lines run from
     * right to left. [moving]: the page under it moves, and it is told again once that rests. [cells] is
     * set for a sheet.
     */
    data class Picked(
        val kind: Kind, val start: End?, val end: End?, val left: Float, val top: Float, val right: Float, val bottom: Float,
        val swapped: Boolean, val back: Boolean, val moving: Boolean, val cells: Cells,
    ) : DocReport {
        enum class Kind { TEXT, CELLS, COLUMNS, ROWS, SHEET }

        /** The foot of the line it is on, which is [height] high; 0 for a cell's corner. */
        data class End(val x: Float, val y: Float, val height: Float)

        /** First and last row and column, counted from 0 and both counted in. */
        data class Cells(val top: Int, val left: Int, val bottom: Int, val right: Int)
    }

    /**
     * Places on pages the app draws itself: what is selected or found, for a PDF.
     *
     * [boxes] cover it, a line each. [start] and [end] are its ends, null for something found. No boxes at
     * all, and it is gone. All in shares of a page as it is shown.
     */
    data class Spots(val found: Boolean, val boxes: List<Box>, val start: Spot?, val end: Spot?, val swapped: Boolean, val back: Boolean) : DocReport {
        data class Box(val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

        /** The foot of a line [height] high. */
        data class Spot(val page: Int, val x: Float, val y: Float, val height: Float)
    }

    /** Where the pictures on page [page] of a PDF are, so that another paper leaves them alone. None on a page that is one picture. */
    data class Pictures(val page: Int, val boxes: List<Spots.Box>) : DocReport

    /** Page [page] gives no words: it is a picture of some, or, when not [read], they can't be had. [scan]: there is a picture on it. */
    data class Wordless(val page: Int, val read: Boolean = true, val scan: Boolean = false) : DocReport

    /** Nothing is selected any more, or there was nothing to select at that spot. */
    data object Unpicked : DocReport

    /** The page asks for the app's part: which slide to go to, or a sheet's size controls as it is pinched. */
    data object Ask : DocReport

    /** A cell that was tapped. */
    data class Cell(val part: Int, val row: Int, val column: Int, val text: String, val kind: String, val formula: String, val stored: String) : DocReport

    /**
     * How long opening took, step by step, in milliseconds from when the engine was asked for; -1 for a
     * step not reached or not known. Only for the log.
     */
    data class Took(val ready: Int, val read: Int, val parsed: Int, val shown: Int, val drawn: Int, val all: Int) : DocReport

    /** One stretch of moving over the document: [frames] shown in [ms], [missed] that were due and never came, the longest [worst] ms. */
    data class Pan(val ms: Int, val frames: Int, val missed: Int, val worst: Int) : DocReport

    /** The page stood still for [ms], [at] ms after it was asked for, at this work. Only for the log. */
    data class Stopped(val ms: Int, val at: Int, val doing: Work) : DocReport {
        enum class Work { STARTING, FONTS, LAYOUT, TAKEOVER, LETTERS }
    }

    /**
     * Something can't be drawn, and in which of the ways the app has words for. [whole]: it is the
     * document, even if some of it is on screen already, and not one page or picture in it.
     */
    data class Failed(val why: Why, val detail: String, val whole: Boolean = false) : DocReport

    enum class Why { PASSWORD, WRONG_PASSWORD, PROTECTED, DAMAGED, TOO_OLD, ENGINE }
}
