package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.core.TrafficView
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.WebClientLimit
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.FolderMark
import dev.niccc2007.filet.desktop.ui.Glyph
import dev.niccc2007.filet.desktop.ui.GlyphButton
import dev.niccc2007.filet.desktop.ui.GlyphIcon
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MenuEntry
import dev.niccc2007.filet.desktop.ui.MoreButton
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.MountView
import dev.niccc2007.filet.desktop.ui.NetCheck
import dev.niccc2007.filet.desktop.ui.PickRequest
import dev.niccc2007.filet.desktop.ui.Pill
import dev.niccc2007.filet.desktop.ui.PillKind
import dev.niccc2007.filet.desktop.ui.PointerMenu
import dev.niccc2007.filet.desktop.ui.ScrollPane
import dev.niccc2007.filet.desktop.ui.ShareQr
import dev.niccc2007.filet.desktop.ui.TrayWords
import dev.niccc2007.filet.desktop.ui.Txt
import dev.niccc2007.filet.desktop.ui.browse
import dev.niccc2007.filet.desktop.ui.copy
import dev.niccc2007.filet.desktop.ui.rememberMenu
import dev.niccc2007.filet.desktop.ui.rightClickMenu
import dev.niccc2007.filet.desktop.usb.PluggedController

private val SENT = Ink.accent
private val RECEIVED = Ink.ok
private val PANEL_EDGE = Color(0xFF31424A)
private val PANEL_HEAD = Color(0xFF1A2428)

/**
 * The window's one page: what is happening on top (Sharing, Traffic), then what this PC offers beside
 * what is on the network. Each is an outlined panel with a header bar of its own, so none can be read
 * as part of the next.
 */
@Composable
internal fun Dashboard(
    tool: Tool,
    rows: List<MountModel.PhoneRow>,
    networks: List<NetCheck.Profile>?,
    onSettings: () -> Unit,
    pick: (PickRequest) -> Unit,
    onEditShare: (String) -> Unit,
    open: (Sheet) -> Unit,
) {
    val facts by tool.facts.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    // Read by the graphs while they draw: a new sample redraws them and rebuilds nothing.
    val traffic = tool.traffic.collectAsState()

    Column(Modifier.fillMaxSize()) {
        UpdateBar(tool)
        ScrollPane(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(facts.name, 15, bold = true, oneLine = true, modifier = Modifier.weight(1f))
                GlyphButton(Glyph.GEAR, "Settings", size = 18.dp, onClick = onSettings)
            }
            note?.let { Txt(it, 13, Ink.warn) }
            BoxWithConstraints {
                val wide = maxWidth >= 780.dp
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (wide) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        SharingPanel(tool, facts.connected, traffic, Modifier.width(270.dp).fillMaxHeight()) { note = it }
                        TrafficPanel(traffic, Modifier.weight(1f).fillMaxHeight())
                    } else {
                        SharingPanel(tool, facts.connected, traffic, Modifier) { note = it }
                        TrafficPanel(traffic, Modifier)
                    }
                    val left: @Composable (Modifier) -> Unit = { m -> SharedPanel(tool, networks, traffic, m, { note = it }, onEditShare, pick) }
                    val right: @Composable (Modifier) -> Unit = { m ->
                        Column(m, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            DevicesPanel(tool, rows, open)
                            PluggedPanel(tool)
                        }
                    }
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { left(Modifier.weight(1f)); right(Modifier.weight(1f)) }
                    else { left(Modifier); right(Modifier) }
                }
            }
        }
    }
}

// ── the panel every part is drawn in ────────────────────────────────────────────────────────

@Composable
private fun Section(
    icon: Glyph,
    title: String,
    modifier: Modifier = Modifier,
    count: String = "",
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(Ink.panel).border(1.dp, PANEL_EDGE, shape)) {
        Row(
            Modifier.fillMaxWidth().background(PANEL_HEAD).heightIn(min = 42.dp).padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            GlyphIcon(icon, Ink.accent)
            Txt(title, 13, bold = true, oneLine = true)
            Txt(count, 12, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
            actions()
        }
        Rule(PANEL_EDGE)
        content()
    }
}

