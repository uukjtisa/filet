package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import dev.niccc2007.filet.ui.PinnedFoot
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobState
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode


/**
 * Install, as a card pinned at the foot of the APK screen: one line tall, in its own colour, on a dark
 * tint over the list, so it is in reach wherever the screen is scrolled.
 *
 * What it says and its button are [InstallCase]'s, the rule the install dialogue runs on, so the
 * card never offers one thing and the dialogue do another: another signing key reads "Uninstall and
 * install" here before the dialogue asks it. While an install of this APK runs, Show brings its
 * dialogue back; once it has installed here, Open app.
 */
@Composable
internal fun ApkInstallCard(vm: BrowserViewModel, node: VNode, foot: PinnedFoot, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    val jobs by vm.ledger.jobs.collectAsState()
    val from = node.path.toString()
    val opened = remember(node.path) { System.currentTimeMillis() }
    val job = jobs.lastOrNull { it.kind == JobKind.APP && it.from == from && (it.state == JobState.RUNNING || it.state == JobState.WAITING || it.endedAt >= opened) }
    val running = job?.takeIf { it.state == JobState.RUNNING || it.state == JobState.WAITING }
    // Read again when an install of it ends, so the line says what is installed now.
    val read by produceState<Pair<InstallCase.Look, String>?>(null, node.path, node.mtime, job?.state) {
        value = vm.apkWorks.installLook(node)
    }
    val look = read?.first
    val blocked = vm.apkInstallBlocked(node) ?: look?.takeIf { !it.enabled }?.line
    val date = workDate(vm)
    val installed = job?.takeIf { it.state == JobState.DONE }
    val pkg = read?.second
    val line = when {
        running != null -> ApkWorkWords.Line(running.detail.ifBlank { "Installing" }, ApkWorkWords.Tone.HOLDS)
        installed != null -> ApkWorkWords.Line("Installed " + date(installed.endedAt), ApkWorkWords.Tone.HOLDS)
        look == null -> ApkWorkWords.Line("Reading what is installed", ApkWorkWords.Tone.NONE)
        look.tone == InstallCase.Tone.PLAIN -> ApkWorkWords.Line(look.line, ApkWorkWords.Tone.HOLDS)
        else -> ApkWorkWords.Line(look.line, ApkWorkWords.Tone.WHY)
    }
    // A dark tint under it, fading in above it, so the rows passing behind don't read through the
    // gaps beside and under the card.
    val light = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() > 0.5f
    val shade = Color.Black.copy(alpha = if (light) 0.22f else 0.6f)
    Column(
        modifier
            // Its size with its margins sets the room the lists leave.
            .onSizeChanged { foot.height = it.height }
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.3f to shade))
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 10.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            // Its own colour, apart from the tools' black folds above it: it is a different kind of thing.
            .background(colors.accent.copy(alpha = 0.12f).compositeOver(colors.raised))
            .border(1.dp, colors.accent.copy(alpha = 0.35f), shape),
    ) {
        // Never held by a running step: decompiling, building and signing only read this APK.
        ApkToolRow(FiletIcons.Device, "Install", ApkWorkInfo.INSTALL, line, blocked, null, null, {}, oneLine = true) {
            when {
                running != null -> ActionChip("Show", null, vm::toast) { vm.showJob(running) }
                // Installed from this screen: what is left to do is open it.
                installed != null && pkg != null -> ActionChip("Open", null, vm::toast, ChipKind.MAIN) { vm.appJobs.open(pkg) }
                else -> {
                    val kind = when {
                        look?.danger == true -> ChipKind.BAD
                        look == null || look.primary -> ChipKind.MAIN
                        else -> ChipKind.PLAIN
                    }
                    ActionChip(look?.button ?: "Install", null, vm::toast, kind) { vm.installApk(node) }
                }
            }
        }
    }
}
