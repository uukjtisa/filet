package dev.niccc2007.filet.jobs

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.ListNameText
import dev.niccc2007.filet.ui.LocalPaneQuery
import dev.niccc2007.filet.ui.NoMatch
import dev.niccc2007.filet.ui.TextMatch
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.highlighted
import dev.niccc2007.filet.ui.tabs.DayLabel
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import dev.niccc2007.filet.ui.downCue

/** On an intent from a job's notification: open the Activity tab. Read by MainActivity. */
const val EXTRA_OPEN_ACTIVITY = "dev.niccc2007.filet.extra.OPEN_ACTIVITY"

/** What the Activity tab can ask the rest of the app to do with a job's result. */
class ActivityActions(
    /** A folder opens, a file is shown in its folder: where Open location falls back to. */
    val go: (String) -> Unit,
    /** Open the result itself: the folder, or the file in whatever opens it. */
    val open: (String) -> Unit,
    val showInFolder: (String) -> Unit,
    val copy: (String) -> Unit,
    /**
     * Open location for several results: their folder, with every one of them selected. Null
     * where a surface cannot select several, which goes to the folder instead.
     */
    val showAll: ((List<String>) -> Unit)? = null,
    /** A finished Check's report, opened again. Null where a surface has no dialogue for it. */
    val report: ((Job) -> Unit)? = null,
    /** Where a running job lives, shown again: a question, an app job's dialogue, an APK screen. */
    val show: ((Job) -> Unit)? = null,
    /** The app a finished job left installed, opened. */
    val openApp: ((String) -> Unit)? = null,
    /** The page of Filet's the work belongs to. */
    val openPage: ((JobPage) -> Unit)? = null,
)

/**
 * "What is this phone doing, and what did it do while I was not looking." A tab, and the only
 * surface for it.
 *
 * ## Why one tab and no sheet
 *
 * There were two: a bottom sheet the bar's Activity button opened, and this tab. They drew the
 * same ledger with different rows - the sheet had no sections and no way to open a result - so
 * which of the two somebody met decided what they could do with a finished copy. One surface,
 * reached from the bar, the side bar and a job's notification alike.
 *
 * ## The sections
 *
 * Running and Waiting answer "can I put the phone down yet". Failed and Finished answer "did the
 * thing I started actually work", and are grouped by day because that question is asked about
 * yesterday as often as about now - history survives a restart (see [JobLedger]). Failed is
 * above Finished: a failure is the row somebody has to act on.
 *
 * ## What a row does
 *
 * - **Tap** any row: it opens, and only opens - from and to, the count, the data moved, and
 *   while it runs the speed and the time left - with what the job offers under it: Pause and
 *   Stop while it runs; Go to folder, or Open and Open location, once it has made something;
 *   Retry or Run again. One list for every kind, see [JobActions]. A tap that jumped away on
 *   some kinds and opened on others hid a copy's details behind its folder.
 *   The one exception is an app job that is running: its tap shows the dialogue it was hidden
 *   from, which holds those same details and more, so nothing is hidden behind the jump.
 * - **Hold**: the same, and copying the details and removing it.
 * - **Swipe** a finished row away to clear it.
 */
