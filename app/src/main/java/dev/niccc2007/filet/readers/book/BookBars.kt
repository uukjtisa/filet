package dev.niccc2007.filet.readers.book

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.docs.StepButton
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.Papers

/**
 * The foot of an open book: the chapter, a bar to go anywhere on, and the page in words.
 *
 * Sliding shows where a finger is about to go in a small page above it, and nothing moves until it
 * lifts, so looking for a chapter never loses the page being read.
 */
@Composable
internal fun SeekPanel(
    state: ReaderState,
    place: DocReport.Place,
    peeked: String,
    onPeek: (Float) -> Unit,
    onSeek: (Float) -> Unit,
    onPage: () -> Unit,
    scrolls: Boolean,
    ribbon: Boolean,
    onRibbon: () -> Unit,
    modifier: Modifier,
) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    var held by remember { mutableStateOf<Float?>(null) }
    val at = held ?: place.whole
    val marks = remember(state.contents) { BookPlace.marks(state.contents) }
    val peek by rememberUpdatedState(onPeek)
    val seek by rememberUpdatedState(onSeek)
    Column(modifier.fillMaxWidth()) {
        held?.let { q ->
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                val wide = 172.dp
                val x = (14.dp + (maxWidth - 12.dp) * q - wide / 2).coerceIn(0.dp, (maxWidth - wide).coerceAtLeast(0.dp))
                Preview(state, q, peeked, Modifier.offset(x = x).width(wide))
            }
            Spacer(Modifier.height(8.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(scheme.background.copy(alpha = 0.97f))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
        ) {
            // STANDARD OK: a chapter's name, of any length
            Text(place.label.ifEmpty { state.book?.title.orEmpty() }, fontSize = 12.sp, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .semantics {
                        contentDescription = "Page"
                        progressBarRangeInfo = ProgressBarRangeInfo(place.whole, 0f..1f)
                        setProgress { seek(it); true }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            // a finger becomes a percentage
                            fun share(x: Float) = (x / size.width).coerceIn(0f, 0.9999f)
                            var q = share(down.position.x)
                            held = q
                            peek(q)
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (!c.pressed) { seek(q); break }
                                val to = share(c.position.x)
                                if (to != q) { q = to; held = q; peek(q) }
                            }
                            held = null
                        }
                    },
            ) {
                val y = (size.height - 10.dp.toPx()) / 2
                val tall = 10.dp.toPx()
                val round = CornerRadius(5.dp.toPx())
                drawRoundRect(colors.high, Offset(0f, y), Size(size.width, tall), round)
                drawRoundRect(colors.accent, Offset(0f, y), Size(size.width * at, tall), round)
                // a tick for every chapter. there's a lot
                for (m in marks) drawRect(scheme.background.copy(alpha = 0.75f), Offset(size.width * m, y), Size(2.dp.toPx(), tall))
                val thumb = size.width * at
                drawRoundRect(scheme.background, Offset(thumb - 5.dp.toPx(), y - 7.dp.toPx()), Size(10.dp.toPx(), tall + 14.dp.toPx()), CornerRadius(4.dp.toPx()))
                drawRoundRect(colors.accent, Offset(thumb - 2.dp.toPx(), y - 7.dp.toPx()), Size(4.dp.toPx(), tall + 14.dp.toPx()), CornerRadius(2.dp.toPx()))
            }
            // Room between the two: a thumb a little high on the ribbon took hold of the bar and left the page.
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (place.sheet.isEmpty()) "Page ${place.item + 1} of ${state.pages}" else "Page ${place.sheet}", fontSize = 10.5.sp, color = colors.accent,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onPage).padding(vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                if (!scrolls && state.book?.fixed != true) Text(BookPlace.left(place.column), fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.padding(vertical = 4.dp))
                Icon(
                    if (ribbon) FiletIcons.RibbonOn else FiletIcons.Ribbon, if (ribbon) "Remove bookmark" else "Bookmark this page", tint = if (ribbon) colors.accent else colors.fg2,
                    modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onRibbon).padding(horizontal = 10.dp, vertical = 8.dp).size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun Preview(state: ReaderState, share: Float, text: String, modifier: Modifier) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.shadow(8.dp, shape).clip(shape).background(colors.high).border(1.dp, colors.lineSoft, shape).padding(9.dp)) {
        // STANDARD OK: a chapter's name, of any length
        Text(state.contents.getOrNull(BookPlace.entryAt(state.contents, share))?.title ?: state.book?.title.orEmpty(), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("page ${BookPlace.pageAt(share, state.pages) + 1}", fontSize = 10.5.sp, color = colors.accent)
        if (text.isNotEmpty() && state.book?.fixed != true) {
            Text(
                "…$text", fontSize = 9.sp, lineHeight = 13.sp, fontFamily = FontFamily.Serif, color = Papers.Cream.ink, overflow = TextOverflow.Clip,
                modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(76.dp).clip(RoundedCornerShape(4.dp)).background(Papers.Cream.ground).padding(horizontal = 8.dp, vertical = 7.dp),
            )
        }
    }
}

