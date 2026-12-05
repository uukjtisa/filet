package dev.niccc2007.filet.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam

/**
 * Rows that belong together, inside a dialogue: one card, the rows split by the seam.
 * FILET-STANDARD §2.
 *
 * [DlgChecklist]'s box is the same card, so both draw [DlgGroupCard]; a group drawn privately in
 * a dialogue would be a third. A row that is a choice is [DlgTick] or [DlgOption], a card each;
 * this is for rows that are things (a rule and its size, a folder), read together.
 */

private val GROUP = RoundedCornerShape(11.dp)

/**
 * The card itself: `sunken`, 11 dp corners, a 1 dp [edge]. The edge is the `outline` for a group
 * and `lineSoft` for [DlgChecklist], whose box has always been drawn with it.
 */
@Composable
fun DlgGroupCard(
    modifier: Modifier = Modifier,
    edge: Color = MaterialTheme.colorScheme.outline,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(GROUP)
            .background(Filet.colors.sunken)
            .border(1.dp, edge, GROUP),
    ) { content() }
}

/** [items] as rows of one [DlgGroupCard], the seam between each two. */
@Composable
fun <T> DlgGroup(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    val colors = Filet.colors
    DlgGroupCard(modifier) {
        Column {
            items.forEachIndexed { i, item ->
                if (i > 0) HorizontalDivider(thickness = 1.dp, color = colors.seam)
                row(item)
            }
        }
    }
}

/** A worded action under a [DlgGroupRow]'s lines. */
data class DlgRowAction(val label: String, val onClick: () -> Unit)

/**
 * One row of a [DlgGroup]: a [title], a line under it, worded [actions] under that, and an end
 * column of a figure and a quiet line under it (a size and its count).
 *
 * `.gr{padding:10px 11px;gap:10px}`, the actions `.acts span{font-size:11.5px;font-weight:600}`
 * 16 dp apart. Figures are tabular, so a column of sizes lines up down the card.
 */
@Composable
fun DlgGroupRow(
    title: String,
    sub: String? = null,
    end: String? = null,
    endSub: String? = null,
    actions: List<DlgRowAction> = emptyList(),
    lead: (@Composable () -> Unit)? = null,
    endAction: DlgRowAction? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    val tnum = TextStyle(fontFeatureSettings = "tnum")
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        // A row with a lead (a tick, a folder) is one thing to read across, so it is centred, as
        // the mock's `align-items:center` rows are; a row of lines and actions reads from the top.
        verticalAlignment = if (lead != null) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (lead != null) {
            lead()
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 12.5.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface)
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                Text(sub, fontSize = 10.5.sp, lineHeight = 15.sp, color = colors.fg3)
            }
            if (actions.isNotEmpty()) {
                // 3 dp above plus each word's 4 dp of tap room: the mock's 7 dp gap. The words
                // start where the title starts; the tap room is above and below them only.
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (a in actions) {
                        Text(
                            a.label,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = a.onClick)
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
        if (end != null || endSub != null) {
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                if (end != null) {
                    Text(end, fontSize = 11.5.sp, color = colors.fg2, style = tnum, textAlign = TextAlign.End)
                }
                if (endSub != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(endSub, fontSize = 10.sp, color = colors.fg3, style = tnum, textAlign = TextAlign.End)
                }
            }
        }
        if (endAction != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                endAction.label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = endAction.onClick)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * The tick of a row in a [DlgGroup]: `.box{width:16px;height:16px;border-radius:5px;border:1.5px}`,
 * `accent` when on. [DlgChecklist]'s rows draw an 18 dp one of their own, the size its longer
 * lists were tuned to.
 */
@Composable
fun DlgTickBox(on: Boolean) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .size(16.dp)
            .clip(shape)
            .background(if (on) colors.accent else Color.Transparent)
            .border(1.5.dp, if (on) colors.accent else colors.fg3, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
    }
}