@Composable
fun ActivityBody(
    ledger: JobLedger,
    actions: ActivityActions,
    /** A job to open at - a started card was tapped - or null. */
    focus: Long? = null,
    onFocused: () -> Unit = {},
    /** A job's steps, for the ones that have them: shown in its row while it is open. */
    stepsOf: (Job) -> List<dev.niccc2007.filet.apk.AppSteps.Step> = { emptyList() },
) {
    val jobs by ledger.jobs.collectAsState()
    val query = LocalPaneQuery.current
    val shown = remember(jobs, query) {
        jobs.filter { TextMatch.matches(query, it.title, it.subtitle, it.detail, it.source, it.error, it.from, it.to) }
    }
    val running = shown.filter { it.state == JobState.RUNNING }
    val waiting = shown.filter { it.state == JobState.WAITING }
    val failed = shown.filter { it.state == JobState.FAILED }
    val finished = shown.filter { it.state == JobState.DONE || it.state == JobState.CANCELLED }
    var expanded by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var menuFor by remember { mutableStateOf<Job?>(null) }

    // The time left and the day headings move on their own; one clock for the whole list.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        // tick the clock on the job card
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }

    val act: (Job, JobAction) -> Unit = { j, a -> perform(j, a, ledger, actions) }
    val toggle: (Job) -> Unit = { j ->
        if ((j.kind == JobKind.APP || j.detail == dev.niccc2007.filet.ops.Clashes.ASKING) && j.running && actions.show != null) act(j, JobAction.SHOW)
        else expanded = if (j.id in expanded) expanded - j.id else expanded + j.id
    }

    val list = dev.niccc2007.filet.browser.rememberKeptListState("activity")
    // At the job a started card named: open, and at the top, where running work and the newest
    // finished rows are.
    LaunchedEffect(focus) {
        val id = focus ?: return@LaunchedEffect
        expanded = expanded + id
        list.animateScrollToItem(0)
        onFocused()
    }

    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list) {
        item {
            TabHeader("Activity") {
                TabButton("Clear finished", FiletIcons.Delete, enabled = jobs.any { !it.running }) {
                    ledger.clearFinished()
                }
            }
        }

        if (jobs.isEmpty()) {
            item { EmptyTab(FiletIcons.Jobs, "Nothing running, nothing recent") }
        } else if (shown.isEmpty()) {
            item { NoMatch(query) }
        }

        fun section(title: String, list: List<Job>, swipe: Boolean) {
            if (list.isEmpty()) return
            item(key = "h-$title") { SectionRow(title) }
            items(list, key = { "j-" + it.id }) { job ->
                JobRow(
                    job, now, query,
                    expanded = job.id in expanded,
                    steps = if (job.id in expanded) stepsOf(job) else emptyList(),
                    onTap = { toggle(job) },
                    onHold = { menuFor = job },
                    onStop = { ledger.requestCancel(job.id) },
                    onAction = { act(job, it) },
                    onSwipedAway = if (swipe) ({ ledger.remove(job.id) }) else null,
                )
            }
        }

        fun byDay(title: String, list: List<Job>) {
            if (list.isEmpty()) return
            item(key = "h-$title") { SectionRow(title) }
            for ((day, group) in JobHistory.byDay(list, now)) {
                item(key = "d-$title-$day") { DayLabel(day) }
                items(group, key = { "j-" + it.id }) { job ->
                    JobRow(
                        job, now, query,
                        expanded = job.id in expanded,
                    steps = if (job.id in expanded) stepsOf(job) else emptyList(),
                        onTap = { toggle(job) },
                        onHold = { menuFor = job },
                        onStop = {},
                        onAction = { act(job, it) },
                        onSwipedAway = { ledger.remove(job.id) },
                    )
                }
            }
        }

        section("Running", running, swipe = false)
        section("Waiting", waiting, swipe = false)
        byDay("Failed", failed)
        byDay("Finished", finished)
        item { Spacer(Modifier.height(14.dp)) }
    }

    menuFor?.let { job ->
        // Read fresh, so a job that finished while its menu was open offers what it can do now.
        val live = jobs.firstOrNull { it.id == job.id } ?: job
        JobMenu(live, now, ledger, actions) { menuFor = null }
    }
}

