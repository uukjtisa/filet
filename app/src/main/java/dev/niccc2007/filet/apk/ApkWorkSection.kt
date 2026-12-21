package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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

/** What each step's circle says. */
private object ApkWorkInfo {
    const val CHAIN = "Change what is inside this APK and build a new one from it. The steps work on one working copy that Filet keeps for this APK; the APK itself is never changed."
    const val COPY = "A folder that holds this APK's parts so they can be edited. Decompile turns its code into smali you can read and change. Editing only the manifest doesn't need it."
    const val EDIT = "Change the manifest, which declares the app's name, permissions and screens, or the smali code once it is decompiled. Changes stay in the working copy until you rebuild."
    const val REBUILD = "Builds a new APK from the working copy and signs it with Filet's key, so Android will install it. It is saved beside this one; this APK stays as it is."
    const val SIGN = "Signs this APK exactly as it is, with Filet's key, as a new file beside it. For an APK with no signature, or whose signature Android rejects. What's inside doesn't change."
}

/** A question one of the buttons asks before it does something that can't be taken back. */
private enum class ApkAsk(val title: String, val body: String, val confirm: String) {
    AGAIN(
        "Decompile again?",
        "The code and files in the working copy are replaced, along with your changes to them. An edited manifest is kept.",
        "Decompile again",
    ),
    DELETE(
        "Delete the working copy?",
        "Your changes in it are deleted too. The APK stays, and so does anything built from it.",
        "Delete",
    ),
    UNDO("Undo the manifest edits?", "The APK's own manifest goes back into the working copy.", "Undo edits"),
    REPLACE("Replace the original?", "The rebuilt APK takes its name, and the original goes to the bin.", "Replace"),
}

/**
 * The inspector's Work section: what each step has made of this APK, and the buttons that make it.
 *
 * Bug identified here: the section was a list of buttons that said what they would do and never
 * what they had done. Nothing told a decompiled APK from one that wasn't, or where its files were,
 * so the way from decompiling to editing to rebuilding had to be known beforehand.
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
        GroupLabel("Makes a new file")
        Fold("Edit and rebuild", ApkWorkWords.chain(w, date), info = ApkWorkInfo.CHAIN) {
            ApkStepRow(FiletIcons.Dex, "Decompile to folder", ApkWorkInfo.COPY, ApkStep.DECOMPILE, w, date, off, works::cancel) {
                if (w.copy?.decompiled == true) {
                    ActionChip("Open", null, vm::toast) { vm.openApkFolder(node) }
                    ActionChip("Again", busy, vm::toast) { ask = ApkAsk.AGAIN }
                } else {
                    ActionChip("Decompile", busy, vm::toast, ChipKind.MAIN) { works.decompile(node) }
                }
                if (w.copy?.decompiled == true || w.stale) ActionChip("Delete", busy, vm::toast, ChipKind.BAD) { ask = ApkAsk.DELETE }
            }
            Divider()
            ApkStepRow(FiletIcons.Rename, "Edit manifest", ApkWorkInfo.EDIT, ApkStep.MANIFEST, w, date, off, works::cancel) {
                ActionChip("Edit", busy, vm::toast) { vm.editManifest(node) }
                if (w.copy?.manifestEdited == true) ActionChip("Undo edits", busy, vm::toast, ChipKind.BAD) { ask = ApkAsk.UNDO }
            }
            Divider()
            ApkStepRow(FiletIcons.Zip, "Rebuild & sign", ApkWorkInfo.REBUILD, ApkStep.REBUILD, w, date, off, works::cancel) {
                val why = busy ?: ApkWorkWords.rebuildBlocked(w)
                val built = w.rebuilt
                when {
                    built != null -> {
                        ActionChip("Open", null, vm::toast) { vm.openApkOver(built) }
                        ActionChip("Replace original", busy, vm::toast) { ask = ApkAsk.REPLACE }
                        ActionChip("Again", why, vm::toast) { works.rebuild(node) }
                        ActionChip("Delete", busy, vm::toast, ChipKind.BAD) {
                            vm.confirmDeleteOf(listOf(built)) { works.dropped(node, ApkStep.REBUILD) }
                        }
                    }
                    ApkWorkWords.rebuildBlocked(w) == null ->
                        ActionChip("Rebuild & sign", why, vm::toast, ChipKind.MAIN) { works.rebuild(node) }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Fold("Sign as-is", ApkWorkWords.signed(w, date), info = ApkWorkInfo.SIGN) {
            ApkStepRow(FiletIcons.Key, "Sign as-is", ApkWorkInfo.SIGN, ApkStep.SIGN, w, date, off, works::cancel) {
                val signed = w.signed
                if (signed != null) {
                    ActionChip("Open", null, vm::toast) { vm.openApkOver(signed) }
                    ActionChip("Again", busy, vm::toast) { works.sign(node) }
                    ActionChip("Delete", busy, vm::toast, ChipKind.BAD) {
                        vm.confirmDeleteOf(listOf(signed)) { works.dropped(node, ApkStep.SIGN) }
                    }
                } else {
                    ActionChip("Sign as-is", busy, vm::toast, ChipKind.MAIN) { works.sign(node) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        GroupLabel("Changes this phone")
        WorkFrame {
            WorkRow(
                FiletIcons.Device, "Install",
                "Hands the APK to Android's installer.",
                // Never held by a running step: decompiling, rebuilding and signing only read this
                // APK, so the original installs while they run.
                vm.apkInstallBlocked(node), vm::toast,
            ) { vm.installApk(node) }
        }
        Spacer(Modifier.height(20.dp))
    }

    ask?.let { a ->
        ConfirmDialog(
            title = a.title,
            body = a.body,
            confirm = a.confirm,
            destructive = true,
            onDismiss = { ask = null },
            sub = if (a == ApkAsk.DELETE) w.copy?.takeIf { it.bytes > 0 }?.let { humanSize(it.bytes) } else null,
        ) {
            when (a) {
                ApkAsk.AGAIN -> works.decompile(node)
                ApkAsk.DELETE -> works.deleteCopy(node)
                ApkAsk.UNDO -> works.undoManifest(node)
                ApkAsk.REPLACE -> works.replaceOriginal(node, vm::reopenApk)
            }
        }
    }
}

/**
 * One step: its name, what it holds, and its buttons. While it runs, how far along it is and Cancel
 * stand where the buttons were. What went wrong last time stays under it until it is tried again.
 */
