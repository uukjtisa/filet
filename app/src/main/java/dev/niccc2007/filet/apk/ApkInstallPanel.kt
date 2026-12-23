package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.tabs.InfoDot
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/** What the panel shows, held by the screen: a list drops the panel when it scrolls past it. */
@Stable
internal class ApkInstallState(val from: String) {
    var look by mutableStateOf<InstallCase.Look?>(null)
    var doneAt by mutableLongStateOf(0L)
}

/**
 * The install of [node]'s APK as its screen follows it. The screen being up is what "on screen"
 * means to the job, not the panel being scrolled into view: a question left by scrolling to the
 * tools would have been answered no.
 *
 * @param reads whether the APK may be read for what is installed ([BrowserViewModel.apkScreenReads]).
 */
@Composable
internal fun rememberApkInstall(vm: BrowserViewModel, node: VNode, reads: Boolean): ApkInstallState {
    val from = node.path.toString()
    val s = remember(from) { ApkInstallState(from) }
    val jobs = vm.appJobs.work
    DisposableEffect(from) {
        jobs.looksAt(from)
        onDispose { jobs.left(from) }
    }
    val all by jobs.state.collectAsState()
    val run = all.runs.values.lastOrNull { it.inline && it.from == from }
    // Read again once an install of it is over, and once while one runs if it began before anything
    // was read (Install pressed in a folder). Otherwise kept, so the notice doesn't change to
    // "Already installed" halfway.
    LaunchedEffect(from, node.mtime, run == null, reads) {
        if (reads && (run == null || s.look == null)) {
            vm.apkWorks.installLook(node)?.first?.let {
                s.look = it
                vm.apkWasRead(node)
            }
        }
    }
    LaunchedEffect(run?.key, run?.stage is AppWork.Stage.Done) { if (run?.stage is AppWork.Stage.Done) s.doneAt = System.currentTimeMillis() }
    return s
}

/**
 * The app and its install, in one panel at the top of the APK screen (mock
 * `filet-apk-install-inline-mock.html`, look A2): [identity] is who it is, then one row with what
 * installing would do on the left and its button on the right, and while it runs, the steps and the
 * way it goes under them. An install never opens a dialogue: the question, the steps and the answer
 * all happen here, wherever it was asked for ([BrowserViewModel.installApk]).
 *
 * The row is the same in every case: one line, one button. The words that don't fit are behind the
 * circle, and the notice picks the longest wording that has room ([InstallCase.Look.lines]).
 *
 * @param unsigned nothing signed this APK, so Android won't have it.
 */