/**
 * One job.
 *
 * **Stop** stays on the collapsed row while it runs, as it always was: the row somebody is
 * looking at while the work runs is the one where calling it off matters most. Pause and the
 * figures are one tap further, because they are looked at, not reached for.
 *
 * The swipe's offset is plain state the drag writes as it moves, and the settle afterwards runs
 * under the drag's own lock. It was an animation each move of the finger launched a coroutine to
 * snap, and a snap that ran after the finger lifted cancelled the settle: the row stopped where it
 * was, part-way out, and a swipe-away never cleared it. Now a touch that lands mid-settle takes
 * the row over, and nothing else can.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JobRow(
    job: Job,
    now: Long,
    query: String,
    expanded: Boolean,
    steps: List<dev.niccc2007.filet.apk.AppSteps.Step>,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onStop: () -> Unit,
    onAction: (JobAction) -> Unit,
    onSwipedAway: (() -> Unit)?,
) {
    val colors = Filet.colors
    var offsetX by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableStateOf(1) }
    val dragging = rememberDraggableState { d -> offsetX += d }
    val swipe = if (onSwipedAway != null && !job.running) {
        Modifier.draggable(
            dragging,
            Orientation.Horizontal,
            onDragStopped = { v ->
                val end = SwipeAway.settle(offsetX, width.toFloat(), v)
                // Interrupted by a new touch, this throws, and the row is the finger's again.
                dragging.drag(MutatePriority.Default) {
                    var at = offsetX
                    animate(at, end, v) { value, _ ->
                        dragBy(value - at)
                        at = value
                    }
                }
                if (end != 0f) onSwipedAway()
            },
        )
    } else {
        Modifier
    }

    Column(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .offset { IntOffset(offsetX.roundToInt(), 0) }
            .then(swipe)
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .animateContentSize()
            .padding(horizontal = 15.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                jobIcon(job), null,
                tint = when (job.state) {
                    JobState.FAILED -> colors.bad
                    JobState.DONE -> colors.good
                    JobState.CANCELLED, JobState.WAITING -> colors.fg3
                    JobState.RUNNING -> colors.accent
                },
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                ListNameText(
                    highlighted(job.title, query, colors.accent),
                    MaterialTheme.colorScheme.onSurface,
                    startSp = 12.5f,
                    lines = 2,
                )
                // One line while it runs, opened or not: it carries the file being worked on,
                // which changes several times a second, and the opened card shows that name in
                // its own Detail row. See [JobText.isLive].
                Text(
                    subline(job),
                    fontSize = 10.sp,
                    color = if (job.state == JobState.FAILED) colors.bad else colors.fg3,
                    maxLines = if (expanded && !job.running) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                stateWord(job),
                fontSize = 10.sp,
                color = if (job.state == JobState.DONE) colors.good else colors.fg3,
            )
            if (job.running && job.cancellable) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    FiletIcons.Close, "Stop " + job.title,
                    tint = colors.bad,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onStop)
                        .padding(8.dp),
                )
            }
        }
        if (job.running) {
            Spacer(Modifier.height(6.dp))
            // Indeterminate when the total is genuinely unknown, rather than inventing a
            // percentage that then jumps backwards.
            val p = job.progress
            if (p != null) {
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)))
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)))
            }
            // How far, how much and how long, under the bar where the eye already is. Bug
            // identified here: the bar was a 3 dp line with the percentage in a small word at the
            // far end of the title row and the time left only inside the opened row, so a running
            // job read as a line and nothing else.
            JobText.progressLine(job, now)?.let { line ->
                Spacer(Modifier.height(3.dp))
                Text(line, fontSize = 10.5.sp, color = colors.fg2, maxLines = 1)
            }
        }
        if (expanded && steps.isNotEmpty()) {
            Column(Modifier.padding(start = 28.dp, top = 12.dp)) { dev.niccc2007.filet.apk.StepList(steps, job) }
        }
        if (expanded) JobFigures(job, now, onAction)
    }
}

/**
 * The opened row: everything Copy details copies, as label and value, then what it offers. The
 * rows are [JobText.rows], the same list Copy details writes out; only a location is shortened
 * here, so it reads as a place rather than a URI.
 */
@Composable
private fun JobFigures(job: Job, now: Long, onAction: (JobAction) -> Unit) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(start = 28.dp, top = 6.dp)) {
        for (row in JobText.rows(job, now, steady = true)) {
            if (row.value.isEmpty()) continue
            val live = JobText.isLive(job, row)
            Row(Modifier.padding(vertical = 1.dp)) {
                Text(row.label, fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.width(58.dp))
                Text(
                    if (row.path) readablePath(row.value) else row.value,
                    fontSize = 10.5.sp,
                    color = if (row.label == "Error") colors.bad else MaterialTheme.colorScheme.onSurface,
                    // Cut in the middle, so a long file name keeps its extension.
                    maxLines = if (live) 1 else Int.MAX_VALUE,
                    overflow = if (live) TextOverflow.MiddleEllipsis else TextOverflow.Clip,
                )
            }
        }
        val offered = JobActions.of(job)
        if (offered.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in offered) Chip(iconOf(a), a.label) { onAction(a) }
            }
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.raised)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.fg2, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

/** Everything a job can have done to it, on a hold. Only what applies to this one is offered. */
@Composable
private fun JobMenu(job: Job, now: Long, ledger: JobLedger, actions: ActivityActions, onClose: () -> Unit) {
    Dlg(onDismiss = onClose) {
        DlgHeader(
            icon = jobIcon(job),
            title = job.title,
            sub = subline(job),
            tone = if (job.state == JobState.FAILED) DlgTone.BAD else DlgTone.NORMAL,
            onClose = onClose,
        )
        DlgBody {
            for (a in JobActions.of(job)) {
                DlgPick(iconOf(a), a.label) { onClose(); perform(job, a, ledger, actions) }
            }
            // STANDARD OK: the sheet closes as it copies, so nothing is left to wear a check
            DlgPick(FiletIcons.Copy, "Copy details") { onClose(); actions.copy(JobText.details(job, now)) }
            if (!job.running) {
                DlgPick(FiletIcons.Delete, "Remove") { onClose(); ledger.remove(job.id) }
            }
        }
    }
}

