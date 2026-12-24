package dev.niccc2007.filet.docs

import dev.niccc2007.filet.handlers.SaveEditor
import dev.niccc2007.filet.handlers.SaveWayRow
import dev.niccc2007.filet.settings.ViewerOptionEntries
import dev.niccc2007.filet.readers.marks.MarkFoot
import dev.niccc2007.filet.readers.marks.paperFilter
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.runtime.rememberUpdatedState
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ops.LocalCopy
import dev.niccc2007.filet.readers.ReaderClock
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.find.FindBar
import dev.niccc2007.filet.readers.find.rememberDocFind
import dev.niccc2007.filet.readers.pdf.PdfPlace
import dev.niccc2007.filet.readers.pdf.PdfText
import dev.niccc2007.filet.readers.pdf.rememberPdfText
import dev.niccc2007.filet.readers.pick.PickLayer
import dev.niccc2007.filet.ui.detectSteadyTaps
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.vfs.VNode
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.ui.downCue

/**
 * A PDF, as a scroll of pages that can be pinched.
 *
 * ## Why a scroll and not a pager
 *
 * A pager is what a PDF viewer on a desktop does, because a desktop shows a whole page at
 * once. On a phone a page is taller than the screen whatever is done to it, so a pager means
 * swiping sideways between things that each need scrolling vertically - two axes for one
 * document. One continuous scroll is how every phone reader that people actually use behaves.
 *
 * ## Zoom is the whole document, and vertical movement stays the list's
 *
 * The pinch scales the list as one picture (see [PdfPaging.View]) rather than each page on its
 * own. Zooming a single page inside a scrolling list means two things that both want the same
 * vertical drag, and whichever loses feels broken. Here a one-finger drag up and down is still
 * the list's scroll - with its fling - and only the sideways part of a drag pans, so a diagonal
 * drag over a zoomed page moves freely in both directions.
 *
 * ## Rendered as it is read
 *
 * Whole pages are rendered at the screen's width as they come into view, held within a byte
 * budget and dropped when they leave it - see [PdfPaging.plan]. When zoomed, the visible part of
 * each page on screen is rendered again at the zoom and laid over it, so text sharpens a moment
 * after the fingers stop - see [PdfDoc.renderSlice]. The placeholder keeps the page's real
 * aspect so the scroll does not jump as pages arrive.
 */
