package dev.niccc2007.filet.portal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.ContextMenu
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.browser.menuAction
import dev.niccc2007.filet.playback.holdable
import dev.niccc2007.filet.settings.CompactSwitch
import dev.niccc2007.filet.settings.SmallButton
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.tabs.ChipRow
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * The Portal page, laid out like Carry on: a summary card whose numbers are also the filters,
 * then what is sending, what is live, what failed and what expired, each send a row with its
 * picture, name, message, size and time left, and a hold menu. Hosts and how long files are kept
 * sit in one card at the bottom: set once, rarely touched. See the round 2 mock,
 * docs/design/mockups/filet-portal-redesign-mock.html.
 */
@Composable
fun PortalScreen(vm: BrowserViewModel) {
    val portal = vm.portal
    val sends by portal.sends.collectAsState()
    // Ticks each half minute, so times left and Expired move without a send changing.
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(30_000) } }
    val colors = Filet.colors
    var only by remember { mutableStateOf<PortalShelf?>(null) }
    var selected by remember { mutableStateOf<Set<Long>?>(null) }
    var menu by remember { mutableStateOf<Pair<PortalSend, Offset>?>(null) }
    var deleting by remember { mutableStateOf<List<PortalSend>?>(null) }
    var cancelling by remember { mutableStateOf<PortalSend?>(null) }
    val summary = PortalRules.summary(sends, now)
    val shown = PortalRules.shown(sends, now, only)

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("portal")
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        item { TabHeader("Filet Portal") { SmallButton("Send files") { vm.pickToPortal() } } }
        if (summary.all == 0) {
            item {
                EmptyTab(
                    FiletIcons.Share, "Nothing sent yet",
                    "Send files makes a link and QR that work in Filet or a browser.",
                )
            }
        } else {
            item { SummaryCard(summary, only, now) { only = if (only == it) null else it } }
            selected?.let { sel ->
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (sel.isEmpty()) "Tap sends to select them" else "${sel.size} selected",
                            fontSize = 12.5.sp, color = colors.fg2, modifier = Modifier.weight(1f),
                        )
                        if (sel.isNotEmpty()) {
                            SmallBtn("Delete") { deleting = sends.filter { it.id in sel } }
                            Spacer(Modifier.width(6.dp))
                        }
                        SmallBtn("Done") { selected = null }
                    }
                }
            }
            for (shelf in PortalShelf.entries) {
                val rows = shown.filter { PortalRules.shelf(it, now) == shelf }
                if (rows.isEmpty()) continue
                item(key = "head-${shelf.name}") {
                    ShelfHead(
                        shelf,
                        onClear = if (shelf == PortalShelf.EXPIRED) ({ portal.clearExpired() }) else null,
                        onCheck = if (shelf == PortalShelf.LIVE) ({ portal.checkAll() }) else null,
                        checking = shelf == PortalShelf.LIVE && rows.any { it.report?.running == true },
                    )
                }
                items(rows, key = { it.id }) { s ->
                    SendRow(
                        s, now, portal,
                        picked = selected?.let { s.id in it },
                        onTap = {
                            val sel = selected
                            if (sel != null) selected = if (s.id in sel) sel - s.id else sel + s.id
                            else vm.openPortalSend(s.id)
                        },
                        onHold = { at -> if (selected == null) menu = s to at },
                        onCancel = { cancelling = s },
                        onResend = { portal.resend(s, all = s.link.isEmpty()) },
                    )
                }
            }
        }
        item { HostsCard(portal, vm::toast) }
        item { Spacer(Modifier.height(24.dp)) }
    }

    menu?.let { (s, at) ->
        SendMenu(
            vm, s, at, now,
            onDismiss = { menu = null },
            onSelect = { selected = setOf(s.id) },
            onCancel = { cancelling = s },
            onDelete = { deleting = listOf(s) },
        )
    }
    deleting?.let { list ->
        DeleteConfirm(list, now, onDismiss = { deleting = null }) {
            portal.delete(list.map { it.id })
            selected = null
        }
    }
    cancelling?.let { s ->
        CancelConfirm(s, onDismiss = { cancelling = null }) { portal.cancel(s.id) }
    }
}

