package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.core.Traffic
import dev.niccc2007.filet.desktop.core.TrafficView
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.Space
import dev.niccc2007.filet.desktop.mount.WebClientLimit
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.FolderMark
import dev.niccc2007.filet.desktop.ui.Glyph
import dev.niccc2007.filet.desktop.ui.GlyphButton
import dev.niccc2007.filet.desktop.ui.GlyphIcon
import dev.niccc2007.filet.desktop.ui.GrowColumn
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
import dev.niccc2007.filet.desktop.ui.grow
import dev.niccc2007.filet.desktop.ui.rememberMenu
import dev.niccc2007.filet.desktop.ui.rightClickMenu
import dev.niccc2007.filet.desktop.usb.PluggedController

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
    // Read by the figures while they draw: a new reading redraws them and rebuilds nothing.
    val traffic = tool.traffic.collectAsState()
    // Changed here at once and told to the tool after, which keeps it. Taken from the tool until the first change.
    var changed by remember { mutableStateOf<GraphLook?>(null) }
    val look = changed ?: facts.graph
    val onLook = { l: GraphLook -> l.whole().let { changed = it; tool.graph(it) } }
    val session = rememberSession(tool, look)
    val places = remember { Places() }
    val shares by tool.shares.collectAsState()
    val folder = { path: String -> shares.firstOrNull { it.path == path }?.name }
    val memory = look.memory && facts.showsMemory

    Column(Modifier.fillMaxSize()) {
        UpdateBar(tool)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The page fills the window: what is left over goes to the graphs, never to an empty foot.
            val tall = maxHeight - PAGE_EDGES
            val wide = maxWidth >= 820.dp
            val slim = maxWidth < 1_020.dp
            ScrollPane(Modifier.fillMaxSize()) {
                GrowColumn(Modifier.fillMaxWidth().heightIn(min = tall), gap = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt(facts.name, 15, bold = true, oneLine = true, modifier = Modifier.weight(1f))
                            GlyphButton(Glyph.GEAR, "Settings", size = 18.dp, onClick = onSettings)
                        }
                        note?.let { Txt(it, 13, Ink.warn) }
                    }
                    val graphs: @Composable (Modifier) -> Unit = { m -> TrafficPanel(session, places, traffic, look, onLook, facts.showsMemory, slim, folder, m) }
                    val shared: @Composable (Modifier) -> Unit = { m -> SharedPanel(tool, networks, traffic, session, look, m, { note = it }, onEditShare, pick) }
                    if (wide) {
                        Row(Modifier.fillMaxWidth().grow(1_000f, most = 480.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            GrowColumn(Modifier.width(270.dp).fillMaxHeight(), gap = 14.dp) {
                                SharingPanel(tool, facts.connected, traffic, if (memory) Modifier else Modifier.grow()) { note = it }
                                if (memory) MemoryPanel(session, places, look, Modifier.grow())
                            }
                            graphs(Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(Modifier.fillMaxWidth().grow(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            shared(Modifier.weight(1f).fillMaxHeight())
                            GrowColumn(Modifier.weight(1f).fillMaxHeight(), gap = 14.dp) {
                                DevicesPanel(tool, rows, traffic, session, look, Modifier.grow(), open)
                                PluggedPanel(tool)
                            }
                        }
                    } else {
                        SharingPanel(tool, facts.connected, traffic, Modifier) { note = it }
                        graphs(Modifier)
                        if (memory) MemoryPanel(session, places, look, Modifier)
                        shared(Modifier)
                        DevicesPanel(tool, rows, traffic, session, look, Modifier, open)
                        PluggedPanel(tool)
                    }
                }
            }
        }
    }
}

/** What the page has around it above and below. */
private val PAGE_EDGES = 32.dp

// ── the panel every part is drawn in ────────────────────────────────────────────────────────

