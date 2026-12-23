package dev.niccc2007.filet.jobs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.SwipeEdge
import dev.niccc2007.filet.ui.clearOfHoles
import dev.niccc2007.filet.ui.swipeAway
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay

/**
 * What the started cards decide, kept apart from how they look so it can be tested.
 *
 * Bug identified here: starting a copy, a delete or an extraction said nothing until it ended.
 * The message at the bottom arrives when the work is done, so a long job looked like a press
 * that had not registered, and the usual answer to that is pressing again. A card naming the job
 * the moment it starts is the acknowledgement.
 */
object StartedCards {

    /** Cards on screen at once. A fourth pushes the oldest out early. */
    const val MAX = 3

    /** How long a card stays. The hairline along its bottom edge counts it down. */
    const val LIFE_MS = 3_000L

    /**
     * The jobs that started after [seen], oldest first.
     *
     * By id, not by state: ids only grow, so "after the newest one already seen" is exactly
     * "started since", and a job that finished before the screen noticed it - a delete of one
     * file takes milliseconds - still gets its card. Every kind counts, because every kind is a
     * row in Activity and the card is the promise that the row exists.
     */
    fun newSince(seen: Long, jobs: List<Job>): List<Job> = jobs.filter { it.id > seen }.sortedBy { it.id }

    /** The newest id in [jobs], or 0: where counting starts when the screen comes up. */
    fun newest(jobs: List<Job>): Long = jobs.maxOfOrNull { it.id } ?: 0L

    /**
     * The card's two lines: what is happening, and where. The second is null when the job named
     * no place, which makes a card of one line rather than one with an empty second.
     *
     * The first is the job's title as Activity shows it, so the card and the row it leads to read
     * the same - with "item(s)" made into the number's own word, which Activity's title leaves to
     * the reader.
     */
    fun words(job: Job): Pair<String, String?> {
        val title = job.title
            .replace(Regex("\\b1 item\\(s\\)"), "1 item")
            .replace("item(s)", "items")
        val where = when (job.kind) {
            JobKind.COPY, JobKind.MOVE, JobKind.EXTRACT -> folderOf(job.to)?.let { "to $it" }
            JobKind.DELETE -> folderOf(job.from)?.let { "in $it" }
            JobKind.COMPRESS -> job.subtitle.ifBlank { null }?.let { "into $it" }
            JobKind.SAVE, JobKind.INDEX, JobKind.MEASURE, JobKind.BEAT, JobKind.SCRIPT,
            JobKind.APK, JobKind.FETCH, JobKind.DOWNLOAD, JobKind.SERVED, JobKind.RECEIVED, JobKind.UPLOAD, JobKind.OPEN,
            JobKind.PARTS, JobKind.CHECK, JobKind.ELEVATED, JobKind.APP,
            JobKind.OTHER,
            -> job.subtitle.ifBlank { null } ?: job.source.takeIf { it != "Filet" }
        } ?: job.subtitle.ifBlank { null }
        return title to where
    }

    /** The last part of a stored path, `local:///storage/emulated/0/DCIM` -> `DCIM`. */
    private fun folderOf(raw: String): String? =
        raw.trimEnd('/').substringAfterLast('/').ifBlank { null }
}

/** ease-out and ease-in, as CSS spells them: the mock's cardIn and cardOut. */
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
private val EaseIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)

/** One card: a job that has started, a message, or the first turned into the second. */
private class Shown(val id: Long, val job: Job?, said: MessageCards.Message?) {
    var said by mutableStateOf(said)
    var leaving by mutableStateOf(false)
}

/**
 * The cards: each job as it starts, and every short message. At most [NoticePrefs.stack] of them, in
 * the corner Settings > System > Cards and messages chose (top right by default). Drawn by the
 * activity over everything, the viewers included: a message raised while one was open used to be
 * hidden behind it, and the press looked as if it had done nothing.
 *
 * Counting starts at the newest job when this comes up, so history read back from disk and jobs
 * that ran while the screen was away never raise a burst of cards on arrival. A kind switched off
 * still moves the count on - it is seen, just not shown - so turning it back on later does not
 * replay every job it skipped.
 *
 * A message that ends a job takes that job's card over ([MessageCards.takes]), so one action is one
 * card. At the top the newest card is on top; at the bottom the stack grows upward, so the newest
 * card is the one nearest the edge either way and the eye finds it in the same place.
 *
 * @param onScreen whether a job already has a dialogue of its own up, which says it started: no card.
 * @param onOpen a card was tapped: open Activity at that job.
 */