/** The top card: what is live, what expires next, and the five numbers that filter the list. */
@Composable
private fun SummaryCard(sum: PortalRules.Summary, only: PortalShelf?, now: Long, onFilter: (PortalShelf?) -> Unit) {
    val colors = Filet.colors
    PortalCard {
        Text(
            when {
                sum.live > 0 -> "${plural(sum.live, "link", "links")} live, ${humanSize(sum.liveBytes)} out there"
                (sum.counts[PortalShelf.SENDING] ?: 0) > 0 -> "Sending now"
                else -> "Nothing live"
            },
            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        )
        sum.next?.let { n ->
            Spacer(Modifier.height(3.dp))
            Text(
                "“${n.title}” is the next to expire, in ${PortalRules.timeLeft(n.expires - now)}.",
                fontSize = 12.sp, color = colors.fg2, lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(11.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Stat(sum.all, "All", only == null, bad = false, Modifier.weight(1f)) { onFilter(null) }
            for (sh in PortalShelf.entries) {
                val n = sum.counts[sh] ?: 0
                Stat(n, shortLabel(sh), only == sh, bad = sh == PortalShelf.FAILED && n > 0, Modifier.weight(1f)) { onFilter(sh) }
            }
        }
    }
}

private fun shortLabel(sh: PortalShelf): String = when (sh) {
    PortalShelf.SENDING -> "Sending"
    PortalShelf.LIVE -> "Live"
    PortalShelf.FAILED -> "Failed"
    PortalShelf.EXPIRED -> "Expired"
}

/** One number of the summary card, which is also a filter: on, it lights. */
@Composable
private fun Stat(count: Int, label: String, on: Boolean, bad: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Filet.colors
    val ink = if (bad) colors.bad else if (on) colors.accent else MaterialTheme.colorScheme.onSurface
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) colors.accent.copy(alpha = 0.14f) else colors.sunken)
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(count.toString(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink)
        Text(label, fontSize = 10.sp, color = if (bad) colors.bad else colors.fg3, maxLines = 1)
    }
}

/** A section's heading, with Clear all on Expired and Check all on Live (the spinner while it runs). */
@Composable
private fun ShelfHead(shelf: PortalShelf, onClear: (() -> Unit)?, onCheck: (() -> Unit)? = null, checking: Boolean = false) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            shelf.label.uppercase(), fontSize = 10.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold,
            color = colors.fg3, modifier = Modifier.weight(1f),
        )
        if (onClear != null) {
            Text(
                "Clear all", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClear).padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        if (checking) {
            CircularProgressIndicator(Modifier.padding(horizontal = 6.dp).size(14.dp), color = colors.accent, strokeWidth = 1.5.dp)
        } else if (onCheck != null) {
            Text(
                "Check all", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onCheck).padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
}

/**
 * One send. Its picture when it has one, else the item's own thumbnail or a count; its name, its
 * message, and a line of facts. While it runs, a bar and Cancel; when something failed, Send
 * again. A tap opens its sheet (the QR, once live); a hold, its menu.
 */
@Composable
private fun SendRow(
    s: PortalSend,
    now: Long,
    portal: Portal,
    picked: Boolean?,
    onTap: () -> Unit,
    onHold: (Offset) -> Unit,
    onCancel: () -> Unit,
    onResend: () -> Unit,
) {
    val colors = Filet.colors
    val shelf = PortalRules.shelf(s, now)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (picked == true) colors.accent.copy(alpha = 0.12f) else colors.raised)
            .holdable(onClick = onTap, onHold = onHold)
            .padding(horizontal = 11.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SendThumb(s, 44)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    s.title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (s.message.isNotEmpty()) {
                    Text(
                        s.message, fontSize = 11.5.sp, fontStyle = FontStyle.Italic, color = colors.fg2,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
                    )
                }
                val bad = shelf == PortalShelf.FAILED
                Text(rowLine(s, now), fontSize = 11.sp, color = if (bad) colors.bad else colors.fg3, maxLines = 2, lineHeight = 14.sp)
            }
            when {
                picked != null -> {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        if (picked) FiletIcons.Check else FiletIcons.SelectBox, if (picked) "Selected" else "Not selected",
                        tint = if (picked) colors.accent else colors.fg3, modifier = Modifier.size(18.dp),
                    )
                }
                shelf == PortalShelf.LIVE -> {
                    // A check's verdict, once there is one: it says what was found then, and the
                    // line says when, so an old All there reads as old.
                    s.report?.let { r ->
                        Spacer(Modifier.width(8.dp))
                        VerdictMark(PortalCheck.row(r))
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(FiletIcons.QrMake, "Show the QR", tint = colors.fg2, modifier = Modifier.size(22.dp))
                }
            }
        }
        if (s.running) {
            Spacer(Modifier.height(8.dp))
            Bar(if (s.total > 0) (s.doneBytes.toFloat() / s.total).coerceIn(0f, 1f) else 0f, 4.dp)
            if (s.doing.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                Text("Now: ${s.doing}", fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (picked == null) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    SmallBtn("Cancel", onClick = onCancel)
                }
            }
        } else if (shelf == PortalShelf.FAILED && picked == null) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                SmallBtn("Send again", onClick = onResend)
            }
        }
    }
}