/** After a jump: the way back to the page it was made from. */
@Composable
internal fun BackPill(page: Int, onGo: () -> Unit, onStay: () -> Unit, modifier: Modifier) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(14.dp)
    Row(modifier.shadow(6.dp, shape).clip(shape).background(colors.high).border(1.dp, colors.lineSoft, shape), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clickable(onClick = onGo).padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FiletIcons.Undo, null, tint = colors.accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            Text("Back to page $page", fontSize = 12.sp, color = colors.accent)
        }
        Icon(FiletIcons.Close, "Stay here", tint = colors.fg3, modifier = Modifier.clickable(onClick = onStay).padding(9.dp).size(14.dp))
    }
}

/** The Reading sheet of a book: the same for every book, and each choice seen behind it as it is made. */
@Composable
internal fun ReadingSheet(look: BookLook, printed: Boolean, onDismiss: () -> Unit, onLook: (BookLook) -> Unit) {
    val colors = Filet.colors
    Dlg(onDismiss = onDismiss) {
        DlgHeader(DocIcons.TextSize, "Reading", sub = "For every book", onClose = onDismiss)
        DlgBody {
            DlgSection("Text size")
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                StepButton("A−", enabled = look.smaller() != null) { look.smaller()?.let { onLook(look.copy(size = it)) } }
                Text(
                    "${look.size}%", fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f),
                )
                StepButton("A+", enabled = look.larger() != null) { look.larger()?.let { onLook(look.copy(size = it)) } }
            }
            DlgSection("Font")
            DlgSegments(BookLook.Font.entries.map { it.label }, look.font.ordinal) { onLook(look.copy(font = BookLook.Font.entries[it])) }
            DlgSection("Lines")
            DlgSegments(BookLook.Lines.entries.map { it.label }, look.lines.ordinal) { onLook(look.copy(lines = BookLook.Lines.entries[it])) }
            DlgSection("Margins")
            DlgSegments(BookLook.Margins.entries.map { it.label }, look.margins.ordinal) { onLook(look.copy(margins = BookLook.Margins.entries[it])) }
            DlgSection("Paper")
            for (row in BookLook.Paper.entries.chunked(3)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (p in row) PaperTile(p, p == look.paper, Modifier.weight(1f)) { onLook(look.copy(paper = p)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            DlgSection("Pages")
            DlgSegments(BookLook.Pages.entries.map { it.label }, look.pages.ordinal) { onLook(look.copy(pages = BookLook.Pages.entries[it])) }
            when {
                look.pages == BookLook.Pages.PRINT && !printed -> Aside("This book doesn't tell its printed page numbers.")
                look.pages == BookLook.Pages.FIXED && look.turning == Turning.SCROLL -> Aside("Not while scrolling: a scroll has no pages.")
            }
            DlgSection("Turning pages")
            DlgSegments(Turning.entries.map { it.label }, look.turning.ordinal) { onLook(look.copy(turning = Turning.entries[it])) }
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                DlgTick(look.edges, "Page edges", sub = "The stack each side, showing how far in you are") { onLook(look.copy(edges = !look.edges)) }
                DlgTick(look.even, "Straight right edge", sub = "Lines stretch to fill the page") { onLook(look.copy(even = !look.even)) }
                DlgTick(look.volumeKeys, "Volume keys turn pages") { onLook(look.copy(volumeKeys = !look.volumeKeys)) }
            }
        }
    }
}

@Composable
private fun Aside(text: String) = Text(text, fontSize = 11.sp, color = Filet.colors.fg3, modifier = Modifier.padding(top = 5.dp))

/** What a page of this paper is coloured. */
@Composable
internal fun BookLook.Paper.colours(): Papers.Paper = when (this) {
    BookLook.Paper.FILET -> Papers.Paper(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.onSurface)
    BookLook.Paper.WHITE -> Papers.White
    BookLook.Paper.CREAM -> Papers.Cream
    BookLook.Paper.SEPIA -> Papers.Sepia
    BookLook.Paper.BLACK -> Papers.Black
}

@Composable
private fun PaperTile(paper: BookLook.Paper, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(11.dp)
    val shown = paper.colours()
    Row(
        modifier.clip(shape).background(if (on) colors.sel else Color.Transparent).border(1.dp, if (on) colors.accent else scheme.outline, shape).clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp, 22.dp).clip(RoundedCornerShape(3.dp)).background(shown.ground).border(1.dp, colors.fg3.copy(alpha = 0.5f), RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
            Text("A", fontSize = 9.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Serif, color = shown.ink)
        }
        Spacer(Modifier.width(8.dp))
        dev.niccc2007.filet.ui.FitLabel(paper.label, sp = 12f, floor = 9f, color = if (on) colors.accent else scheme.onSurface, modifier = Modifier.weight(1f))
    }
}
