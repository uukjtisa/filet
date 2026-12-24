package dev.niccc2007.filet.readers.word

import androidx.compose.runtime.CompositionLocalProvider
import dev.niccc2007.filet.docs.LocalTextPlaces
import dev.niccc2007.filet.docs.TextPlaces
import dev.niccc2007.filet.handlers.SaveEditor
import dev.niccc2007.filet.handlers.SaveWayRow
import androidx.compose.runtime.produceState
import androidx.compose.runtime.SideEffect
import dev.niccc2007.filet.readers.marks.AfterSave
import dev.niccc2007.filet.readers.marks.DocMarks
import dev.niccc2007.filet.readers.marks.MarkedText
import dev.niccc2007.filet.readers.marks.OnPaper
import androidx.compose.ui.graphics.luminance
import dev.niccc2007.filet.readers.marks.AgainOn
import dev.niccc2007.filet.readers.marks.MarkHome
import dev.niccc2007.filet.readers.marks.MarkSave
import dev.niccc2007.filet.readers.marks.SendMarks
import dev.niccc2007.filet.readers.marks.marksTab
import dev.niccc2007.filet.readers.marks.pagePaper
import dev.niccc2007.filet.readers.marks.rememberMarks
import dev.niccc2007.filet.readers.marks.takenOff
import dev.niccc2007.filet.FiletApp
import android.app.ActivityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.Block
import dev.niccc2007.filet.docs.Doc
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.docs.DocPageActions
import dev.niccc2007.filet.docs.DocPlace
import dev.niccc2007.filet.docs.DocReader
import dev.niccc2007.filet.docs.LinkSheet
import dev.niccc2007.filet.docs.OfficeEditScreen
import dev.niccc2007.filet.docs.OfficeReader
import dev.niccc2007.filet.docs.ReadingSpot
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.docs.SaveSpotOnLeave
import dev.niccc2007.filet.docs.SpotCard
import dev.niccc2007.filet.docs.SpotKind
import dev.niccc2007.filet.docs.rememberDocPageState
import dev.niccc2007.filet.docs.rememberSavedSpot
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.readers.ContentsDialog
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.ContentsRow
import dev.niccc2007.filet.readers.FellBack
import dev.niccc2007.filet.readers.GoToDialog
import dev.niccc2007.filet.readers.PagePill
import dev.niccc2007.filet.readers.ReaderNotes
import dev.niccc2007.filet.readers.Unreadable
import dev.niccc2007.filet.readers.Unshown
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.readers.find.FindBar
import dev.niccc2007.filet.readers.find.rememberDocFind
import dev.niccc2007.filet.readers.pick.PickLayer
import dev.niccc2007.filet.readers.page.ReaderView
import dev.niccc2007.filet.readers.page.rememberReader
import dev.niccc2007.filet.readers.word.WordSwap.View
import dev.niccc2007.filet.settings.ViewerOption
import dev.niccc2007.filet.settings.ViewerOptionEntries
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.SegMark
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A Word document: its pages as Word lays them out, and its text flowing to the screen, on one switch.
 *
 * The text is there in a moment and the pages take seconds, so the text covers the wait: see
 * [WordSwap] for when it does and when it gives way. The two share one place, so a switch between
 * them stays at the same part of the document.
 */
@Composable
fun WordScreen(vm: BrowserViewModel, node: VNode) {
    var editing by remember(node.path) { mutableStateOf(false) }
    // Bumped when the text editor closes, so both views show what was saved.
    var generation by remember(node.path) { mutableStateOf(0) }
    if (editing) {
        OfficeEditScreen(vm, node, presentation = false) { editing = false; generation++ }
    } else {
        androidx.compose.runtime.key(node.path, generation) { WordViews(vm, node, changed = generation > 0) { editing = true } }
    }
}

/** What reading the file told, before the engine is asked for anything. */
private class Opened(val look: WordCut.Look?, val heavy: Boolean)

