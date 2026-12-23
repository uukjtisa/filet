package dev.niccc2007.filet.readers.sheet

import dev.niccc2007.filet.FiletApp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.Cell
import dev.niccc2007.filet.docs.CellDetail
import dev.niccc2007.filet.docs.CellKind
import dev.niccc2007.filet.docs.CellRef
import dev.niccc2007.filet.docs.LinkSheet
import dev.niccc2007.filet.docs.ReadingSpot
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.docs.SaveSpotOnLeave
import dev.niccc2007.filet.docs.SheetInfo
import dev.niccc2007.filet.docs.SheetScreen
import dev.niccc2007.filet.docs.SheetTabs
import dev.niccc2007.filet.docs.SpotCard
import dev.niccc2007.filet.docs.SpotKind
import dev.niccc2007.filet.docs.rememberSavedSpot
import dev.niccc2007.filet.handlers.HandlerId
import dev.niccc2007.filet.handlers.TextEditorScreen
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.ReaderNotes
import dev.niccc2007.filet.readers.Unshown
import dev.niccc2007.filet.readers.find.FindBar
import dev.niccc2007.filet.readers.find.rememberDocFind
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.readers.page.ReaderView
import dev.niccc2007.filet.readers.pick.PickLayer
import dev.niccc2007.filet.readers.page.rememberReader
import dev.niccc2007.filet.settings.ViewerOption
import dev.niccc2007.filet.settings.ViewerOptionEntries
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.FiletSlider
import dev.niccc2007.filet.ui.dialogs.PanelHeading
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.Papers
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A workbook, or a text table (.csv, .tsv), filling the screen: its columns and rows take the room
 * there is, and never less than their words and numbers need. One finger moves it any way, two make
 * it larger, and the sizes are on a panel of their own.
 *
 * A workbook lies on white, as its colours were chosen for. A text table has none, so it wears Filet's.
 */
@Composable
fun SheetPageScreen(vm: BrowserViewModel, node: VNode) {
    val table = node.extension.lowercase() in setOf("csv", "tsv")
    val state = rememberReader(node)
    when {
        Unshown.of(state.failed, plain = DocEngines.Draw.SHEET.plainly) != Unshown.PLAIN -> Pages(vm, node, state, table)
        table -> TextEditorScreen(vm, node)
        else -> SheetScreen(vm, node, note = "The sheet could not be drawn, so this is the plain view.")
    }
}