/** The facts line of a row, by what state the send is in. */
private fun rowLine(s: PortalSend, now: Long): String {
    val what = filesLine(s)
    return when {
        s.running -> {
            val left = PortalProgress.left(s.doneBytes, s.total, now - s.at)
            "${humanSize(s.doneBytes)} of ${humanSize(s.total)}" + (left?.let { " · $it" } ?: "")
        }
        s.link.isEmpty() -> s.error.ifEmpty { "No link" } + " · $what"
        s.expires in 1..now -> "$what · expired ${until(s.expires, now)}"
        s.failed.isNotEmpty() -> "${s.failed.size} of ${s.files.size} didn't go: ${s.failed.joinToString { it.name }}. The rest are live ${lasts(s.expires, now)}"
        else -> "$what · ${lasts(s.expires, now)}" + checked(s, now)
    }
}

/** " · checked 12:41" once a send has been checked, so a verdict carries its age. */
private fun checked(s: PortalSend, now: Long): String =
    s.report?.takeIf { !it.running }?.let { " · checked ${until(it.at, now)}" }.orEmpty()

/** "48 files · 1.2 GB": the items, with what a folder holds counted in. */
internal fun filesLine(s: PortalSend): String {
    val count = s.files.sumOf { if (it.folder && it.inside > 0) it.inside else 1 }
    return "${plural(count, "file", "files")} · ${humanSize(s.total)}"
}

internal fun plural(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

/** A send's picture: its attachment, else its one item's thumbnail, else how many items. */
@Composable
internal fun SendThumb(s: PortalSend, sizeDp: Int) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(10.dp)
    val node = s.attachment?.let { a -> VNode(VPath.of("local", a.path.replace('\\', '/')), isDir = false, size = a.size, mtime = 0) }
        ?: s.files.singleOrNull()?.takeIf { it.path.isNotEmpty() && !it.folder }?.let { f ->
            runCatching { VNode(VPath.parse(f.path), isDir = false, size = f.size, mtime = 0) }.getOrNull()
        }
    Box(
        Modifier.size(sizeDp.dp).clip(shape).background(colors.sunken),
        contentAlignment = Alignment.Center,
    ) {
        if (node != null) {
            FileThumb(node, sizeDp.dp, colors.fg2, Modifier.size(sizeDp.dp))
        } else {
            Text(
                if (s.files.size > 1) s.files.size.toString() else if (s.files.firstOrNull()?.folder == true) "ZIP" else "",
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.fg2,
            )
        }
    }
}

