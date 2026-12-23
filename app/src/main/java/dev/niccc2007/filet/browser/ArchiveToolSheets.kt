package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPlace
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgStatus
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.StatusTone
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.CheckReport
import dev.niccc2007.filet.vfs.provider.PartPaths
import dev.niccc2007.filet.vfs.provider.SplitSet
import dev.niccc2007.filet.vfs.provider.SplitTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The split archive tools' sheets (archive tools mock §4, §6, §7). Each one is a [Dialog.ArchiveTool]
 * and carries what it was opened with, so Change can close it for the folder pick and open it
 * again with everything chosen still chosen.
 */
sealed interface ArchiveSheet {

    /** Merge parts: [set] into one archive named [name] in [into]. */
    data class Merge(val set: SplitSet, val into: VPath, val name: String, val deleteParts: Boolean = false) : ArchiveSheet

    /**
     * Split into parts: [source] (an archive, or a part of [set], its OS path) cut into parts in [into].
     * [preset] is an index into [PartSizes.PRESETS], or null for the typed [custom] size in MB.
     */
    data class Split(
        val source: String,
        val set: SplitSet?,
        val totalBytes: Long,
        val into: VPath,
        val preset: Int?,
        val custom: String = "",
        val deleteOriginal: Boolean = false,
    ) : ArchiveSheet

    /** What a Check found. [sub] names the archive: "backup.7z · 4 parts". */
    data class Report(val report: CheckReport, val sub: String) : ArchiveSheet
}

@Composable
fun ArchiveToolSheet(vm: BrowserViewModel, sheet: ArchiveSheet) {
    when (sheet) {
        is ArchiveSheet.Merge -> MergeSheet(vm, sheet)
        is ArchiveSheet.Split -> SplitSheet(vm, sheet)
        is ArchiveSheet.Report -> CheckReportSheet(sheet, vm::dismissDialog)
    }
}

/** Merge parts (mock §4). The parts stay unless the tick is on, and then only after a whole read-back. */
@Composable
private fun MergeSheet(vm: BrowserViewModel, s: ArchiveSheet.Merge) {
    val set = s.set
    // SplitSet.totalBytes asks the disk for each part's length, so it is read once, not per frame.
    val total = remember(set) { set.totalBytes }
    val suffix = remember(set) { set.archiveName.removePrefix(Archives.baseName(set.archiveName)) }
    var name by remember(s) { mutableStateOf(s.name) }
    var delete by remember(s) { mutableStateOf(s.deleteParts) }
    val dir = remember(s.into) { vm.osPathOf(s.into) }
    val free by produceState(-1L, dir) { value = withContext(Dispatchers.IO) { dir?.let { PartPaths.freeBytes(it) } ?: -1L } }
    val problem = remember(name, dir) { SplitWords.nameProblem(name, suffix) { dir != null && PartPaths.exists(PartPaths.inside(dir, it)) } }
    val place = remember(s.into) { vm.placeWords(s.into) }
    Dlg(onDismiss = vm::dismissDialog, dismissOnScrim = false) {
        DlgHeader(
            FiletIcons.Parts, "Merge parts",
            sub = "${set.archiveName} · ${set.parts.size} parts · ${humanSize(total)}",
            onClose = vm::dismissDialog,
        )
        DlgBody {
            DlgField("Merged archive", name, { name = it }, suffix = suffix, error = problem)
            DlgPlace("Saves to", place) { vm.changeArchiveToolPlace(s.copy(name = name, deleteParts = delete)) }
            DlgTick(delete, "Delete the parts after merging", sub = "Only once the merged archive reads back whole. They go to the bin.") { delete = !delete }
            if (free >= 0) DlgCaption(SplitWords.spaceLine(total, free))
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = vm::dismissDialog)
            DlgBtn(
                "Merge", kind = BtnKind.PRIMARY,
                enabled = problem == null && dir != null && (free < 0 || free >= total),
            ) { vm.runMerge(set, PartPaths.inside(dir!!, name.trim() + suffix), delete) }
        }
    }
}