@Composable
fun PdfScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    var doc by remember(node.path) { mutableStateOf<PdfDoc?>(null) }
    var problem by remember(node.path) { mutableStateOf<PdfDoc.Opened?>(null) }
    var loading by remember(node.path) { mutableStateOf(true) }
    // The password the current attempt is made with. Changing it reopens the file.
    var password by remember(node.path) { mutableStateOf<String?>(null) }
    var asking by remember(node.path) { mutableStateOf(false) }
    // The file as this screen last rewrote it, opened in place of a copy that may predate it.
    var rewritten by remember(node.path) { mutableStateOf<ByteArray?>(null) }
    var change by remember(node.path) { mutableStateOf<PasswordChange?>(null) }
    var working by remember(node.path) { mutableStateOf(false) }
    var failed by remember(node.path) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val clock = remember(node.path) { ReaderClock(ReaderClock.kind(node.name, node.size)) }

    // Bug identified here: the wait was only counted once the file was open. One that takes a quarter of a
    // minute to open said nothing until its first page came, and then said it was slow.
    var here by remember(node.path) { mutableStateOf(false) }
    var seen by remember(node.path) { mutableStateOf(false) }
    var missing by remember(node.path) { mutableStateOf<Int?>(null) }
    var warned by remember(node.path) { mutableStateOf(false) }
    val wait = PdfWait.of(here, loading, open = doc != null, seen, missing)
    LaunchedEffect(node.path, wait, warned) {
        if (wait == null || warned) return@LaunchedEffect
        delay(HEAVY_MS)
        // Said once: which page it was that kept somebody waiting makes no difference to them.
        warned = true
        vm.toast("This PDF is a heavy one, its pages take longer to load")
    }

    // PdfRenderer needs a seekable descriptor, so an entry in an archive or a file on a share
    // has to be a real local file first. See `LocalCopy`.
    LaunchedEffect(node.path, password, rewritten) {
        loading = true
        here = rewritten != null
        // Bug identified here: the screen could be left while the file was still opening. The
        // open finished on the IO dispatcher, the effect was cancelled on its way back, and the
        // result - a renderer holding a file descriptor - was dropped on the floor with nothing
        // left to close it. The holder is how the cancellation path finds it.
        val held = AtomicReference<PdfDoc?>(null)
        try {
            val bytes = rewritten
            val opened = withContext(Dispatchers.IO) {
                (if (bytes != null) PdfDoc.open(bytes, password) else PdfDoc.open(vm.localCopy, node, password) { here = true }).also {
                    if (it is PdfDoc.Opened.Ready) held.set(it.doc)
                }
            }
            if (opened is PdfDoc.Opened.Ready) {
                doc = opened.doc
                clock.at("opened", opened.doc.pages)
                problem = null
            } else {
                problem = opened
                asking = opened is PdfDoc.Opened.Locked && opened.canAsk
            }
        } catch (e: CancellationException) {
            held.get()?.close()
            throw e
        }
        loading = false
    }

    // The descriptor is closed when the screen goes, not when the composition happens to be
    // collected: a leaked ParcelFileDescriptor holds the file open, and enough of them
    // exhausts the process's handles.
    DisposableEffect(node.path) {
        onDispose { doc?.close() }
    }

    val current = doc
    val words = rememberPdfText(node, rewritten, password)
    val find = rememberDocFind(words.state)
    val prefs = remember { dev.niccc2007.filet.FiletApp.graphOf(vm.appContext).prefs }
    val pad = dev.niccc2007.filet.readers.marks.rememberMarks(vm, node, dev.niccc2007.filet.readers.marks.MarkHome.PDF, password)
    var listed by remember(node.path) { mutableStateOf(false) }
    var goTo by remember(node.path) { mutableStateOf<dev.niccc2007.filet.readers.marks.Mark?>(null) }
    // Bug identified here: this reader drew no bar. Every other viewer wears `ViewerBar`, so the
    // PDF was the one screen with no name on it and no Close button - only the system Back - and
    // its first page sat under the clock, because the bar is also what keeps a viewer clear of
    // the status bar now that viewers draw behind the system bars.
    Column(Modifier.fillMaxSize()) {
        ViewerBar(title = node.name, subtitle = node.path.parent?.path.orEmpty(), onClose = { vm.closeHandler() }) {
            // The password rows only once the file is open: whether it has one, and which, is
            // known then. The file's own rows are there either way - a PDF that will not open
            // can still be sent, moved or deleted.
            val tint = Filet.colors.accent
            if (current != null) {
                dev.niccc2007.filet.readers.marks.MarkSave(vm, pad, password)
                dev.niccc2007.filet.handlers.ViewerAction(FiletIcons.Marker, "Highlights") { listed = true }
            }
            ViewerMore(
                vm,
                node,
                dev.niccc2007.filet.handlers.ViewerKind.PDF,
                viewHeading = "PDF",
                view = if (current == null) {
                    null
                } else {
                    { close ->
                        PanelRow("Search", tint, on = null, icon = FiletIcons.Search) { close(); if (!find.open) find.toggle() }
                        ViewerOptionEntries(prefs, dev.niccc2007.filet.settings.ViewerOption.PAGES, close, vm::toast)
                        SaveWayRow(vm, SaveEditor.MARKS, close)
                        if (password == null) {
                            PanelRow("Lock with a password", tint, on = null, icon = FiletIcons.Lock) {
                                close()
                                change = PasswordChange.LOCK
                            }
                        } else {
                            PanelRow("Change password", tint, on = null, icon = FiletIcons.Key) {
                                close()
                                change = PasswordChange.CHANGE
                            }
                            PanelRow("Remove password", tint, on = null, icon = FiletIcons.Lock) {
                                close()
                                change = PasswordChange.REMOVE
                            }
                        }
                    }
                },
            )
        }
        if (current != null) FindBar(find, words.state)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }

                current != null -> PdfPages(vm, current, node, clock, words, pad, goTo, onGone = { goTo = null }) { page -> missing = page; if (page == null) seen = true }

                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            problemText(problem, node),
                            fontSize = 12.sp,
                            color = colors.warn,
                            modifier = Modifier.padding(horizontal = 28.dp),
                        )
                        val locked = problem as? PdfDoc.Opened.Locked
                        if (locked != null && locked.canAsk) {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "Enter the password",
                                fontSize = 12.sp,
                                color = colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.accent.copy(alpha = 0.12f))
                                    .clickable { asking = true }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (listed) {
        Dlg(onDismiss = { listed = false }) {
            DlgHeader(FiletIcons.Marker, "Highlights", sub = if (pad.shown.size == 1) "1 highlight" else "${pad.shown.size} highlights", onClose = { listed = false })
            DlgBody(scroll = false) { dev.niccc2007.filet.readers.marks.MarkRows(pad, { "Page ${it.item + 1}" }) { listed = false; goTo = it } }
            MarkFoot(vm, pad) { listed = false }
        }
    }

    val locked = problem as? PdfDoc.Opened.Locked
    if (asking && locked != null && locked.canAsk && !loading) {
        PasswordDialog(
            name = node.name,
            wrong = locked.wrong,
            onOpen = { entered ->
                asking = false
                password = entered
            },
            onDismiss = { asking = false },
        )
    }

    val what = change
    if (what != null) {
        PasswordChangeDialog(
            what = what,
            name = node.name,
            working = working,
            failed = failed,
            onGo = { next ->
                working = true
                failed = null
                scope.launch {
                    val r = PdfDoc.rewrite(vm.localCopy, pad.node, password, next) { bytes, verify ->
                        vm.replaceVerified(pad.node, bytes, verify)
                    }
                    working = false
                    when (r) {
                        is PdfDoc.Rewrote.Done -> {
                            change = null
                            doc?.close()
                            doc = null
                            rewritten = r.bytes
                            password = next
                            vm.toast(what.done)
                        }
                        PdfDoc.Rewrote.WrongPassword -> failed = "The password this PDF was opened with no longer opens it."
                        is PdfDoc.Rewrote.Failed -> failed = r.why
                    }
                }
            },
            onDismiss = {
                if (!working) {
                    change = null
                    failed = null
                }
            },
        )
    }
}

