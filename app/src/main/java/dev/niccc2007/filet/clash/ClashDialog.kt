package dev.niccc2007.filet.clash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.EntryDisplay
import dev.niccc2007.filet.browser.EntryFormat
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.collisionLabel
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.elevated.throughElevated
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.ops.ClashItem
import dev.niccc2007.filet.ops.ClashQuestion
import dev.niccc2007.filet.ops.ClashReply
import dev.niccc2007.filet.ops.ClashRules
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgForm
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.CollisionChoice

/** The three answers, in the Bin's order; Keep both is the one lit. */
private val ANSWERS = listOf(CollisionChoice.SKIP, CollisionChoice.OVERWRITE, CollisionChoice.KEEP_BOTH)

/**
 * The question for [ClashGate], drawn with the app's other dialogues (mock
 * `docs/design/mockups/filet-name-clash-mock.html`): one taken name at a time, both items side by side
 * with the newer marked, "Do this for all"; "See all" opens every taken name of the folder in a list,
 * the ones that are the same file grouped. [onStop] stops the job the question holds.
 */
@Composable
fun ClashPrompt(vfs: Vfs, onStop: (Long) -> Unit) {
    DisposableEffect(Unit) {
        ClashGate.attach()
        onDispose { ClashGate.detach() }
    }
    val p = ClashGate.pending.collectAsState().value ?: return
    val hidden by ClashGate.hidden.collectAsState()
    if (hidden) return
    val q = p.q
    var list by remember(p) { mutableStateOf(false) }
    val elevated = throughElevated(vfs, listOf(q.into))
    if (list) ManyCard(q, elevated, onStop) else OneCard(q, elevated) { list = true }
}

@Composable
private fun OneCard(q: ClashQuestion, elevated: Boolean, seeAll: () -> Unit) {
    val item = q.items.getOrNull(q.at) ?: q.items.first()
    val name = item.there.path.name
    var all by remember(q) { mutableStateOf(false) }
    val newer = ClashRules.newer(item.from, item.there)
    Dlg(onDismiss = ClashGate::hide, form = DlgForm.CARD, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(
            if (q.kind == JobKind.MOVE) FiletIcons.Move else FiletIcons.Copy,
            ClashWords.title(name, q.into.name),
            sub = ClashWords.sub(ClashWords.doing(q), q.at, q.items.size, q.count, q.merging),
            onClose = ClashGate::hide,
            name = name,
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Side(item.from, name, ClashWords.doing(q), ClashWords.from(q, item), newer == 0, Modifier.weight(1f))
            Side(item.there, name, "There now", "in " + q.into.name, newer == 1, Modifier.weight(1f))
        }
        if (q.items.size > 1) {
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { DlgTick(all, "Do this for all ${q.items.size}") { all = !all } }
                Text(
                    "See all",
                    color = Filet.colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = seeAll).padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        DlgFooter {
            // keep both. it's always keep both
            for (c in ANSWERS) {
                DlgBtn(collisionLabel(c), kind = if (c == CollisionChoice.KEEP_BOTH) BtnKind.PRIMARY else BtnKind.PLAIN) {
                    ClashGate.answer(ClashReply.One(c, all))
                }
            }
        }
    }
}

/** One side of the comparison: what it is, a picture of it, its size and date, where it is. */
@Composable
private fun Side(n: VNode, name: String, label: String, where: String, newer: Boolean, modifier: Modifier) {
    val colors = Filet.colors
    val fg = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(11.dp)
    val edge = if (newer) colors.accent.copy(alpha = 0.55f) else fg.copy(alpha = 0.17f)
    Column(modifier.clip(shape).background(colors.sunken).border(1.dp, edge, shape).padding(8.dp)) {
        // shouting labels
        Text(label.uppercase(), fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = colors.fg3, letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
        Box(Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(8.dp)).background(colors.high), contentAlignment = Alignment.Center) {
            FileThumb(n, 92.dp, colors.fg3)
        }
        Text(name, fontSize = 12.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 7.dp))
        Text(if (n.size >= 0) humanSize(n.size) else "", fontSize = 11.5.sp, color = fg, modifier = Modifier.padding(start = 2.dp, top = 3.dp))
        Row(Modifier.padding(start = 2.dp, top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stamp(n), fontSize = 11.5.sp, color = colors.fg2, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            if (newer) {
                Spacer(Modifier.width(6.dp))
                NewerTag()
            }
        }
        Text(where, fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 2.dp))
    }
}