/** Split into parts (mock §6): any archive, or a set cut again at another size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SplitSheet(vm: BrowserViewModel, s: ArchiveSheet.Split) {
    var preset by remember(s) { mutableStateOf(s.preset) }
    var custom by remember(s) { mutableStateOf(s.custom) }
    var delete by remember(s) { mutableStateOf(s.deleteOriginal) }
    val partBytes = preset?.let { PartSizes.PRESETS[it].second } ?: PartSizes.bytesOf(custom, PartSizes.Unit.MB_UNIT)
    val dir = remember(s.into) { vm.osPathOf(s.into) }
    val plan by produceState<SplitTools.SplitPlan?>(null, partBytes, dir, delete) {
        value = if (partBytes == null || dir == null) null else withContext(Dispatchers.IO) {
            // cut it up and label the pieces
            runCatching { PartPaths.plan(s.source, s.set, partBytes, dir, delete) }.getOrNull()
        }
    }
    val free by produceState(-1L, dir) { value = withContext(Dispatchers.IO) { dir?.let { PartPaths.freeBytes(it) } ?: -1L } }
    val place = remember(s.into) { vm.placeWords(s.into) }
    val tooBig = partBytes != null && partBytes >= s.totalBytes
    val name = s.set?.archiveName ?: PartPaths.nameOf(s.source)
    Dlg(onDismiss = vm::dismissDialog, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Parts, "Split into parts", sub = "$name · ${humanSize(s.totalBytes)}", onClose = vm::dismissDialog)
        DlgBody {
            DlgSection("Part size")
            FlowRow(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PartSizes.PRESETS.forEachIndexed { i, (label, _) -> DlgChip(label, on = preset == i, mono = true) { preset = i } }
                DlgChip("Custom", on = preset == null) { preset = null }
            }
            if (preset == null) {
                DlgField(
                    "Custom size", custom, { custom = it }, numeric = true, suffix = "MB",
                    error = if (custom.isNotBlank() && partBytes == null) "A size above 0." else null,
                )
            }
            when {
                tooBig -> DlgCaption("That is one part: ${humanSize(s.totalBytes)} fits in a part of that size.")
                plan != null -> DlgCaption(SplitWords.partsLine(plan!!.parts))
            }
            DlgPlace("Saves to", place) {
                vm.changeArchiveToolPlace(s.copy(preset = preset, custom = custom, deleteOriginal = delete))
            }
            DlgTick(
                delete,
                if (s.set != null) "Delete the old parts after splitting" else "Delete the original after splitting",
                // Old parts of the same names are replaced in place by the new ones, which no bin
                // stands in for; anything else goes to the bin.
                sub = if (plan?.replacing == true) "Only once the parts read back whole. The new parts take their place." else "Only once the parts read back whole. They go to the bin.",
            ) { delete = !delete }
            if (free >= 0) DlgCaption(SplitWords.spaceLine(s.totalBytes, free))
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = vm::dismissDialog)
            DlgBtn(
                "Split", kind = BtnKind.PRIMARY,
                enabled = partBytes != null && !tooBig && plan != null && (free < 0 || free >= s.totalBytes),
            ) { vm.runSplit(s.source, partBytes!!, dir!!, delete) }
        }
    }
}

/** What a Check found (mock §7): one line per kind of finding, the colour the verdict. */
@Composable
private fun CheckReportSheet(s: ArchiveSheet.Report, onClose: () -> Unit) {
    Dlg(onDismiss = onClose) {
        DlgHeader(FiletIcons.Verify, "Check", sub = s.sub, onClose = onClose)
        DlgBody {
            for ((tone, text) in SplitWords.reportLines(s.report)) DlgStatus(tone, text)
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Close", fill = false, onClick = onClose)
        }
    }
}

/**
 * The note above a split archive's listing (mock §3): what it is, Merge, and a fold that turns it
 * into the path bar's parts pill for every split archive until the pill is tapped. Never drawn for
 * a set with a part missing: that set has a warning instead, and the warning never folds.
 */