@Composable
private fun Pages(vm: BrowserViewModel, node: VNode, state: ReaderState, table: Boolean) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val screen = LocalConfiguration.current
    val sideways = screen.screenWidthDp > screen.screenHeightDp
    val still = reduceMotion()
    val find = rememberDocFind(state)
    var sizes by remember(state) { mutableStateOf(false) }
    var of by remember(state) { mutableStateOf(SheetFit.Of.SIZE) }
    val prefs = remember { FiletApp.graphOf(context).prefs }
    val whole = remember(state) { prefs.sheetOpens.value == SheetOpens.WHOLE }

    // A long workbook's first rows are cut out of it here, while the engine starts.
    val cut = !table && node.size in CUT_FROM..CUT_TO && node.path.scheme == LocalProvider.SCHEME
    var first by remember(state) { mutableStateOf<ByteArray?>(null) }
    var looked by remember(state) { mutableStateOf(!cut) }
    LaunchedEffect(state) {
        if (!cut) return@LaunchedEffect
        DocEngines.expect(context, DocEngines.Draw.SHEET, soon = true)
        // get a few rows up before they get bored
        first = withContext(Dispatchers.IO) { runCatching { vm.openRead(node).use { SheetCut.of(it) } }.getOrNull() }
        state.clock?.at("first rows cut", first?.size ?: 0)
        looked = true
    }

    val place = state.place
    val fit = SheetFit.read(place?.mark)
    // Zooming on the sheet brings the panel, showing the size it is changing.
    SideEffect { state.onAsk = { if (!sizes) { of = SheetFit.Of.SIZE; sizes = true } } }
    LaunchedEffect(sizes, state.shown) { if (state.shown) state.ask(DocOrder.Under(if (sizes) 132 else 0)) }

    val saved = rememberSavedSpot(node.path.toString(), SpotKind.ROW)
    val opening = remember(state) { intArrayOf(-1) }
    if (place != null && opening[0] < 0) opening[0] = place.part
    val now by rememberUpdatedState(place to state.contents)
    SaveSpotOnLeave(node.path) {
        val (at, tabs) = now
        if (at == null) return@SaveSpotOnLeave
        val path = node.path.toString()
        ReadingSpots.of(context).left(path, SpotKind.ROW, top = at.part == opening[0] && at.top, end = false) {
            val name = tabs.firstOrNull { it.mark == "${at.part}" }?.title.orEmpty()
            val cell = CellRef.name(at.column) + (at.item + 1)
            ReadingSpot(path, SpotKind.ROW, item = at.item, part = at.part, column = at.column, label = if (name.isEmpty()) cell else "$name · $cell", anchor = at.mark, stamp = node.mtime)
        }
    }

    val tabs: (@Composable () -> Unit)? = if (state.contents.size > 1) {
        { SheetTabs(state.contents.map { SheetInfo(it.title) }, state.contents.indexOfFirst { it.mark == "${place?.part}" }) { i -> state.cell = null; state.contents[i].mark.toIntOrNull()?.let { state.ask(DocOrder.Tab(it)) } } }
    } else null

    Column(Modifier.fillMaxSize()) {
        ViewerBar(title = node.name, subtitle = node.path.parent?.path.orEmpty(), onClose = { vm.closeHandler() }) {
            if (sideways && tabs != null) Box(Modifier.widthIn(max = 320.dp)) { tabs() }
            ViewerAction(FiletIcons.Stretch, "Size and fit", enabled = state.shown, active = sizes) { sizes = !sizes }
            if (table) ViewerAction(FiletIcons.Rename, "Edit") { vm.openWith(node, HandlerId.TEXT, remember = false) }
            ViewerMore(vm, node, ViewerKind.SHEET, viewHeading = "Sheet", view = { close ->
                PanelRow("Search", colors.accent, on = null, icon = FiletIcons.Search) { close(); if (!find.open) find.toggle() }
                PanelRule()
                PanelHeading("For every sheet", first = false)
                ViewerOptionEntries(prefs, ViewerOption.SHEET, close, vm::toast)
            })
        }
        if (!sideways && tabs != null) tabs()
        FindBar(find, state)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (looked) ReaderView(state, DocEngines.Draw.SHEET, if (table) scheme.background else Papers.Sheet.ground, Modifier.fillMaxSize()) {
                    val look = if (table) {
                        DocStart.Sheet.Colours(scheme.background, colors.sunken, colors.high, colors.fg3, colors.sel, colors.accent, ink = scheme.onSurface, raised = colors.raised)
                    } else {
                        val p = Papers.Sheet
                        DocStart.Sheet.Colours(p.ground, p.head, p.line, p.letters, p.chosen, p.accent)
                    }
                    // Started again after the phone took its memory back: where it was.
                    val at = state.place
                    DocStart.Sheet(state.password, table, still, look, at, first = first.takeIf { at == null || at.item < SheetCut.ROWS / 3 }, whole = whole)
                }
                PickLayer(vm, state)
                ReaderNotes(vm, node, state, plain = DocEngines.Draw.SHEET.plainly)
                if (state.shown && state.working) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp).size(18.dp), color = if (table) colors.accent else Papers.Sheet.accent, strokeWidth = 2.dp)
                if (sizes && state.shown && fit != null) {
                    Sizes(fit, of, onOf = { of = it }, onClose = { sizes = false }, state = state, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).then(if (sideways) Modifier.width(330.dp) else Modifier.fillMaxWidth()))
                }
                SpotCard(saved.takeIf { state.shown }, Modifier.align(Alignment.TopEnd)) { s -> state.ask(DocOrder.Visit(s.part, s.item, s.column, s.anchor)) }
            }
            if (sideways) state.cell?.let { Box(Modifier.width(240.dp).fillMaxHeight().background(colors.raised)) { Tapped(it) { close(state) } } }
        }
        if (!sideways) state.cell?.let { Tapped(it) { close(state) } }
    }
    state.link?.let { url -> LinkSheet(url, onDismiss = { state.link = null }, say = { vm.toast(it) }) }
}

