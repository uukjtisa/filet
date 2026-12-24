package dev.niccc2007.filet.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.CardEdge
import dev.niccc2007.filet.browser.CardSlice
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SwitcherHeading
import dev.niccc2007.filet.ui.narrowPane
import dev.niccc2007.filet.ui.theme.Filet
import java.util.Locale

/** How Home frames its drive groups and its cards. */
internal enum class HomeLook(val key: String, val label: String) {
    /** A dark card with its name inside. */
    CARDS("cards", "Cards"),

    /** No ground: a thin line all the way round, with the name and the arrow sitting on it. */
    LINES("lines", "Thin lines"),
    ;

    companion object {
        fun of(raw: String?): HomeLook = entries.firstOrNull { it.key == raw } ?: CARDS
    }
}

/** What the folded ones become. All but [EACH] put neighbours side by side, in their own place ([HomeRun.stretches]). */
internal enum class FoldedLook(val key: String, val label: String) {
    SMALL("small", "Small cards"),
    SPLIT("split", "Split bar"),
    PILLS("pills", "Pills"),
    ON_LINE("line", "On the line"),
    EACH("each", "A row each"),
    ;

    companion object {
        /** Each [HomeLook] keeps a choice of its own, and starts on the one that matches it. */
        fun of(raw: String?, look: HomeLook): FoldedLook =
            entries.firstOrNull { it.key == raw } ?: if (look == HomeLook.LINES) SPLIT else SMALL
    }
}

/** One section of Home: Storage, or a run of the cards that stand together. Pure. */
internal data class HomeRun(val cards: List<String>, val titled: Boolean) {
    companion object {
        /**
         * [visible] cut at Storage, which has a title of its own. Any other run gets the second title
         * when something in it draws: [has] says so. The cache reminder alone doesn't earn one.
         */
        fun of(visible: List<String>, has: (String) -> Boolean): List<HomeRun> {
            val out = ArrayList<MutableList<String>>()
            for (card in visible) {
                if (card == HomeCards.STORAGE || out.isEmpty() || out.last().last() == HomeCards.STORAGE) out += mutableListOf(card)
                else out.last() += card
            }
            return out.map { run -> HomeRun(run, run.any { it != HomeCards.STORAGE && it != HomeCards.CACHE && has(it) }) }
        }

        /**
         * [ids] in their order, cut into what draws: an open one by itself, and folded ones that
         * stand next to each other together. Nothing changes places by being folded, so it is
         * found again where it was.
         */
        fun <T> stretches(ids: List<T>, folded: (T) -> Boolean): List<Stretch<T>> {
            val out = ArrayList<Stretch<T>>()
            for (id in ids) {
                val shut = folded(id)
                val last = out.lastOrNull()
                if (shut && last?.folded == true) out[out.lastIndex] = Stretch(true, last.ids + id) else out += Stretch(shut, listOf(id))
            }
            return out
        }

        /** How many folded ones go on each row: up to three share one, four make two of two. Two at most where it is [narrow]. */
        fun rows(count: Int, narrow: Boolean): List<Int> = when {
            count <= 0 -> emptyList()
            count <= (if (narrow) 2 else 3) -> listOf(count)
            else -> List((count + 1) / 2) { i -> minOf(2, count - i * 2) }
        }
    }
}

/** One open card or group, or a stretch of folded neighbours. See [HomeRun.stretches]. */
internal data class Stretch<T>(val folded: Boolean, val ids: List<T>)

/** One folded group or card: a tap opens it in its own place again. */
internal class FoldedOne(val id: String, val title: String, val count: String, val onOpen: () -> Unit, val onHold: (() -> Unit)? = null)

/** The ink of every thin line on Home: the frames, the split bar and the pills. */
@Composable
private fun lineInk(): Color = Filet.colors.fg3.copy(alpha = 0.45f)

private val FRAME = 12.dp
private val HEADING = 34.dp