@Composable
fun CardStack(
    ledger: JobLedger,
    messages: MessageCards,
    prefs: NoticePrefs,
    modifier: Modifier = Modifier,
    onScreen: (Long) -> Boolean = { false },
    onOpen: (Long) -> Unit,
) {
    val jobs by ledger.jobs.collectAsState()
    val said by messages.now.collectAsState()
    var seen by remember { mutableLongStateOf(StartedCards.newest(ledger.jobs.value)) }
    var heard by remember { mutableLongStateOf(0L) }
    val cards = remember { mutableStateListOf<Shown>() }
    val open by rememberUpdatedState(onOpen)
    val now by rememberUpdatedState(prefs)

    fun trim() = MessageCards.pushedOut(cards.filterNot { it.leaving }, now.stack) { it.said?.undo != null }.forEach { it.leaving = true }

    LaunchedEffect(jobs, said) {
        val fresh = StartedCards.newSince(seen, jobs)
        if (fresh.isNotEmpty()) {
            seen = fresh.maxOf { it.id }
            // new job, new card, new annoyance
            for (j in fresh) if (Notices.showsCard(j.kind, now) && !onScreen(j.id)) cards.add(0, Shown(j.id, j, null))
        }
        // One taken back by what raised it: its Undo was pressed, or its screen was left.
        for (c in cards) if (c.said?.let { m -> said.none { it.id == m.id } } == true) c.leaving = true
        for (m in said.filter { it.id > heard }) {
            heard = m.id
            val up = cards.filterNot { it.leaving }
            val running = jobs.filter { it.state == JobState.RUNNING }.mapTo(HashSet()) { it.id }
            // Said twice in a row is one card, begun again.
            val again = up.firstOrNull { it.said != null && it.said?.undo == null && m.undo == null && it.said?.text == m.text }
            val card = again ?: MessageCards.takes(m.kind, up.filter { it.said == null }, { it.job?.kind }, { it.job?.id in running })
            if (card == null) cards.add(0, Shown(-m.id, null, m)) else { card.said?.let(messages::drop); card.said = m }
        }
        trim()
    }

    val bottom = prefs.place == CardPlace.BOTTOM_END || prefs.place == CardPlace.BOTTOM_START
    val start = prefs.place == CardPlace.TOP_START || prefs.place == CardPlace.BOTTOM_START
    Column(
        modifier.padding(
            top = if (bottom) 0.dp else 10.dp,
            bottom = if (bottom) 10.dp else 0.dp,
            start = if (start) 10.dp else 0.dp,
            end = if (start) 0.dp else 10.dp,
        ),
        horizontalAlignment = if (start) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // cards from the bottom because someone will want that
        for (c in if (bottom) cards.asReversed() else cards) {
            key(c.id) {
                MessageCard(
                    c,
                    lifeMs = c.said?.let { MessageCards.lifeOf(it, prefs.lifeMs) } ?: prefs.lifeMs,
                    fromStart = start,
                    onGone = { cards.remove(c); c.said?.let { messages.drop(it); it.gone() } },
                    onOpen = { c.leaving = true; c.job?.let { open(it.id) } },
                )
            }
        }
    }
}

/**
 * One card. Slides in from its side in 180 ms, leaves the same way in 160 ms, after its
 * life (Settings > System > Cards and messages > Stays for), on its ×, on a tap, swiped back toward its side, or
 * when one too many pushes it out. A job's card that becomes its message starts its time again.
 *
 * The life is a timer, not the hairline's animation: with animations turned off in the system the
 * line jumps, and the card must still leave when its time is up.
 */
@Composable
private fun MessageCard(c: Shown, lifeMs: Long, fromStart: Boolean, onGone: () -> Unit, onOpen: () -> Unit) {
    val colors = Filet.colors
    val accentDim = MaterialTheme.colorScheme.primaryContainer
    val shown = remember { Animatable(0f) }
    val life = remember { Animatable(1f) }
    val gone by rememberUpdatedState(onGone)
    val said = c.said
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(180, easing = EaseOut)) }
    LaunchedEffect(said?.id) {
        life.snapTo(1f)
        life.animateTo(0f, tween(lifeMs.toInt(), easing = LinearEasing))
    }
    LaunchedEffect(said?.id) {
        delay(lifeMs)
        c.leaving = true
    }
    LaunchedEffect(c.leaving) {
        if (!c.leaving) return@LaunchedEffect
        shown.animateTo(0f, tween(160, easing = EaseIn))
        gone()
    }
    val (what, where) = remember(said?.id) {
        val job = c.job?.let(StartedCards::words)
        if (said != null) said.text to said.detail else job ?: ("" to null)
    }
    val shape = RoundedCornerShape(10.dp)
    val line = colors.accent.copy(alpha = 0.55f)

    Row(
        Modifier
            // Turned sideways, the camera's hole is at a side: only a card beside it steps in.
            .clearOfHoles()
            .swipeAway(if (fromStart) SwipeEdge.START else SwipeEdge.END) { gone() }
            .graphicsLayer {
                translationX = (1f - shown.value) * size.width * 1.1f * if (fromStart) -1f else 1f
                alpha = shown.value
            }
            .widthIn(max = 300.dp)
            .shadow(10.dp, shape)
            .clip(shape)
            .background(colors.high)
            .border(1.dp, colors.lineSoft, shape)
            .drawWithContent {
                drawContent()
                val h = 2.dp.toPx()
                drawRect(line, topLeft = Offset(0f, size.height - h), size = Size(size.width * life.value, h))
            }
            .clickable(onClick = onOpen)
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(accentDim),
            contentAlignment = Alignment.Center,
        ) {
            Icon(c.job?.let(::jobIcon) ?: FiletIcons.Info, null, tint = colors.accent, modifier = Modifier.size(14.dp))
        }
        Column(Modifier.weight(1f, fill = false)) {
            // A message is read whole, so it wraps; a job's title is cut, since Activity has it.
            Text(what, fontSize = 12.sp, color = colors.fg2, maxLines = if (said != null) MESSAGE_LINES else 1, overflow = TextOverflow.Ellipsis)
            if (where != null) {
                Text(
                    where, fontSize = 11.5.sp, color = if (said != null) colors.fg3 else colors.accent,
                    maxLines = if (said != null) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        said?.undo?.let { undo ->
            Text(
                "Undo", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !c.leaving) { c.leaving = true; undo() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        Box(
            Modifier.size(30.dp).clip(CircleShape).clickable { c.leaving = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(FiletIcons.Close, "Close", tint = colors.fg3, modifier = Modifier.size(14.dp))
        }
    }
}

/** Enough for the longest message there is; past it the words are cut. */
private const val MESSAGE_LINES = 5