@Composable
private fun Rule(color: Color = Ink.line) = Box(Modifier.fillMaxWidth().height(1.dp).background(color))

@Composable
private fun Empty(text: String) = Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 22.dp), contentAlignment = Alignment.Center) {
    Txt(text, 13, Ink.muted)
}

/** A line inside a panel that asks for something to be done. */
@Composable
private fun Ask(text: String, color: Color = Ink.warn, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Txt(text, 12.5, color, modifier = Modifier.weight(1f))
        action()
    }
    Rule()
}

/** Copy, which answers with a tick for a moment. */
@Composable
private fun CopyButton(text: String, name: String = "Copy") {
    var done by remember { mutableStateOf(0) }
    // green flash. gone in a blink
    LaunchedEffect(done) { if (done > 0) { kotlinx.coroutines.delay(900); done = 0 } }
    GlyphButton(if (done > 0) Glyph.DONE else Glyph.COPY, name) { copy(text); done++ }
}

private fun plural(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"

// ── sharing and traffic ─────────────────────────────────────────────────────────────────────

@Composable
private fun SharingPanel(tool: Tool, connected: Int, traffic: State<TrafficView>, modifier: Modifier, onNote: (String?) -> Unit) {
    val shares by tool.shares.collectAsState()
    val running by tool.running.collectAsState()
    val address by tool.address.collectAsState()
    val addresses by tool.addresses.collectAsState()
    Section(Glyph.SHARE, "Sharing", modifier, actions = {
        if (running) Btn("Stop") { tool.stop(); onNote(null) }
        // Disabled with nothing to share, rather than pressed and then refused.
        else Btn("Start", enabled = shares.isNotEmpty(), primary = true) { tool.start(onNote) }
    }) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.size(8.dp).background(if (running) Ink.ok else Ink.muted, CircleShape))
                Txt(if (running) "On" else "Off", 24, bold = true)
            }
            Row(Modifier.heightIn(min = 26.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val at = address?.let(TrayWords::hostPort)
                when {
                    running && at != null -> { Txt(at, 13, Ink.url, mono = true, oneLine = true); CopyButton(at, "Copy address") }
                    running -> Txt(if (addresses.isEmpty()) "No network" else "${addresses.size} addresses", 13, Ink.warn)
                    shares.isEmpty() -> Txt("No folders yet", 13, Ink.dim)
                    else -> Txt(plural(shares.size, "folder") + " ready", 13, Ink.dim)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Rule()
        val sent by remember { derivedStateOf { Probe.size(traffic.value.sentToday) } }
        val received by remember { derivedStateOf { Probe.size(traffic.value.receivedToday) } }
        Row(Modifier.height(IntrinsicSize.Min)) {
            Figure("Sent today", sent)
            Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.line))
            Figure("Received", received)
            Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.line))
            Figure("Connected", connected.toString())
        }
    }
}

@Composable
private fun RowScope.Figure(name: String, value: String) = Column(Modifier.weight(1f).padding(start = 14.dp, top = 8.dp, bottom = 9.dp)) {
    Txt(name, 11, Ink.muted, oneLine = true)
    Txt(value, 14, bold = true, oneLine = true)
}

@Composable
private fun TrafficPanel(traffic: State<TrafficView>, modifier: Modifier) {
    Section(Glyph.PULSE, "Traffic", modifier, actions = { Legend("Sent", SENT); Legend("Received", RECEIVED); Spacer(Modifier.width(4.dp)) }) {
        val top by remember { derivedStateOf { Graph.top(traffic.value.sent, traffic.value.received) } }
        val speed by remember { derivedStateOf { traffic.value.let { if (it.moving == null) "Idle" else Graph.speed(it.sentSpeed + it.receivedSpeed) } } }
        val moving by remember { derivedStateOf { traffic.value.moving.orEmpty() } }
        Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp).height(112.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                for (i in 1..2) drawLine(Ink.line, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3))
                val v = traffic.value
                drawLine(Ink.edge, Offset(0f, size.height), Offset(size.width, size.height))
                graph(v.received, top, RECEIVED, fill = false)
                // Last, so the two lying flat together show as one line and always the same one.
                graph(v.sent, top, SENT, fill = true)
            }
            Txt(Graph.speed(top), 10.5, Ink.muted, modifier = Modifier.align(Alignment.TopEnd))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Txt(speed, 15, bold = true, oneLine = true)
            Txt(moving, 12.5, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Legend(name: String, color: Color) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.size(9.dp, 3.dp).background(color, RoundedCornerShape(2.dp)))
    Txt(name, 12, Ink.dim)
}