/** The folded ones, side by side, in the chosen [look]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FoldedRow(ones: List<FoldedOne>, look: FoldedLook, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val ink = lineInk()
    val rows = HomeRun.rows(ones.size, narrowPane()).let { sizes ->
        var at = 0
        sizes.map { n -> ones.subList(at, at + n).also { at += n } }
    }
    val face = MaterialTheme.colorScheme.surface
    val tap: (FoldedOne) -> Modifier = { o ->
        Modifier
            .combinedClickable(onClickLabel = "Show", role = Role.Button, onLongClick = o.onHold, onClick = o.onOpen)
            .semantics { stateDescription = "Folded" }
    }
    // Wider for a longer name, so three names fit a row that three equal parts would cut.
    fun part(o: FoldedOne) = (o.title.length + 6).toFloat()
    when (look) {
        FoldedLook.EACH -> Unit
        FoldedLook.SMALL, FoldedLook.PILLS -> {
            val pill = look == FoldedLook.PILLS
            val shape = RoundedCornerShape(if (pill) 50 else 12)
            Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (o in row) FoldedName(
                        o, centred = pill,
                        Modifier
                            .weight(if (rows.size > 1) 1f else part(o))
                            .clip(shape)
                            .background(if (pill) face else colors.sunken)
                            .border(1.dp, if (pill) ink else colors.lineSoft, shape)
                            .then(tap(o))
                            .heightIn(min = 38.dp)
                            .padding(start = if (pill) 10.dp else 12.dp, end = 9.dp),
                    )
                }
            }
        }
        FoldedLook.SPLIT -> {
            val shape = RoundedCornerShape(12.dp)
            Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(shape).background(face).border(1.dp, ink, shape)) {
                rows.forEachIndexed { r, row ->
                    if (r > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(ink))
                    Row(Modifier.height(IntrinsicSize.Min)) {
                        row.forEachIndexed { i, o ->
                            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(ink))
                            FoldedName(o, centred = true, Modifier.weight(if (rows.size > 1) 1f else part(o)).then(tap(o)).heightIn(min = 38.dp).padding(horizontal = 8.dp))
                        }
                    }
                }
            }
        }
        FoldedLook.ON_LINE -> Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            // All of them on one line where it fits: the names are small, and four is the most there are.
            for (row in if (narrowPane()) rows else listOf(ones)) Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                for (o in row) {
                    Box(Modifier.weight(1f).height(1.dp).background(ink))
                    Row(tap(o).fillMaxHeight().padding(start = 7.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(o.title.uppercase(Locale.US), fontSize = 9.5.sp, letterSpacing = 0.4.sp, maxLines = 1, softWrap = false, color = colors.fg2)
                        Spacer(Modifier.width(2.dp))
                        Icon(FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(11.dp))
                    }
                }
                Box(Modifier.weight(1f).height(1.dp).background(ink))
            }
        }
    }
}

@Composable
private fun FoldedName(o: FoldedOne, centred: Boolean, modifier: Modifier) {
    val colors = Filet.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (centred) Arrangement.Center else Arrangement.SpaceBetween) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Text(
                o.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (o.count.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(o.count, fontSize = 10.5.sp, maxLines = 1, color = colors.fg3)
            }
        }
        Spacer(Modifier.width(6.dp))
        Icon(FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(12.dp))
    }
}

/**
 * One part of a framed card as a lazy item, in either [look]: [CardSlice]'s ground, or the thin
 * line on the sides it has. The heading is not here; see [FrameHead].
 */
@Composable
internal fun FrameSlice(look: HomeLook, edge: CardEdge, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (look == HomeLook.CARDS) {
        CardSlice(edge, modifier, content)
        return
    }
    val ink = lineInk()
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = if (edge == CardEdge.BOTTOM) 6.dp else 0.dp)
            .drawBehind { frameLine(ink, top = false, bottom = edge == CardEdge.BOTTOM, from = 0f, gaps = emptyList()) },
        content = content,
    )
}

/** The top of a framed card: its name, what it counts, and its arrow, with [under] still inside the frame. */
@Composable
internal fun FrameHead(
    look: HomeLook,
    title: String,
    detail: String,
    open: Boolean,
    onToggle: () -> Unit,
    foldable: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    under: @Composable ColumnScope.() -> Unit = {},
) {
    if (look == HomeLook.CARDS) {
        CardSlice(if (open) CardEdge.TOP else CardEdge.WHOLE) {
            SwitcherHeading(title, detail, open, onToggle, foldable, trailing, onLongClick)
            if (open) under()
        }
        return
    }
    LineFrame(title, detail, open, onToggle, foldable, trailing, onLongClick, bottom = !open) { if (open) under() }
}

