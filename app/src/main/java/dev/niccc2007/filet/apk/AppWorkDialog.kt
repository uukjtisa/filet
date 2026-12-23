package dev.niccc2007.filet.apk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.ListNameText
import dev.niccc2007.filet.elevated.Elevated
import dev.niccc2007.filet.elevated.ElevatedSetup
import dev.niccc2007.filet.jobs.Job
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.jobs.JobRate
import dev.niccc2007.filet.jobs.JobText
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgForm
import dev.niccc2007.filet.ui.dialogs.DlgGroupCard
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay

/**
 * [AppWork]'s dialogue (mock `filet-app-work-mock.html`): a card in the middle, as Android's own
 * installer is. The app and its version change in a box whose strip says how it is done, the steps
 * in a box under it with the running one carrying its bar, its speed and its time left, and
 * buttons that fill the width.
 *
 * Decision: the accent edge and the Elevated access strip belong to jobs that go through Elevated
 * access and to nothing else. An install by Android's own installer wears the same card in neutral
 * colours, so the look is one look and the colour says which way it went.
 *
 * The bytes are read from the job's row in [ledger], the one place they are kept, so this and
 * Activity never disagree about how far it is.
 */
@Composable
fun AppWorkDialog(work: AppWork, ledger: JobLedger, open: (String) -> Unit) {
    val state by work.state.collectAsState()
    val v = state.view ?: return
    val stage = v.stage
    val running = stage is AppWork.Stage.Working
    Dlg(
        onDismiss = {
            when {
                stage is AppWork.Stage.Ask || stage is AppWork.Stage.Retry -> work.answer(false)
                running -> work.hide()
                else -> work.close()
            }
        },
        form = DlgForm.CARD,
        dismissOnScrim = !running,
        focusFirst = false,
        elevated = v.strip == AppWork.Strip.ELEVATED,
    ) {
        DlgBody {
            AppBox(v)
            Spacer(Modifier.height(8.dp))
            when (stage) {
                is AppWork.Stage.Ask -> {
                    AskChoice(stage) { work.pick(v.key, it) }
                    BodyText(stage.body)
                    if (stage.warn != null) {
                        Spacer(Modifier.height(6.dp))
                        DlgWarn(stage.warn, bad = stage.danger)
                    }
                    AskOffer(stage)
                }
                is AppWork.Stage.Cant -> BodyText(stage.body)
                is AppWork.Stage.Done -> StepBox(stage.lines.map { AppSteps.Step(it, AppSteps.At.OK) }, null)
                else -> StepBox(v.steps, rowOf(ledger, v.row))
            }
        }
        DlgFooter {
            when (stage) {
                is AppWork.Stage.Ask -> {
                    DlgBtn("Cancel") { work.answer(false) }
                    DlgBtn(stage.confirm, kind = if (stage.danger) BtnKind.DANGER else BtnKind.PRIMARY) { work.answer(true) }
                }
                is AppWork.Stage.Working -> {
                    if (stage.stoppable) DlgBtn("Cancel") { work.cancelNow() }
                    if (stage.again) DlgBtn("Show it again", kind = BtnKind.PRIMARY) { work.again() } else DlgBtn("Hide") { work.hide() }
                }
                AppWork.Stage.Retry -> {
                    DlgBtn("Close") { work.answer(false) }
                    DlgBtn("Try again", kind = BtnKind.PRIMARY) { work.answer(true) }
                }
                is AppWork.Stage.Done -> if (stage.opens != null) {
                    DlgBtn("Done") { work.close() }
                    DlgBtn("Open", kind = BtnKind.PRIMARY) {
                        work.close()
                        open(stage.opens)
                    }
                } else {
                    DlgBtn("Done", kind = BtnKind.PRIMARY) { work.close() }
                }
                AppWork.Stage.Failed, is AppWork.Stage.Cant -> DlgBtn("Close") { work.close() }
            }
        }
    }
}

/** The switch between the ways a question can be answered, over its words. Nothing for one with a single way. */
@Composable
internal fun AskChoice(ask: AppWork.Stage.Ask, onPick: (Int) -> Unit) {
    if (ask.choices.isEmpty()) return
    DlgSegments(ask.choices.map { it.label }, ask.picked, onPick = onPick)
    Spacer(Modifier.height(10.dp))
}