/** A send's hold menu: only the rows that apply, never greyed ones. */
@Composable
private fun SendMenu(
    vm: BrowserViewModel,
    s: PortalSend,
    at: Offset,
    now: Long,
    onDismiss: () -> Unit,
    onSelect: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val portal = vm.portal
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shelf = PortalRules.shelf(s, now)
    val quick = ArrayList<SelectionAction>()
    val rest = ArrayList<SelectionAction>()
    if (s.link.isNotEmpty() && shelf != PortalShelf.EXPIRED) {
        quick += menuAction("qr", "Show the QR", FiletIcons.QrMake) { vm.openPortalSend(s.id) }
        quick += menuAction("copy", "Copy link", FiletIcons.Copy) { vm.copyText(s.link, "Link copied") }
        quick += menuAction("share", "Share link…", FiletIcons.Share) { shareLink(ctx, s) }
    }
    when (val place = portal.placeOf(s)) {
        is PortalPlace.One -> rest += menuAction("where", "Open location", FiletIcons.Open) { vm.showJobItems(place.items.map { it.toString() }) }
        PortalPlace.Several -> rest += menuAction("what", "Show what was sent", FiletIcons.Folder) { vm.openPortalSend(s.id) }
        PortalPlace.Nowhere -> Unit
    }
    if (!s.running && s.link.isNotEmpty() && s.failed.isNotEmpty() && shelf != PortalShelf.EXPIRED) {
        // send the whole thing again, sure
        rest += menuAction("again", "Send again", FiletIcons.Redo) { portal.resend(s) }
    }
    if (!s.running && (shelf == PortalShelf.EXPIRED || s.link.isEmpty())) {
        rest += menuAction("anew", "Send these again as a new link", FiletIcons.Redo) { portal.resend(s, all = true) }
    }
    rest += menuAction("select", "Select", FiletIcons.SelectBox, group = SelectionAction.Group.EDIT, run = onSelect)
    if (s.running) {
        rest += SelectionAction("cancel", "Cancel sending", FiletIcons.Close, danger = true, group = SelectionAction.Group.EDIT, run = onCancel)
    }
    rest += SelectionAction("delete", "Delete…", FiletIcons.Delete, danger = true, group = SelectionAction.Group.EDIT, run = onDelete)
    ContextMenu(
        title = s.title,
        subtitle = null,
        meta = filesLine(s),
        thumb = null,
        quick = quick,
        rest = rest,
        onDismiss = onDismiss,
        onBlocked = vm::toast,
        offsetX = at.x.toInt(),
        offsetY = at.y.toInt(),
    )
}