/** The graphs' numbers, apart from their drawing. Samples are bytes in half a second. */
internal object Graph {
    /** The graph's top, in bytes a second: a round figure over the highest point, and never under 1 MB/s. */
    fun top(vararg lines: List<Long>): Long {
        val most = (lines.maxOfOrNull { l -> l.maxOrNull() ?: 0 } ?: 0) * 2
        var unit = 1_000_000L
        while (true) {
            for (k in longArrayOf(1, 2, 5)) if (unit * k >= most) return unit * k
            unit *= 10
        }
    }

    fun speed(bytes: Long): String = when {
        bytes >= 10_000_000 && bytes % 1_000_000 == 0L -> "${bytes / 1_000_000} MB/s"
        bytes >= 1_000_000 -> "%.1f MB/s".format(java.util.Locale.ROOT, bytes / 1e6)
        else -> "${bytes / 1000} KB/s"
    }
}

/** One line of the graph. With nothing moving it lies flat along the bottom: a graph with no line reads as one that isn't working. */
private fun DrawScope.graph(samples: List<Long>, top: Long, color: Color, fill: Boolean, width: Float = 1.6f) {
    val line = if (samples.size < 2) listOf(0L, 0L) else samples
    val step = size.width / (line.size - 1)
    fun y(v: Long) = size.height - 1.dp.toPx() - (v * 2f / top) * (size.height - 6.dp.toPx())
    val p = Path()
    line.forEachIndexed { i, v -> if (i == 0) p.moveTo(0f, y(v)) else p.lineTo(i * step, y(v)) }
    drawPath(p, color, style = Stroke(width.dp.toPx()))
    if (fill) {
        p.lineTo(size.width, size.height)
        p.lineTo(0f, size.height)
        p.close()
        drawPath(p, color, alpha = 0.14f)
    }
}

// ── what this PC offers ─────────────────────────────────────────────────────────────────────

@Composable
private fun SharedPanel(
    tool: Tool, networks: List<NetCheck.Profile>?, traffic: State<TrafficView>, modifier: Modifier,
    onNote: (String?) -> Unit, onEdit: (String) -> Unit, pick: (PickRequest) -> Unit,
) {
    val shares by tool.shares.collectAsState()
    val running by tool.running.collectAsState()
    val endpoints by tool.endpoints.collectAsState()
    val missing by tool.missing.collectAsState()
    // The share whose QR is showing. One at a time: each holds an access code.
    var qr by remember { mutableStateOf<String?>(null) }
    Section(
        Glyph.FOLDER, "Shared from this PC", modifier, count = if (shares.isEmpty()) "" else plural(shares.size, "folder"),
        actions = {
            Btn("+ Add a folder", primary = true) {
                pick(PickRequest("Share a folder", "Share this folder", null) { tool.addShare(it.path, onNote) })
            }
        },
    ) {
        networks?.let(NetCheck::warning)?.let { w -> Ask(w) { Btn("Network settings") { NetCheck.openSettings() } } }
        // Several addresses and no evidence which one other devices reach: said, or the wrong one gets copied.
        if (running && endpoints.any { !it.confident && it.urls.size > 1 }) {
            Ask(
                "This PC has more than one network address and Filet cannot tell which one other devices can reach. " +
                    "Pick the one on the same network as the phone or PC that will connect, in Settings.",
            ) {}
        }
        if (shares.isEmpty()) Empty("Nothing shared yet. Add a folder, or a whole drive, to offer it to your devices.")
        shares.forEachIndexed { i, s ->
            key(s.path) {
                if (i > 0) Rule()
                ShareRow(
                    tool, s, e = if (running) endpoints.firstOrNull { it.path == s.path } else null, gone = missing.any { it.path == s.path },
                    traffic, qrOpen = qr == s.path, onQr = { qr = if (qr == s.path) null else s.path },
                    onNote = onNote, onEdit = { onNote(null); onEdit(s.path) }, pick = pick,
                )
            }
        }
    }
}