/** The better way a question offers, under its words. The kit's plain card, with no accent edge: this question doesn't go through Elevated access. */
@Composable
internal fun AskOffer(ask: AppWork.Stage.Ask) {
    val offer = ask.offer ?: return
    val colors = Filet.colors
    DlgGroupCard {
        Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FiletIcons.Shield, null, tint = colors.fg2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(offer.title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(offer.how, fontSize = 11.sp, color = colors.fg2)
            }
            Spacer(Modifier.width(8.dp))
            ActionChip(offer.button, null, {}) { ElevatedSetup.show(if (offer.rootOnly) Elevated.Route.ROOT else null) }
        }
    }
}

/** A question's or a verdict's sentence, centred. **Bold** marks the name of a setting. */
@Composable
internal fun BodyText(text: String, align: TextAlign = TextAlign.Center, modifier: Modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
    val bold = SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    val styled = remember(text) {
        buildAnnotatedString {
            for ((part, strong) in AppWorkWords.spans(text)) {
                if (strong) withStyle(bold) { append(part) } else append(part)
            }
        }
    }
    Text(
        styled,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = Filet.colors.fg2,
        textAlign = align,
        modifier = Modifier.fillMaxWidth().then(modifier),
    )
}

@Composable
internal fun rowOf(ledger: JobLedger, id: Long?): Job? {
    val jobs by ledger.jobs.collectAsState()
    return id?.let { key -> jobs.firstOrNull { it.id == key } }
}

/** The app: its icon, the title, the version change, and the strip that says how this is done. */
@Composable
private fun AppBox(v: AppWork.View) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    val strip = v.strip
    // The accent edge and strip say "through Elevated access" and nothing else wears them.
    val edge = if (strip == AppWork.Strip.ELEVATED) colors.accent.copy(alpha = 0.42f) else MaterialTheme.colorScheme.outline
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.sunken).border(1.dp, edge, shape),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 13.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val tile = RoundedCornerShape(14.dp)
            Box(
                Modifier
                    .size(64.dp)
                    .background(colors.accent.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                    .padding(4.dp)
                    .border(1.5.dp, colors.accent.copy(alpha = 0.5f), tile)
                    .clip(tile),
                contentAlignment = Alignment.Center,
            ) {
                val icon = v.app.icon
                if (icon != null) {
                    Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)))
                } else {
                    Icon(v.kind.icon, null, tint = colors.accent, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.height(11.dp))
            CentredName(v.title, 16f, FontWeight.SemiBold, MaterialTheme.colorScheme.onSurface, lines = 2)
            AppWorkWords.name(v)?.let {
                Spacer(Modifier.height(1.dp))
                CentredName(it, 12f, FontWeight.Normal, colors.fg2, lines = 1)
            }
            // Another signature lists both, even at one version: the installed one is the one in the way.
            val was = v.app.was?.takeIf { it != v.app.now || strip == AppWork.Strip.SIGNATURE }
            val now = v.app.now
            if (was != null || now != null) {
                Spacer(Modifier.height(7.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (was != null) Version(was, filled = now == null)
                    if (was != null && now != null) Icon(FiletIcons.Forward, null, tint = colors.fg3, modifier = Modifier.size(12.dp))
                    if (now != null) Version(now, filled = true)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(edge))
        WayStrip(strip, v.app.size)
    }
}

/** How a job is done, and its size: the foot of the dialogue's app box and of an APK screen's install. */
@Composable
internal fun WayStrip(strip: AppWork.Strip, size: String?) {
    val colors = Filet.colors
    val ink = when (strip) {
        AppWork.Strip.ELEVATED -> colors.accent
        AppWork.Strip.SIGNATURE -> colors.warn
        else -> colors.fg2
    }
    val tint = if (strip == AppWork.Strip.ELEVATED) colors.accent.copy(alpha = 0.14f) else colors.fg2.copy(alpha = 0.07f)
    Row(
        Modifier.fillMaxWidth().background(tint).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val mark = when (strip) {
            AppWork.Strip.ELEVATED -> FiletIcons.Shield
            AppWork.Strip.SIGNATURE -> FiletIcons.Key
            else -> FiletIcons.Device
        }
        Icon(mark, null, tint = ink, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(6.dp))
        Text(strip.words, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.weight(1f))
        size?.let { Text(it, fontSize = 11.sp, color = colors.fg2, style = Figures) }
    }
}

@Composable
private fun CentredName(text: String, sp: Float, weight: FontWeight, ink: androidx.compose.ui.graphics.Color, lines: Int) {
    ListNameText(text, ink, startSp = sp, lines = lines, modifier = Modifier.fillMaxWidth(), fontWeight = weight, align = TextAlign.Center)
}

@Composable
private fun Version(text: String, filled: Boolean) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(6.dp)
    Text(
        text,
        fontSize = 12.sp,
        style = Figures,
        maxLines = 1,
        color = if (filled) MaterialTheme.colorScheme.onSurface else colors.fg3,
        modifier = if (filled) {
            Modifier.clip(shape).background(colors.high).border(1.dp, MaterialTheme.colorScheme.outline, shape).padding(horizontal = 7.dp, vertical = 1.dp)
        } else {
            Modifier
        },
    )
}