/** [content]'s children lie one under another, and one marked [grow] takes the panel's spare height. [under] is a second line of its header. */
@Composable
internal fun Section(
    icon: Glyph,
    title: String,
    modifier: Modifier = Modifier,
    count: String = "",
    actions: @Composable RowScope.() -> Unit = {},
    under: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    GrowColumn(modifier.fillMaxWidth().clip(shape).background(Ink.panel).border(1.dp, PANEL_EDGE, shape)) {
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
        if (under != null) Row(
            Modifier.fillMaxWidth().background(PANEL_HEAD).padding(start = 14.dp, end = 8.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) { under() }
        Rule(PANEL_EDGE)
        content()
    }
}

@Composable
private fun Rule(color: Color = Ink.line) = Box(Modifier.fillMaxWidth().height(1.dp).background(color))

@Composable
private fun Empty(text: String) = Box(Modifier.fillMaxWidth().grow().padding(horizontal = 14.dp, vertical = 22.dp), contentAlignment = Alignment.Center) {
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

// ── sharing ─────────────────────────────────────────────────────────────────────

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
        Spacer(Modifier.fillMaxWidth().grow())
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

// ── what this PC offers ─────────────────────────────────────────────────────────────────────

@Composable
private fun SharedPanel(
    tool: Tool, networks: List<NetCheck.Profile>?, traffic: State<TrafficView>, session: Session, look: GraphLook, modifier: Modifier,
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
                    traffic, session, look, qrOpen = qr == s.path, onQr = { qr = if (qr == s.path) null else s.path },
                    onNote = onNote, onEdit = { onNote(null); onEdit(s.path) }, pick = pick,
                )
            }
        }
    }
}

@Composable
private fun ShareRow(
    tool: Tool, s: Share, e: Endpoint?, gone: Boolean, traffic: State<TrafficView>, session: Session, look: GraphLook, qrOpen: Boolean, onQr: () -> Unit,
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
    Box(Modifier.fillMaxWidth().then(if (e != null) Modifier.grow() else Modifier).rightClickMenu(menu)) {
        GrowColumn(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 11.dp)) {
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
                val today by remember(s.path) { derivedStateOf { Probe.size(traffic.value.today[s.path] ?: 0) } }
                Own(session, look, s.path, today, Modifier.grow())
            }
            if (qrOpen && link != null) Box(Modifier.padding(top = 12.dp)) { QrBlock(link) }
        }
        PointerMenu(menu, entries)
    }
}

/** A folder's or a drive's own graph and today's figure, on one line that takes its row's spare height. */
@Composable
private fun Own(session: Session, look: GraphLook, source: String, today: String, modifier: Modifier, before: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 46.dp, top = 6.dp).heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        before()
        SourceGraph(session, look, source, Modifier.weight(1f).fillMaxHeight().heightIn(min = 24.dp))
        // As wide on every row, so the graphs above one another end on one line.
        Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) { Txt("$today today", 12, Ink.muted, oneLine = true) }
    }
}

// ── phones and PCs ──────────────────────────────────────────────────────────────────────────

@Composable
private fun DevicesPanel(tool: Tool, rows: List<MountModel.PhoneRow>, traffic: State<TrafficView>, session: Session, look: GraphLook, modifier: Modifier, open: (Sheet) -> Unit) {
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
        Glyph.PHONE, "Phones and PCs", modifier,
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
                    tool, r, traffic, session, look, view = r.drive?.let { d -> mounts.firstOrNull { it.attached == d } }, letters = facts.usesLetters, problem = problem,
                    working = r.id in busy, addingDriver = "driver" in busy, error = errors[r.id], open = open,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    tool: Tool, r: MountModel.PhoneRow, traffic: State<TrafficView>, session: Session, look: GraphLook, view: MountView?, letters: Boolean, problem: String?, working: Boolean, addingDriver: Boolean,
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
    // Only the tool's own drives are counted: what goes through Windows' own never passes here.
    val space = view?.space
    val counted = mounted && !dead && space != null && r.drive?.own == true
    Box(Modifier.fillMaxWidth().then(if (counted) Modifier.grow() else Modifier).rightClickMenu(menu)) {
        GrowColumn(Modifier.fillMaxHeight().alpha(if (away) 0.62f else 1f).padding(horizontal = 12.dp, vertical = 11.dp)) {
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
            if (counted) {
                Box(Modifier.padding(start = 46.dp, top = 4.dp)) { Meter(if (space.totalBytes > 0) space.usedBytes.toFloat() / space.totalBytes else 0f) }
                val where = r.drive!!.where
                val source by remember(where) { derivedStateOf { session.changed; session.sources.lastOrNull { Traffic.isDrive(it) && Traffic.driveAt(it) == where } ?: "" } }
                val today by remember(where) { derivedStateOf { Probe.size(traffic.value.today.filterKeys { Traffic.isDrive(it) && Traffic.driveAt(it) == where }.values.sum()) } }
                Own(session, look, source, today, Modifier.grow()) { Txt(used(space), 12, Ink.muted, oneLine = true) }
            }
            Column(Modifier.padding(start = 46.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!counted && mounted && space != null && !dead) {
                    Meter(if (space.totalBytes > 0) space.usedBytes.toFloat() / space.totalBytes else 0f)
                    Txt(used(space), 12, Ink.muted)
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

private fun used(space: Space) = "${Probe.size(space.usedBytes)} used · ${Probe.size(space.availableBytes)} free"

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