@Composable
private fun WordViews(vm: BrowserViewModel, node: VNode, changed: Boolean, onEdit: () -> Unit) {
    val colors = Filet.colors
    val context = LocalContext.current
    val state = rememberReader(node, changed)
    val find = rememberDocFind(state)
    val text = rememberDocPageState(node.path)
    var doc by remember { mutableStateOf<Doc?>(null) }
    var noText by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Opened?>(null) }
    var view by remember { mutableStateOf(View.WAIT) }
    var picked by remember { mutableStateOf(false) }
    var waited by remember { mutableStateOf(false) }
    // A long file's pages are laid out only when asked for.
    var asked by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf(false) }
    var going by remember { mutableStateOf(false) }

    // Opened for its text alone, the engine isn't started and the file isn't looked into until the pages are asked for.
    val prefs = remember { FiletApp.graphOf(context).prefs }
    val pad = rememberMarks(vm, node, MarkHome.WORD)
    val paper = pagePaper(prefs)
    SendMarks(state, pad, paper?.dark == true)
    AfterSave(state, pad)
    AgainOn(state, paper to takenOff(state, pad))
    LaunchedEffect(Unit) { state.onTap = { _, _ -> pad.open = null } }
    val touched = remember { FloatArray(4) }
    val places = remember { TextPlaces() }
    val found by produceState<DocMarks?>(null, doc) { value = doc?.let { withContext(Dispatchers.Default) { DocMarks(it) } } }
    SideEffect {
        pad.placeOf = found?.let { it::at }
        text.tabs = { close -> listOf(marksTab(vm, pad, close, where = ::pageOf) { m -> found?.blockOf(m)?.let { text.jump(it) } }) }
    }
    val textFirst = remember { prefs.wordOpens.value == WordOpens.READING }
    val pagesToo = !textFirst || asked || noText

    // The engine starts while the file is still being looked into.
    LaunchedEffect(pagesToo) { if (pagesToo) DocEngines.expect(context, DocEngines.Draw.WORD, soon = true) }
    // show something. anything. just not white
    LaunchedEffect(Unit) { delay(WordSwap.WAIT_MS); waited = true }
    LaunchedEffect(pagesToo) {
        if (!pagesToo || opened != null) return@LaunchedEffect
        val read = withContext(Dispatchers.IO) {
            runCatching {
                val look = if (node.size > MOST_LOOKED_AT) null else WordCut.look(vm.openRead(node).use { it.readBytes() })
                val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it) }
                // Too large to look into is long by any measure.
                val heavy = node.size > MOST_LOOKED_AT || look != null && WordSwap.heavy(look.pages, memory.totalMem shr 20, memory.availMem shr 20)
                Opened(look, heavy)
            }.getOrDefault(Opened(null, heavy = false))
        }
        opened = read
    }
    LaunchedEffect(Unit) {
        // the text comes first because the pages are slow
        runCatching { withContext(Dispatchers.IO) { OfficeReader.read({ vm.openRead(node) }, presentation = false) } }
            .onSuccess { doc = it; state.clock?.at("text read") }
            .onFailure { noText = true }
    }

    val plain = Unshown.of(state.failed, plain = DocEngines.Draw.WORD.plainly)
    val failed = plain == Unshown.PLAIN
    // With no text to show instead, the pages are laid out whatever they cost.
    val held = (opened?.heavy == true || textFirst) && !asked && !noText
    val pagesUp = state.shown && !failed && !held
    LaunchedEffect(pagesUp, waited, failed, held, noText) {
        val next = WordSwap.next(view, ready = pagesUp, waited = (waited || held) && !noText, picked = picked, moved = text.moved, failed = failed)
        if (next != view) view = next
    }

    // Every page is progress. With none for this long nothing more is coming, and a wait has to end.
    val owner = LocalLifecycleOwner.current
    val laying = opened != null && !held && !failed && plain == null && !state.counted
    LaunchedEffect(laying, state.pages, state.shown) {
        if (!laying) return@LaunchedEffect
        // Counted only while Filet is on screen: behind another app the page is slowed down or let go of.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // 60 pages and it still opens. be grateful
            delay(WordSwap.QUIET_MS)
            state.giveUp()
        }
    }

    // One place for the two views, as a share of the letters.
    val letters = remember(doc) { doc?.blocks?.map(::letters).orEmpty() }
    // Held until the view they are for can take them: it may not have been on screen yet.
    var toShare by remember { mutableStateOf<Float?>(null) }
    var toBlock by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(toShare, state.shown, view) {
        val to = toShare ?: return@LaunchedEffect
        if (view != View.PAGES || !state.shown) return@LaunchedEffect
        state.ask(DocOrder.ToShare(to.toDouble()))
        toShare = null
    }
    LaunchedEffect(toBlock, doc, view) {
        val to = toBlock ?: return@LaunchedEffect
        if (view != View.TEXT || doc == null) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        text.jump(to)
        toBlock = null
    }
    fun show(to: View) {
        picked = true
        if (to == View.PAGES) {
            if (held) asked = true
            if (failed) state.retry()
            if (view == View.TEXT && letters.isNotEmpty() && text.moved) toShare = WordSwap.shareAt(letters, text.topBlock)
        } else if (view == View.PAGES && letters.isNotEmpty()) {
            state.place?.let { if (!it.top) toBlock = WordSwap.blockAt(letters, it.whole) }
            find.close()
        }
        view = to
    }

    // Where each heading is in the pages, once they are all there.
    val outline = text.outline.ifEmpty { doc?.let { d -> d.outline.ifEmpty { d.blocks.withIndex().mapNotNull { (i, b) -> (b as? Block.Para)?.takeIf { it.level in 1..6 }?.let { dev.niccc2007.filet.docs.Heading(it.level, it.text.trim(), i, "") } } } }.orEmpty() }
    LaunchedEffect(state.counted, outline, pagesUp) {
        if (pagesUp && state.counted && outline.isNotEmpty()) state.ask(DocOrder.Headings(outline.take(2_000).map { it.text.take(160) }))
    }

    // The place kept: the newer of the two views' own, since a file is left in one of them.
    val pageSpot = rememberSavedSpot(node.path.toString(), SpotKind.PAGE)
    val textSpot = rememberSavedSpot(node.path.toString(), SpotKind.DOC)
    val now by rememberUpdatedState(Triple(view, state.place, state.pages))
    SaveSpotOnLeave(node.path) {
        val (at, place, pages) = now
        val path = node.path.toString()
        val spots = ReadingSpots.of(context)
        if (at == View.PAGES && place != null) {
            spots.left(path, SpotKind.PAGE, top = place.top, end = place.end) {
                ReadingSpot(path, SpotKind.PAGE, item = place.item, within = place.within, label = "page ${place.item + 1} of $pages", stamp = node.mtime)
            }
            if (!place.top) spots.forget(path, SpotKind.DOC)
        } else if (at == View.TEXT && text.moved) {
            spots.forget(path, SpotKind.PAGE)
        }
    }

    Column(Modifier.fillMaxSize()) {
        ViewerBar(title = node.name, subtitle = node.path.parent?.path.orEmpty(), onClose = { vm.closeHandler() }) {
            MarkSave(vm, pad)
            if (vm.canWriteHere(node.path.parent)) ViewerAction(FiletIcons.Rename, "Edit text", enabled = doc != null, onClick = onEdit)
            if (view == View.PAGES) {
                ViewerAction(DocIcons.Contents, "Contents") { contents = true }
                ViewerAction(FiletIcons.Search, "Search", active = find.open, enabled = state.shown) { find.toggle() }
            } else if (doc != null) {
                DocPageActions(text)
            }
            ViewerMore(vm, node, ViewerKind.DOCUMENT, viewHeading = "For every Word file", view = { close -> ViewerOptionEntries(prefs, ViewerOption.WORD, close, vm::toast); SaveWayRow(vm, SaveEditor.MARKS, close) })
        }
        if (view != View.WAIT) {
            val coming = !failed && !held && (!state.shown || !state.counted)
            DlgSegments(
                listOf("Pages", "Reading"),
                if (view == View.PAGES) 0 else 1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                marks = listOf(if (coming && view == View.TEXT) SegMark.RUNNING else null, null),
            ) { pad.open = null; show(if (it == 0) View.PAGES else View.TEXT) }
        }
        if (view == View.PAGES) FindBar(find, state)
        if (failed && view == View.TEXT && !noText) FellBack("The pages could not be drawn, so this is the text.")
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val ready = opened
            if (ready != null && !held && !failed) {
                // Laid out at its real size under the text, so it is right the moment it is shown.
                ReaderView(state, DocEngines.Draw.WORD, colors.sunken, Modifier.fillMaxSize()) {
                    DocStart.Word(state.password, colors.sunken, maths = ready.look?.maths ?: true, first = ready.look?.first.takeIf { state.bytes.instead == null }, paper = paper)
                }
            }
            val current = doc
            when {
                plain == Unshown.ASK || plain == Unshown.PROTECTED -> ReaderNotes(vm, node, state, plain = DocEngines.Draw.WORD.plainly)
                failed && noText -> Unreadable(vm, node)
                view == View.TEXT -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    if (current != null) {
                        val place = remember(node.path) { DocPlace(file = node.path, open = { vm.followLink(it) }, say = { vm.toast(it) }, stamp = node.mtime) }
                        val ground = MaterialTheme.colorScheme.background
                        val dark = paper?.dark ?: (ground.luminance() < 0.3f)
                        val shown = pad.shown
                        val drawn = remember(current, found, shown, dark) { found?.with(shown, dark) ?: current }
                        MarkedText(vm, pad, onMark = { words, at, inside -> found?.marking(words, text.topBlock, shown, at) { block, own, nth, from, until -> places.box(block, own, nth, from, until, inside) } }, Modifier.fillMaxSize(), touched, onSelect = { picked = true }) {
                            CompositionLocalProvider(LocalTextPlaces provides places) { OnPaper(paper) {
                                DocReader(drawn, key = node.path, place = place, page = text, onMark = { id -> pad.open = id to touched.copyOf() })
                            } }
                        }
                    } else if (noText) {
                        Text("The text could not be read. The pages can.", fontSize = 12.sp, color = colors.fg3, modifier = Modifier.align(Alignment.Center).padding(28.dp))
                    } else {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.align(Alignment.Center))
                    }
                }
                !state.shown -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                    if (picked) {
                        Spacer(Modifier.height(12.dp))
                        Text("Laying out pages", fontSize = 12.sp, color = colors.fg2)
                    }
                }
                else -> {
                    PickLayer(vm, state, all = "Select page", marks = pad)
                    val at = state.place?.item ?: 0
                    PagePill(
                        if (state.counted) "${at + 1} / ${state.pages}" else "${at + 1} / ${state.pages}…",
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                    ) { going = true }
                    val spot = listOfNotNull(pageSpot, textSpot).maxByOrNull { it.at }
                    SpotCard(spot, Modifier.align(Alignment.TopEnd)) { s ->
                        if (s.kind == SpotKind.PAGE) state.ask(DocOrder.To(s.item, s.within)) else state.ask(DocOrder.ToShare(WordSwap.shareAt(letters, s.item).toDouble()))
                    }
                }
            }
        }
    }

    if (contents) {
        val known = state.contents
        val at = state.place?.item ?: 0
        ContentsDialog(
            sub = if (outline.size == 1) "1 heading" else "${outline.size} headings",
            rows = outline.mapIndexed { i, h -> ContentsRow(h.text, h.level - (outline.minOf { it.level }), known.getOrNull(i)?.mark?.toIntOrNull()?.let { "page ${it + 1}" }.orEmpty()) },
            here = known.indexOfLast { (it.mark.toIntOrNull() ?: Int.MAX_VALUE) <= at },
            onPick = { i ->
                val page = known.getOrNull(i)?.mark?.toIntOrNull()
                if (page != null) state.ask(DocOrder.To(page)) else state.ask(DocOrder.ToShare(WordSwap.shareAt(letters, outline[i].index).toDouble()))
            },
            onDismiss = { contents = false },
            more = listOf(marksTab(vm, pad, { contents = false }, where = ::pageOf) { state.ask(DocOrder.See(it.id)) }),
        )
    }
    if (going) GoToDialog("page", state.pages, onGo = { going = false; state.ask(DocOrder.To(it)) }, onDismiss = { going = false })
    state.link?.let { url -> LinkSheet(url, onDismiss = { state.link = null }, say = { vm.toast(it) }) }
}

/** The page a highlight was made on. One of the file's own, or made in Reading, knows of none. */
private fun pageOf(m: dev.niccc2007.filet.readers.marks.Mark): String = if (m.item < 0 || m.id.startsWith("f:")) "" else "Page ${m.item + 1}"

/** The letters a block holds, for sharing a place between the text and the pages. A picture counts for the lines it takes. */
private fun letters(b: Block): Int = when (b) {
    is Block.Para -> b.text.length + 40
    is Block.Item -> b.text.length + 40
    is Block.Code -> b.text.length + 40
    is Block.Table -> 400
    else -> 200
}

// 48 mb is where i stop looking
private const val MOST_LOOKED_AT = 48L * 1024 * 1024
