package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.ConfirmDialog
import dev.niccc2007.filet.browser.EntryFormat
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.TimeOfDay
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.tabs.InfoDot
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode

/** A question one of the buttons asks before it does something that can't be taken back. */
internal enum class ApkAsk(val title: String, val body: String, val confirm: String) {
    RESET(
        "Reset the workspace?",
        "", // ApkWorkWords.resetBody, with the count and the APK's name.
        "Reset",
    ),
    DELETE(
        "Delete the workspace?",
        "Your changes in it are deleted too. The APK stays, and so does anything built from it.",
        "Delete",
    ),
}

/**
 * The APK screen's Tools: Full edit, the workspace an APK is taken apart into, and Quick changes,
 * made straight to the APK. Install is not here: it is the card pinned at the foot of the screen
 * ([ApkInstallCard]), so it is in reach from anywhere on it.
 *
 * Bug identified here: the section was a chain of steps, decompile, edit manifest, rebuild, that
 * read as one way through, while the manifest edit worked on the APK and the rest on a copy of it.
 * Which file an edit went to was never said, and a rebuild could carry a manifest edit nobody
 * remembered making.
 */
@Composable
internal fun ApkWorkSection(vm: BrowserViewModel, node: VNode) {
    val works = vm.apkWorks
    val all by works.works.collectAsState()
    val busyWith by works.busyWith.collectAsState()
    val w = all[node.path.toString()] ?: ApkWork()
    var ask by remember(node.path) { mutableStateOf<ApkAsk?>(null) }
    LaunchedEffect(node.path) { works.look(node) }
    val date = workDate(vm)
    val off = works.blocked(node)
    val busy = busyWith?.let { b -> if (b.path == node.path) "One step at a time" else "Filet is working on ${b.name}" }

    Column(Modifier.fillMaxWidth()) {
        Fold("Full edit", ApkWorkWords.fullEdit(w), info = ApkWorkInfo.FULL_EDIT, startOpen = true) {
            val run = w.running?.takeIf { it.step == ApkStep.DECOMPILE || it.step == ApkStep.RESET || it.step == ApkStep.REBUILD }
            val failed = w.failed[ApkStep.DECOMPILE] ?: w.failed[ApkStep.RESET] ?: w.failed[ApkStep.REBUILD]
            ApkToolRow(FiletIcons.Dex, "Workspace", ApkWorkInfo.WORKSPACE, ApkWorkWords.workspace(w, date), off, run, failed, works::cancel) {
                when {
                    w.stale -> InfoChip("Delete", ApkWorkInfo.DELETE, busy, vm::toast, ChipKind.BAD) { ask = ApkAsk.DELETE }
                    w.workspace -> {
                        InfoChip("Edit", ApkWorkInfo.EDIT, null, vm::toast, ChipKind.MAIN) { vm.openApkFolder(node) }
                        InfoChip("Reset", ApkWorkInfo.RESET, busy, vm::toast) { ask = ApkAsk.RESET }
                        InfoChip("Delete", ApkWorkInfo.DELETE, busy, vm::toast, ChipKind.BAD) { ask = ApkAsk.DELETE }
                    }
                    else -> ActionChip("Decompile", busy, vm::toast, ChipKind.MAIN) { works.decompile(node) }
                }
            }
        }
        Fold("Quick changes", ApkWorkWords.quick(w, date), info = ApkWorkInfo.QUICK, startOpen = true) {
            ApkToolRow(
                FiletIcons.Rename, "Edit manifest", ApkWorkInfo.MANIFEST, ApkWorkWords.manifest(node.name, w), off,
                w.running?.takeIf { it.step == ApkStep.MANIFEST }, w.failed[ApkStep.MANIFEST], works::cancel,
            ) {
                ActionChip("Edit", busy, vm::toast) { vm.editManifest(node) }
            }
            Divider()
            ApkToolRow(
                FiletIcons.Key, "Sign as-is", ApkWorkInfo.SIGN, ApkWorkWords.signed(w, date), off,
                w.running?.takeIf { it.step == ApkStep.SIGN }, w.failed[ApkStep.SIGN], works::cancel,
            ) {
                val signed = w.signed
                if (signed != null) {
                    ActionChip("Open", null, vm::toast) { vm.openApkOver(signed) }
                    ActionChip("Again", busy, vm::toast) { works.sign(node) }
                    ActionChip("Delete", busy, vm::toast, ChipKind.BAD) {
                        vm.confirmDeleteOf(listOf(signed)) { works.dropped(node, ApkStep.SIGN) }
                    }
                } else {
                    ActionChip("Sign as-is", busy, vm::toast) { works.sign(node) }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    ask?.let { a ->
        ConfirmDialog(
            title = a.title,
            body = if (a == ApkAsk.RESET) ApkWorkWords.resetBody(w.changes, node.name) else a.body,
            confirm = a.confirm,
            destructive = true,
            onDismiss = { ask = null },
            sub = when (a) {
                ApkAsk.DELETE -> w.copy?.takeIf { it.bytes > 0 }?.let { humanSize(it.bytes) }
                ApkAsk.RESET -> null
            },
        ) {
            when (a) {
                ApkAsk.RESET -> works.reset(node)
                ApkAsk.DELETE -> works.deleteCopy(node)
            }
        }
    }
}

/**
 * One tool: its name, what it holds, and its buttons. While it runs, how far along it is and Cancel
 * stand where the buttons were. What went wrong last time stays under it until it is tried again.
 */
@Composable
internal fun ApkToolRow(
    icon: ImageVector,
    label: String,
    info: String,
    line: ApkWorkWords.Line,
    off: String?,
    run: ApkWork.Run?,
    failed: String?,
    onCancel: () -> Unit,
    oneLine: Boolean = false,
    buttons: @Composable () -> Unit,
) {
    val colors = Filet.colors
    val dim = off != null
    if (oneLine) {
        // The pinned card's row: its line and its buttons side by side, one line tall.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (dim) colors.fg3.copy(alpha = 0.45f) else colors.accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 12.5.sp, color = if (dim) colors.fg3.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(2.dp))
                    InfoDot(info)
                }
                Text(
                    off ?: line.text,
                    fontSize = 10.sp,
                    lineHeight = 13.5.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = when {
                        off != null || line.tone == ApkWorkWords.Tone.WHY -> colors.warn
                        line.tone == ApkWorkWords.Tone.HOLDS -> colors.fg2
                        else -> colors.fg3
                    },
                )
            }
            if (off == null) {
                Spacer(Modifier.width(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(
            icon, null,
            tint = if (dim) colors.fg3.copy(alpha = 0.45f) else colors.accent,
            modifier = Modifier.padding(top = 1.dp).size(17.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    fontSize = 12.5.sp,
                    color = if (dim) colors.fg3.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(2.dp))
                InfoDot(info)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                off ?: line.text,
                fontSize = 10.sp,
                lineHeight = 13.5.sp,
                color = when {
                    off != null || line.tone == ApkWorkWords.Tone.WHY -> colors.warn
                    line.tone == ApkWorkWords.Tone.HOLDS -> colors.fg2
                    else -> colors.fg3
                },
            )
            if (off != null) return@Column
            if (run != null) {
                Spacer(Modifier.height(7.dp))
                val bar = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                val f = run.fraction
                if (f == null || run.stopping) LinearProgressIndicator(bar, color = colors.accent, trackColor = colors.high)
                else LinearProgressIndicator({ f }, bar, color = colors.accent, trackColor = colors.high)
                Spacer(Modifier.height(7.dp))
                ActionChip("Cancel", if (run.stopping) "Stopping" else null, {}) { onCancel() }
                return@Column
            }
            failed?.let {
                Spacer(Modifier.height(3.dp))
                Text(it, fontSize = 10.5.sp, lineHeight = 14.sp, color = colors.bad)
            }
            FlowRow(
                Modifier.padding(top = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { buttons() }
        }
    }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Filet.colors.seam))
}

/** Named days and the hour, whichever way the lists are set to write a date: how APK work says when. */
@Composable
internal fun workDate(vm: BrowserViewModel): (Long) -> String {
    val display by vm.prefs.entry.collectAsState()
    val h24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val timed = display.copy(
        relative = true,
        time = if (display.time == TimeOfDay.OFF) (if (h24) TimeOfDay.H24 else TimeOfDay.H12) else display.time,
    )
    return { EntryFormat.date(it, timed).replace(EntryFormat.TIME_JOINT, " ") }
}

internal enum class ChipKind { PLAIN, MAIN, BAD }

/**
 * @param blocked why this action cannot run, or null when it can.
 *
 * A blocked chip is greyed **and still tappable**, and tapping it says why. A phone has no
 * hover, so a plain disabled control is a dead end - whoever is holding it is left to guess what makes it
 * come back, which is the complaint this whole gate exists for.
 */
@Composable
internal fun ActionChip(
    text: String,
    blocked: String?,
    onBlocked: (String) -> Unit,
    kind: ChipKind = ChipKind.PLAIN,
    onClick: () -> Unit,
) = InfoChip(text, null, blocked, onBlocked, kind, onClick)

/**
 * [ActionChip] with its own circle after the word, saying what it does. The circle takes its own
 * tap, so reading what a button does never does it; Reset and Delete still ask first, for the tap
 * that misses the circle.
 */
@Composable
internal fun InfoChip(
    text: String,
    info: String?,
    blocked: String?,
    onBlocked: (String) -> Unit,
    kind: ChipKind = ChipKind.PLAIN,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val enabled = blocked == null
    val shape = RoundedCornerShape(7.dp)
    val main = kind == ChipKind.MAIN && enabled
    val ink = when {
        !enabled -> colors.fg3.copy(alpha = 0.55f)
        main -> MaterialTheme.colorScheme.onPrimary
        kind == ChipKind.BAD -> colors.bad
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier
            .clip(shape)
            .border(1.dp, if (main) colors.accent else colors.lineSoft, shape)
            .background(if (main) colors.accent else if (enabled) colors.high else colors.sunken)
            .clickable { if (blocked == null) onClick() else onBlocked(blocked) }
            .padding(start = 11.dp, end = if (info != null) 6.dp else 11.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 11.5.sp, fontWeight = if (main) FontWeight.SemiBold else FontWeight.Normal, color = ink)
        if (info != null) {
            Spacer(Modifier.width(2.dp))
            InfoDot(info, tint = if (main) ink else if (kind == ChipKind.BAD) colors.bad else null)
        }
    }
}
