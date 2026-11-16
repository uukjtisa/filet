package dev.niccc2007.filet.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.tabs.HoldHint
import dev.niccc2007.filet.ui.theme.Filet

// The pieces that let one row of Settings hold a choice and the switch that goes with it.
//
// Decision: a setting that only refines the row above it ("Also while Filet is closed" under
// whether sends ask at all) is a line inside that row, not a row of its own. The Activity page had
// seven Nearby rows and three started-card rows, several of them answering the same question
// from two sides, and a list that long reads as more to decide than there is. Each line keeps its
// own key, so search still finds it and scrolls to the row it sits in.

/** A second choice inside a row: one line under the row's chips, with its own switch. */
@Composable
fun TickLine(
    label: String,
    checked: Boolean,
    /** What it does, shown on hold. See [HoldHint]. */
    hint: String? = null,
    /** The preference this line writes, so search finds it. */
    key: String? = null,
    onChange: (Boolean) -> Unit,
) = HoldHint(hint, key) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(start = 14.dp, end = 14.dp, top = 1.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        CompactSwitch(checked, onChange)
    }
}

/** A line inside a row that does something rather than switching: "Allow" for a permission. */
@Composable
fun ActionLine(text: String, action: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 1.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 11.5.sp, color = colors.fg3, lineHeight = 15.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(
            action,
            fontSize = 12.sp,
            color = colors.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Several small choices that belong to one thing, side by side in one row: the started cards'
 * stay, corner and how many at once. Each is a caption and its chips; they wrap onto a second
 * line only when the screen is too narrow for all of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChoiceGroups(title: String, groups: List<ChoiceGroup>) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 12.sp, color = colors.fg2)
            dev.niccc2007.filet.ui.tabs.HintInfo()
        }
        Spacer(Modifier.height(5.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (g in groups) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(g.caption, fontSize = 11.sp, color = colors.fg3)
                    Spacer(Modifier.width(5.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, colors.lineSoft, RoundedCornerShape(8.dp)),
                    ) {
                        g.options.forEachIndexed { i, opt ->
                            val on = i == g.selected
                            Text(
                                opt,
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                color = if (on) MaterialTheme.colorScheme.onPrimary else colors.fg2,
                                modifier = Modifier
                                    .background(if (on) colors.accent else Color.Transparent)
                                    .clickable { g.onPick(i) }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One of [ChoiceGroups]' choices. */
class ChoiceGroup(val caption: String, val options: List<String>, val selected: Int, val onPick: (Int) -> Unit)