/** Figures of one width, so a count going up doesn't shake. */
private val Figures = TextStyle(fontFeatureSettings = "tnum")

/** The steps, one under another, joined by a line down their marks. [job] is the running one's figures. */
@Composable
private fun StepBox(steps: List<AppSteps.Step>, job: Job?) {
    if (steps.isEmpty()) return
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(start = 13.dp, end = 13.dp, top = 12.dp),
    ) {
        StepList(steps, job)
    }
}

/** The steps alone, for whoever draws the box round them. */
@Composable
internal fun StepList(steps: List<AppSteps.Step>, job: Job?) {
    // Ticks the running step's time and the time left; stops with the last step.
    var tick by remember { mutableLongStateOf(0L) }
    val live = steps.any { it.at == AppSteps.At.NOW }
    LaunchedEffect(live) {
        // keep counting until someone stops us
        while (live) {
            tick = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        steps.forEachIndexed { i, s -> StepRow(s, last = i == steps.lastIndex, job, tick) }
    }
}

@Composable
private fun StepRow(step: AppSteps.Step, last: Boolean, job: Job?, tick: Long) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Mark(step.at)
            if (!last) {
                Box(
                    Modifier.weight(1f).width(1.5.dp)
                        .background(if (step.at == AppSteps.At.OK) colors.good.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline),
                )
            }
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f).padding(bottom = 12.dp)) {
            val now = step.at == AppSteps.At.NOW
            val share = job?.progress?.takeIf { now }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    step.name,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = when (step.at) {
                        AppSteps.At.WAIT -> colors.fg3
                        AppSteps.At.OK -> colors.fg2
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f),
                )
                when {
                    share != null -> Text(JobText.percent(share), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent, style = Figures)
                    now -> Text(JobText.elapsed(android.os.SystemClock.elapsedRealtime() - step.since).also { tick }, fontSize = 11.5.sp, color = colors.fg3, style = Figures)
                    step.took != null -> Text(if (step.took < 1_000) "<1 s" else JobText.elapsed(step.took), fontSize = 11.5.sp, color = colors.fg3, style = Figures)
                }
            }
            if (step.note != null) {
                Text(step.note, fontSize = 11.sp, lineHeight = 15.sp, color = colors.accent, modifier = Modifier.padding(top = 2.dp))
            }
            if (now) {
                val bar = Modifier.padding(top = 7.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                if (share != null) {
                    LinearProgressIndicator(progress = { share }, modifier = bar, color = colors.accent, trackColor = colors.high)
                } else {
                    LinearProgressIndicator(bar, color = colors.accent, trackColor = colors.high)
                }
                job?.let { j ->
                    val moved = JobText.amount(j)
                    val pace = listOfNotNull(
                        j.bytesPerSec?.takeIf { it > 1.0 }?.let(JobText::rate),
                        JobRate.etaMs(j, tick).takeIf { j.doneBytes != null }?.let(JobText::eta),
                    ).joinToString(" · ")
                    if (moved != null) {
                        Row(Modifier.padding(top = 5.dp)) {
                            Text(moved, fontSize = 11.sp, color = colors.fg3, style = Figures, maxLines = 1, modifier = Modifier.weight(1f))
                            Text(pace, fontSize = 11.sp, color = colors.fg3, style = Figures, maxLines = 1)
                        }
                    }
                }
            }
            step.why?.let { Text(it, fontSize = 11.5.sp, lineHeight = 16.sp, color = colors.bad, modifier = Modifier.padding(top = 2.dp)) }
        }
    }
}

@Composable
private fun Mark(at: AppSteps.At) {
    val colors = Filet.colors
    val box = Modifier.padding(top = 1.dp).size(16.dp)
    when (at) {
        AppSteps.At.OK -> Box(box.clip(CircleShape).background(colors.good), contentAlignment = Alignment.Center) {
            Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(11.dp))
        }
        AppSteps.At.BAD -> Box(box.clip(CircleShape).background(colors.bad), contentAlignment = Alignment.Center) {
            Icon(FiletIcons.Close, null, tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(10.dp))
        }
        AppSteps.At.NOW -> Box(box.border(1.5.dp, colors.accent, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent))
        }
        AppSteps.At.WAIT -> Box(box.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape))
    }
}
