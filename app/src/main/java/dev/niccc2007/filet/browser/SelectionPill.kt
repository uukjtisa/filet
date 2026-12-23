package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import kotlin.math.roundToInt

/**
 * The thin strip along the top of the selection pill: how much the selection weighs, and the two
 * controls that CHANGE the selection rather than act on it, All and Invert.
 *
 * Decision: a strip of its own rather than buttons among the actions. All used to sit at the end
 * of the bar and Invert in More. Neither does anything to the files, so neither belongs among Copy
 * and Delete, and both took room the actions needed: All alone pushed the fifth button under the
 * row's edge cue. Up here they are a tap away without costing the actions anything, and the strip
 * is thin on purpose, a line of small text rather than a second bar.
 *
 * All is absent once everything is selected, because then it does nothing: a control that is
 * present and inert teaches people to stop reading the bar. Invert always does something.
 *
 * @param weight what the selection weighs (`4.2 MB`, or `4.2 MB+` when a folder is only a floor),
 *   or null while nothing selected has a figure.
 */
@Composable
internal fun SelectionStrip(
    weight: String?,
    canAll: Boolean,
    onAll: () -> Unit,
    onInvert: () -> Unit,
    /** New inside ›, for one folder held in Tree view; null hides it. See [NewInside]. */
    onNewInside: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(STRIP_HEIGHT)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            weight.orEmpty(),
            fontSize = 10.5.sp,
            color = colors.fg3,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = weight?.let { "Selection weighs $it" } ?: "" },
        )
        onNewInside?.let { StripButton(FiletIcons.NewFolder, "New inside", it) }
        if (canAll) StripButton(FiletIcons.Check, "All", onAll)
        StripButton(FiletIcons.Invert, "Invert", onInvert)
    }
    FadingSeam(Modifier.padding(horizontal = 10.dp))
}

/**
 * A join inside one surface: a 1 dp seam fading out towards both ends, so it reads as a join
 * rather than a rule drawn across. The pill's strip and the side bar's bar both draw it.
 *
 * Bug identified here: it was drawn in lineSoft, which in every dark palette is the pill's own
 * raised colour to the digit, so on a dark phone there was no line at all and the strip ran
 * straight into the buttons. `line` is barely lighter than raised in the dark palettes and far
 * darker in the light ones; the quiet text colour at this strength is the same step in both.
 * That colour is now the kit's seam, so this rule and every other one are the same line.
 */
@Composable
internal fun FadingSeam(modifier: Modifier = Modifier) {
    val seam = Filet.colors.seam
    Spacer(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                androidx.compose.ui.graphics.Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.18f to seam,
                    0.82f to seam,
                    1f to Color.Transparent,
                ),
            ),
    )
}

/** How thin the strip is: one line of small text and its tap target, nothing more. */
internal val STRIP_HEIGHT = 26.dp

/**
 * The selection pill with its action buttons off (Settings > Selection bar > Action buttons): one
 * row with the count, what the selection weighs, the strip's own controls, then More and Clear.
 *
 * For people whose taps select (the Windows-like preset): the pill comes up on every tap, and its
 * buttons repeat the hold menu, which already plays the right click's part. More holds every
 * action, from the same list the buttons come from, so nothing becomes unreachable.
 *
 * Shared by the pill and its preview in Settings, so the preview cannot show a pill the real one
 * does not draw.
 *
 * @param onMore opens More; null draws it inert (the preview).
 */
@Composable
internal fun SlimPillRow(
    count: Int,
    weight: String?,
    canAll: Boolean,
    onAll: () -> Unit,
    onInvert: () -> Unit,
    onMore: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier.padding(start = 4.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            count.toString(),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .padding(start = 10.dp, end = 8.dp)
                .semantics { contentDescription = "$count selected" },
        )
        Text(
            weight.orEmpty(),
            fontSize = 10.5.sp,
            color = colors.fg3,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = weight?.let { "Selection weighs $it" } ?: "" },
        )
        // No New inside here: it is a row in More (SelectionActions, NewInside.ROW_ID), and the
        // slim pill is the count, the size, Select all, Invert, More and Clear, nothing else.
        if (canAll) StripButton(FiletIcons.Check, "All", onAll)
        StripButton(FiletIcons.Invert, "Invert", onInvert)
        FootDivider()
        BarGlyph(FiletIcons.More, "More actions", onMore)
        BarGlyph(FiletIcons.Close, "Clear selection", onClear)
    }
}

