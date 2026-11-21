package dev.niccc2007.filet.portal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FileKind
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.link.PortalLink
import dev.niccc2007.filet.settings.SmallButton
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.tabs.ChipRow
import dev.niccc2007.filet.ui.tabs.NLead
import dev.niccc2007.filet.ui.tabs.NRow
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.tabs.ToggleRow
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import java.text.DateFormat
import java.util.Date
import dev.niccc2007.filet.ui.downCue

/**
 * The Portal page: how long files are kept, which hosts are on, and every send with its link.
 * Send files picks what to send; the Share dialog's Filet Portal does the same for a selection.
 */
@Composable
fun PortalScreen(vm: BrowserViewModel) {
    val portal = vm.portal
    val hosts by portal.hosts.collectAsState()
    val keep by portal.keep.collectAsState()
    val scatter by portal.scatter.collectAsState()
    val sends by portal.sends.collectAsState()
    val colors = Filet.colors
    val now = System.currentTimeMillis()

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("portal")
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        item { TabHeader("Filet Portal") { SmallButton("Send files") { vm.pickToPortal() } } }
        item {
            Text(
                "Files are sealed on this phone, then spread over free hosts. Only the link opens them.",
                fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp,
                modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 4.dp),
            )
        }
        item {
            Box(Modifier.padding(horizontal = 15.dp)) {
                ChipRow("Keep files for", Portal.KEEPS.map { Portal.keepLabel(it) }, Portal.keepLabel(keep)) { picked ->
                    Portal.KEEPS.firstOrNull { Portal.keepLabel(it) == picked }?.let { portal.setKeep(it) }
                }
            }
        }
        item { SectionRow("Hosts") }
        items(PortalHost.entries) { h ->
            val on = h in hosts
            NRow(
                title = h.label,
                sub = "up to ${humanSize(h.maxBytes)} · keeps ${keeps(h)}" +
                    if (on && !h.keeps(keep)) " · not for ${Portal.keepLabel(keep)}" else "",
                lead = NLead.Glyph(FiletIcons.Share),
                trailing = {
                    Switch(checked = on, onCheckedChange = { portal.setHost(h, it) }, modifier = Modifier.scale(0.7f))
                },
                onClick = { portal.setHost(h, !on) },
            )
        }
        item {
            Column(Modifier.padding(horizontal = 15.dp)) {
                ToggleRow("Scatter: split every file across the hosts", scatter) { portal.setScatter(it) }
                Text(
                    "No host holds a whole file, even sealed. Slower; a browser reads it through Filet's relay.",
                    fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp,
                )
            }
        }
        item { SectionRow("Sent (${sends.size})") }
        if (sends.isEmpty()) {
            item {
                Text(
                    "Nothing sent yet. Send files above, or select files and pick Share > Filet Portal.",
                    fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp,
                    modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 4.dp),
                )
            }
        }
        items(sends, key = { it.id }) { s ->
            NRow(
                title = sendTitle(s),
                sub = sendLine(s, now),
                lead = NLead.Glyph(if (s.error.isNotEmpty() || s.failed.isNotEmpty()) FiletIcons.Info else FiletIcons.Share),
                trailing = { if (!s.running) SmallBtn("Forget") { portal.forget(s.id) } },
                onClick = { vm.openPortalSend(s.id) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private fun keeps(h: PortalHost): String =
    if (h.keepsUpTo >= DAY) "up to ${h.keepsUpTo / DAY} days" else if (h.keepsUpTo > HOUR) "${h.keepsUpTo / HOUR} hours" else "1 hour"

private fun sendTitle(s: PortalSend): String =
    s.files.singleOrNull()?.name ?: "${s.files.size} files · ${humanSize(s.total)}"

/** A time as the phone writes it, with the day when it is not today. */
internal fun until(at: Long, now: Long): String {
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    val day = { t: Long -> java.util.Calendar.getInstance().apply { timeInMillis = t }.let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) } }
    return if (day(at) == day(now)) time
    else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at)) + " " + time
}

private fun sendLine(s: PortalSend, now: Long): String = when {
    s.running -> "sending · ${humanSize(s.doneBytes)} of ${humanSize(s.total)}"
    s.error.isNotEmpty() -> s.error
    s.expires in 1..now -> "expired"
    s.failed.isNotEmpty() -> "${s.failed.size} did not go · until ${until(s.expires, now)}"
    else -> "until ${until(s.expires, now)} · tap for the QR"
}

