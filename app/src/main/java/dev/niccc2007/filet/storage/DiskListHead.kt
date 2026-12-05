package dev.niccc2007.filet.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.dialogs.PanelPopover
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.dialogs.PanelSide
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The list head's words, apart from drawing them (D1, I1). */
object DiskHeadWords {
    const val NAME = "NAME"
    const val SIZE = "SIZE ▾"
    const val CHANGE = "CHANGE ▾"
    const val COMPARE = "Compare with the map of"
    const val OFF = "Off"
    const val IN_FORCE = "✓"
    val KEEPS = "Filet keeps the last ${MapHistory.KEEP} maps of each drive."

    /** What every share is of: "% OF DOWNLOAD". */
    fun of(folderName: String): String = "% OF " + folderName.uppercase()

    /** The kept map changes are measured from: "SINCE 28 NOV ▾". */
    fun since(label: String): String = "SINCE " + label.uppercase() + " ▾"

    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

    /** A kept map's day: "28 Nov", with the year only when it is another year than [now]'s. */
    fun day(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(at).atZone(zone)
        val sameYear = d.year == Instant.ofEpochMilli(now).atZone(zone).year
        return (if (sameYear) DAY else DAY_YEAR).format(d)
    }

    /**
     * Each kept map's name in the popover, in [kept]'s order. Two walks on one day would read the
     * same, so a day held by more than one map adds the time it finished ("28 Nov · 14:05").
     */
    fun labels(kept: List<MapHistory.Kept>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val days = kept.map { day(it.at, now, zone) }
        val shared = days.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        return kept.mapIndexed { i, k ->
            if (days[i] in shared) days[i] + " · " + TIME.format(Instant.ofEpochMilli(k.at).atZone(zone)) else days[i]
        }
    }
}

/**
 * The head over Disk map's list rows (D1): "NAME … SIZE ▾ · % OF <FOLDER>", 24 dp, small caps in
 * fg3. While Changes is on ([changesFrom] set) it reads "CHANGE ▾ · SINCE <DATE> ▾" (I1), and a
 * tap on the date opens the kept maps of this drive: the one in force ticked, Off to turn Changes
 * off, and how many maps Filet keeps.
 *
 * @param kept this drive's kept maps, newest first ([MapHistory.kept]).
 */
@Composable
fun DiskListHead(
    folderName: String,
    kept: List<MapHistory.Kept>,
    changesFrom: MapHistory.Kept?,
    onChangesFrom: (MapHistory.Kept?) -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .background(MaterialTheme.colorScheme.background)
            .drawBehind { drawRect(colors.seam, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeadCaps(DiskHeadWords.NAME)
        Spacer(Modifier.weight(1f))
        if (changesFrom == null) {
            HeadCaps(DiskHeadWords.SIZE)
            Spacer(Modifier.width(14.dp))
            HeadCaps(DiskHeadWords.of(folderName), modifier = Modifier.weight(1f, fill = false))
        } else {
            HeadCaps(DiskHeadWords.CHANGE)
            Spacer(Modifier.width(10.dp))
            SinceKey(kept, changesFrom, onChangesFrom)
        }
    }
}

/** "SINCE 28 NOV ▾" and the popover it opens, anchored to it. */
@Composable
private fun SinceKey(kept: List<MapHistory.Kept>, changesFrom: MapHistory.Kept, onChangesFrom: (MapHistory.Kept?) -> Unit) {
    val colors = Filet.colors
    var popped by rememberSaveable { mutableStateOf(false) }
    val now = remember(kept, changesFrom) { System.currentTimeMillis() }
    // The map in force names itself even if it has since dropped out of the kept five.
    val shown = if (kept.any { it.id == changesFrom.id }) kept else listOf(changesFrom) + kept
    val labels = DiskHeadWords.labels(shown, now)
    val inForce = labels[shown.indexOfFirst { it.id == changesFrom.id }]
    Box {
        HeadCaps(
            DiskHeadWords.since(inForce),
            ink = colors.good,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { popped = true }.padding(horizontal = 2.dp, vertical = 4.dp),
        )
        if (popped) {
            PanelPopover(side = PanelSide.BELOW, onDismiss = { popped = false }, heading = DiskHeadWords.COMPARE) {
                shown.forEachIndexed { i, k ->
                    PanelRow(
                        label = labels[i],
                        tint = colors.accent,
                        on = null,
                        value = if (k.id == changesFrom.id) DiskHeadWords.IN_FORCE else null,
                    ) {
                        popped = false
                        onChangesFrom(k)
                    }
                }
                PanelRule()
                PanelRow(label = DiskHeadWords.OFF, tint = colors.accent, on = null) {
                    popped = false
                    onChangesFrom(null)
                }
                Text(
                    DiskHeadWords.KEEPS,
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                    modifier = Modifier.padding(start = 17.dp, end = 17.dp, top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun HeadCaps(text: String, ink: Color = Filet.colors.fg3, modifier: Modifier = Modifier) {
    Text(text, fontSize = 9.5.sp, letterSpacing = 0.9.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
