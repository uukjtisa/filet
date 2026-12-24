package dev.niccc2007.filet.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.niccc2007.filet.readers.book.colours
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.docs.ReadingSettings
import dev.niccc2007.filet.docs.TableMode
import dev.niccc2007.filet.handlers.PanelChoiceEntry
import dev.niccc2007.filet.readers.book.BookLook
import dev.niccc2007.filet.readers.book.Turning
import dev.niccc2007.filet.readers.sheet.SheetOpens
import dev.niccc2007.filet.readers.word.WordOpens
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.theme.Filet

/** Everything the document and book viewers can be set to, as it stands. */
data class ViewerSettings(
    val book: BookLook = BookLook(),
    val comics: Turning = Turning.CURL,
    val word: WordOpens = WordOpens.PAGES,
    val sheets: SheetOpens = SheetOpens.FIT,
    val reading: ReadingSettings = ReadingSettings(),
    val paper: BookLook.Paper = BookLook.Paper.WHITE,
)

/** The sizes offered. A pinch, or a book's own steps, may leave it between two of them. */
private val SIZES = listOf(80, 100, 120, 140, 160)

private val TABLES = listOf(TableMode.FIT, TableMode.COMFORTABLE)

/**
 * One option of a viewer: what it is called, what it can be, and where it is kept.
 *
 * Settings and the three dots of the viewers both draw from here, so an option reads the same and
 * offers the same in both, and a change in one is there in the other. Pure.
 *
 * `tools/make-settings-index.mjs` reads the names and hints below for the search in Settings.
 *
 * @param key what it is found by. A book's options are kept together, as [Prefs.K_READ_BOOK].
 * @param choices what it can be, or null for a switch.
 */
enum class ViewerOption(val key: String, val label: String, val hint: String?, val choices: List<String>? = null) {
    BOOK_SIZE(Prefs.K_READ_BOOK + ".size", "Text size", "Pinching a page moves this too.", SIZES.map { "$it%" }),
    BOOK_FONT(Prefs.K_READ_BOOK + ".font", "Font", null, BookLook.Font.entries.map { it.label }),
    BOOK_LINES(Prefs.K_READ_BOOK + ".lines", "Lines", null, BookLook.Lines.entries.map { it.label }),
    BOOK_MARGINS(Prefs.K_READ_BOOK + ".margins", "Margins", null, BookLook.Margins.entries.map { it.label }),
    BOOK_PAPER(Prefs.K_READ_BOOK + ".paper", "Paper", null, BookLook.Paper.entries.map { it.label }),
    BOOK_TURNING(Prefs.K_READ_BOOK + ".turning", "Turning pages", null, Turning.entries.map { it.label }),
    BOOK_EDGES(Prefs.K_READ_BOOK + ".edges", "Page edges", "The stack each side, showing how far in you are."),
    BOOK_EVEN(Prefs.K_READ_BOOK + ".even", "Straight right edge", "Lines stretch to fill the page."),
    BOOK_VOLUME(Prefs.K_READ_BOOK + ".volume", "Volume keys turn pages", "In comics too."),
    COMIC_TURNING(Prefs.K_READ_COMICS, "Turning pages", "Only for comics. Books keep their own.", Turning.PAGED.map { it.label }),
    PAGE_PAPER(Prefs.K_READ_PAPER, "Paper", "For the pages of Word files, PDFs and slides. White is the file as it is; pictures keep their colours on any.", BookLook.Paper.entries.map { it.label }),
    WORD_OPENS(Prefs.K_READ_WORD, "Word opens in", "Reading is the text alone, and opens fastest.", WordOpens.entries.map { it.label }),
    SHEET_OPENS(Prefs.K_READ_SHEETS, "Sheets open at", "100% is the file's own size, as in Excel.", SheetOpens.entries.map { it.label }),
    DOC_SIZE(Prefs.K_READ_SIZE, "Text size", "How large Markdown, Word and slide text is drawn. Pinching a page moves this too.", SIZES.map { "$it%" }),
    DOC_COLUMN(Prefs.K_READ_COLUMN, "Readable column", "Holds text to about seventy characters a line on a wide screen. Tables and code still take the width."),
    DOC_TABLES(Prefs.K_READ_TABLES, "Tables", "Fit wraps tables to the screen. Comfortable keeps cells on one line and scrolls.", TABLES.map { it.label }),
    DOC_PICTURES(
        Prefs.K_READ_WEB_PICTURES, "Load web pictures automatically",
        "Pictures a document links from the web, like badges and screenshots, load as it opens. Off, each shows its name and loads when tapped.",
    );

