package dev.niccc2007.filet.readers.slides

import dev.niccc2007.filet.handlers.SaveEditor
import dev.niccc2007.filet.handlers.SaveWayRow
import dev.niccc2007.filet.readers.marks.AfterSave
import dev.niccc2007.filet.readers.marks.AgainOn
import dev.niccc2007.filet.readers.marks.MarkHome
import dev.niccc2007.filet.readers.marks.MarkSave
import dev.niccc2007.filet.readers.marks.SendMarks
import dev.niccc2007.filet.readers.marks.marksTab
import dev.niccc2007.filet.readers.marks.pagePaper
import dev.niccc2007.filet.readers.marks.rememberMarks
import dev.niccc2007.filet.readers.marks.takenOff
import dev.niccc2007.filet.settings.ViewerOption
import dev.niccc2007.filet.settings.ViewerOptionEntries
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.docs.OfficeEditScreen
import dev.niccc2007.filet.docs.PlainDocumentScreen
import dev.niccc2007.filet.docs.ReadingSpot
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.docs.SaveSpotOnLeave
import dev.niccc2007.filet.docs.SpotCard
import dev.niccc2007.filet.docs.SpotKind
import dev.niccc2007.filet.docs.rememberSavedSpot
import dev.niccc2007.filet.handlers.ImmersiveViewer
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.readers.ContentsDialog
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.ContentsRow
import dev.niccc2007.filet.readers.GoToDialog
import dev.niccc2007.filet.readers.ReaderNotes
import dev.niccc2007.filet.readers.Unshown
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.readers.find.FindBar
import dev.niccc2007.filet.readers.find.rememberDocFind
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.readers.page.ReaderView
import dev.niccc2007.filet.readers.pick.PickLayer
import dev.niccc2007.filet.readers.page.rememberReader
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.FiletColors
import dev.niccc2007.filet.vfs.VNode

/**
 * A presentation, one slide at a time: dragged to the next, pinched larger, with its notes and a
 * strip of every slide under it. Sideways the slide has the whole screen, and a tap in the middle
 * brings the bars.
 */
@Composable
fun SlidesScreen(vm: BrowserViewModel, node: VNode) {
    var editing by remember(node.path) { mutableStateOf(false) }
    var generation by remember(node.path) { mutableStateOf(0) }
    var at by remember(node.path) { mutableStateOf(0) }
    if (editing) {
        OfficeEditScreen(vm, node, presentation = true, startAt = at) { editing = false; generation++ }
        return
    }
    // start over after an edit. it's easier
    key(node.path, generation) {
        val state = rememberReader(node, changed = generation > 0)
        if (Unshown.of(state.failed, plain = DocEngines.Draw.SLIDES.plainly) == Unshown.PLAIN) {
            PlainDocumentScreen(vm, node, note = "The slides could not be drawn, so this is the plain view.")
        } else {
            Deck(vm, node, state, first = at, offer = generation == 0, onAt = { at = it }) { editing = true }
        }
    }
}

/** What the slide page wears round the slide. */
internal fun slideColours(colors: FiletColors, ground: Color): DocStart.Slides.Colours =
    DocStart.Slides.Colours(ground, well = colors.sunken, ink = colors.fg2, quiet = colors.fg3, accent = colors.accent)