/** One sentence per way of failing, each naming the actual cause. */
private fun problemText(problem: PdfDoc.Opened?, node: VNode): String = when (problem) {
    PdfDoc.Opened.NoCopy ->
        if (node.size > LocalCopy.MAX_BYTES) "This PDF is too large to copy out of where it is to read."
        else "This PDF could not be copied out of where it is to read."
    PdfDoc.Opened.Unreadable ->
        "Android could not read this as a PDF. It may be damaged, or use something this phone's " +
            "PDF reader does not understand."
    is PdfDoc.Opened.Locked ->
        if (problem.canAsk) "This PDF is password-protected."
        else problem.why ?: "This PDF is locked in a way Filet cannot open."
    is PdfDoc.Opened.Ready, null -> "This PDF could not be opened."
}

@Composable
internal fun PasswordDialog(name: String, wrong: Boolean, title: String = "Locked PDF", onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    var entry by remember { mutableStateOf("") }
    // Typed input lives in this dialogue, so a stray tap on the scrim must not throw it away.
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Lock, title, sub = name, onClose = onDismiss)
        DlgBody {
            if (wrong) DlgWarn("That password did not open it.", bad = true)
            DlgField("Password", entry, { entry = it }, password = true)
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Open", kind = BtnKind.PRIMARY, enabled = entry.isNotEmpty()) { onOpen(entry) }
        }
    }
}

/**
 * Ask for a page number. The parse is [PdfPaging.pageIndex], so "0", "abc" and a number past
 * the end are refused by the same tested rule rather than by a scroll that silently clamps.
 */
@Composable
private fun GoToPageDialog(pages: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var entry by remember { mutableStateOf("") }
    val target = PdfPaging.pageIndex(entry, pages)
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Doc, "Go to page", sub = "1 to $pages", onClose = onDismiss)
        DlgBody {
            DlgField("Page", entry, { entry = it.filter(Char::isDigit).take(6) }, numeric = true)
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Go", kind = BtnKind.PRIMARY, enabled = target != null) { target?.let(onGo) }
        }
    }
}

/** The highlights a new one lies on. */
private fun overlapping(spot: String, all: List<Pair<dev.niccc2007.filet.readers.marks.Mark, List<DocReport.Spots.Box>>>): List<String> {
    val mine = PdfMarks.boxes(spot)
    return all.filter { (_, b) -> b.any { x -> mine.any { it.page == x.page && it.left < x.right && it.right > x.left && it.top + 0.002f < x.bottom && it.bottom - 0.002f > x.top } } }.map { it.first.id }
}