/** Below this a workbook opens at once; above, cutting it would take as long as it saves. Bytes, as it is packed. */
private const val CUT_FROM = 200_000L
private const val CUT_TO = 60_000_000L

private fun close(state: ReaderState) {
    state.cell = null
    state.ask(DocOrder.Clear)
}

@Composable
private fun Tapped(cell: DocReport.Cell, onClose: () -> Unit) {
    val kind = when (cell.kind) { "number" -> CellKind.NUMBER; "date" -> CellKind.DATE; "bool" -> CellKind.BOOL; "error" -> CellKind.ERROR; else -> CellKind.TEXT }
    CellDetail(
        CellRef.name(cell.column) + (cell.row + 1),
        if (cell.kind == "empty") null else Cell(cell.column, cell.text, kind, raw = cell.stored.ifEmpty { null }, formula = cell.formula.removePrefix("=").ifEmpty { null }),
        onClose,
    )
}

/** Size, columns and rows, one slider at a time, and the two ways a sheet can lie: filling the screen, or as Excel has it. */
@Composable
private fun Sizes(fit: SheetFit, of: SheetFit.Of, onOf: (SheetFit.Of) -> Unit, onClose: () -> Unit, state: ReaderState, modifier: Modifier) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(14.dp)
    // The slider under the finger; the sheet's own report otherwise.
    var held by remember(of) { mutableStateOf<Float?>(null) }
    var sent by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(fit) { if (held != null && abs(fit.value(of) - sent) < 0.02f) held = null }
    val at = held ?: fit.value(of)
    val off = fit.excel && of != SheetFit.Of.SIZE
    Column(
        modifier
            .shadow(8.dp, shape)
            .clip(shape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, shape)
            // What the panel covers isn't tapped through it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DlgSegments(SheetFit.Of.entries.map { it.label }, of.ordinal, Modifier.weight(1f)) { onOf(SheetFit.Of.entries[it]) }
            Spacer(Modifier.width(8.dp))
            Icon(FiletIcons.Close, "Close", tint = colors.fg3, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(7.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                FiletSlider(
                    value = if (off) 0f else at,
                    range = if (of == SheetFit.Of.SIZE) SheetFit.SIZES else SheetFit.SHARES,
                    state = fit.words(of, at),
                    onChange = {
                        if (!off) {
                            held = it
                            // The words follow the finger. Columns and rows are laid out again once it lifts:
                            // a long sheet needs about half a second for each change.
                            if (of == SheetFit.Of.SIZE) { sent = it; state.ask(DocOrder.Size(it, done = false)) }
                        }
                    },
                    onDone = {
                        val v = held ?: return@FiletSlider
                        sent = if (of == SheetFit.Of.SIZE) v else SheetFit.settled(v)
                        when (of) {
                            SheetFit.Of.SIZE -> state.ask(DocOrder.Size(v, done = true))
                            SheetFit.Of.COLUMNS -> state.ask(DocOrder.Columns(sent))
                            SheetFit.Of.ROWS -> state.ask(DocOrder.Rows(sent))
                        }
                        held = sent
                    },
                )
            }
            Text(fit.words(of, at), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.accent, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(62.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (excel in listOf(false, true)) {
                val on = fit.excel == excel
                Text(
                    if (excel) "As in Excel" else "Fill the screen",
                    fontSize = 11.5.sp,
                    color = if (on) colors.accent else colors.fg2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (on) colors.sel else colors.high)
                        .border(1.dp, if (on) colors.accent else MaterialTheme.colorScheme.outline, RoundedCornerShape(7.dp))
                        .clickable { held = null; state.ask(DocOrder.AsExcel(excel)) }
                        .padding(5.dp),
                )
            }
        }
    }
}
