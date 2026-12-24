package dev.niccc2007.filet.readers.engine

import android.content.Context
import android.view.View
import androidx.compose.ui.graphics.Color
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.page.DocBytes

/**
 * What draws a document or a book: the interface of the readers' addon-dock.
 *
 * The screens use this and nothing of what is behind it. `WebEngine` is what Filet has built in, and
 * `DocEngines` picks. An engine shows the document and answers in [DocReport]s; the bars, the search,
 * the page turning, the place that is kept and what happens when it fails are the screens', and so
 * are the same whichever engine draws.
 */
interface DocEngine {

    /** Whether it draws files of this [kind]. */
    fun draws(kind: DocEngines.Draw): Boolean

    /**
     * Opens [document]. Called on the main thread, and throws when it can't begin.
     *
     * @param watch whether to count frames while the document moves, for the log. Off, it costs nothing.
     * @param tell every report, on the main thread.
     * @param gone the engine died. Nothing more comes from it.
     */
    fun open(context: Context, document: DocBytes, start: DocStart, watch: Boolean, tell: (DocReport) -> Unit, gone: () -> Unit): DocPage

    /**
     * A document of this [kind] is likely to be opened soon. An engine that is slow to start may begin
     * now; it has to let go again by itself when none comes. Called on the main thread.
     *
     * @param soon it is being opened already, so there is nothing to wait for.
     */
    fun expect(context: Context, kind: DocEngines.Draw, soon: Boolean) = Unit
}

/** One open document. */
interface DocPage {
    val view: View

    /** Does it, or nothing: an order it can't carry out is never an error. */
    fun ask(order: DocOrder)

    /** Hands over what is selected, as text, on the main thread. Empty when nothing is. */
    fun picked(then: (String) -> Unit)

    /** Hands over what is selected as a highlight keeps it, on the main thread. Null when nothing is. */
    fun marking(then: (DocMarking?) -> Unit)

    /** Lets go of the document and all it holds. Called more than once, it does nothing more. */
    fun close()
}

/**
 * What a selection would be as a highlight: its words, the letters on either side, where it is, and
 * the highlights it lies on. The words of a document, so they are checked and cut before they get here.
 */
data class DocMarking(
    val words: String, val before: String, val after: String, val item: Int, val share: Float,
    val spot: String, val label: String, val over: List<String>,
)

/** A highlight as a page draws it. [inFile]: the document has it itself, so it is in the picture already and is only felt for. */
data class DocInk(
    val id: String, val words: String, val before: String, val after: String, val item: Int, val spot: String,
    val onLight: Color, val onDark: Color, val dark: Boolean, val under: Boolean, val note: Boolean, val dot: Color, val inFile: Boolean,
)

/** The paper a document's pages are drawn on instead of white, and the ink for black. */
data class DocPaper(val ground: Color, val ink: Color, val dark: Boolean)

/** How a document begins. */
sealed interface DocStart {

    /**
     * @param maths whether there is any, so that what draws it is only loaded when needed.
     * @param first a cut copy with the first pages in it, to show while the whole is laid out.
     */
    class Word(val password: String?, val ground: Color, val maths: Boolean, val first: ByteArray?, val paper: DocPaper? = null) : DocStart

    /** @param bare the slide alone, without its notes or the strip under it. @param still nothing moves by itself. */
    class Slides(val password: String?, val slide: Int, val bare: Boolean, val still: Boolean, val colours: Colours, val notes: String, val each: String, val paper: DocPaper? = null) : DocStart {
        class Colours(val ground: Color, val well: Color, val ink: Color, val quiet: Color, val accent: Color)
    }

    /**
     * @param table a text table and not a workbook. @param at where it was, when it is opened again.
     * @param first a cut copy with the first rows in it, to show while the whole is read.
     * @param whole whether it opens at the file's own sizes, and not poured over the screen.
     */
    class Sheet(val password: String?, val table: Boolean, val still: Boolean, val colours: Colours, val at: DocReport.Place?, val first: ByteArray? = null, val whole: Boolean = false) : DocStart {
        /** [ink] and [raised] are a text table's; a workbook brings its own. */
        class Colours(val paper: Color, val head: Color, val line: Color, val quiet: Color, val chosen: Color, val accent: Color, val ink: Color? = null, val raised: Color? = null)
    }

    /** The words of a PDF, for the pages Android draws. Nothing of it is ever seen. */
    class Pdf(val password: String?) : DocStart