/**
 * A whole framed card in one piece: a drive group, and any card in the edit state. Not clipped, so
 * a drive held and lifted in the edit state is not cut at the frame.
 */
@Composable
internal fun FrameCard(
    look: HomeLook,
    title: String,
    detail: String,
    open: Boolean,
    onToggle: () -> Unit,
    foldable: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (look == HomeLook.LINES) {
        LineFrame(title, detail, open, onToggle, foldable, trailing, onLongClick, bottom = true) {
            AnimatedVisibility(open) {
                Column {
                    content()
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        return
    }
    val colors = Filet.colors
    val shape = RoundedCornerShape(FRAME)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .background(colors.sunken, shape)
            .border(1.dp, colors.lineSoft, shape),
    ) {
        Box(Modifier.clip(if (open) RoundedCornerShape(topStart = FRAME, topEnd = FRAME) else shape)) {
            SwitcherHeading(title, detail, open, onToggle, foldable, trailing, onLongClick)
        }
        AnimatedVisibility(open) {
            Column {
                content()
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LineFrame(
    title: String,
    detail: String,
    open: Boolean,
    onToggle: () -> Unit,
    foldable: Boolean,
    trailing: (@Composable RowScope.() -> Unit)?,
    onLongClick: (() -> Unit)?,
    /** Whether the frame closes under this piece, or goes on in the next slice. */
    bottom: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Filet.colors
    val ink = lineInk()
    // Where the name and the controls stand, for the line to stop short of them.
    var name by remember { mutableStateOf(0f to 0f) }
    var end by remember { mutableStateOf(0f to 0f) }
    val frame = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Measured against the frame itself: a place in the row would leave out the row's own padding.
    fun span(c: LayoutCoordinates): Pair<Float, Float>? {
        val box = frame[0]?.takeIf { it.isAttached } ?: return null
        val x = box.localPositionOf(c, Offset.Zero).x
        return x to x + c.size.width
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = if (bottom) 6.dp else 0.dp)
            .onGloballyPositioned { frame[0] = it }
            .drawBehind {
                if (open) frameLine(ink, top = true, bottom = bottom, from = HEADING.toPx() / 2, gaps = listOf(name, end))
                else frameLine(ink, top = true, bottom = true, from = 0f, gaps = emptyList())
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(if (open) HEADING else 38.dp)
                .clip(RoundedCornerShape(FRAME))
                .then(
                    when {
                        foldable -> Modifier
                            .combinedClickable(onClickLabel = if (open) "Hide" else "Show", role = Role.Button, onLongClick = onLongClick, onClick = onToggle)
                            .semantics { stateDescription = if (open) "Open" else "Folded" }
                        else -> Modifier
                    },
                )
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                title.uppercase(Locale.US) + if (detail.isEmpty()) "" else " · $detail",
                fontSize = 9.5.sp,
                letterSpacing = 0.8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.fg2,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .onGloballyPositioned { c -> span(c)?.let { if (it != name) name = it } }
                    .padding(horizontal = 6.dp),
            )
            Row(
                Modifier
                    .onGloballyPositioned { c -> span(c)?.let { if (it != end) end = it } }
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                trailing?.invoke(this)
                if (foldable) Icon(if (open) FiletIcons.Down else FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(14.dp))
            }
        }
        content()
    }
}

/**
 * The thin line round a card, or the part of it this piece has: drawn past the open ends and cut to
 * the piece, as [CardSlice] does, so slices meet as one line. It starts [from] under the top edge,
 * and is left out across [gaps], where words sit on it.
 */
private fun DrawScope.frameLine(ink: Color, top: Boolean, bottom: Boolean, from: Float, gaps: List<Pair<Float, Float>>) {
    val w = 1.dp.toPx()
    val r = FRAME.toPx()
    val start = if (top) from else -2 * r
    val stop = if (bottom) size.height else size.height + 2 * r
    fun cut(i: Int, draw: DrawScope.() -> Unit) {
        if (i == gaps.size) draw()
        else clipRect(gaps[i].first, start - w, gaps[i].second, start + 2 * w, ClipOp.Difference) { cut(i + 1, draw) }
    }
    clipRect {
        cut(0) {
            drawRoundRect(ink, Offset(w / 2, start + w / 2), Size(size.width - w, stop - start - w), CornerRadius(r - w / 2), Stroke(w))
        }
    }
}
