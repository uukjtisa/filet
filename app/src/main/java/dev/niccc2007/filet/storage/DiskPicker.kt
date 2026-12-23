package dev.niccc2007.filet.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgGroupCard
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VPath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One drive Disk map can read, as the picker shows it.
 *
 * @param mappedAt when its map was last read whole; null when it never was.
 * @param estimateMillis how long a whole read is likely to take; null when there is nothing to go on.
 */
data class PickDrive(
    val path: VPath,
    val name: String,
    val used: Long,
    val total: Long,
    val network: Boolean,
    val mappedAt: Long?,
    val estimateMillis: Long?,
)

/** The picker's words, pure so they are tested off the device. */
object DiskPickWords {
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val UNITS = arrayOf("KB", "MB", "GB", "TB")

    /** "97.4 of 128 GB used": both in the total's unit, the total without a ".0". */
    fun used(used: Long, total: Long): String {
        if (total <= 0L) return "Size not known"
        var unit = 1024.0
        var i = 0
        // gigabytes, because bytes are scary
        while (total / unit >= 1024 && i < UNITS.lastIndex) { unit *= 1024; i++ }
        val t = total / unit
        val u = used.coerceAtLeast(0L) / unit
        val tWords = if (t >= 100 || abs(t - t.roundToLong()) < 0.05) t.roundToLong().toString() else String.format(Locale.US, "%.1f", t)
        val uWords = if (u >= 100) u.roundToLong().toString() else String.format(Locale.US, "%.1f", u)
        return "$uWords of $tWords ${UNITS[i]} used"
    }

    /** The bar's share, 0 to 1. */
    fun share(used: Long, total: Long): Float = if (total <= 0L) 0f else (used.toDouble() / total).toFloat().coerceIn(0f, 1f)

    /** "Mapped 28 Nov", with the year when it is not this one; "Not mapped yet" when never. */
    fun mapped(at: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (at == null || at <= 0L) return "Not mapped yet"
        val day = Instant.ofEpochMilli(at).atZone(zone)
        val sameYear = day.year == Instant.ofEpochMilli(now).atZone(zone).year
        return "Mapped " + (if (sameYear) DAY else DAY_YEAR).format(day)
    }

    /**
     * How long the read is likely to take, said loosely: "about 40 s", "about 3 min". A network
     * drive with no estimate is "minutes, over Wi-Fi", since a share is read folder by folder.
     */
    fun estimate(millis: Long?, network: Boolean): String? {
        val wifi = if (network) ", over Wi-Fi" else ""
        if (millis == null || millis <= 0L) return if (network) "minutes, over Wi-Fi" else null
        val s = (millis + 500) / 1000
        val words = when {
            s < 10 -> "a few seconds"
            s < 60 -> "about ${((s + 5) / 10) * 10} s"
            else -> "about ${(s + 30) / 60} min"
        }
        return words + wifi
    }

    /** A section's count: "3 drives", "1 drive". */
    fun count(n: Int): String = if (n == 1) "1 drive" else "$n drives"

    /** The filled button: "Map Internal storage", "Map USB drive" for "USB drive · Kingston". */
    fun button(name: String): String = "Map " + name.substringBefore(" · ")
}

/**
 * Tools › Disk map (A3): which drive to map, the phone's own and the network's apart, each with
 * how full it is and when it was last read, and whether to skip this question next time.
 *
 * Plain data in, one callback out: the host reads the drives, keeps the choice and opens the map.
 *
 * @param straight whether "Open this drive straight away" starts ticked.
 * @param onMap the drive picked, and whether to open it straight away next time.
 */
@Composable
fun DiskPickerDialog(
    drives: List<PickDrive>,
    straight: Boolean,
    onMap: (VPath, straight: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() }
    // The phone's drives first, then the network's, so the index runs down the dialogue.
    val ordered = remember(drives) { drives.filter { !it.network } + drives.filter { it.network } }
    var at by remember(drives) { mutableIntStateOf(0) }
    var keep by remember(straight) { mutableStateOf(straight) }
    val picked = ordered.getOrNull(at)

    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Storage,
            "Disk map",
            sub = "Pick the drive to map. It is read once; after that every folder answers at once.",
            onClose = onDismiss,
        )
        DlgBody {
            val phone = ordered.filter { !it.network }
            val network = ordered.filter { it.network }
            if (phone.isNotEmpty()) {
                DlgSection("On this phone", action = DiskPickWords.count(phone.size))
                PickGroup(phone, picked, now) { at = ordered.indexOf(it) }
            }
            if (network.isNotEmpty()) {
                DlgSection("Network", action = DiskPickWords.count(network.size))
                PickGroup(network, picked, now) { at = ordered.indexOf(it) }
            }
            if (picked?.network == true) {
                Spacer(Modifier.height(10.dp))
                // PROSE OK: the one fact before a network map starts: it takes minutes, and Stop keeps what was read.
                DlgWarn("A network drive is read over Wi-Fi, folder by folder. A big share takes minutes. Stop is on the strip, and what was read so far stays.")
            }
            DlgSection("Next time")
            DlgTick(on = keep, label = "Open this drive straight away", sub = "Hold Disk map in Tools to choose again.") { keep = !keep }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(picked?.let { DiskPickWords.button(it.name) } ?: "Map", kind = BtnKind.PRIMARY, enabled = picked != null) {
                picked?.let { onMap(it.path, keep) }
            }
        }
    }
}

/** One section's drives in one group card, the seam between each two. */
@Composable
private fun PickGroup(drives: List<PickDrive>, picked: PickDrive?, now: Long, onPick: (PickDrive) -> Unit) {
    val colors = Filet.colors
    DlgGroupCard {
        Column {
            drives.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(thickness = 1.dp, color = colors.seam)
                PickRow(d, on = d == picked, now = now) { onPick(d) }
            }
        }
    }
}

/**
 * A drive as a radio row of the group: `.gr` with `.dot`, its name, "X of Y used", a 4 dp bar,
 * and at the end when it was mapped over the estimate. Picked: the accent at 8% and a 2 dp
 * accent edge on the start side (`.gr.on`), the dot a 5 dp accent ring.
 */
@Composable
private fun PickRow(d: PickDrive, on: Boolean, now: Long, onClick: () -> Unit) {
    val colors = Filet.colors
    val accent = colors.accent
    val tnum = TextStyle(fontFeatureSettings = "tnum")
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (on) Modifier.background(accent.copy(alpha = 0.08f)).drawBehind {
                    drawRect(accent, size = Size(2.dp.toPx(), size.height))
                } else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(16.dp)
                .clip(CircleShape)
                .border(if (on) 5.dp else 1.5.dp, if (on) accent else colors.fg3, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, fontSize = 12.5.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(DiskPickWords.used(d.used, d.total), fontSize = 10.5.sp, color = colors.fg3, style = tnum)
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.high),
            ) {
                Box(Modifier.fillMaxWidth(DiskPickWords.share(d.used, d.total)).fillMaxHeight().background(accent))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(DiskPickWords.mapped(d.mappedAt, now), fontSize = 11.5.sp, color = colors.fg2, textAlign = TextAlign.End)
            DiskPickWords.estimate(d.estimateMillis, d.network)?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, fontSize = 10.sp, color = colors.fg3, style = tnum, textAlign = TextAlign.End)
            }
        }
    }
}