@Composable
private fun ShareRow(
    tool: Tool, s: Share, e: Endpoint?, gone: Boolean, traffic: State<TrafficView>, qrOpen: Boolean, onQr: () -> Unit,
    onNote: (String?) -> Unit, onEdit: () -> Unit, pick: (PickRequest) -> Unit,
) {
    val facts by tool.facts.collectAsState()
    val menu = rememberMenu()
    val link = e?.let { ShareQr.link(facts.name, facts.deviceId, it) }
    // Everything done to it is one menu, from the ⋯ button or a right-click anywhere on the row.
    val entries = buildList {
        if (e != null) {
            add(MenuEntry.Label("COPY"))
            e.hosts.firstOrNull()?.let { h -> add(MenuEntry.Item("Address", h) { copy(h) }) }
            if (e.port > 0) add(MenuEntry.Item("Port", e.port.toString()) { copy(e.port.toString()) })
            if (e.code.isNotEmpty()) add(MenuEntry.Item("Access code", e.code) { copy(e.code) })
            if (s.signIn) add(MenuEntry.Item("User", s.user) { copy(s.user) })
            if (link != null) {
                add(MenuEntry.Item("Link") { copy(link) })
                add(MenuEntry.Item(if (qrOpen) "Hide QR" else "Show QR") { onQr() })
            }
            add(MenuEntry.Sep)
        }
        add(MenuEntry.Item("Edit") { onEdit() })
        // Same name, code and address; only the folder behind it changes.
        add(MenuEntry.Item("Change folder") {
            pick(PickRequest("Move ${s.name} to another folder", "Use this folder", s.path) { tool.moveShare(s.path, it.path, onNote) })
        })
        add(MenuEntry.Item(if (s.writable) "Make read only" else "Make writable") { tool.setWritable(s.path, !s.writable) })
        add(MenuEntry.Sep)
        add(MenuEntry.Item("Remove", danger = true) { tool.removeShare(s.path) })
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp)) {
            ItemHead(IconLook.LIVE, s.name, if (gone) "${s.path}  (folder not found)" else s.path, if (gone) Ink.warn else Ink.muted, mono = !gone) {
                if (s.signIn) Pill("Sign-in", PillKind.IDLE)
                Pill(if (s.writable) "Read+write" else "Read only", PillKind.IDLE)
                MoreButton(menu, entries)
            }
            if (e != null) {
                // Not confident: the first address is only a candidate, so each is listed with its adapter.
                val urls = if (e.confident || e.urls.size <= 1) listOf(null to e.url) else e.urls.map { it.adapter to it.url }
                urls.forEachIndexed { i, (adapter, url) ->
                    if (adapter != null) Txt(adapter, 12, Ink.muted, modifier = Modifier.padding(start = 46.dp, top = 6.dp))
                    Row(Modifier.padding(start = 46.dp, top = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Txt(TrayWords.hostPort(url) + "/", 12.5, Ink.url, mono = true, oneLine = true, modifier = Modifier.weight(1f))
                        CopyButton(url)
                        if (i == 0 && link != null) GlyphButton(Glyph.QR, "QR code", on = qrOpen, onClick = onQr)
                    }
                }
                val today by remember(s.path) { derivedStateOf { Probe.size(traffic.value.folderToday[s.path] ?: 0) } }
                Row(Modifier.padding(start = 46.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Canvas(Modifier.size(74.dp, 24.dp)) {
                        val v = traffic.value
                        val line = v.folderGraph[s.path]
                        if (line == null) drawLine(Ink.edge, Offset(0f, size.height - 2.dp.toPx()), Offset(size.width, size.height - 2.dp.toPx()), 1.4.dp.toPx())
                        else graph(line, Graph.top(line), SENT, fill = false, width = 1.4f)
                    }
                    Txt("$today today", 12, Ink.muted)
                }
            }
            if (qrOpen && link != null) Box(Modifier.padding(top = 12.dp)) { QrBlock(link) }
        }
        PointerMenu(menu, entries)
    }
}

// ── phones and PCs ──────────────────────────────────────────────────────────────────────────

