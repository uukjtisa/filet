package dev.niccc2007.filet.readers.marks

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.luminance
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.readers.ContentsTab
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.readers.book.BookLook
import dev.niccc2007.filet.readers.book.colours
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocPaper
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.page.ReaderState

/** The paper chosen for the pages of documents, or null for white, which is the file as it is. */
@Composable
internal fun pagePaper(prefs: Prefs): DocPaper? {
    val kept by prefs.pagePaper.collectAsState()
    if (kept == BookLook.Paper.WHITE) return null
    val c = kept.colours()
    return remember(c) { DocPaper(c.ground, c.ink, dark = c.ground.luminance() < 0.3f) }
}

/**
 * What turns a page drawn as a picture into one on [paper]: white becomes the paper and black the ink. On
 * dark paper a colour is turned light for dark with the hue it had. Pure.
 */
internal fun paperFilter(paper: DocPaper): ColorFilter {
    val p = listOf(paper.ground.red, paper.ground.green, paper.ground.blue)
    val k = listOf(paper.ink.red, paper.ink.green, paper.ink.blue)
    val m = ColorMatrix()
    for (i in 0..2) {
        val span = p[i] - k[i]
        if (!paper.dark) {
            for (j in 0..2) m[i, j] = if (i == j) span else 0f
            m[i, 4] = k[i] * 255f
        } else {
            // A colour less twice its own light, plus one: white goes to none and black to all, and what
            // sets one channel off from the others stays.
            val light = floatArrayOf(0.299f, 0.587f, 0.114f)
            for (j in 0..2) m[i, j] = -span * ((if (i == j) 1f else 0f) - 2f * light[j])
            m[i, 4] = k[i] * 255f
        }
    }
    return ColorFilter.colorMatrix(m)
}

/** Tells the page its highlights whenever they, or the paper under them, change. */
@Composable
internal fun SendMarks(state: ReaderState, pad: MarkPad, dark: Boolean) {
    val shown = pad.shown
    LaunchedEffect(state.shown, state.attempt, pad.ready, shown, pad.drawnHere, dark) {
        if (state.shown && pad.ready) state.ask(DocOrder.Marks(shown.map { MarkInk.ink(it, dark, inFile = pad.isDrawn(it)) }))
    }
}

/** Whatever makes the page start again after a Save, it starts from the file as saved, which has the highlights in it. */
@Composable
internal fun AfterSave(state: ReaderState, pad: MarkPad) {
    val saved = pad.saved
    androidx.compose.runtime.SideEffect { if (saved != null && state.bytes.instead !== saved && pad.book.gone.isEmpty()) state.bytes.instead = saved }
    var was by remember(state) { mutableStateOf(state.attempt) }
    LaunchedEffect(state.attempt) { if (was != state.attempt) { was = state.attempt; pad.drawnHere = emptyList() } }
}

/** Starts the document again when [on] changes, at the place it was read to. */
@Composable
internal fun AgainOn(state: ReaderState, on: Any?) {
    var was by remember(state) { mutableStateOf(on) }
    var back by remember(state) { mutableStateOf<DocReport.Place?>(null) }
    LaunchedEffect(on) {
        if (was == on) return@LaunchedEffect
        was = on
        back = state.place
        state.retry()
    }
    LaunchedEffect(state.shown, back) {
        val to = back ?: return@LaunchedEffect
        if (!state.shown) return@LaunchedEffect
        back = null
        if (!to.top) state.ask(DocOrder.To(to.item, to.within))
    }
}

/** The highlights as a list in the Contents sheet. */
internal fun marksTab(vm: BrowserViewModel, pad: MarkPad, onDismiss: () -> Unit, where: (Mark) -> String, onPick: (Mark) -> Unit): ContentsTab = ContentsTab(
    "Highlights", if (pad.shown.size == 1) "1 highlight" else "${pad.shown.size} highlights",
    foot = { MarkFoot(vm, pad, onDismiss) },
) { MarkRows(pad, where) { onDismiss(); onPick(it) } }

/** The bookmarked pages as a list in the Contents sheet. */
internal fun pagesTab(pad: MarkPad, onDismiss: () -> Unit, name: (PageMark) -> String, onPick: (PageMark) -> Unit): ContentsTab = ContentsTab(
    "Bookmarks", if (pad.book.pages.size == 1) "1 page" else "${pad.book.pages.size} pages",
) { PageRows(pad.book.pages, name) { onDismiss(); onPick(it) } }

/**
 * Has the document drawn without the highlights taken off it here, before they are saved: the engine draws
 * the file's own itself. The answer changes when it has to be drawn again.
 */
@Composable
internal fun takenOff(state: ReaderState, pad: MarkPad): Int {
    var turn by remember(state) { mutableStateOf(0) }
    val gone = pad.book.gone
    LaunchedEffect(state, pad.ready, gone) {
        if (!pad.ready || gone.isEmpty() && state.bytes.instead == null) return@LaunchedEffect
        // Saved, the file says the same as what is on the screen.
        if (gone.isEmpty()) return@LaunchedEffect
        val next = pad.without() ?: return@LaunchedEffect
        state.bytes.instead = next
        pad.drawnHere = emptyList()
        turn++
    }
    return turn
}

/** Draws [content] on the paper chosen for documents. On white, which is the file as it is, it keeps Filet's own colours. */
@Composable
internal fun OnPaper(paper: DocPaper?, content: @Composable () -> Unit) {
    if (paper == null) return content()
    val was = androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.material3.MaterialTheme(colorScheme = was.copy(background = paper.ground, onBackground = paper.ink, onSurface = paper.ink), typography = androidx.compose.material3.MaterialTheme.typography) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(paper.ground)) { content() }
    }
}