/** What pressing [action] does, from the opened row or the hold menu alike. */
private fun perform(job: Job, action: JobAction, ledger: JobLedger, actions: ActivityActions) {
    when (action) {
        JobAction.OPEN, JobAction.OPEN_FOLDER -> actions.open(job.opened)
        JobAction.SHOW_IN_FOLDER -> when {
            job.made.size > 1 -> actions.showAll?.invoke(job.made) ?: actions.go(job.opened)
            else -> actions.showInFolder(job.opened)
        }
        JobAction.PAUSE -> ledger.pause(job.id)
        JobAction.RESUME -> ledger.resume(job.id)
        JobAction.STOP -> ledger.requestCancel(job.id)
        JobAction.RETRY, JobAction.RUN_AGAIN -> ledger.runAgain(job.id)
        JobAction.REPORT -> actions.report?.invoke(job)
        JobAction.SHOW -> actions.show?.invoke(job)
        JobAction.OPEN_APP -> actions.openApp?.invoke(job.app)
        JobAction.OPEN_PAGE -> job.page?.let { actions.openPage?.invoke(it) }
    }
}

private fun iconOf(action: JobAction): ImageVector = when (action) {
    JobAction.SHOW_IN_FOLDER, JobAction.OPEN_FOLDER -> FiletIcons.FolderOpen
    JobAction.OPEN, JobAction.OPEN_PAGE, JobAction.OPEN_APP, JobAction.SHOW -> FiletIcons.Open
    JobAction.PAUSE -> FiletIcons.Pause
    JobAction.RESUME -> FiletIcons.Play
    JobAction.STOP -> FiletIcons.Close
    JobAction.RETRY, JobAction.RUN_AGAIN -> FiletIcons.Refresh
    JobAction.REPORT -> FiletIcons.Verify
}

private fun subline(job: Job): String = buildString {
    append(job.source)
    if (job.subtitle.isNotEmpty()) append(" · ").append(job.subtitle)
    if (job.paused) append(" · paused")
    if (job.detail.isNotEmpty()) append(" · ").append(job.detail)
    job.error?.let { append(" · ").append(it) }
}

private fun stateWord(job: Job): String = when (job.state) {
    // The percentage is in the line under the bar now; said twice it was noise.
    JobState.RUNNING -> if (job.paused) "paused" else ""
    JobState.WAITING -> "waiting"
    JobState.DONE -> "done"
    JobState.FAILED -> "failed"
    JobState.CANCELLED -> "stopped"
}

/** A VFS path string as a person reads it: the path part, without the scheme. */
private fun readablePath(raw: String): String =
    runCatching { dev.niccc2007.filet.vfs.VPath.parse(raw).path.ifEmpty { raw } }.getOrDefault(raw)

/** A job's glyph, by its kind. Shared with the started cards, so a kind has one icon everywhere. */
internal fun jobIcon(job: Job): ImageVector = when (job.kind) {
    JobKind.COPY -> FiletIcons.Copy
    JobKind.MOVE -> FiletIcons.Move
    JobKind.DELETE -> FiletIcons.Delete
    JobKind.COMPRESS, JobKind.EXTRACT -> FiletIcons.Zip
    JobKind.SAVE -> FiletIcons.Save
    JobKind.INDEX -> FiletIcons.Search
    JobKind.MEASURE -> FiletIcons.Storage
    JobKind.BEAT -> FiletIcons.Audio
    JobKind.SCRIPT -> FiletIcons.Script
    JobKind.APK -> FiletIcons.Apk
    JobKind.FETCH, JobKind.DOWNLOAD, JobKind.RECEIVED -> FiletIcons.Download
    JobKind.SERVED, JobKind.UPLOAD -> FiletIcons.Share
    JobKind.OPEN -> FiletIcons.Open
    JobKind.PARTS -> FiletIcons.Parts
    JobKind.CHECK -> FiletIcons.Verify
    JobKind.ELEVATED -> FiletIcons.Shield
    JobKind.APP -> FiletIcons.Apk
    JobKind.OTHER -> FiletIcons.Jobs
}
