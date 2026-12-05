package dev.niccc2007.filet.storage

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/**
 * A row's share, drawn behind it in its draw pass: the lit card or the bar, in the accent.
 *
 * @param from where a lit fill starts: the row's edge in a list, its own icon in a tree, so a
 *   child's fill sits under its parent's and is shorter (round 3d).
 * @param barFrom where a bar starts: under the name in a list, at the icon in a tree.
 * @param track the bar's empty part, drawn in a list only; a tree's rows are told apart by where
 *   their bar starts, and a track on every level would be stripes.
 */
object DiskRowDraw {
fun DrawScope.drawDisk(look: DiskLook, node: VNode, ink: Color, from: Float, barFrom: Float, end: Float, track: Color?) {
    // In the basket: the whole row in `bad` at 16%, whatever the look (D2).
    if (look.inBasket(node)) drawRect(look.basketInk.copy(alpha = BASKET_ALPHA), Offset.Zero, size)
    if (look.show == DiskShow.SIZE || !look.inFocus(node) || look.isHead(node)) return
    val share = look.share(node)
    val pending = look.pending(node) && look.sizes.value?.walking == true
    when (look.show) {
        DiskShow.LIT -> {
            if (share <= 0f) return
            val w = (size.width - from) * share
            drawRect(ink.copy(alpha = if (pending) LIT_PENDING_ALPHA else LIT_ALPHA), Offset(from, 0f), Size(w, size.height))
        }
        DiskShow.BAR -> {
            val h = 3.dp.toPx()
            val room = (end - barFrom).coerceAtLeast(0f)
            if (track != null) drawRect(track, Offset(barFrom, size.height - h), Size(room, h))
            if (share > 0f) {
                drawRect(ink.copy(alpha = if (pending) BAR_PENDING_ALPHA else 1f), Offset(barFrom, size.height - h), Size(room * share, h))
            }
        }
        DiskShow.SIZE -> Unit
    }
}

/** A card in the grid, lit from the bottom up to its share, or a bar along its foot. */
fun DrawScope.drawTile(look: DiskLook, node: VNode, ink: Color, track: Color) {
    if (look.inBasket(node)) drawRect(look.basketInk.copy(alpha = BASKET_ALPHA), Offset.Zero, size)
    if (look.show == DiskShow.SIZE || !look.inFocus(node)) return
    val share = look.share(node)
    val pending = look.pending(node) && look.sizes.value?.walking == true
    when (look.show) {
        DiskShow.LIT -> if (share > 0f) {
            val h = size.height * share
            drawRect(ink.copy(alpha = if (pending) LIT_PENDING_ALPHA else LIT_ALPHA), Offset(0f, size.height - h), Size(size.width, h))
        }
        DiskShow.BAR -> {
            val h = 3.dp.toPx()
            drawRect(track, Offset(0f, size.height - h), Size(size.width, h))
            if (share > 0f) drawRect(ink.copy(alpha = if (pending) BAR_PENDING_ALPHA else 1f), Offset(0f, size.height - h), Size(size.width * share, h))
        }
        DiskShow.SIZE -> Unit
    }
}
}

/**
 * The percent under a row's size, at the side column's width. Read through a derived state, so a
 * tick recomposes this one Text only when the whole percent moves.
 */
@Composable
fun DiskPercentText(look: DiskLook, node: VNode, widthDp: Int, metaSize: Int) {
    val text by remember(look, node) { derivedStateOf { look.percent(node) } }
    // While Changes is lit: growth in `bad`, shrinkage in `good`, new in `warn` (I1).
    val change = look.changeOf(node)
    val colors = Filet.colors
    Text(
        text,
        fontSize = (metaSize - 0.5f).sp,
        color = when {
            change == null -> colors.fg3
            change.isNew -> colors.warn
            change.delta > 0L -> colors.bad
            change.delta < 0L -> colors.good
            else -> colors.fg3
        },
        textAlign = TextAlign.End,
        maxLines = 1,
        style = androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        modifier = Modifier.width(widthDp.dp),
    )
}

/** A grid card's "size · %" in Disk map, under its name, folders included. */
@Composable
fun DiskTileFoot(look: DiskLook, node: VNode, metaSize: Int) {
    if (!look.inFocus(node)) return
    val size by remember(look, node) {
        derivedStateOf {
            val b = look.sizes.value?.sizeOf(node)
            if (b == null) "…" else humanSize(b) + if (look.pending(node) && look.sizes.value?.walking == true) "+" else ""
        }
    }
    val share by remember(look, node) { derivedStateOf { look.percent(node) } }
    // One line, "size · %" (D4): the size in the text colour, its share after it in fg3.
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append(size)
            if (share.isNotEmpty()) {
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Filet.colors.fg3))
                append(" · ")
                append(share)
                pop()
            }
        },
        fontSize = metaSize.sp,
        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
    )
}

/** A row in the basket: `bad` at this strength (D2). */
const val BASKET_ALPHA = 0.16f