/** A send's sheet, from inside Filet. See the one below. */
@Composable
fun PortalSendSheet(vm: BrowserViewModel, id: Long, onClose: () -> Unit) =
    PortalSendSheet(vm.portal, { text, message -> vm.copyText(text, message) }, id, onClose)

/**
 * A send: its progress while it runs, then its QR and link, and how each file went. The same
 * sheet whether it was opened from the Portal page, by sending from Filet, or over another app by
 * [PortalShareTarget]: staying on it while it runs turns it into the QR when the link is ready.
 *
 * Decision: no close cross in the corner. While it runs the way out is Minimize, which says what
 * happens - the send carries on in Activity - where Done and a cross both read as ending it. Once
 * the link is ready, Done in the footer is the way out, and a cross beside it would be a second
 * button for the same thing.
 */
@Composable
fun PortalSendSheet(
    portal: Portal,
    copyText: (text: String, message: String) -> Unit,
    id: Long,
    onClose: () -> Unit,
) {
    val sends by portal.sends.collectAsState()
    val s = sends.firstOrNull { it.id == id } ?: run { onClose(); return }
    val colors = Filet.colors
    // Ticks once a second while it runs, so the time left moves between progress updates.
    val now by produceState(System.currentTimeMillis(), s.running) {
        while (s.running) { value = System.currentTimeMillis(); delay(1000) }
        value = System.currentTimeMillis()
    }
    Dlg(onClose) {
        DlgHeader(
            FiletIcons.Share, "Filet Portal",
            sub = sendTitle(s) + if (s.link.isNotEmpty()) " · until ${until(s.expires, now)}" else "",
        )
        DlgBody {
            when {
                s.running -> SendingNow(s, now)
                s.error.isNotEmpty() -> DlgWarn(s.error)
                else -> LinkReady(s, now) { copyText(s.link, "Link copied") }
            }
            DlgSection("Files")
            Boxed {
                s.files.take(20).forEachIndexed { i, f ->
                    if (i > 0) Rule()
                    SentLine(s, i, f)
                }
            }
            if (s.files.size > 20) DlgCaption("and ${s.files.size - 20} more")
        }
        DlgFooter {
            when {
                s.running -> DlgBtn("Minimize", BtnKind.PRIMARY, onClick = onClose)
                else -> {
                    if (s.failed.isNotEmpty() || s.error.isNotEmpty()) {
                        DlgBtn("Send again", fill = false) {
                            portal.resend(s, all = s.error.isNotEmpty())
                            onClose()
                        }
                    }
                    if (s.link.isNotEmpty()) DlgBtn("Copy link") { copyText(s.link, "Link copied") }
                    DlgBtn("Done", BtnKind.PRIMARY, onClick = onClose)
                }
            }
        }
    }
}

/** The running half: how far, how long left, and what it is doing this moment. */
@Composable
private fun SendingNow(s: PortalSend, now: Long) {
    val colors = Filet.colors
    val frac = if (s.total > 0) (s.doneBytes.toFloat() / s.total).coerceIn(0f, 1f) else 0f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Sending", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.weight(1f))
        Text("${(frac * 100).toInt()}%", fontSize = 12.sp, color = colors.fg2)
    }
    Spacer(Modifier.height(7.dp))
    Bar(frac, 6.dp)
    Spacer(Modifier.height(6.dp))
    val left = PortalProgress.left(s.doneBytes, s.total, now - s.at)
    Text(
        "${humanSize(s.doneBytes)} of ${humanSize(s.total)}" + (left?.let { " · $it" } ?: ""),
        fontSize = 11.sp, color = colors.fg2,
    )
    if (s.doing.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Boxed {
            Row(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(12.dp), color = colors.accent, strokeWidth = 1.5.dp)
                Spacer(Modifier.width(9.dp))
                Text(s.doing, fontSize = 11.sp, color = colors.fg2, lineHeight = 15.sp)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    DlgCaption("It carries on in Activity when this is minimized.")
}

/** The finished half: a compact QR with the facts beside it, and the link in its own box. */
@Composable
private fun LinkReady(s: PortalSend, now: Long, copy: () -> Unit) {
    val colors = Filet.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        dev.niccc2007.filet.qr.FiletQr(s.link, Modifier.size(132.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Fact("Files", "${s.files.size} · ${humanSize(s.total)}")
            Fact("Until", until(s.expires, now))
            val on = s.files.flatMap { it.hosts }.distinct()
            if (on.isNotEmpty()) Fact(if (on.size > 1) "Scattered over" else "Kept on", on.joinToString(", "))
        }
    }
    Spacer(Modifier.height(10.dp))
    Boxed(onClick = copy) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                s.link, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg2,
                lineHeight = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(FiletIcons.Copy, "Copy link", tint = colors.fg3, modifier = Modifier.size(15.dp))
        }
    }
    DlgCaption("Anyone with this QR or link can download these. A phone with Filet opens it in Filet.")
}