@Composable
private fun DevicesPanel(tool: Tool, rows: List<MountModel.PhoneRow>, open: (Sheet) -> Unit) {
    val facts by tool.facts.collectAsState()
    val mounts by tool.mounts.collectAsState()
    val problem by tool.problem.collectAsState()
    val letterFree by tool.letterFree.collectAsState()
    val busy by tool.busy.collectAsState()
    val errors by tool.errors.collectAsState()
    val limit by tool.limit.collectAsState()
    val notices by tool.notices.collectAsState()
    val refused by tool.driverRefused.collectAsState()
    val looking = "refresh" in busy || "sweep" in busy
    Section(
        Glyph.PHONE, "Phones and PCs",
        count = when {
            looking -> "Looking..."
            rows.isEmpty() -> ""
            else -> "${rows.count { it.online }} online · ${plural(mounts.size, "drive")}"
        },
        // Discovery only hears what is announced; this asks again instead of waiting.
        actions = { GlyphButton(Glyph.REFRESH, "Refresh", size = 14.dp) { if (!looking) tool.refresh() } },
    ) {
        for (n in notices) Ask(n, Ink.accent) { Btn("OK") { tool.dismiss(n) } }
        problem?.let { Ask(it) {} }
        if (problem == null && !letterFree) Ask("Every drive letter from D: to Z: is in use. Disconnect one to mount another.") {}
        if (refused && !facts.ownDrives) {
            Ask("Windows didn't add the drive driver, so phone drives use Windows' own: C:'s size and a 4 GB file limit.") {
                Btn(if ("driver" in busy) "Adding..." else "Try again", enabled = "driver" !in busy) { tool.installDriver() }
            }
        }
        // Only Windows' own network drives have the limit; the tool's own drives don't.
        (limit as? WebClientLimit.Verdict.Capped)?.takeIf { !facts.ownDrives }?.let { c ->
            Ask(
                "Windows stops any file over ${Probe.size(c.limit)} on a network drive, and the copy looks corrupt. " +
                    "Raising the limit asks for administrator permission and briefly reconnects network drives.",
            ) { Btn(if ("limit" in busy) "Raising..." else "Raise the limit", enabled = "limit" !in busy) { tool.raiseLimit() } }
        }
        if (rows.isEmpty()) Empty("Looking for phones and PCs running Filet with sharing on...")
        rows.forEachIndexed { i, r ->
            key(r.id) {
                if (i > 0) Rule()
                DeviceRow(
                    tool, r, view = r.drive?.let { d -> mounts.firstOrNull { it.attached == d } }, letters = facts.usesLetters, problem = problem,
                    working = r.id in busy, addingDriver = "driver" in busy, error = errors[r.id], open = open,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    tool: Tool, r: MountModel.PhoneRow, view: MountView?, letters: Boolean, problem: String?, working: Boolean, addingDriver: Boolean,
    error: MountResult.Failed?, open: (Sheet) -> Unit,
) {
    val mounted = r.state == MountModel.State.MOUNTED
    // Amber only for a drive that has stopped answering. One no announced share claims but that
    // answers is working, and is shown as working.
    val dead = mounted && view?.answering == false
    val moved = MountModel.movedTo(r)
    val menu = rememberMenu()
    val entries = buildList {
        if (mounted && !dead) add(MenuEntry.Item(if (working) "Working..." else "Unmount", enabled = !working) { tool.unmount(r, view) })
        if (r.phone != null) add(MenuEntry.Item("Edit", enabled = !working) { open(Sheet.Edit(r.id)) })
        // Also for a phone that is away: the letter is kept and taken when it answers.
        if (letters && (mounted || r.phone != null)) add(MenuEntry.Item("Change letter", enabled = !working) { open(Sheet.Letter(r.id)) })
        if (r.phone != null && !mounted) {
            add(MenuEntry.Sep)
            add(MenuEntry.Item("Forget", danger = true, enabled = !working) { tool.forget(r) })
        }
    }
    val away = r.state == MountModel.State.OFFLINE
    val under = when {
        away && r.phone?.keep == true && r.phone.letter != null -> "Drive ${r.phone.letter}: when it is back"
        else -> listOfNotNull(
            MountModel.addressLine(r).takeIf { it.isNotEmpty() },
            r.peer?.let { if (it.writable) "read+write" else "read only" },
        ).joinToString(" · ")
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
        Column(Modifier.alpha(if (away) 0.62f else 1f).padding(horizontal = 12.dp, vertical = 11.dp)) {
            ItemHead(when { dead -> IconLook.WARN; away -> IconLook.DIM; else -> IconLook.LIVE }, r.label, under) {
                when {
                    dead -> Pill("Not answering", PillKind.WARN)
                    mounted -> Pill(if (letters) r.drive!!.where else "Mounted", PillKind.ON)
                    away -> Pill("Offline", PillKind.OFF)
                    else -> Pill("Not mounted", PillKind.IDLE)
                }
                when {
                    // A drive that stopped answering is mostly there to be unmounted.
                    dead && moved == null -> Btn(if (working) "Working..." else "Unmount", enabled = !working, kind = BtnKind.WARN) { tool.unmount(r, view) }
                    mounted && moved == null -> Btn("Open", primary = true) { openFolder(r.drive!!.where) }
                    r.state == MountModel.State.NOT_MOUNTED ->
                        Btn(if (working && addingDriver) "Adding the drive driver..." else if (working) "Mounting..." else "Mount", enabled = problem == null && !working, primary = true) { open(Sheet.Mount(r.id)) }
                }
                if (entries.isNotEmpty()) MoreButton(menu, entries)
            }
            Column(Modifier.padding(start = 46.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val space = view?.space
                if (mounted && space != null && !dead) {
                    Meter(if (space.totalBytes > 0) space.usedBytes.toFloat() / space.totalBytes else 0f)
                    Txt("${Probe.size(space.usedBytes)} used · ${Probe.size(space.availableBytes)} free", 12, Ink.muted)
                }
                r.phone?.moveTo?.takeIf { mounted }?.let { Txt("Moves to $it: when it answers", 12.5, Ink.accent) }
                when {
                    moved != null -> {
                        Txt("${r.label} is now at ${moved.host}:${moved.port}.", 12.5, Ink.warn)
                        Btn("Remount at ${moved.host}:${moved.port}", enabled = !working, primary = true) { tool.remount(r, view) }
                    }
                    dead -> Txt(view?.note ?: "Not answering - the device may have left the network or stopped sharing.", 12.5, Ink.warn)
                }
                error?.let { f ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Txt(f.message, 12.5, Ink.warn, modifier = Modifier.weight(1f))
                        if (f.canForce && r.drive != null) Btn("Unmount anyway", kind = BtnKind.WARN) { tool.unmount(r, view, force = true) }
                    }
                }
            }
        }
        PointerMenu(menu, entries)
    }
}

/** Used against total, in the mark's two blues. */
@Composable
private fun Meter(used: Float) = Box(Modifier.fillMaxWidth().height(5.dp).background(Color(0xFF22302F), RoundedCornerShape(3.dp))) {
    Box(Modifier.fillMaxWidth(used.coerceIn(0f, 1f)).height(5.dp).background(Brush.horizontalGradient(listOf(Ink.primary, Ink.accent)), RoundedCornerShape(3.dp)))
}

private enum class IconLook { LIVE, DIM, WARN, USB, USB_WARN }

/** One thing in a panel: its icon, its name over a quiet line, and what can be done to it. */
@Composable
private fun ItemHead(look: IconLook, title: String, under: String, underInk: Color = Ink.muted, mono: Boolean = false, trailing: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val warn = look == IconLook.WARN || look == IconLook.USB_WARN
        Box(Modifier.size(36.dp).background(if (warn) Color(0xFF2A2116) else Ink.tile, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            when (look) {
                IconLook.LIVE, IconLook.DIM -> FolderMark(Modifier.size(20.dp), dim = look == IconLook.DIM)
                IconLook.WARN -> Txt("!", 14, Ink.warn, bold = true)
                IconLook.USB, IconLook.USB_WARN -> Txt("USB", 11, if (warn) Ink.warn else Ink.accent, bold = true)
            }
        }
        Column(Modifier.weight(1f)) {
            Txt(title, 14, bold = true, oneLine = true)
            if (under.isNotEmpty()) Txt(under, 12, underInk, oneLine = true, mono = mono)
        }
        trailing()
    }
}

// ── phones on a cable ───────────────────────────────────────────────────────────────────────

/** Phones on USB, for elevated access. Nothing shows while none is plugged in. */
@Composable
private fun PluggedPanel(tool: Tool) {
    val phones by tool.plugged.collectAsState()
    if (phones.isEmpty()) return
    Section(Glyph.USB, "Plugged in") {
        phones.forEachIndexed { i, p ->
            key(p.id) {
                if (i > 0) Rule()
                PluggedRow(tool, p)
            }
        }
    }
}

@Composable
private fun PluggedRow(tool: Tool, p: PluggedController.Phone) {
    val menu = rememberMenu()
    val reachable = p.state !in setOf(PluggedController.State.DEBUG_OFF, PluggedController.State.NO_DRIVER, PluggedController.State.ALLOW)
    val entries = buildList {
        if (reachable) {
            add(MenuEntry.Item((if (p.auto) "✓ " else "") + "Start by itself when plugged in") { tool.plugAuto(p.id, !p.auto) })
            add(MenuEntry.Sep)
        }
        add(MenuEntry.Item("Help") { browse("https://uukjtisa.github.io/filet/pc") })
    }
    val (pill, kind) = when (p.state) {
        PluggedController.State.OFF -> "Elevated access off" to PillKind.IDLE
        PluggedController.State.STARTING -> "Starting…" to PillKind.IDLE
        PluggedController.State.ON -> "Elevated access on" to PillKind.ON
        PluggedController.State.ALLOW -> "Allow on the phone" to PillKind.WARN
        PluggedController.State.DEBUG_OFF -> "USB debugging is off" to PillKind.WARN
        PluggedController.State.NO_FILET -> "Filet isn't on this phone" to PillKind.WARN
        PluggedController.State.OLD -> "Update Filet first" to PillKind.WARN
        PluggedController.State.NO_DRIVER -> "No USB debugging driver" to PillKind.WARN
        PluggedController.State.FAILED -> "Didn't start" to PillKind.WARN
    }
    val help = when (p.state) {
        PluggedController.State.ON -> "It keeps running when you unplug, until the phone restarts or you stop it."
        PluggedController.State.ALLOW -> "The phone is asking whether to trust this PC. Tap Allow on it."
        PluggedController.State.DEBUG_OFF -> "On the phone, open Filet: Settings › Permissions › Elevated access › Set up. It walks you through it."
        PluggedController.State.NO_FILET -> "Install Filet on it, then plug it in again."
        PluggedController.State.OLD -> (p.note?.let { "Filet $it" } ?: "The Filet") + " on this phone has no elevated access yet."
        PluggedController.State.NO_DRIVER -> "Windows has no driver for it. Install ${p.name.removeSuffix(" phone")}'s USB driver, then plug the phone in again."
        PluggedController.State.FAILED -> p.note
        else -> null
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ItemHead(if (kind == PillKind.WARN) IconLook.USB_WARN else IconLook.USB, p.name, if (p.state == PluggedController.State.ON && p.since != null) "On since ${p.since}" else p.line) {
                Pill(pill, kind)
                when (p.state) {
                    PluggedController.State.OFF, PluggedController.State.FAILED -> Btn("Start", primary = true) { tool.plugStart(p.id) }
                    PluggedController.State.ON -> Btn("Stop") { tool.plugStop(p.id) }
                    PluggedController.State.NO_FILET, PluggedController.State.OLD -> Btn("Get Filet", primary = true) { browse("https://github.com/uukjtisa/filet/releases/latest") }
                    PluggedController.State.NO_DRIVER -> Btn("How to fix", primary = true) { browse("https://developer.android.com/studio/run/oem-usb") }
                    else -> Unit
                }
                if (reachable) MoreButton(menu, entries)
            }
            help?.let { Txt(it, 12.5, if (p.state == PluggedController.State.FAILED) Ink.warn else Ink.muted, modifier = Modifier.padding(start = 46.dp)) }
        }
        PointerMenu(menu, entries)
    }
}
