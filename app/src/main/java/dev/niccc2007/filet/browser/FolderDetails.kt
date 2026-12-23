package dev.niccc2007.filet.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.ui.dialogs.DlgKv
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/**
 * The folder rows of the Details sheet: what is inside, how big, and the biggest thing in it.
 *
 * Reads the size engine like every other folder figure, so the sheet and the row beside it can
 * never disagree. Draws at once from the folder's record and never waits: opening the sheet asks
 * for what is due beneath the folder (never a network folder, which waits for Measure now), and
 * the rows move as the figure does. See [FolderSheet] for what each state shows.
 */
@Composable
fun FolderFacts(node: VNode) {
    val context = LocalContext.current
    val engine = remember { FiletApp.graphOf(context).sizes.engine }
    val unasked = remember(node.path) { engine.measuresUnasked(node.path) }
    val total by remember(node.path) { engine.watch(node.path) }.collectAsState()
    LaunchedEffect(node.path) { if (unasked) engine.ask(node.path) }
    val (tally, listedAt) = remember(node.path, total) { engine.tally(node.path) } ?: (null to 0L)

    // adding up folders. my favourite hell
    when (val v = FolderSheet.of(total, tally, listedAt, unasked, System.currentTimeMillis())) {
        is FolderSheet.Sheet.Measuring -> {
            val soFar = v.soFar ?: FolderTally.EMPTY
            StatusKv("Contains", if (soFar.files + soFar.folders == 0L) "…" else FolderSizes.contentsLine(soFar) + "…", "Measuring…", Tone.BUSY)
            StatusKv("Size", if (soFar.bytes == 0L) "…" else "${humanSize(soFar.bytes)} so far", null, Tone.BUSY)
        }
        is FolderSheet.Sheet.Shown -> {
            Rows(v.tally, v.floor, v.status, v.tone)
            if (v.offer) MeasureAction(remote = !unasked) { engine.remeasure(node.path) }
        }
        is FolderSheet.Sheet.Empty -> if (v.offer) MeasureAction(remote = !unasked) { engine.remeasure(node.path) }
    }
}

internal enum class Tone { BUSY, OK, QUIET }

/** What the folder rows of Details say for each state of the folder's figure. Pure, so tested. */
internal object FolderSheet {
    sealed interface Sheet {
        /** Nothing complete yet; a measure is running. [soFar] is what it has read. */
        data class Measuring(val soFar: FolderTally?) : Sheet

        data class Shown(val tally: FolderTally, val floor: Boolean, val status: String, val tone: Tone, val offer: Boolean) : Sheet

        /** No figure, nothing running; [offer] the button. */
        data class Empty(val offer: Boolean) : Sheet
    }

    internal fun of(total: FolderTotal, tally: FolderTally?, listedAt: Long, unasked: Boolean, now: Long): Sheet = when (total) {
        FolderTotal.Unknown -> tally?.let { Sheet.Shown(it, floor = true, status = "Not measured", tone = Tone.QUIET, offer = true) } ?: Sheet.Empty(offer = true)
        is FolderTotal.Confirming -> Sheet.Measuring(tally)
        is FolderTotal.AtLeast -> tally?.let {
            val why = if (it.unreadable > 0) "Not confirmed: ${FolderSizes.plural(it.unreadable.toLong(), "folder")} could not be read" else "Not confirmed: some files gave no size"
            Sheet.Shown(it, floor = true, status = why, tone = Tone.QUIET, offer = true)
        } ?: Sheet.Empty(offer = true)
        is FolderTotal.LastKnown -> tally?.let {
            val status = "Measured ${ago(listedAt, now)}" + if (total.checking) " · Checking…" else ""
            Sheet.Shown(it, floor = false, status = status, tone = if (total.checking) Tone.BUSY else Tone.QUIET, offer = !total.checking)
        } ?: Sheet.Measuring(null)
        is FolderTotal.Settled -> tally?.let { Sheet.Shown(it, floor = false, status = "Confirmed", tone = Tone.OK, offer = false) } ?: Sheet.Measuring(null)
    }

    internal fun ago(at: Long, now: Long): String {
        if (at <= 0L) return "earlier"
        // no negative time please
        val s = (now - at).coerceAtLeast(0L) / 1000
        return when {
            s < 60 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }
}

@Composable
private fun Rows(t: FolderTally, floored: Boolean, status: String, tone: Tone) {
    val floor = if (floored) "at least " else ""
    StatusKv("Contains", floor + FolderSizes.contentsLine(t), status, tone)
    DlgKv("Directly", FolderSizes.directLine(t))
    DlgKv("Size", "$floor${humanSize(t.bytes)}  (${FolderSizes.grouped(t.bytes)} bytes)")
    // Pre-empts the report that Filet and the system Storage screen disagree: they measure
    // different things, and both are right.
    Text(
        "Sum of file sizes; system Storage counts disk blocks.",
        fontSize = 10.5.sp,
        lineHeight = 15.sp,
        color = Filet.colors.fg3,
        modifier = Modifier.padding(start = 110.dp, bottom = 4.dp),
    )
    if (t.partial) DlgKv("Unreadable", FolderSizes.plural(t.unreadable.toLong(), "folder"))
    t.largestName?.takeIf { t.largestBytes > 0 }?.let {
        DlgKv("Largest", "$it${if (t.largestIsDir) "/" else ""}  ·  ${humanSize(t.largestBytes)}")
    }
}

/** A [DlgKv] with a state line under the value. Same column widths, so the sheet stays aligned. */
@Composable
private fun StatusKv(key: String, value: String, status: String?, tone: Tone) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(key, fontSize = 12.sp, color = colors.fg3, modifier = Modifier.width(96.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            if (status != null) {
                Text(
                    status,
                    fontSize = 10.5.sp,
                    color = when (tone) {
                        Tone.BUSY -> colors.accent
                        Tone.OK -> colors.good
                        Tone.QUIET -> colors.fg3
                    },
                )
            }
        }
    }
}

@Composable
private fun MeasureAction(remote: Boolean, onClick: () -> Unit) {
    Text(
        // A network folder is read only when asked: each folder is a round trip over the network.
        if (remote) "Measure now (reads every folder over the network)" else "Measure again (reads every folder)",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 110.dp, top = 2.dp).clickable(onClick = onClick).padding(vertical = 3.dp),
    )
}