/** Hand a send's link to another app. */
internal fun shareLink(ctx: android.content.Context, s: PortalSend) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TEXT, s.link)
        .putExtra(android.content.Intent.EXTRA_SUBJECT, s.title)
    runCatching {
        ctx.startActivity(android.content.Intent.createChooser(send, "Share the link").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Delete asks first, red with no close cross. It says plainly what Delete can and cannot do: the
 * send leaves this list, and a live link keeps working until it expires, because no host in use
 * lets Filet take a file down early.
 */
@Composable
private fun DeleteConfirm(list: List<PortalSend>, now: Long, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = Filet.colors
    val one = list.singleOrNull()
    val live = list.filter { it.link.isNotEmpty() && (it.expires > now || it.expires == NO_END) }
    Dlg(onDismiss) {
        DlgHeader(
            FiletIcons.Delete,
            if (one != null) "Delete “${one.title}”?" else "Delete ${list.size} sends?",
            sub = one?.let { s -> filesLine(s) + if (s in live) " · live ${lasts(s.expires, now)}" else "" },
            tone = DlgTone.BAD,
        )
        DlgBody {
            // PROSE OK: a delete that cannot take the files down must say so before it is pressed.
            Text(
                when {
                    live.isEmpty() -> "It leaves this list. Nothing of it is live any more."
                    one != null -> "It leaves this list. The link itself keeps working ${lasts(one.expires, now)}: " +
                        "none of the hosts lets Filet take files down early. Without the link the files can't be read."
                    else -> "They leave this list. ${plural(live.size, "link is", "links are")} still live and keep working until they expire: " +
                        "none of the hosts lets Filet take files down early. Without a link its files can't be read."
                },
                fontSize = 12.5.sp, lineHeight = 18.sp, color = colors.fg2,
            )
        }
        DlgFooter {
            DlgBtn("Keep it", onClick = onDismiss)
            DlgBtn("Delete", BtnKind.DANGER) { onConfirm(); onDismiss() }
        }
    }
}

/** Cancel asks first: what went up stays unreadable on the hosts, and nothing gets a link. */
@Composable
private fun CancelConfirm(s: PortalSend, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = Filet.colors
    val done = s.upCount
    Dlg(onDismiss) {
        DlgHeader(
            FiletIcons.Close, "Cancel “${s.title}”?",
            sub = "$done of ${plural(s.files.size, "file", "files")} already went up",
            tone = DlgTone.BAD,
        )
        DlgBody {
            Text(
                "Nothing gets a link. What went up is left unreadable on the hosts until they expire it.",
                fontSize = 12.5.sp, lineHeight = 18.sp, color = colors.fg2,
            )
        }
        DlgFooter {
            DlgBtn("Keep sending", onClick = onDismiss)
            DlgBtn("Cancel it", BtnKind.DANGER) { onConfirm(); onDismiss() }
        }
    }
}

/**
 * Hosts and how long files are kept, in one card. Each host has a dot for how it did last time:
 * green answered, amber refused, grey not used for this length; so a failing host shows before a
 * send, not after it. Scatter sits with them, as the way the hosts are used.
 *
 * Each host has Test, and the heading Test all ([Portal.test], [Portal.testAll]): a small
 * `test.txt` uploaded the way a piece is. The result is written under the host and its dot
 * follows it while it is fresh; Test all ends with one [toast] saying how it went.
 */
@Composable
private fun HostsCard(portal: Portal, toast: (String) -> Unit) {
    val colors = Filet.colors
    val hosts by portal.hosts.collectAsState()
    val scatter by portal.scatter.collectAsState()
    val last by portal.lastOutcome.collectAsState()
    val tests by portal.tests.collectAsState()
    val testing by portal.testing.collectAsState()
    val testingAll by portal.testingAll.collectAsState()
    // Every second while a test counts up, every half minute for "1 min ago" otherwise.
    val now by produceState(System.currentTimeMillis(), testing.isEmpty()) {
        while (true) {
            value = System.currentTimeMillis()
            // look every 30 seconds. faster when it's on fire
            delay(if (testing.isEmpty()) 30_000 else 1_000)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 15.dp, end = 8.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "HOSTS", fontSize = 10.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold, color = colors.fg3,
            modifier = Modifier.weight(1f),
        )
        if (testingAll.isEmpty()) SmallBtn("Test all") { portal.testAll(toast) }
        else SmallBtn("Testing ${testingAll.count { it in testing }} of ${testingAll.size}…", enabled = false) {}
    }
    PortalCard {
        Text(
            "A file is kept as long as its host keeps it. A send tries the hosts top to bottom.",
            fontSize = 11.sp, color = colors.fg3, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        for (h in PortalHost.byKeep(PortalHost.offered)) {
            val on = h in hosts
            val test = tests[h]
            val since = testing[h]
            val mark = PortalRules.mark(h, on, last[h], test, now)
            // While a test speaks for the host, its own line says how it did, not the last send.
            val fromTest = since != null || test?.fresh(now) == true
            HostLine(
                mark, h.label,
                "up to ${humanSize(h.maxBytes)} · ${PortalRules.keepsLine(h)}" +
                    (if (h.browserReads) " · the page reads it directly" else "") + when {
                    mark == HostMark.REFUSED && !fromTest -> " · refused something last time"
                    !on && h in PortalHost.OPT_IN -> " · off until you switch it on"
                    else -> ""
                },
                on,
                result = HostTest.line(test, since, on, now) { until(it, now) }?.let { line ->
                    line to when {
                        since != null || test == null -> colors.fg2
                        test.ok -> colors.good
                        else -> colors.warn
                    }
                },
                testing = since != null,
                onTest = { portal.test(h) },
            ) { portal.setHost(h, it) }
        }
        val gone = PortalHost.entries.filterNot { it.sends }
        if (gone.isNotEmpty()) {
            // PROSE OK: a host gone from the list says why, once, at the foot of the card.
            Text(
                "No longer offered: " + gone.joinToString(" · ") { "${it.label} (${PortalRules.whyGone(it)})" } +
                    ". Links made while they were used still open while the host serves them.",
                fontSize = 10.5.sp, lineHeight = 14.sp, color = colors.fg3,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(colors.seam))
        HostLine(null, "Scatter", "Every file split across all the hosts that are on. No host holds a whole file, even sealed.", scatter) {
            portal.setScatter(it)
        }
    }
}

/**
 * One row of the Hosts card: its dot, name and details, the last test's [result] in its tone,
 * then Test ([onTest]; a spinner while [testing]) and the switch. Tapping the row turns it on or
 * off; only the word Test tests.
 */
@Composable
private fun HostLine(
    mark: HostMark?,
    title: String,
    sub: String,
    on: Boolean,
    result: Pair<String, androidx.compose.ui.graphics.Color>? = null,
    testing: Boolean = false,
    onTest: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!on) }.padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val dot = when (mark) {
            HostMark.ANSWERED -> colors.good
            HostMark.REFUSED -> colors.warn
            HostMark.OFF -> colors.fg3.copy(alpha = 0.5f)
            HostMark.NEW -> colors.fg3
            null -> null
        }
        Box(Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) {
            if (dot != null) Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(dot))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(sub, fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp)
            result?.let { (line, tone) -> Text(line, fontSize = 10.5.sp, color = tone, lineHeight = 14.sp) }
        }
        if (onTest != null) {
            Spacer(Modifier.width(4.dp))
            if (testing) {
                Box(Modifier.padding(horizontal = 11.dp).size(14.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = colors.accent, strokeWidth = 1.5.dp)
                }
            } else {
                SmallBtn("Test", onClick = onTest)
            }
        }
        Spacer(Modifier.width(8.dp))
        CompactSwitch(on, onChange)
    }
}


/** A raised card on the page, the kit's card shape. */
@Composable
private fun PortalCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Filet.colors.raised)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

/** How long a send lasts, after a word like "live": "until 18:40", "with no end date". */
internal fun lasts(expires: Long, now: Long): String =
    if (expires == NO_END) "with no end date" else "until " + until(expires, now)

/** A time as the phone writes it, with the day when it is not today. */
internal fun until(at: Long, now: Long): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    val day = { t: Long -> java.util.Calendar.getInstance().apply { timeInMillis = t }.let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) } }
    return if (day(at) == day(now)) time
    else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)) + " " + time
}

/** A bar on a sunken track. */
@Composable
internal fun Bar(frac: Float, height: androidx.compose.ui.unit.Dp) {
    val colors = Filet.colors
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)).background(colors.sunken),
    ) {
        Box(Modifier.fillMaxWidth(frac).height(height).clip(RoundedCornerShape(height / 2)).background(colors.accent))
    }
}

/**
 * A group held in a thin-bordered box on a sunken ground, so what belongs together reads as one
 * thing and the sheet needs no empty space to separate it from the next.
 */
@Composable
internal fun Boxed(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content,
    )
}