@Composable
private fun Deck(vm: BrowserViewModel, node: VNode, state: ReaderState, first: Int, offer: Boolean, onAt: (Int) -> Unit, onEdit: () -> Unit) {
    val colors = Filet.colors
    val context = LocalContext.current
    val screen = LocalConfiguration.current
    val still = reduceMotion()
    val ground = MaterialTheme.colorScheme.background
    val find = rememberDocFind(state)
    val prefs = remember { dev.niccc2007.filet.FiletApp.graphOf(context).prefs }
    val pad = rememberMarks(vm, node, MarkHome.SLIDES)
    val paper = pagePaper(prefs)
    SendMarks(state, pad, paper?.dark == true)
    AfterSave(state, pad)
    AgainOn(state, paper to takenOff(state, pad))
    var bars by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf(false) }
    var going by remember { mutableStateOf(false) }
    // A phone fills the screen by being sideways. A tablet is wide already, so there it is the button alone.
    val tablet = screen.smallestScreenWidthDp >= 600
    val sideways = screen.screenWidthDp > screen.screenHeightDp
    var asked by remember { mutableStateOf(false) }
    val full = if (tablet) asked else sideways
    val activity = context as? Activity
    DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    // one slide at a time. like god intended
    fun fill(on: Boolean) {
        asked = on
        bars = false
        if (!tablet) activity?.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
    }
    ImmersiveViewer(active = full && !bars)
    LaunchedEffect(full, state.shown) { if (state.shown) { state.ask(DocOrder.Full(full)); state.ask(DocOrder.Over(full && bars)) } }
    LaunchedEffect(bars) { if (state.shown) state.ask(DocOrder.Over(full && bars)) }

    val slide = state.place?.item ?: first
    SideEffect {
        onAt(slide)
        state.onTap = { _, _ -> if (pad.open != null) pad.open = null else if (full) bars = !bars }
        state.onAsk = { going = true }
    }
    val saved = rememberSavedSpot(node.path.toString(), SpotKind.PAGE, offer)
    val now by rememberUpdatedState(state.place to state.pages)
    SaveSpotOnLeave(node.path) {
        val (place, pages) = now
        if (place == null) return@SaveSpotOnLeave
        val path = node.path.toString()
        ReadingSpots.of(context).left(path, SpotKind.PAGE, top = place.top, end = place.end) {
            ReadingSpot(path, SpotKind.PAGE, item = place.item, label = "slide ${place.item + 1} of $pages", stamp = node.mtime)
        }
    }

    val top: @Composable () -> Unit = {
        ViewerBar(title = node.name, subtitle = node.path.parent?.path.orEmpty(), onClose = { vm.closeHandler() }) {
            MarkSave(vm, pad)
            if (vm.canWriteHere(node.path.parent)) ViewerAction(FiletIcons.Rename, "Edit text", enabled = state.shown, onClick = onEdit)
            ViewerAction(DocIcons.Contents, "Contents", enabled = state.shown) { contents = true }
            ViewerAction(FiletIcons.Expand, if (full) "Leave full screen" else "Full screen", active = full) { fill(!full) }
            ViewerMore(vm, node, ViewerKind.DOCUMENT, viewHeading = "Slides", view = { close ->
                PanelRow("Search", colors.accent, on = null, icon = FiletIcons.Search) { close(); if (!find.open) find.toggle() }
                ViewerOptionEntries(prefs, ViewerOption.PAGES, close, vm::toast)
                SaveWayRow(vm, SaveEditor.MARKS, close)
            })
        }
        FindBar(find, state)
    }

    // The page keeps its place in the tree however the bars stand, or it would start again with every turn of the phone.
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (!full) top()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                ReaderView(state, DocEngines.Draw.SLIDES, ground, Modifier.fillMaxSize()) {
                    DocStart.Slides(state.password, state.place?.item ?: first, bare = false, still = still, slideColours(colors, ground), notes = "SPEAKER NOTES", each = "Slide", paper = paper)
                }
                PickLayer(vm, state, marks = pad)
                ReaderNotes(vm, node, state, plain = DocEngines.Draw.SLIDES.plainly)
            }
        }
        if (full && bars) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { top() }
        SpotCard(saved.takeIf { state.shown }, Modifier.align(Alignment.TopEnd).padding(top = if (full && !bars) 0.dp else 58.dp)) { state.ask(DocOrder.To(it.item)) }
    }

    if (contents) {
        ContentsDialog(
            sub = if (state.pages == 1) "1 slide" else "${state.pages} slides",
            rows = List(state.pages) { ContentsRow(state.contents.getOrNull(it)?.title.orEmpty().ifBlank { "Slide ${it + 1}" }, 0, "${it + 1}") },
            here = slide,
            onPick = { state.ask(DocOrder.To(it)) },
            onDismiss = { contents = false },
            more = listOf(marksTab(vm, pad, { contents = false }, where = { "Slide ${it.item + 1}" }) { state.ask(DocOrder.See(it.id)) }),
        )
    }
    if (going) GoToDialog("slide", state.pages, onGo = { going = false; state.ask(DocOrder.To(it)) }, onDismiss = { going = false })
}