/** One file of a send, with how it is going: sent, on its way with its own bar, or waiting. */
@Composable
private fun SentLine(s: PortalSend, i: Int, f: SentFile) {
    val colors = Filet.colors
    val state = when {
        f.failed -> "did not go: no host took it"
        !s.running -> humanSize(f.size) + if (f.hosts.isNotEmpty()) " · " + f.hosts.joinToString() else ""
        i < s.current -> humanSize(f.size) + " · sent"
        i == s.current -> "${humanSize(s.currentDone.coerceIn(0L, f.size))} of ${humanSize(f.size)}"
        else -> humanSize(f.size) + " · waiting"
    }
    FileLine(
        f.name, f.size, state,
        bad = f.failed,
        done = !f.failed && (if (s.running) i < s.current else s.link.isNotEmpty()),
        bar = if (s.running && i == s.current && f.size > 0) (s.currentDone.toFloat() / f.size).coerceIn(0f, 1f) else null,
    )
}

/** A file's line inside a [Boxed] list: its kind's icon, its name, a detail, and a tick when done. */
@Composable
private fun FileLine(
    name: String,
    size: Long,
    detail: String,
    bad: Boolean = false,
    done: Boolean = false,
    bar: Float? = null,
    picked: Boolean? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            FileKind.of(VNode(VPath.of("local", "/" + name), isDir = false, size = size, mtime = 0)).icon,
            null,
            tint = if (picked == false) colors.fg3 else colors.fg2,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            dev.niccc2007.filet.browser.ListNameText(
                name,
                if (picked == false) colors.fg3 else MaterialTheme.colorScheme.onSurface,
                startSp = 12.5f,
            )
            Text(detail, fontSize = 10.5.sp, color = if (bad) colors.bad else colors.fg3, maxLines = 1)
            if (bar != null) {
                Spacer(Modifier.height(5.dp))
                Bar(bar, 3.dp)
            }
        }
        when {
            picked != null -> {
                Spacer(Modifier.width(8.dp))
                androidx.compose.material3.Checkbox(
                    checked = picked, onCheckedChange = { onClick?.invoke() },
                    modifier = Modifier.size(20.dp),
                    colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = colors.accent),
                )
            }
            done -> {
                Spacer(Modifier.width(8.dp))
                Icon(FiletIcons.Check, "Sent", tint = colors.good, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** A small label over its value, for the facts beside the QR. */
@Composable
private fun Fact(label: String, value: String) {
    val colors = Filet.colors
    Column {
        Text(label.uppercase(), fontSize = 9.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold, color = colors.fg3)
        Spacer(Modifier.height(1.dp))
        Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 16.sp)
    }
}

/** A bar on a sunken track. */
@Composable
private fun Bar(frac: Float, height: androidx.compose.ui.unit.Dp) {
    val colors = Filet.colors
    Box(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)).background(colors.sunken),
    ) {
        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(height / 2)).background(colors.accent))
    }
}

/**
 * A group held in a thin-bordered box on a sunken ground, so what belongs together reads as one
 * thing and the sheet needs no empty space to separate it from the next.
 */