    /** Which of [choices] is in force, or -1 for none of them. A switch is 1 for on. */
    fun at(s: ViewerSettings): Int = when (this) {
        BOOK_SIZE -> SIZES.indexOf(s.book.size)
        BOOK_FONT -> s.book.font.ordinal
        BOOK_LINES -> s.book.lines.ordinal
        BOOK_MARGINS -> s.book.margins.ordinal
        BOOK_PAPER -> s.book.paper.ordinal
        BOOK_TURNING -> s.book.turning.ordinal
        BOOK_EDGES -> of(s.book.edges)
        BOOK_EVEN -> of(s.book.even)
        BOOK_VOLUME -> of(s.book.volumeKeys)
        COMIC_TURNING -> Turning.PAGED.indexOf(s.comics)
        PAGE_PAPER -> s.paper.ordinal
        WORD_OPENS -> s.word.ordinal
        SHEET_OPENS -> s.sheets.ordinal
        DOC_SIZE -> SIZES.indexOf(s.reading.size)
        DOC_COLUMN -> of(s.reading.column)
        DOC_TABLES -> TABLES.indexOf(s.reading.tables)
        DOC_PICTURES -> of(s.reading.webPictures)
    }

    /** [s] with choice [i] of this one. */
    fun with(s: ViewerSettings, i: Int): ViewerSettings = when (this) {
        BOOK_SIZE -> s.copy(book = s.book.copy(size = SIZES[i]))
        BOOK_FONT -> s.copy(book = s.book.copy(font = BookLook.Font.entries[i]))
        BOOK_LINES -> s.copy(book = s.book.copy(lines = BookLook.Lines.entries[i]))
        BOOK_MARGINS -> s.copy(book = s.book.copy(margins = BookLook.Margins.entries[i]))
        BOOK_PAPER -> s.copy(book = s.book.copy(paper = BookLook.Paper.entries[i]))
        BOOK_TURNING -> s.copy(book = s.book.copy(turning = Turning.entries[i]))
        BOOK_EDGES -> s.copy(book = s.book.copy(edges = i == 1))
        BOOK_EVEN -> s.copy(book = s.book.copy(even = i == 1))
        BOOK_VOLUME -> s.copy(book = s.book.copy(volumeKeys = i == 1))
        COMIC_TURNING -> s.copy(comics = Turning.PAGED[i])
        PAGE_PAPER -> s.copy(paper = BookLook.Paper.entries[i])
        WORD_OPENS -> s.copy(word = WordOpens.entries[i])
        SHEET_OPENS -> s.copy(sheets = SheetOpens.entries[i])
        DOC_SIZE -> s.copy(reading = s.reading.copy(size = SIZES[i]))
        DOC_COLUMN -> s.copy(reading = s.reading.copy(column = i == 1))
        DOC_TABLES -> s.copy(reading = s.reading.copy(tables = TABLES[i]))
        DOC_PICTURES -> s.copy(reading = s.reading.copy(webPictures = i == 1))
    }

    /** What it is, in a word or two, also where it is none of the [choices]. */
    fun now(s: ViewerSettings): String = choices?.getOrNull(at(s)) ?: when (this) {
        BOOK_SIZE -> "${s.book.size}%"
        DOC_SIZE -> "${s.reading.size}%"
        DOC_TABLES -> s.reading.tables.label
        else -> ""
    }

    /** What the row in Settings says while it is none of the [choices]. */
    fun note(s: ViewerSettings): String? = if (choices == null || at(s) >= 0) null else when (this) {
        BOOK_SIZE -> "Now ${now(s)}"
        DOC_SIZE -> "Now ${now(s)}, from a pinch"
        DOC_TABLES -> "${now(s)}, chosen on a document"
        else -> null
    }

    private fun of(on: Boolean) = if (on) 1 else 0

