package dev.niccc2007.filet.readers.marks

import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.ui.layout.LayoutCoordinates
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.docs.Block
import dev.niccc2007.filet.docs.Doc
import dev.niccc2007.filet.docs.Span
import dev.niccc2007.filet.readers.engine.DocMarking
import dev.niccc2007.filet.readers.engine.DocReport

/**
 * Highlights in a document drawn as plain text: Word's Reading view. The same highlights as on its pages,
 * found by the same words, so one made in either is in both.
 */
internal class DocMarks(private val doc: Doc) {
    /** [row] and [cell]: of a table, or -1. */
    private class Piece(val block: Int, val at: Int, val length: Int, val row: Int = -1, val cell: Int = -1)

    private val pieces = ArrayList<Piece>()
    private val text = buildString {
        doc.blocks.forEachIndexed { i, b ->
            if (b is Block.Table) {
                b.rows.forEachIndexed { r, cells -> cells.forEachIndexed { c, t -> pieces += Piece(i, length, t.length, r, c); append(t).append('\n') } }
                return@forEachIndexed
            }
            val t = textOf(b) ?: return@forEachIndexed
            pieces += Piece(i, length, t.length)
            append(t).append('\n')
        }
    }
    private val letters = MarkFind.Letters(text)

    /** [doc] with [marks] on it, and none of the file's own that were taken off: those are drawn again from [marks]. */
    fun with(marks: List<Mark>, dark: Boolean): Doc {
        val out = doc.blocks.toMutableList()
        // One of the five is ours to draw; a grey one, say, is only a look the author gave it.
        val own: (List<Span>) -> List<Span> = { it.filterNot { s -> s.style == dev.niccc2007.filet.docs.Mark.HIGHLIGHT && dev.niccc2007.filet.docs.OfficeMarks.hueOf((s.argb and 0xFFFFFF).toInt()) != null } }
        for ((i, b) in doc.blocks.withIndex()) out[i] = if (b is Block.Table) b.copy(rich = b.rich.map { row -> row.map { it.copy(spans = own(it.spans)) } }) else spanned(b, own)
        for (m in marks) {
            val r = MarkFind.find(letters, m) ?: continue
            for (p in pieces) {
                val a = maxOf(r.first, p.at) - p.at
                val b = minOf(r.last + 1, p.at + p.length) - p.at
                if (b <= a) continue
                val ink = MarkInk.of(m.hue, m.under, dark).toArgb().toLong() and 0xFFFFFFFFL
                val more: (List<Span>) -> List<Span> = { was ->
                    was + (if (m.under) Span(a, b, dev.niccc2007.filet.docs.Mark.UNDERLINE) else Span(a, b, dev.niccc2007.filet.docs.Mark.HIGHLIGHT, argb = ink)) + Span(a, b, dev.niccc2007.filet.docs.Mark.LINK, href = LINK + m.id)
                }
                val now = out[p.block]
                out[p.block] = if (now is Block.Table) now.copy(rich = now.rows.mapIndexed { r, cells ->
                    cells.indices.map { c -> (now.rich.getOrNull(r)?.getOrNull(c) ?: dev.niccc2007.filet.docs.Rich()).let { if (r == p.row && c == p.cell) it.copy(spans = more(it.spans)) else it } }
                }) else spanned(now, more)
            }
        }
        return doc.copy(blocks = out)
    }

    /** Tells where letters [from] until [until] of a text of [block] are on the screen: see [dev.niccc2007.filet.docs.TextPlaces.box]. */
    fun interface Where { fun box(block: Int, text: String, nth: Int, from: Int, until: Int): Rect? }

    /**
     * What was selected, as a highlight keeps it. The words alone are not enough: a page has "the" on it twenty
     * times. The one that lies where the selection does, [at], is it; and where that can't be told, the nearest
     * to block [near].
     */
    fun marking(selected: String, near: Int, marks: List<Mark>, at: Rect? = null, where: Where? = null): DocMarking? {
        val words = selected.take(Mark.MOST_WORDS)
        val here = pieces.firstOrNull { it.block >= near }?.at ?: 0
        val share = here.toFloat() / text.length.coerceAtLeast(1)
        val seen = if (at == null || where == null) null else MarkFind.all(letters, words, MOST_ALIKE).mapNotNull { r -> boxOf(r, where)?.let { r to off(it, at) } }.minByOrNull { it.second }?.first
        val r = seen ?: MarkFind.find(letters, Mark("", words, share = share)) ?: return null
        val (before, after) = MarkFind.contextOf(letters, r)
        val over = marks.filter { m -> MarkFind.find(letters, m)?.let { it.first <= r.last && it.last >= r.first } == true }.map { it.id }
        return DocMarking(text.substring(r.first, r.last + 1), before, after, -1, r.first.toFloat() / text.length.coerceAtLeast(1), "", "", over)
    }

    /** The box round [r]: its first piece and its last, and what is between them is between them on the screen too. */
    private fun boxOf(r: IntRange, where: Where): Rect? {
        fun piece(at: Int) = pieces.lastOrNull { it.at <= at }
        val a = piece(r.first) ?: return null
        val b = piece(r.last) ?: return null
        fun of(p: Piece): Rect? {
            val own = text.substring(p.at, p.at + p.length)
            val nth = if (p.row < 0) 0 else pieces.filter { it.block == p.block && it.at < p.at }.count { it.length == p.length && text.startsWith(own, it.at) }
            return where.box(p.block, own, nth, maxOf(r.first - p.at, 0), minOf(r.last + 1 - p.at, p.length))
        }
        val first = of(a)
        val last = if (a === b) first else of(b)
        if (first == null || last == null) return first ?: last
        return Rect(minOf(first.left, last.left), minOf(first.top, last.top), maxOf(first.right, last.right), maxOf(first.bottom, last.bottom))
    }