/** The pictures of a page drawn over it once more, without what another paper does to the rest. */
private fun Modifier.asTheyAre(page: androidx.compose.ui.graphics.ImageBitmap, pictures: List<DocReport.Spots.Box>): Modifier = if (pictures.isEmpty()) this else drawWithContent {
    drawContent()
    for (b in pictures) clipRect(b.left * size.width, b.top * size.height, b.right * size.width, b.bottom * size.height) { drawImage(page, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
}

/** The sharp part of a zoomed page leaves out the pictures: what is under it has them as they are. */
private fun Modifier.cutOut(pictures: List<DocReport.Spots.Box>): Modifier = if (pictures.isEmpty()) this else drawWithContent {
    fun out(i: Int) {
        val b = pictures.getOrNull(i) ?: return drawContent()
        clipRect(b.left * size.width, b.top * size.height, b.right * size.width, b.bottom * size.height, ClipOp.Difference) { out(i + 1) }
    }
    out(0)
}

/** A rendered slice of a page and the zoom it was rendered for. */
private class SliceBitmap(val slice: PdfPaging.Slice, val scale: Float, val bitmap: Bitmap)

private val PAGE_GAP = 6.dp
private val PAGE_SIDE = 8.dp

/**
 * How long the view must be still before sharp slices are rendered. Long enough that a pinch in
 * progress does not start a render every frame, short enough to read as "it sharpened".
 */
private const val SETTLE_MS = 140L

/** How long a page may take before a ring stands on it, and before it is said that this file is a slow one. */
private const val RING_MS = 250L
private const val HEAVY_MS = 3_000L

/** How long a finger holds still before the word under it is selected, and how near the edge an end is held to go on. */
private const val HOLD_MS = 480L
private const val EDGE = 0.09f

// On paper, whatever the theme: the marks every reader makes.
private val PICKED = Color(0x6B7FA8B8) // STANDARD OK: a mark on the document's own paper, the same in every reader
private val FOUND = Color(0x85FF7800) // STANDARD OK: a mark on the document's own paper, the same in every reader

@Composable
private fun PdfPages(
    vm: BrowserViewModel, doc: PdfDoc, node: VNode, clock: ReaderClock, words: PdfText,
    pad: dev.niccc2007.filet.readers.marks.MarkPad, goTo: dev.niccc2007.filet.readers.marks.Mark?, onGone: () -> Unit, onMissing: (Int?) -> Unit,
) {
    val colors = Filet.colors
    val context = LocalContext.current
    val state = rememberLazyListState()
    val density = LocalDensity.current
    val sidePx = with(density) { PAGE_SIDE.toPx() }
    var viewport by remember(doc) { mutableStateOf(IntSize.Zero) }
    val view = remember(doc) { mutableStateOf(PdfPaging.View()) }
    val drawn = remember(doc) { booleanArrayOf(false) }
    // The page box's own width in pixels - the screen less the margins - which is the width a
    // base is rendered at. Rendering at the dp width would be a quarter of the resolution on a
    // modern phone and read as a blurry scan.
    val baseW = (viewport.width - 2 * sidePx).toInt()
    val bases = remember(doc) { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    val slices = remember(doc) { mutableStateOf<Map<Int, SliceBitmap>>(emptyMap()) }
    /** The pages that are dark as they were made: a deck saved as a PDF has them. Those stay as they are on dark paper. */
    val nights = remember(doc) { androidx.compose.runtime.mutableStateMapOf<Int, Boolean>() }
    val budget = remember { PdfPaging.budget(Runtime.getRuntime().maxMemory()) }
    val scope = rememberCoroutineScope()
    var jumping by remember(doc) { mutableStateOf(false) }

    // Bases. One effect, driven by what is on screen: rendering inside each item's own effect
    // means a fling starts and cancels a hundred renders, and this one looks at the range.
    LaunchedEffect(doc, baseW) {
        if (baseW <= 0) return@LaunchedEffect
        snapshotFlow {
            val visible = state.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) IntRange.EMPTY else visible.first().index..visible.last().index
        }.collect { range ->
            if (range.isEmpty()) return@collect
            val plan = PdfPaging.plan(range, doc.pages, PdfDoc.KEEP, budget) {
                PdfPaging.bytesFor(baseW, doc.aspect(it))
            }
            val wanted = plan.toHashSet()
            // Dropped first, so the peak is the budget plus one page rather than two sets of
            // them. A page held at another width goes too: bug identified here - after a
            // rotation the cache still held every page at the old width and, because the index
            // matched, never re-rendered them, so a landscape screen showed portrait-width
            // pages stretched across it.
            val keep = bases.value.filter { (i, b) ->
                i in wanted && b.width == PdfPaging.fit(baseW, doc.aspect(i), PdfDoc.MAX_WIDTH, PdfDoc.MAX_HEIGHT).w
            }
            if (keep.size != bases.value.size) bases.value = keep
            for (i in plan) {
                if (bases.value.containsKey(i)) continue
                val bitmap = withContext(Dispatchers.Default) { doc.render(i, baseW) } ?: continue
                nights[i] = withContext(Dispatchers.Default) { PdfPaging.isDark(bitmap.width, bitmap.height, bitmap::getPixel) }
                if (!drawn[0]) { drawn[0] = true; clock.at("first page", doc.pages) }
                bases.value = bases.value + (i to bitmap)
            }
        }
    }

    // Slices. Latest-wins: a new zoom or scroll position abandons the old set before it is
    // finished, and nothing is rendered until the view has been still for SETTLE_MS.
    LaunchedEffect(doc, baseW) {
        if (baseW <= 0) return@LaunchedEffect
        snapshotFlow {
            view.value to state.layoutInfo.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) }
        }.collectLatest { (v, items) ->
            if (v.scale <= 1.01f) {
                if (slices.value.isNotEmpty()) slices.value = emptyMap()
                return@collectLatest
            }
            delay(SETTLE_MS)
            val w = viewport.width.toFloat()
            val h = viewport.height.toFloat()
            val wanted = items.mapNotNull { (index, offset, size) ->
                PdfPaging.slice(v, w, h, sidePx, offset.toFloat(), baseW.toFloat(), size.toFloat())
                    ?.let { Triple(index, it, offset + size / 2) }
            }
            // The page under the middle of the screen first: it is the one being read.
            val middle = PdfPaging.middleRow(v, h)
            for ((index, slice, _) in PdfPaging.middleFirst(wanted, middle)) {
                val held = slices.value[index]
                if (held != null && held.slice == slice && held.scale == v.scale) continue
                val bitmap = withContext(Dispatchers.Default) {
                    doc.renderSlice(index, baseW * v.scale, slice)
                } ?: continue
                // Shown the moment it is drawn, page by page. The set used to be published at
                // the end, in one assignment, so any move before then threw away the pages
                // already finished too, and on a slow phone the page being read waited for
                // its neighbours. One at a time, it is sharp after one render. The cost is
                // still bounded: a page's old slice is replaced by its new one, so at most the
                // screen twice over is held.
                slices.value = slices.value + (index to SliceBitmap(slice, v.scale, bitmap))
            }
            // Pages that left the screen let go of theirs.
            val shown = wanted.map { it.first }.toHashSet()
            if (slices.value.keys.any { it !in shown }) slices.value = slices.value.filterKeys { it in shown }
        }
    }

    val bottomPad = with(density) {
        PdfPaging.bottomPad(view.value.scale, viewport.height.toFloat()).toDp()
    }

    // Which page the middle of the screen is on. One indicator over the document rather than
    // a caption under every page: under a zoom the captions are scaled off the edge, and a
    // label per page is a row of the same information repeated down the scroll.
    val page by remember(doc) {
        derivedStateOf {
            val row = PdfPaging.middleRow(view.value, viewport.height.toFloat())
            val items = state.layoutInfo.visibleItemsInfo
            (items.firstOrNull { row >= it.offset && row < it.offset + it.size } ?: items.firstOrNull())
                ?.index ?: 0
        }
    }

    // The words, once somebody holds one or searches. They are marked on the pages below, and the handles
    // and the bar over them are the ones every reader has.
    val spots = words.state.spots
    val missing by remember(doc) { derivedStateOf { state.layoutInfo.visibleItemsInfo.firstOrNull { it.index !in bases.value }?.index } }
    // With nothing laid out yet there is no page to miss, and none to be seen either.
    val laid by remember(doc) { derivedStateOf { state.layoutInfo.visibleItemsInfo.isNotEmpty() } }
    LaunchedEffect(missing, laid) { if (laid) onMissing(missing) }
    val hit = words.state.hit
    fun place() = PdfPlace(
        view.value, viewport.width.toFloat(), viewport.height.toFloat(), sidePx,
        state.layoutInfo.visibleItemsInfo.map { PdfPlace.Page(it.index, it.offset.toFloat(), it.size.toFloat()) },
    )
    SideEffect {
        words.here = { page }
        words.state.onWordless = { vm.toast(if (it.scan) "This page is a scan, so its text can't be selected" else if (it.read) "No words to select on this page" else "The words on this page can't be read") }
    }
    // Highlights lie on the pages by their lines, so they need nothing of the page that reads the words.
    val marks = pad.shown
    val lines = remember(marks) { marks.map { m -> m to PdfMarks.boxes(m.spot).map { DocReport.Spots.Box(it.page, it.left, it.top, it.right, it.bottom) } } }
    val paper = dev.niccc2007.filet.readers.marks.pagePaper(remember { dev.niccc2007.filet.FiletApp.graphOf(vm.appContext).prefs })
    val filter = remember(paper) { paper?.let { paperFilter(it) } }
    // Another paper leaves the pictures alone, and only the page that reads the words knows where they are.
    LaunchedEffect(paper, page, words) { if (paper?.dark == true) for (i in page..minOf(page + 2, doc.pages - 1)) if (i !in words.state.pictures) words.state.ask(DocOrder.Pictures(i)) }
    LaunchedEffect(state.isScrollInProgress, view.value) { if (state.isScrollInProgress) pad.open = null }
    LaunchedEffect(goTo) {
        val box = lines.firstOrNull { it.first.id == goTo?.id }?.second?.firstOrNull()
        if (goTo != null) onGone()
        if (box == null || place().sees(box)) return@LaunchedEffect
        state.scrollToItem(box.page)
        val high = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == box.page }?.size ?: return@LaunchedEffect
        state.scrollBy(box.top * high - viewport.height / view.value.scale / 3)
    }
    val linesNow by rememberUpdatedState(lines)
    fun touched(x: Float, y: Float): Boolean {
        val at = place().page(x, y) ?: return false
        val (m, boxes) = linesNow.lastOrNull { (_, b) -> b.any { it.page == at.page && at.x in it.left - 0.005f..it.right + 0.005f && at.y in it.top..it.bottom } } ?: return false
        pad.open = m.id to (place().round(boxes) ?: return false)
        return true
    }
    // What was found is brought on screen, unless it is there.
    LaunchedEffect(hit) {
        val box = hit?.boxes?.firstOrNull() ?: return@LaunchedEffect
        if (place().sees(box)) return@LaunchedEffect
        state.scrollToItem(box.page)
        val high = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == box.page }?.size ?: return@LaunchedEffect
        state.scrollBy(box.top * high - viewport.height / view.value.scale / 3)
    }
    // An end held at the top or the foot of the screen brings more of the document, for as long as it is there.
    var creep by remember(doc) { mutableStateOf<DocOrder.Reach?>(null) }
    LaunchedEffect(creep != null) {
        while (true) {
            val r = creep ?: break
            withFrameNanos { }
            state.scrollBy((if (r.y < .5f) -1 else 1) * 9.dp.value * density.density / view.value.scale)
            place().page(r.x * viewport.width, r.y * viewport.height)?.let { words.state.ask(r.copy(x = it.x, y = it.y, page = it.page)) }
        }
    }

    // The reading spot is the page the indicator names. See [ReadingSpots].
    val saved = rememberSavedSpot(node.path.toString(), SpotKind.PAGE)
    SaveSpotOnLeave(node.path) {
        if (doc.pages <= 0) return@SaveSpotOnLeave
        val at = page
        val path = node.path.toString()
        ReadingSpots.of(context).left(path, SpotKind.PAGE, top = at == 0, end = at >= doc.pages - 1) {
            ReadingSpot(path, SpotKind.PAGE, item = at, label = "page ${at + 1} of ${doc.pages}", stamp = node.mtime)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewport = it }
            // The pinch. Read in the Initial pass, before the list sees the event, and consumed
            // whenever two fingers are down - so the list's own drag is cancelled the moment a
            // second finger lands instead of scrolling by the first finger's half of the pinch.
            // `view` and `state` are held objects read through, so this block cannot freeze a
            // stale value however long it lives.
            .pointerInput(doc) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var pinched = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            pinched = true
                            val c = event.calculateCentroid(useCurrent = true)
                            val pan = event.calculatePan()
                            val step = PdfPaging.pinch(
                                view.value, size.width.toFloat(),
                                c.x, c.y, event.calculateZoom(), pan.x, pan.y,
                            )
                            view.value = step.view
                            if (step.scroll != 0f) state.dispatchRawDelta(step.scroll)
                            event.changes.forEach { it.consume() }
                        } else if (pinched) {
                            // The list let go of this touch when the second finger came, and takes nothing up again
                            // until all are off. The one left moves the page here; sideways is the block below's.
                            val c = event.changes.firstOrNull { it.pressed && it.previousPressed }
                            if (c != null) state.dispatchRawDelta(-c.positionChangeIgnoreConsumed().y / view.value.scale)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // The sideways half of a one-finger drag while zoomed. Main pass, AFTER the list:
            // the list takes the vertical part as its scroll and consumes the change, so the
            // horizontal part is read with the consumption ignored rather than lost.
            .pointerInput(doc) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        if (down.size == 1 && view.value.scale > 1.01f) {
                            val dx = down[0].positionChangeIgnoreConsumed().x
                            if (dx != 0f) view.value = PdfPaging.pan(view.value, dx, size.width.toFloat())
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            // A finger held still selects the word under it. Read before the list, and then kept from it.
            .pointerInput(doc) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    // still holding? ok it's a selection
                    val left = withTimeoutOrNull(HOLD_MS) {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val c = e.changes.firstOrNull { it.id == down.id }
                            if (c == null || !c.pressed || e.changes.size > 1 || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                        }
                    }
                    if (left != null) return@awaitEachGesture
                    place().page(down.position.x, down.position.y)?.let { words.state.ask(DocOrder.Hold(it.x, it.y, it.page)) }
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                }
            }
            .pointerInput(doc) {
                // A slide is never a tap here: see TapRule for the zoom-out that a pan followed by a quick
                // touch used to set off.
                detectSteadyTaps(onTap = { p -> if (words.state.spots != null) words.state.ask(DocOrder.Unpick) else if (!touched(p.x, p.y)) pad.open = null }, onDoubleTap = { p ->
                    val step = PdfPaging.doubleTap(view.value, size.width.toFloat(), p.x, p.y)
                    view.value = step.view
                    if (step.scroll != 0f) state.dispatchRawDelta(step.scroll)
                })
            },
    ) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                // The edge fade OUTSIDE the zoom, never inside it.
                //
                // Bug identified here: the fade draws through an offscreen layer whenever it
                // shows, which in a document of more than one page is nearly always, and it sat
                // inside the zoom's layer. An offscreen layer is rasterised at its own unscaled
                // size and the zoom then enlarges that texture, so every page, the sharp slices
                // included, was drawn at 1x and blown up into pixel boxes. Outside, the layer is
                // the screen's size and the zoomed pages are drawn into it at full resolution;
                // the fade also stays at the screen's edges instead of being zoomed off them.
                .downCue(state)
                .graphicsLayer {
                    val v = view.value
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    scaleX = v.scale
                    scaleY = v.scale
                    translationX = v.tx
                },
            state = state,
            verticalArrangement = Arrangement.spacedBy(PAGE_GAP),
            contentPadding = PaddingValues(bottom = bottomPad),
        ) {
            items(doc.pages) { index ->
                val bitmap = bases.value[index]
                val slice = slices.value[index]
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PAGE_SIDE)
                        // The page's own shape, landscape or portrait, so the base and the
                        // slice both land on a box that matches them. Clamped only against a
                        // degenerate size from a broken page.
                        .aspectRatio(1f / doc.aspect(index).coerceIn(0.05f, 20f))
                        .clip(RoundedCornerShape(3.dp))
                        .background(paper?.ground ?: colors.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    val night = nights[index] == true
                    val worn = filter.takeUnless { night && paper?.dark == true }
                    val pictures = if (paper?.dark == true && !night) words.state.pictures[index].orEmpty() else emptyList()
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Page ${index + 1}",
                            contentScale = ContentScale.FillBounds,
                            colorFilter = worn,
                            modifier = Modifier.fillMaxSize().asTheyAre(bitmap.asImageBitmap(), pictures),
                        )
                    } else {
                        // Not for one that is there in a blink: a ring that only flashes looks like a fault.
                        val slow by produceState(false) { delay(RING_MS); value = true }
                        if (slow) CircularProgressIndicator(Modifier.size(28.dp), color = colors.accent, strokeWidth = 2.dp) else Text("${index + 1}", fontSize = 11.sp, color = colors.fg3)
                    }
                    if (slice != null) {
                        Image(
                            bitmap = slice.bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = worn,
                            modifier = Modifier.cutOut(pictures).layout { measurable, constraints ->
                                // Placed by the fractions it was cut at, so it stays on the
                                // right part of the page however the list has moved since.
                                val pw = constraints.maxWidth
                                val ph = constraints.maxHeight
                                val s = slice.slice
                                val x = (s.u0 * pw).roundToInt()
                                val y = (s.v0 * ph).roundToInt()
                                val w = ((s.u1 - s.u0) * pw).roundToInt().coerceAtLeast(1)
                                val h = ((s.v1 - s.v0) * ph).roundToInt().coerceAtLeast(1)
                                val placeable = measurable.measure(Constraints.fixed(w, h))
                                layout(pw, ph) { placeable.place(x, y) }
                            },
                        )
                    }
                    val here = lines.filter { (_, b) -> b.any { it.page == index } }
                    if (here.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
                        val dark = night || paper?.dark == true
                        for ((m, all) in here) {
                            val ink = dev.niccc2007.filet.readers.marks.MarkInk.of(m.hue, m.under, dark)
                            for (b in all) if (b.page == index) {
                                val high = (b.bottom - b.top) * size.height
                                val from = Offset(b.left * size.width, if (m.under) b.bottom * size.height - maxOf(1.5f, high * 0.09f) else b.top * size.height)
                                drawRect(ink, from, Size((b.right - b.left) * size.width, if (m.under) maxOf(1.5f, high * 0.09f) else high), blendMode = if (m.under) BlendMode.SrcOver else if (dark) BlendMode.Screen else BlendMode.Multiply)
                            }
                            if (m.note.isNotBlank()) all.lastOrNull { it.page == index }?.let { drawCircle(dev.niccc2007.filet.readers.marks.MarkInk.of(m.hue, under = true, dark), 2.5.dp.toPx() / view.value.scale.coerceAtLeast(1f), Offset(it.right * size.width + 1.dp.toPx(), it.top * size.height)) }
                        }
                    }
                    if (spots?.boxes?.any { it.page == index } == true || hit?.boxes?.any { it.page == index } == true) {
                        Canvas(Modifier.fillMaxSize()) {
                            fun mark(s: DocReport.Spots?, c: Color) = s?.boxes?.forEach {
                                if (it.page == index) drawRect(c, Offset(it.left * size.width, it.top * size.height), Size((it.right - it.left) * size.width, (it.bottom - it.top) * size.height))
                            }
                            mark(hit, FOUND)
                            mark(spots, PICKED)
                        }
                    }
                }
            }
        }

        if (doc.pages > 0) {
            // Tapping the indicator asks for a page. A three-hundred-page file read only by
            // scrolling is a minute of flinging to reach an index entry.
            Text(
                "${page + 1} / ${doc.pages}",
                fontSize = 10.5.sp,
                color = colors.fg2,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .clip(RoundedCornerShape(50))
                    .background(colors.sunken.copy(alpha = 0.92f))
                    .clickable { jumping = true }
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            )
        }
        if (words.starting) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp).size(18.dp), color = colors.accent, strokeWidth = 2.dp)
        SpotCard(saved, Modifier.align(Alignment.TopEnd)) { s ->
            scope.launch { state.scrollToItem(ReadingSpots.goal(s, node.mtime, doc.pages).item) }
        }
    }
    // Beside the pages and not on them: a touch on a handle or the bar is theirs alone. The pages took it too
    // once, so a finger resting on a handle picked the word under it, and a zoomed page slid as an end was dragged.
    if (spots != null && viewport.width > 0) {
        val picked by remember(spots) { derivedStateOf { place().picked(spots, moving = state.isScrollInProgress && creep == null) } }
        PickLayer(
            vm, picked, text = words.state::text, all = "Select page",
            onMark = if (!pad.ready) null else ({
                val box = floatArrayOf(picked.left, picked.top, picked.right, picked.bottom)
                words.state.marking { m ->
                    words.state.ask(DocOrder.Unpick)
                    if (m == null) vm.toast("Nothing to highlight") else pad.open = pad.add(m.copy(over = overlapping(m.spot, linesNow))) to box
                }
            }),
            ask = { o ->
                if (o !is DocOrder.Reach) words.state.ask(o)
                else {
                    creep = o.takeIf { !it.done && (it.y < EDGE || it.y > 1 - EDGE) }
                    place().page(o.x * viewport.width, o.y * viewport.height)?.let { words.state.ask(o.copy(x = it.x, y = it.y, page = it.page)) }
                }
            },
        )
    }

    if (spots == null) dev.niccc2007.filet.readers.marks.MarkLayer(vm, pad)

    if (jumping) {
        GoToPageDialog(
            pages = doc.pages,
            onGo = { target ->
                jumping = false
                scope.launch { state.scrollToItem(target) }
            },
            onDismiss = { jumping = false },
        )
    }
}