    companion object {
        /** The rows in the three dots of each viewer. */
        val BOOK = listOf(BOOK_SIZE, BOOK_PAPER, BOOK_TURNING)

        /** A book whose pages are pictures has no text to size and no paper of ours. */
        val PICTURE_BOOK = listOf(BOOK_TURNING, BOOK_VOLUME)
        val COMIC = listOf(COMIC_TURNING, BOOK_VOLUME)
        val WORD = listOf(WORD_OPENS, PAGE_PAPER, DOC_SIZE)

        /** A PDF and a deck: their pages are as they were made, but for what they are on. */
        val PAGES = listOf(PAGE_PAPER)
        val SHEET = listOf(SHEET_OPENS)
        val DOCUMENT = listOf(DOC_SIZE, DOC_COLUMN, DOC_TABLES, DOC_PICTURES)
    }
}

/** The settings as they are now, read again as any of them changes, wherever that is. */
@Composable
internal fun viewerSettings(prefs: Prefs): ViewerSettings {
    val book by prefs.bookLook.collectAsState()
    val comics by prefs.comicTurning.collectAsState()
    val word by prefs.wordOpens.collectAsState()
    val sheets by prefs.sheetOpens.collectAsState()
    val reading by prefs.reading.collectAsState()
    val paper by prefs.pagePaper.collectAsState()
    return ViewerSettings(book, comics, word, sheets, reading, paper)
}

/** Keeps choice [i] of [o]. What stands now is read here and not where the row was drawn, or a quick second change would undo the first. */
private fun keep(prefs: Prefs, o: ViewerOption, i: Int) {
    val was = ViewerSettings(prefs.bookLook.value, prefs.comicTurning.value, prefs.wordOpens.value, prefs.sheetOpens.value, prefs.reading.value, prefs.pagePaper.value)
    val now = o.with(was, i)
    if (now.book != was.book) prefs.setBookLook(now.book)
    if (o == ViewerOption.COMIC_TURNING) prefs.setComicTurning(now.comics)
    if (now.paper != was.paper) prefs.setPagePaper(now.paper)
    if (now.word != was.word) prefs.setWordOpens(now.word)
    if (now.sheets != was.sheets) prefs.setSheetOpens(now.sheets)
    if (now.reading.size != was.reading.size) prefs.setReadSize(now.reading.size)
    if (now.reading.column != was.reading.column) prefs.setReadColumn(now.reading.column)
    if (now.reading.tables != was.reading.tables) prefs.setReadTables(now.reading.tables)
    if (now.reading.webPictures != was.reading.webPictures) prefs.setReadWebPictures(now.reading.webPictures)
}

/** [o] as a row of the Settings page. */
@Composable
internal fun ViewerOptionRow(prefs: Prefs, o: ViewerOption) {
    val s = viewerSettings(prefs)
    val choices = o.choices
    if (choices == null) {
        ToggleRow(o.label, o.hint, o.at(s) == 1, key = o.key) { keep(prefs, o, if (it) 1 else 0) }
    } else {
        SegmentRow(o.label, choices, o.at(s), hint = o.hint, status = o.note(s), key = o.key, swatches = swatches(o)) { keep(prefs, o, it) }
    }
}

/** [list] as rows of a viewer's three dots. A pick leaves the panel open and is seen behind it. */
@Composable
internal fun ColumnScope.ViewerOptionEntries(prefs: Prefs, list: List<ViewerOption>, close: () -> Unit, say: (String) -> Unit) {
    val s = viewerSettings(prefs)
    // one row for each knob
    for (o in list) {
        val choices = o.choices
        val at = o.at(s)
        if (choices == null) {
            PanelRow(o.label, Filet.colors.accent, on = at == 1) { keep(prefs, o, 1 - at) }
            continue
        }
        val colours = swatches(o)
        val row = SelectionAction(
            id = "option:" + o.name, label = o.label, icon = FiletIcons.More,
            children = choices.mapIndexed { i, name ->
                SelectionAction(id = "option:" + o.name + ":" + i, label = name, icon = FiletIcons.More, checked = i == at, plain = true, swatch = colours?.get(i), run = { keep(prefs, o, i) })
            },
            run = {},
        )
        PanelChoiceEntry(row, value = o.now(s), close = close, say = say)
    }
}

/** The colour of each choice, for the papers of a book. */
@Composable
private fun swatches(o: ViewerOption) = if (o == ViewerOption.BOOK_PAPER || o == ViewerOption.PAGE_PAPER) BookLook.Paper.entries.map { it.colours().ground } else null