@Composable
private fun NewerTag() {
    val colors = Filet.colors
    Text(
        "NEWER",
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(colors.accent).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

private fun stamp(n: VNode) = if (n.mtime > 0) EntryFormat.date(n.mtime, EntryDisplay()) else ""

/**
 * Every taken name of the folder at once: the same files grouped and skipped unless unticked, the rest
 * each with its own choice, and one choice for all. Continue answers them all; Stop stops the job.
 */
@Composable
private fun ManyCard(q: ClashQuestion, elevated: Boolean, onStop: (Long) -> Unit) {
    val colors = Filet.colors
    val fg = MaterialTheme.colorScheme.onSurface
    val same = q.items.filter { it.same }
    var skipSame by remember(q) { mutableStateOf(true) }
    val picks = remember(q) { mutableStateMapOf<VPath, CollisionChoice>() }
    val shown = if (skipSame) q.items.filterNot { it.same } else q.items
    val pick = { it: ClashItem -> picks[it.from.path] ?: if (it.same) CollisionChoice.SKIP else CollisionChoice.KEEP_BOTH }
    val forAll = shown.map(pick).distinct().singleOrNull()
    Dlg(onDismiss = ClashGate::hide, form = DlgForm.CARD, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(
            if (q.kind == JobKind.MOVE) FiletIcons.Move else FiletIcons.Copy,
            ClashWords.many(q.items.size, q.into.name),
            sub = ClashWords.sub(ClashWords.doing(q), 0, 1, q.count, q.merging),
            onClose = ClashGate::hide,
        )
        if (same.isNotEmpty()) {
            val shape = RoundedCornerShape(11.dp)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 8.dp).clip(shape).background(colors.sunken)
                    .border(1.dp, fg.copy(alpha = 0.17f), shape).padding(start = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(colors.good.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Text("=", color = colors.good, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text("${same.size} ${if (same.size == 1) "is" else "are"} the same file", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = fg)
                    Text("Same name, size and content", fontSize = 11.sp, color = colors.fg3)
                }
                Box(Modifier.width(132.dp)) { DlgTick(skipSame, "Skip them") { skipSame = !skipSame } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (skipSame && same.isNotEmpty()) "${shown.size} differ" else "${shown.size} taken").uppercase(),
                fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = colors.fg3, letterSpacing = 0.6.sp,
            )
            Spacer(Modifier.weight(1f))
            Text("For all", fontSize = 11.sp, color = colors.fg3, modifier = Modifier.padding(end = 8.dp))
            DlgSegments(ANSWERS.map(::collisionLabel), ANSWERS.indexOf(forAll), Modifier.width(196.dp)) { i ->
                shown.forEach { picks[it.from.path] = ANSWERS[i] }
            }
        }
        val shape = RoundedCornerShape(11.dp)
        val listState = rememberLazyListState()
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(horizontal = 14.dp).clip(shape).background(colors.sunken)
                .border(1.dp, fg.copy(alpha = 0.17f), shape).downCue(listState),
            state = listState,
        ) {
            itemsIndexed(shown, key = { _, it -> it.from.path.toString() }) { i, it ->
                val newer = ClashRules.newer(it.from, it.there)
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp)) {
                    Text(it.there.path.name, fontSize = 12.5.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Line(it.from, ClashWords.doing(q), newer == 0)
                    Line(it.there, "There now", newer == 1)
                    DlgSegments(ANSWERS.map(::collisionLabel), ANSWERS.indexOf(pick(it)), Modifier.fillMaxWidth().padding(top = 7.dp)) { c ->
                        picks[it.from.path] = ANSWERS[c]
                    }
                }
                if (i < shown.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.08f)))
            }
        }
        Spacer(Modifier.height(8.dp))
        DlgFooter {
            DlgBtn("Stop") { onStop(q.job) }
            DlgBtn("Continue", kind = BtnKind.PRIMARY) {
                ClashGate.answer(ClashReply.Each(q.items.associate { it.from.path to pick(it) }))
            }
        }
    }
}

/** One side of a listed clash: its picture, whose it is, its size and date, and Newer. */
@Composable
private fun Line(n: VNode, label: String, newer: Boolean) {
    val colors = Filet.colors
    val fg = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(colors.high), contentAlignment = Alignment.Center) {
            FileThumb(n, 26.dp, colors.fg3)
        }
        Text(label, fontSize = 11.5.sp, color = colors.fg3, maxLines = 1, modifier = Modifier.padding(start = 8.dp).width(62.dp))
        Text(
            listOf(if (n.size >= 0) humanSize(n.size) else "", stamp(n)).filter { it.isNotEmpty() }.joinToString(" · "),
            fontSize = 11.5.sp, color = if (newer) fg else colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (newer) NewerTag()
    }
}