    private fun off(a: Rect, b: Rect): Float = kotlin.math.abs(a.left - b.left) + kotlin.math.abs(a.right - b.right) + kotlin.math.abs(a.top - b.top) + kotlin.math.abs(a.bottom - b.bottom)

    /** Where in the text a highlight is, for telling them in the order they are read. */
    fun at(m: Mark): Int? = MarkFind.find(letters, m)?.first

    /** The block a highlight begins in, or null when its words aren't in this text. */
    fun blockOf(m: Mark): Int? = MarkFind.find(letters, m)?.let { r -> pieces.lastOrNull { it.at <= r.first }?.block }

    private fun textOf(b: Block): String? = when (b) {
        is Block.Para -> b.text
        is Block.Item -> b.text
        else -> null
    }

    private fun spanned(b: Block, with: (List<Span>) -> List<Span>): Block = when (b) {
        is Block.Para -> b.copy(spans = with(b.spans))
        is Block.Item -> b.copy(spans = with(b.spans))
        else -> b
    }

    companion object {
        /** What the link under a highlight leads to: the bar over it. */
        const val LINK = "filet-mark:"
        private const val MOST_ALIKE = 20_000
    }
}

/**
 * Round a text that is selected Android's way: its own menu gives way to the bar every reader has, with
 * Highlight on it. It is asked for through the toolbar provider; the older text toolbar is never asked. The menu knows only how to copy, so what is selected is learnt by copying it to a
 * clipboard that is ours alone.
 *
 * @param touched filled with where the text was last touched, as a line's worth of it in shares: a tap on a
 *   highlight comes as a link's, which says which one it was and not where.
 */
@Composable
internal fun MarkedText(vm: BrowserViewModel, pad: MarkPad, onMark: (String, Rect, LayoutCoordinates) -> DocMarking?, modifier: Modifier = Modifier, touched: FloatArray = FloatArray(4), onSelect: () -> Unit = {}, content: @Composable () -> Unit) {
    class Asked(val data: TextContextMenuDataProvider, val session: TextContextMenuSession) {
        fun press(key: Any) { data.data().components.filterIsInstance<TextContextMenuItem>().firstOrNull { it.key == key }?.onClick?.invoke(session) }
    }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // Who waits for the words. Android's own copying hands them over at once in one way and later in the other.
    val waiting = remember { arrayOfNulls<(String) -> Unit>(1) }
    fun came(words: String) { waiting[0]?.let { waiting[0] = null; it(words) } }
    @Suppress("DEPRECATION") val real = LocalClipboardManager.current
    @Suppress("DEPRECATION") val board = remember(real) {
        object : ClipboardManager by real {
            override fun setText(annotatedString: AnnotatedString) = came(annotatedString.text)
        }
    }
    val later = LocalClipboard.current
    val clip = remember(later) {
        object : Clipboard by later {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) = came(clipEntry?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty())
        }
    }
    // Android asks for its menu here and waits for as long as it is up. Cancelled is how it takes it down.
    val selecting by rememberUpdatedState(onSelect)
    val menu = remember {
        object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                val done = CompletableDeferred<Unit>()
                val mine = Asked(dataProvider, object : TextContextMenuSession { override fun close() { done.complete(Unit) } })
                pad.open = null
                asked = mine
                selecting()
                try { done.await() } finally { if (asked === mine) asked = null }
            }
        }
    }
    Box(modifier.onSizeChanged { size = it }.onGloballyPositioned { here = it }) {
        @Suppress("DEPRECATION")
        CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides menu, LocalClipboardManager provides board, LocalClipboard provides clip) {
            // Any touch of the text lets go of the bar. The bar lies over the text, so a touch of it never comes here.
            val line = with(LocalDensity.current) { 14.dp.toPx() }
            Box(
                Modifier.fillMaxSize().pointerInput(pad) {
                    awaitEachGesture {
                        val at = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                        touched[0] = (at.x / this.size.width).coerceIn(0f, 1f); touched[2] = touched[0]
                        touched[1] = ((at.y - line) / this.size.height).coerceIn(0f, 1f); touched[3] = ((at.y + line) / this.size.height).coerceIn(0f, 1f)
                        pad.open = null
                    }
                },
            ) { content() }
        }
        val now = asked
        val on = here?.takeIf { it.isAttached }
        if (now != null && on != null && size.width > 0) {
            fun share(v: Float, of: Int) = (v / of).coerceIn(0f, 1f)
            val at = now.data.contentBounds(on)
            val box = floatArrayOf(share(at.left, size.width), share(at.top, size.height), share(at.right, size.width), share(at.bottom, size.height))
            fun words(then: (String) -> Unit) { waiting[0] = then; now.press(TextContextMenuKeys.CopyKey); now.session.close() }
            dev.niccc2007.filet.readers.pick.PickLayer(
                vm, DocReport.Picked(DocReport.Picked.Kind.TEXT, null, null, box[0], box[1], box[2], box[3], swapped = false, back = false, moving = false, DocReport.Picked.Cells(0, 0, 0, 0)),
                ask = { if (it is dev.niccc2007.filet.readers.engine.DocOrder.PickAll) now.press(TextContextMenuKeys.SelectAllKey) }, text = ::words,
                onMark = if (!pad.ready) null else ({
                    words { w ->
                        val m = onMark(w, at, on)
                        if (m == null) vm.toast("Nothing to highlight") else pad.open = pad.add(m) to box
                    }
                }),
            )
        } else MarkLayer(vm, pad)
    }
}