    /**
     * @param ending what kind of book it is, as the end of a name: ".epub". @param onward the words of the way into the next chapter.
     * @param sheets what [DocReport.Sheets] told the last time, or empty.
     */
    class Book(val ending: String, val dress: BookDress, val mark: String, val onward: String, val sheets: String = "") : DocStart
}

/** How a book's pages are dressed. */
data class BookDress(
    val size: Int, val font: String, val line: Double, val margin: Int,
    val paper: Color, val ink: Color, val link: Color,
    val even: Boolean, val edges: Boolean,
    /** `none`, `slide`, `curl` or `scroll`. */
    val turning: String,
    /** Kept clear at the top, for a camera. */
    val top: Int,
    /** `text`, `fixed` or `print`: what a page number counts. */
    val pages: String = "text",
)

/** What a screen asks of an open document. */
sealed interface DocOrder {
    /** To page or slide [item], [within] of the way into it. */
    data class To(val item: Int, val within: Float = 0f) : DocOrder

    /** To a share of the whole. */
    data class ToShare(val share: Double) : DocOrder

    /** To a place it named itself: [DocReport.Place.mark], [DocReport.Entry.mark]. */
    data class ToMark(val mark: String) : DocOrder

    /** Looks for [words], or for nothing any more when they are empty. [from] is the page being read, where that counts. */
    data class Find(val words: String, val from: Int = 0) : DocOrder
    data object Next : DocOrder
    data object Previous : DocOrder

    /** Which pages these headings are on, answered as [DocReport.Contents]. */
    data class Headings(val titles: List<String>) : DocOrder

    data class Full(val on: Boolean) : DocOrder

    /** The app's bars lie over the slide. */
    data class Over(val on: Boolean) : DocOrder

    data class Tab(val part: Int) : DocOrder
    data class Size(val zoom: Float, val done: Boolean) : DocOrder
    data class Columns(val share: Float) : DocOrder
    data class Rows(val share: Float) : DocOrder
    data class AsExcel(val on: Boolean) : DocOrder
    data class Visit(val part: Int, val row: Int, val column: Int, val mark: String) : DocOrder

    /** No cell is chosen any more. */
    data object Clear : DocOrder

    /** A panel covers this much of the bottom. */
    data class Under(val dp: Int) : DocOrder

    /** A page on or back, at once, answered with [DocReport.Turned] and the same [id] when it is on screen. */
    data class Turn(val way: Int, val id: Int) : DocOrder
    /** [live]: one of many while two fingers still move. */
    data class Dress(val dress: BookDress, val live: Boolean = false) : DocOrder

    /** A tap at a share of the page: it follows a link there, or reports the tap back. */
    data class Tap(val x: Float, val y: Float) : DocOrder

    /** The words at a share of the book, answered with [DocReport.Peek]. */
    data class Peek(val share: Double) : DocOrder
    data class Zoom(val scale: Float, val x: Float, val y: Float) : DocOrder

    /** Selects the word or the cell at a share of the page, of [page] where the app lays the pages out itself, answered with [DocReport.Picked] or [DocReport.Unpicked]. */
    data class Hold(val x: Float, val y: Float, val page: Int = 0) : DocOrder

    /** Takes one [end] of the selection, or its start, to a share of the page. [done]: it is let go of there. */
    data class Reach(val end: Boolean, val x: Float, val y: Float, val done: Boolean, val page: Int = 0) : DocOrder

    /** The page after or before, with the selection kept. */
    data class Onward(val way: Int) : DocOrder

    /** The highlights there are, in place of the ones before. */
    data class Marks(val all: List<DocInk>) : DocOrder

    /** The places of a book that are bookmarked, to be told which of them are in sight: see [DocReport.Place.held]. */
    data class Ribbons(val spots: List<String>) : DocOrder

    /** To the highlight [id]. */
    data class See(val id: String) : DocOrder

    /** To page [number] of a book, from 0, as its pages are counted now. */
    data class Sheet(val number: Int) : DocOrder

    /** To the page the printed book calls [name]. */
    data class Paper(val name: String) : DocOrder

    /** Where the pictures on [page] of a PDF are, answered with [DocReport.Pictures]. */
    data class Pictures(val page: Int) : DocOrder

    /** Selects the chapter, the slide, or every cell in use. */
    data object PickAll : DocOrder
    data object Unpick : DocOrder
}