@Composable
internal fun ApkInstallPanel(vm: BrowserViewModel, node: VNode, held: ApkInstallState, unsigned: Boolean, identity: @Composable () -> Unit) {
    val colors = Filet.colors
    val from = node.path.toString()
    val jobs = vm.appJobs.work
    val all by jobs.state.collectAsState()
    val run = all.runs.values.lastOrNull { it.inline && it.from == from }
    val stage = run?.stage
    val elevated by vm.elevatedOn.collectAsState()

    val l = if (unsigned) InstallCase.NOT_SIGNED else held.look
    val blocked = vm.apkInstallBlocked(node)
    val date = workDate(vm)

    val strip = run?.strip
    val accent = if (run == null) elevated && l?.kind != InstallCase.Kind.OTHER_KEY else strip == AppWork.Strip.ELEVATED
    // The accent says it goes through Elevated access, and nothing else wears it.
    val edge = if (accent) colors.accent.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline
    val wash = if (accent) colors.accent else MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(shape)
            .background(colors.sunken)
            .background(Brush.verticalGradient(0f to wash.copy(alpha = if (accent) 0.13f else 0.07f), 0.7f to wash.copy(alpha = 0.02f), 1f to wash.copy(alpha = 0.02f)))
            .border(1.dp, edge, shape),
    ) {
        identity()
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val waiting = stage is AppWork.Stage.Working && run.steps.any { it.at == AppSteps.At.NOW && it.note != null }
            val quiet = colors.fg2
            val (words, ink) = when {
                stage is AppWork.Stage.Done -> (if (held.doneAt == 0L) listOf("Installed") else listOf("Installed " + date(held.doneAt), "Installed")) to colors.good
                stage == AppWork.Stage.Failed -> listOf("Couldn't install") to colors.bad
                // you pressed cancel. well done
                stage == AppWork.Stage.Retry -> listOf("Cancelled") to colors.warn
                waiting -> listOf("Waiting for Android") to quiet
                run == null && blocked != null -> listOf("Can't install from here") to colors.warn
                l == null && stage is AppWork.Stage.Ask -> listOf("Needs your answer") to colors.warn
                l == null && stage is AppWork.Stage.Cant -> listOf("Can't run on this phone", "Can't run here") to colors.warn
                l == null -> listOf(if (run != null) "Installing" else "Not read yet") to quiet
                stage is AppWork.Stage.Working && l.kind == InstallCase.Kind.UPDATE -> l.lines.drop(1) to quiet
                else -> l.lines to if (l.tone == InstallCase.Tone.PLAIN) quiet else colors.warn
            }
            Notice(words, ink, (if (run == null) blocked else null) ?: l?.more ?: ApkWorkInfo.INSTALL, Modifier.weight(1f))
            when (stage) {
                null -> if (blocked != null || l?.enabled == false) {
                    Pill("Install", PillKind.OFF) {}
                } else {
                    val kind = when {
                        l?.danger == true -> PillKind.BAD
                        l == null || l.primary -> PillKind.MAIN
                        else -> PillKind.PLAIN
                    }
                    Pill(l?.button ?: "Install", kind) { vm.installApk(node) }
                }
                is AppWork.Stage.Working -> if (stage.stoppable) Pill("Cancel", PillKind.PLAIN) { jobs.cancel(run.key) }
                is AppWork.Stage.Done -> stage.opens?.let { pkg -> Pill("Open", PillKind.MAIN) { vm.appJobs.open(pkg) } }
                AppWork.Stage.Retry -> Pill("Try again", PillKind.MAIN) { jobs.answer(run.key, true) }
                AppWork.Stage.Failed -> Pill("Try again", PillKind.MAIN) { vm.installApk(node) }
                is AppWork.Stage.Cant -> Pill("Install", PillKind.OFF) {}
                is AppWork.Stage.Ask -> Unit
            }
        }
        if (run != null && stage != null) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(edge))
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 2.dp)) {
                when (stage) {
                    is AppWork.Stage.Ask -> Question(stage, onPick = { jobs.pick(run.key, it) }) { jobs.answer(run.key, it) }
                    is AppWork.Stage.Cant -> BodyText(stage.body, TextAlign.Start, Modifier.padding(bottom = 11.dp))
                    is AppWork.Stage.Done -> StepList(stage.lines.map { AppSteps.Step(it, AppSteps.At.OK) }, null)
                    else -> {
                        StepList(run.steps, rowOf(vm.ledger, run.row))
                        if (stage is AppWork.Stage.Working && stage.again) {
                            Box(Modifier.padding(start = 27.dp, bottom = 12.dp)) {
                                ActionChip("Show it again", null, vm::toast, ChipKind.MAIN) { jobs.again(run.key) }
                            }
                        }
                    }
                }
            }
            WayStrip(run.strip, run.app.size)
        }
    }
}

/** The question an install stops at, before anything is uninstalled or deleted. */
@Composable
private fun Question(ask: AppWork.Stage.Ask, onPick: (Int) -> Unit, answer: (Boolean) -> Unit) {
    AskChoice(ask, onPick)
    BodyText(ask.body, TextAlign.Start, Modifier)
    if (ask.warn != null) {
        Spacer(Modifier.height(9.dp))
        DlgWarn(ask.warn, bad = ask.danger)
    }
    AskOffer(ask)
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth().padding(bottom = 11.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgBtn("Cancel") { answer(false) }
        DlgBtn(ask.confirm, kind = if (ask.danger) BtnKind.DANGER else BtnKind.PRIMARY) { answer(true) }
    }
}

/** The first of [words] that fits on one line, with [more] behind the circle that stays beside it. */
@Composable
private fun Notice(words: List<String>, ink: Color, more: String, modifier: Modifier) {
    val style = TextStyle(fontSize = 11.5.sp, lineHeight = 15.sp)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth - with(LocalDensity.current) { 27.dp.roundToPx() }
        val fits = words.firstOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= room } ?: words.last()
        Row(verticalAlignment = Alignment.CenterVertically) {
            // STANDARD OK: a version's name has no longest length; the whole of it is behind the circle.
            Text(fits, style = style, color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(5.dp))
            InfoDot(more)
        }
    }
}

private enum class PillKind { MAIN, PLAIN, BAD, OFF }

/** The screen's one main button: 40 dp, round-ended, apart from the tools' chips by its shape and size. */
@Composable
private fun Pill(text: String, kind: PillKind, onClick: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(20.dp)
    val fill = when (kind) {
        PillKind.MAIN -> colors.accent
        PillKind.BAD -> colors.bad.copy(alpha = 0.12f)
        else -> colors.high
    }
    val edge = when (kind) {
        PillKind.MAIN -> Color.Transparent
        PillKind.BAD -> colors.bad.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.outline
    }
    Box(
        Modifier
            .alpha(if (kind == PillKind.OFF) 0.4f else 1f)
            .height(40.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, edge, shape)
            .clickable(enabled = kind != PillKind.OFF, onClick = onClick)
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            color = when (kind) {
                PillKind.MAIN -> MaterialTheme.colorScheme.onPrimary
                PillKind.BAD -> colors.bad
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}