@Composable
private fun Boxed(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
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

/** The thin line between the lines of a [Boxed] list. */
@Composable
private fun Rule() {
    HorizontalDivider(thickness = 1.dp, color = Filet.colors.fg3.copy(alpha = 0.22f))
}

/** A Portal link opened in Filet: what it holds, which of it to take, where to save it, and Download. */
@Composable
fun PortalReceiveSheet(vm: BrowserViewModel, link: PortalLink, onClose: () -> Unit) {
    val portal = vm.portal
    var manifest by remember(link) { mutableStateOf<PortalManifest?>(null) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    // Which files to download, by place in the list. All of them until one is unticked.
    var chosen by remember(link) { mutableStateOf<Set<Int>?>(null) }
    val into by vm.portalInto.collectAsState()
    LaunchedEffect(link) {
        runCatching { portal.look(link) }
            .onSuccess { manifest = it }
            .onFailure { problem = it.message ?: "These files could not be opened." }
    }
    val colors = Filet.colors
    val m = manifest
    val now = System.currentTimeMillis()
    Dlg(onClose) {
        DlgHeader(
            FiletIcons.Download,
            if (m == null) "Filet Portal" else "Files from ${m.from.ifEmpty { "a Filet" }}",
            sub = when {
                m == null -> "Files sent over the internet"
                m.expires in 1..now -> "via Filet Portal · may have expired"
                else -> "via Filet Portal · until ${until(m.expires, now)}"
            },
            tone = if (problem != null) DlgTone.WARN else DlgTone.NORMAL,
        )
        DlgBody {
            when {
                problem != null -> DlgWarn(problem!!)
                m == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = colors.accent, strokeWidth = 2.dp)
                    Text("Opening the list of files…", fontSize = 12.sp, color = colors.fg2)
                }
                else -> {
                    val picked = chosen ?: m.files.indices.toSet()
                    val some = m.only(picked)
                    val several = m.files.size > 1
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (several) "${some.files.size} of ${m.files.size} · ${humanSize(some.total)}"
                            else humanSize(m.total),
                            fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f),
                        )
                        if (several) {
                            val all = picked.size == m.files.size
                            SmallBtn(if (all) "None" else "All") { chosen = if (all) emptySet() else m.files.indices.toSet() }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Boxed {
                        m.files.take(SHOWN_FILES).forEachIndexed { i, f ->
                            if (i > 0) Rule()
                            FileLine(
                                f.name, f.size, humanSize(f.size),
                                picked = if (several) i in picked else null,
                                onClick = if (several) ({ chosen = if (i in picked) picked - i else picked + i }) else null,
                            )
                        }
                    }
                    if (m.files.size > SHOWN_FILES) DlgCaption("and ${m.files.size - SHOWN_FILES} more, in or out with All and None")
                    DlgSection("Save to")
                    Boxed {
                        SaveTo(FiletIcons.Folder, "Filet/Received", null, into == null) { vm.setPortalInto(null) }
                        Rule()
                        SaveTo(
                            FiletIcons.Open,
                            into?.let { it.name.ifEmpty { it.toString() } } ?: "Choose folder",
                            if (into == null) "Pick where they land" else "Tap to pick another",
                            into != null,
                        ) { vm.pickPortalFolder() }
                    }
                }
            }
        }
        DlgFooter {
            DlgBtn("Not now", onClick = onClose)
            if (m != null) {
                val picked = chosen ?: m.files.indices.toSet()
                val some = m.only(picked)
                DlgBtn(
                    if (picked.size == m.files.size || m.files.size == 1) "Download" else "Download ${some.files.size}",
                    BtnKind.PRIMARY,
                    enabled = some.files.isNotEmpty(),
                ) {
                    val target = into ?: portal.inbox
                    portal.download(link, some, target)
                    vm.toast("Downloading to " + (into?.name ?: "Filet/Received"))
                    onClose()
                }
            }
        }
    }
}

/** One place a download can land, as a line of the Save to box. */
@Composable
private fun SaveTo(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, detail: String?, on: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) colors.accent else colors.fg2, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
            if (detail != null) Text(detail, fontSize = 10.5.sp, color = colors.fg3)
        }
        androidx.compose.material3.RadioButton(
            selected = on, onClick = onClick, modifier = Modifier.size(20.dp),
            colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = colors.accent),
        )
    }
}

/**
 * How many files the receive sheet lists one by one. A send can hold thousands; the ones past
 * this are named as a count, and go in or out with Choose all and Choose none.
 */
private const val SHOWN_FILES = 200

/** Portal's sheets, wherever Filet is. */
@Composable
fun PortalPopups(vm: BrowserViewModel) {
    val shown by vm.portalShown.collectAsState()
    val receiving by vm.portalReceiving.collectAsState()
    shown?.let { PortalSendSheet(vm, it, vm::closePortalSend) }
    receiving?.let { PortalReceiveSheet(vm, it, vm::closePortalReceive) }
}