@Composable
private fun StripButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.fg2, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = colors.fg2, maxLines = 1)
    }
}

/**
 * The pill's buttons: up to five in equal cells that fit, past five a row that slides. See
 * [PillFit] for the rule and why.
 *
 * Shared by the selection pill and the preview of it in Settings, so the preview cannot show a
 * bar the real one does not draw.
 *
 * @param button draws button `i`; `cell` and `fit` are null when the row slides, where each
 *   button keeps its own width and its name its normal size.
 */
@Composable
internal fun PillButtons(
    labels: List<String>,
    button: @Composable (i: Int, cell: Dp?, fit: LabelFit.Fit?) -> Unit,
) {
    if (PillFit.slides(labels.size)) {
        dev.niccc2007.filet.ui.HScroll(spacing = PILL_BUTTON_GAP) {
            for (i in labels.indices) button(i, null, null)
        }
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widthAt = remember(measurer) {
        { s: String, sp: Float ->
            measurer.measure(s, TextStyle(fontSize = sp.sp), softWrap = false, maxLines = 1).size.width.toFloat()
        }
    }
    BoxWithConstraints {
        with(density) {
            val sidePx = (SQUEEZED_SIDE * 2).roundToPx()
            // the longest label ruins it for everyone
            val widest = labels.maxOfOrNull { widthAt(it, LabelFit.BASE).roundToInt() } ?: 0
            val natural = maxOf(FOOT_BUTTON_MIN.roundToPx(), widest + (FOOT_BUTTON_SIDE * 2).roundToPx())
            val room = if (constraints.hasBoundedWidth) constraints.maxWidth else natural * labels.size * 2
            val cellPx = PillFit.cell(natural, labels.size, PILL_BUTTON_GAP.roundToPx(), room)
            val cell = cellPx.toDp()
            Row(
                Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(PILL_BUTTON_GAP),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                labels.forEachIndexed { i, label ->
                    val fit = LabelFit.of(label, (cellPx - sidePx).toFloat().coerceAtLeast(1f), widthAt)
                    button(i, cell, fit)
                }
            }
        }
    }
}

internal val PILL_BUTTON_GAP = 6.dp

/** A button's own least width and the room either side of its name, as it is drawn unsqueezed. */
internal val FOOT_BUTTON_MIN = 52.dp
internal val FOOT_BUTTON_SIDE = 9.dp

/** The room either side of a name in a squeezed cell: just enough that two names never touch. */
internal val SQUEEZED_SIDE = 2.dp

/**
 * The selection pill's More: the hold menu's own card, opened just above the pill at its right
 * edge, with submenus beside it.
 *
 * Bug identified here: More opened a card of its own design - its own rows, two headings of its
 * own, a dimmed screen - while the hold menu, holding the same actions, was a different card. The
 * same rows looked and behaved two ways depending on which of the two a selection was opened
 * from. Both are [HoldMenuCard] now. The one difference is the icon row: the pill under this card
 * IS that row, so it is not drawn twice, eight dp apart.
 *
 * @param pill the pill's bounds on the screen, in px.
 */
@Composable
internal fun SelectionMoreMenu(
    title: String,
    subtitle: String,
    meta: String?,
    thumb: dev.niccc2007.filet.vfs.VNode?,
    actions: List<SelectionAction>,
    pill: Rect,
    onBlocked: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val subs = rememberSubMenus()
    val gap = with(LocalDensity.current) { PILL_GAP.roundToPx() }
    MenuLayer(subs = subs, onDismiss = onDismiss, onBlocked = onBlocked) { room, layerOnScreen ->
        HoldMenuCard(
            title = title,
            subtitle = subtitle,
            meta = meta,
            thumb = thumb,
            quick = emptyList(),
            rest = actions,
            subs = subs,
            onBlocked = onBlocked,
            onDismiss = onDismiss,
            place = Modifier.overAnchor(
                top = pill.top.roundToInt() - layerOnScreen.y,
                right = pill.right.roundToInt() - layerOnScreen.x,
                gap = gap,
                room = room,
            ),
        )
    }
}