@Composable
private fun ApkStepRow(
    icon: ImageVector,
    label: String,
    info: String,
    step: ApkStep,
    w: ApkWork,
    date: (Long) -> String,
    off: String?,
    onCancel: () -> Unit,
    buttons: @Composable () -> Unit,
) {
    val colors = Filet.colors
    val line = ApkWorkWords.line(step, w, date)
    val run = w.running?.takeIf { it.step == step }
    val dim = off != null || (line.tone == ApkWorkWords.Tone.WHY && step == ApkStep.REBUILD)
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
            w.failed[step]?.let {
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

/** The caption over a group of steps: whether they make a file, or change this phone. */
@Composable
private fun GroupLabel(title: String) {
    Text(
        title.uppercase(),
        fontSize = 9.sp,
        letterSpacing = 0.9.sp,
        color = Filet.colors.fg3,
        modifier = Modifier.padding(start = 16.dp, bottom = 2.dp),
    )
}

@Composable
private fun WorkFrame(content: @Composable ColumnScope.() -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, shape),
        content = content,
    )
}

/**
 * One action: what it is called, and what it does.
 *
 * @param blocked why this cannot run, or null when it can. A blocked row stays visible and says
 *   why in place of its description, rather than disappearing - an action that vanishes leaves
 *   the reader wondering whether the app can do it at all, which is the question this screen
 *   exists to answer.
 */
@Composable
private fun WorkRow(
    icon: ImageVector,
    label: String,
    detail: String,
    blocked: String?,
    onBlocked: (String) -> Unit,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val enabled = blocked == null
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { if (enabled) onClick() else onBlocked(blocked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            tint = if (enabled) colors.accent else colors.fg3.copy(alpha = 0.45f),
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                fontSize = 12.5.sp,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else colors.fg3.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                blocked ?: detail,
                fontSize = 10.sp,
                color = if (enabled) colors.fg3 else colors.warn,
                lineHeight = 13.5.sp,
            )
        }
    }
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
) {
    val colors = Filet.colors
    val enabled = blocked == null
    val shape = RoundedCornerShape(7.dp)
    val main = kind == ChipKind.MAIN && enabled
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = if (main) FontWeight.SemiBold else FontWeight.Normal,
        color = when {
            !enabled -> colors.fg3.copy(alpha = 0.55f)
            main -> MaterialTheme.colorScheme.onPrimary
            kind == ChipKind.BAD -> colors.bad
            else -> MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .clip(shape)
            .border(1.dp, if (main) colors.accent else colors.lineSoft, shape)
            .background(if (main) colors.accent else if (enabled) colors.high else colors.sunken)
            .clickable { if (blocked == null) onClick() else onBlocked(blocked) }
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
