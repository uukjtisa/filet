package dev.niccc2007.filet.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.ui.downCue

/** One row of a [DlgChecklist]: what it is, and a quiet detail beside it (a size, "Folder"). */
data class DlgCheckItem(
    val label: String,
    val detail: String? = null,
    val icon: ImageVector? = null,
    /**
     * A line under the name, in warn ink, for a row that will not go the way the rest do: the
     * delete question's "Bigger than this drive's bin: deleted for good". Said before anything
     * is pressed.
     */
    val why: String? = null,
)

/**
 * The decisions behind [DlgChecklist], pure so they are tested off the device.
 *
 * Decision: All and None act on the rows on show. With a search typed, None unticks what was
 * found and nothing else, which is the point of searching a list before a delete: find the ones
 * to keep and take them out. Ticks outlive the search, so clearing it shows them still out.
 */
object CheckList {
    /** Below this many rows the list is short enough to read; search is offered from here. */
    const val SEARCH_FROM = 8

    /** The rows whose label holds [query], ignoring case; every row when it is blank. */
    fun shown(labels: List<String>, query: String): List<Int> {
        val q = query.trim()
        if (q.isEmpty()) return labels.indices.toList()
        return labels.indices.filter { labels[it].contains(q, ignoreCase = true) }
    }

    /** Whether every row on show is ticked (and there is one). */
    fun allOn(picked: Set<Int>, shown: List<Int>): Boolean = shown.isNotEmpty() && shown.all { it in picked }

    /** All on the rows on show, or, when they are all on already, all off. */
    fun flip(picked: Set<Int>, shown: List<Int>): Set<Int> =
        if (allOn(picked, shown)) picked - shown.toSet() else picked + shown

    /** The count above the list. */
    fun count(picked: Int, total: Int): String = if (picked == total) "All $total ticked" else "$picked of $total ticked"
}

/**
 * A list to tick, inside a dialogue: a count with All or None, a search for long lists, and the
 * rows in a box of their own height that scrolls, so a hundred files are a list and not a page.
 *
 * Compact rows rather than [DlgTick]'s: a DlgTick is a choice with a sentence under it, and a
 * hundred of them would be a hundred cards. Here each row is one line - the tick, the name, the
 * detail - and the whole line is the target, as with DlgTick.
 */
@Composable
fun DlgChecklist(
    items: List<DlgCheckItem>,
    picked: Set<Int>,
    onPicked: (Set<Int>) -> Unit,
    findHint: String = "Find a name",
    maxHeight: Dp = 300.dp,
) {
    val colors = Filet.colors
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val labels = remember(items) { items.map { it.label } }
    val shown = remember(labels, query) { CheckList.shown(labels, query) }
    val shape = RoundedCornerShape(11.dp)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(CheckList.count(picked.size, items.size), fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f))
            if (items.size >= CheckList.SEARCH_FROM) {
                Icon(
                    FiletIcons.Search,
                    if (finding) "Close the search" else "Find a name",
                    tint = if (finding) colors.accent else colors.fg2,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable {
                            finding = !finding
                            if (!finding) query = ""
                        }
                        .padding(7.dp),
                )
            }
            SmallBtn(if (CheckList.allOn(picked, shown)) "None" else "All") { onPicked(CheckList.flip(picked, shown)) }
        }
        if (finding) DlgField("", query, { query = it }, hint = findHint, tight = true)
        if (finding) Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .clip(shape)
                .background(colors.sunken)
                .border(1.dp, colors.lineSoft, shape),
        ) {
            if (shown.isEmpty()) {
                Text("No name has “${query.trim()}” in it", fontSize = 12.sp, color = colors.fg3, modifier = Modifier.padding(12.dp))
            } else {
                val listed = androidx.compose.foundation.lazy.rememberLazyListState()
                LazyColumn(Modifier.downCue(listed), state = listed) {
                    itemsIndexed(shown, key = { _, i -> i }) { n, i ->
                        if (n > 0) HorizontalDivider(thickness = 1.dp, color = colors.seam)
                        CheckLine(items[i], on = i in picked) { onPicked(if (i in picked) picked - i else picked + i) }
                    }
                }
            }
        }
        if (query.isNotBlank() && shown.isNotEmpty() && shown.size < items.size) {
            DlgCaption("All and None act on the ${shown.size} found")
        }
    }
}

/** One line of the list: the tick, the name, the detail. */
@Composable
private fun CheckLine(item: DlgCheckItem, on: Boolean, onToggle: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (on) colors.accent else Color.Transparent)
                .border(1.5.dp, if (on) colors.accent else MaterialTheme.colorScheme.outline, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.width(10.dp))
        item.icon?.let {
            Icon(it, null, tint = colors.fg3, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.label,
                fontSize = 13.sp,
                color = if (on) MaterialTheme.colorScheme.onSurface else colors.fg3,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            item.why?.let {
                Spacer(Modifier.height(1.dp))
                Text(it, fontSize = 10.5.sp, color = colors.warn, lineHeight = 14.sp)
            }
        }
        item.detail?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, fontSize = 11.sp, color = colors.fg3, maxLines = 1)
        }
    }
}