@Composable
fun SplitNote(set: SplitSet, onMerge: () -> Unit, onFold: () -> Unit) {
    val colors = Filet.colors
    val total = remember(set) { set.totalBytes }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(colors.sunken)
            .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(FiletIcons.Parts, null, tint = colors.fg2, modifier = Modifier.size(14.dp))
        Text(
            SplitWords.noteLine(set.parts.size, total),
            fontSize = 11.5.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "Merge",
            fontSize = 11.5.sp, color = colors.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.sel)
                .clickable(onClick = onMerge)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Icon(
            FiletIcons.CaretUp, "Fold into the path bar", tint = colors.fg3,
            modifier = Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onFold).padding(5.dp),
        )
    }
}

/** The sentences the split archive surfaces share, pure so they can be tested. */
object SplitWords {
    /** "Stays split at 300 MB a part. Copies of the old parts sent elsewhere will not fit the new ones." */
    fun rebuildLine(partBytes: Long?): String {
        val at = partBytes?.let { "Stays split at ${humanSize(it)} a part." } ?: "Stays split the way it is."
        // we warned you. in writing
        return "$at Copies of the old parts sent elsewhere will not fit the new ones."
    }

    /** "Needs 1.2 GB free · 9.8 GB free here", or what is short when it does not fit. */
    fun spaceLine(need: Long, free: Long): String =
        if (free >= need) "Needs ${humanSize(need)} free · ${humanSize(free)} free here"
        else "Needs ${humanSize(need)} free and there is ${humanSize(free)} here. Make room first."

    /** The note's words: "Split archive · 4 parts · 1.2 GB". */
    fun noteLine(parts: Int, bytes: Long): String = "Split archive · $parts parts · ${humanSize(bytes)}"

    /** "2 parts: backup.7z.001, backup.7z.002", or the first and last of a long set. */
    fun partsLine(names: List<String>): String = when {
        names.size <= 3 -> "${names.size} ${if (names.size == 1) "part" else "parts"}: ${names.joinToString(", ")}"
        else -> "${names.size} parts: ${names.first()} … ${names.last()}"
    }

    /** Why [name] + [suffix] cannot be the merged archive's name, or null when it can. */
    fun nameProblem(name: String, suffix: String, taken: (String) -> Boolean): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "The archive needs a name."
            // naming a file dot dot. come on
            n.contains('/') || n == "." || n == ".." -> "A name can't be . or .. or hold a /."
            taken(n + suffix) -> "${n + suffix} is already there."
            else -> null
        }
    }

    /** The report's lines, one per kind of finding, in the order they matter. */
    fun reportLines(r: CheckReport): List<Pair<StatusTone, String>> = buildList {
        r.unreadable?.let { add(StatusTone.BAD to it) }
        if (r.unreadable == null) {
            if (r.files == 0 && r.damaged.isEmpty()) {
                add(StatusTone.QUIET to "There are no files in it.")
            } else if (r.intact > 0 || r.damaged.isEmpty()) {
                add(StatusTone.GOOD to "${r.intact} ${if (r.intact == 1) "file" else "files"} read back whole")
            }
            if (r.damaged.isNotEmpty()) add(StatusTone.BAD to "${r.damaged.size} damaged: ${listed(r.damaged)}")
            if (r.locked > 0) {
                add(StatusTone.QUIET to "${r.locked} locked: ${if (r.locked == 1) "it needs" else "they need"} the password to be checked")
            }
            r.stoppedAt?.let { add(StatusTone.WARN to "The archive breaks in $it, so nothing after it could be read") }
        }
        if (r.missingParts.isNotEmpty()) {
            add(StatusTone.WARN to "${if (r.missingParts.size == 1) "Missing part" else "Missing parts"}: ${r.missingParts.joinToString(", ")}")
        }
    }

    /** Up to five names, then how many more. */
    private fun listed(names: List<String>): String =
        if (names.size <= 5) names.joinToString(", ") else names.take(5).joinToString(", ") + " and ${names.size - 5} more"
}
