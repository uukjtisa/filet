package dev.niccc2007.filet.desktop.window

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.AddressHow
import dev.niccc2007.filet.desktop.CloseTo
import dev.niccc2007.filet.desktop.LanAddress
import dev.niccc2007.filet.desktop.core.IndexFacts
import dev.niccc2007.filet.desktop.index.WhoIndexes
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.Field
import dev.niccc2007.filet.desktop.ui.Glyph
import dev.niccc2007.filet.desktop.ui.GlyphIcon
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.NetCheck
import dev.niccc2007.filet.desktop.ui.ScrollStyle
import dev.niccc2007.filet.desktop.ui.Txt
import dev.niccc2007.filet.desktop.ui.browse
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The page's sections in order: the list on the left and the cards both come from here. */
internal enum class Part(val title: String, val icon: Glyph, val card: String = title) {
    STARTING("Starting", Glyph.PLAY),
    SHARING("Sharing", Glyph.FOLDER),
    CONNECTION("Connection", Glyph.LINK),
    DRIVES("Drives", Glyph.DRIVE),
    PHONES("Phones", Glyph.PHONE),
    INDEX("Search index", Glyph.FIND),
    PROGRAM("Program", Glyph.GEAR, "This program"),
    ABOUT("About", Glyph.INFO),
    ;

    companion object {
        /** Where a page asked for by name opens. "updates" is the foot of About, where the version is. */
        fun of(page: String): Part = when (page) {
            "about", "updates" -> ABOUT
            else -> entries.firstOrNull { it.name.equals(page, ignoreCase = true) } ?: STARTING
        }

        /** The section the list marks: the last while the page is at its end, else the one at the top. */
        fun at(first: Int, offset: Int, firstHeight: Int, atEnd: Boolean): Part = when {
            atEnd -> entries.last()
            // Mostly scrolled past: what is being read is the next one.
            firstHeight - offset < 90 -> entries[(first + 1).coerceAtMost(entries.lastIndex)]
            else -> entries[first.coerceIn(0, entries.lastIndex)]
        }
    }
}

/** Every setting on one page. The list on the left jumps to a section, and follows the page as it scrolls. */
@Composable
internal fun SettingsPage(tool: Tool, rows: List<MountModel.PhoneRow>, networks: List<NetCheck.Profile>?, page: String, onBack: () -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Set by a press until its scroll is over, so the mark doesn't run through every section on the way.
    var going by remember { mutableStateOf<Part?>(null) }
    var trip by remember { mutableStateOf<Job?>(null) }
    val here by remember {
        derivedStateOf {
            going ?: state.layoutInfo.visibleItemsInfo.firstOrNull()?.let {
                Part.at(it.index, -it.offset, it.size, atEnd = !state.canScrollForward && state.canScrollBackward)
            } ?: Part.STARTING
        }
    }
    LaunchedEffect(page) {
        if (page.isEmpty()) return@LaunchedEffect
        state.scrollToItem(Part.of(page).ordinal)
        if (page == "updates") state.scrollBy(100_000f)
    }
    Row(Modifier.fillMaxSize()) {
        Nav(here, onBack) { p ->
            trip?.cancel()
            going = p
            trip = scope.launch {
                try { state.animateScrollToItem(p.ordinal) } finally { if (going == p) going = null }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.line))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Cards(tool, rows, networks, state)
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 3.dp), style = ScrollStyle)
        }
    }
}

@Composable
private fun Nav(here: Part, onBack: () -> Unit, onPick: (Part) -> Unit) {
    Column(Modifier.width(200.dp).fillMaxHeight().padding(horizontal = 10.dp, vertical = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onBack).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
            Txt("‹  Settings", 13, Ink.accent)
        }
        Spacer(Modifier.height(8.dp))
        val y by animateDpAsState((here.ordinal * 38).dp, tween(160, easing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f)))
        Box {
            Box(Modifier.offset(y = y).fillMaxWidth().height(36.dp).background(Ink.tile, RoundedCornerShape(8.dp)), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.width(3.dp).height(18.dp).background(Ink.accent, RoundedCornerShape(2.dp)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (p in Part.entries) {
                    val hover = remember { MutableInteractionSource() }
                    val hot by hover.collectIsHoveredAsState()
                    Row(
                        Modifier.fillMaxWidth().height(36.dp).hoverable(hover)
                            .clickable(remember { MutableInteractionSource() }, indication = null) { onPick(p) }.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val ink = if (p == here || hot) Ink.text else Ink.dim
                        GlyphIcon(p.icon, ink)
                        Txt(p.title, 13, ink, bold = p == here, oneLine = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun Cards(tool: Tool, rows: List<MountModel.PhoneRow>, networks: List<NetCheck.Profile>?, state: LazyListState) {
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = 18.dp, end = 20.dp, top = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(Part.entries, key = { it.name }) { p ->
            if (p == Part.ABOUT) {
                AboutPage(tool)
                return@items
            }
            val shape = RoundedCornerShape(14.dp)
            Column(Modifier.fillMaxWidth().clip(shape).background(Ink.panel).border(1.dp, Ink.line, shape)) {
                Txt(p.card, 14, bold = true, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 9.dp))
                when (p) {
                    Part.STARTING -> Starting(tool)
                    Part.SHARING -> Sharing(tool)
                    Part.CONNECTION -> Connection(tool, networks)
                    Part.DRIVES -> Drives(tool)
                    Part.PHONES -> Phones(tool, rows)
                    Part.INDEX -> Index(tool)
                    else -> Program(tool)
                }
            }
        }
    }
}

// ── the rows ────────────────────────────────────────────────────────────────────────────────

@Composable
private fun ColumnScope.Line(enabled: Boolean = true, rule: Boolean = true, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    if (rule) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).then(if (onClick != null && enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}

@Composable
private fun ColumnScope.Switch(name: String, on: Boolean, enabled: Boolean = true, rule: Boolean = true, onChange: (Boolean) -> Unit) =
    Line(enabled, rule, onClick = { onChange(!on) }) {
        Txt(name, 13, modifier = Modifier.weight(1f))
        Box(Modifier.width(34.dp).height(20.dp).background(if (on) Ink.primary else Ink.edge, RoundedCornerShape(10.dp))) {
            Box(Modifier.offset(x = if (on) 17.dp else 3.dp, y = 3.dp).size(14.dp).background(Color.White, CircleShape))
        }
    }

@Composable
private fun <T> ColumnScope.Choice(name: String, options: List<Pair<T, String>>, picked: T, rule: Boolean = true, onPick: (T) -> Unit) = Line(rule = rule) {
    Txt(name, 13, modifier = Modifier.weight(1f))
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.clip(shape).background(Ink.bg).border(1.dp, Ink.edge, shape)) {
        for ((value, label) in options) {
            val on = value == picked
            Box(Modifier.background(if (on) Ink.primary else Color.Transparent).clickable { onPick(value) }.padding(horizontal = 11.dp, vertical = 6.dp)) {
                Txt(label, 12.5, if (on) Color.White else Ink.dim, oneLine = true)
            }
        }
    }
}

private val LABEL = Modifier.width(92.dp)

@Composable
private fun ColumnScope.Starting(tool: Tool) {
    val f by tool.facts.collectAsState()
    Switch("Start with this computer", f.autostart, enabled = f.autostartWhy == null) { tool.autostart(it) }
    f.autostartWhy?.let { why -> Line(rule = false) { Txt(why, 12, Ink.muted) } }
    if (!f.tray) return
    Switch("Start in the tray", f.trayAtStart, enabled = f.autostartWhy == null && f.autostart) { tool.trayAtStart(it) }
    Choice("The close button", CloseTo.entries.map { it to it.label }, f.closeTo) { tool.closeTo(it) }
    Switch("Show the card when it goes to the tray", f.trayCard) { tool.trayCard(it) }
}

@Composable
private fun ColumnScope.Sharing(tool: Tool) {
    val f by tool.facts.collectAsState()
    var draft by remember { mutableStateOf<String?>(null) }
    Line {
        Txt("This PC's name", 13, modifier = Modifier.weight(1f))
        val d = draft
        if (d == null) {
            Txt(f.name, 13, mono = true, oneLine = true)
            Btn("Change", kind = BtnKind.GHOST) { draft = f.name }
        } else {
            Field(d, { draft = it.take(40) }, f.name, Modifier.width(200.dp))
            Btn("Save", primary = true) { tool.setName(d); draft = null }
            Btn("Cancel", kind = BtnKind.GHOST) { draft = null }
        }
    }
    Choice("New folders start as", listOf(false to "Read only", true to "Read+write"), f.newWritable) { tool.newWritable(it) }
}

/**
 * This PC's address and port. The address says where it came from and offers "Let Filet choose" only
 * for one picked by hand; the others are listed to pick from. The port is changed in place.
 */
@Composable
private fun ColumnScope.Connection(tool: Tool, networks: List<NetCheck.Profile>?) {
    val f by tool.facts.collectAsState()
    val running by tool.running.collectAsState()
    val port by tool.port.collectAsState()
    val chosen by tool.chosenAddress.collectAsState()
    val addresses by tool.addresses.collectAsState()
    val how by tool.addressHow.collectAsState()
    var draft by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val c = chosen
    Line {
        Txt("Address", 13, Ink.muted, modifier = LABEL)
        when {
            how == AddressHow.NOTHING -> Txt("No network", 13, Ink.warn, modifier = Modifier.weight(1f))
            how == AddressHow.UNKNOWN || c == null ->
                Txt("${addresses.size} addresses. Filet cannot tell which one your devices reach.", 12.5, Ink.warn, modifier = Modifier.weight(1f))
            else -> {
                Txt(c.ip, 13, mono = true)
                Txt(listOfNotNull(c.adapter, LanAddress.howWords(how)).joinToString(" · ", prefix = "· "), 12.5, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
            }
        }
        if (how == AddressHow.HAND) Btn("Let Filet choose", kind = BtnKind.GHOST) { tool.chooseAddress(null) }
    }
    for (a in addresses) if (a.ip != c?.ip || how == AddressHow.UNKNOWN) Line {
        Spacer(LABEL)
        Txt(a.ip, 13, mono = true)
        Txt("· " + a.adapter, 12.5, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
        Btn("Use this one", kind = BtnKind.GHOST) { tool.chooseAddress(a.ip) }
    }
    val d = draft
    Line {
        Txt("Port", 13, Ink.muted, modifier = LABEL)
        if (d == null) {
            Txt((if (running && port > 0) port else f.preferredPort).toString(), 13, mono = true)
            Txt(if (running && port > 0 && port != f.preferredPort) "· ${f.preferredPort} was taken" else "", 12.5, Ink.warn, modifier = Modifier.weight(1f))
            Btn("Change", kind = BtnKind.GHOST) { draft = f.preferredPort.toString(); note = null }
        } else {
            Field(d, { v -> draft = v.filter { it.isDigit() }.take(5) }, "1024-65535", Modifier.width(110.dp))
            Spacer(Modifier.weight(1f))
            Btn("Apply", enabled = d.isNotBlank(), primary = true) { tool.setPort(d.toInt()) { why -> note = why; if (why == null) draft = null } }
            Btn("Cancel", kind = BtnKind.GHOST) { draft = null; note = null }
        }
    }
    note?.let { n -> Line(rule = false) { Txt(n, 12.5, Ink.warn) } }
    if (!networks.isNullOrEmpty()) Line {
        val open = networks.any { it.public }
        Txt("Network", 13, Ink.muted, modifier = LABEL)
        Txt(if (open) "Public" else "Private", 13, if (open) Ink.warn else Ink.text, modifier = Modifier.weight(1f))
        Btn("Network settings", kind = BtnKind.GHOST) { NetCheck.openSettings() }
    }
    Line {
        Txt(
            when {
                d != null && running -> "Apply starts sharing again on the new port at once."
                d != null -> "Used the next time sharing starts."
                // Said here rather than in a help page: whoever holds the address holds the share.
                else -> "Plain HTTP on this network. Anyone with a share's address can open that folder."
            },
            12.5, Ink.muted,
        )
    }
}

@Composable
private fun ColumnScope.Drives(tool: Tool) {
    val f by tool.facts.collectAsState()
    val busy by tool.busy.collectAsState()
    if (f.choosesDrives) Line {
        Txt("Phone drives", 13, modifier = Modifier.weight(1f))
        Txt(if (f.ownDrives) "Filet's own · WinFsp" else "Windows' own · 4 GB file limit", 12.5, Ink.muted)
        if (!f.ownDrives && f.canAddDriver) Btn(if ("driver" in busy) "Adding..." else "Add the driver", enabled = "driver" !in busy) { tool.installDriver() }
    }
    Switch("Mount drives again when their phone is back", f.remount) { tool.remountBack(it) }
    Switch(if (f.usesLetters) "Open Explorer when a drive is mounted" else "Open a drive when it is mounted", f.openOnMount) { tool.openOnMount(it) }
    if (f.choosesDrives) Line(onClick = { browse("https://github.com/winfsp/winfsp") }) { Txt("Drives made with WinFsp ↗", 13, Ink.accent) }
}

@Composable
private fun ColumnScope.Phones(tool: Tool, rows: List<MountModel.PhoneRow>) {
    val f by tool.facts.collectAsState()
    val busy by tool.busy.collectAsState()
    Switch("Start elevated access when a phone is plugged in", f.plugAll) { tool.plugAll(it) }
    for (r in rows) if (r.phone != null) Line {
        Txt(r.label, 13, oneLine = true, modifier = Modifier.weight(1f))
        val drive = r.drive?.let { if (f.usesLetters) "Drive ${it.where}" else "Mounted" } ?: "Not mounted"
        Txt("$drive · ${if (r.online) "online" else "offline"}", 12.5, Ink.muted)
        // Forgetting a phone whose drive is up would leave a drive that belongs to nobody.
        Btn("Forget", kind = BtnKind.GHOST, enabled = r.drive == null && r.id !in busy) { tool.forget(r) }
    }
}

/** Who reads this PC's disks, and the list other devices search: where it is, how big, and off. */
@Composable
private fun ColumnScope.Index(tool: Tool) {
    val f by tool.facts.collectAsState()
    val ix = f.index
    var looking by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val here = ix.who != WhoIndexes.OWN
    Line {
        Txt("Who indexes this PC", 13, modifier = Modifier.weight(1f))
        Txt(if (here) "Filet Explorer" else "This program", 12.5, Ink.muted)
    }
    // Filet Explorer is Windows' only.
    if (Platform.current == Platform.WINDOWS) Line {
        Txt("Filet Explorer", 13, modifier = Modifier.weight(1f))
        val (words, bad) = if (looking) "Looking…" to false else IndexWords.explorer(ix.who)
        Txt(words, 12.5, if (bad) Ink.warn else Ink.muted)
        Btn("Look for Filet Explorer", enabled = !looking) { looking = true; tool.lookForExplorer { looking = false } }
        if (!here && !looking) Btn("Get it", primary = true) { browse(IndexWords.GET) }
    }
    Line {
        Txt("Index", 13, modifier = Modifier.weight(1f))
        Txt(IndexWords.size(ix), 12.5, Ink.muted)
        Btn("Open index folder", kind = BtnKind.GHOST) { tool.openIndexFolder() }
        Btn("Delete index...", kind = BtnKind.WARN, enabled = !ix.off && !asking) { asking = true }
    }
    if (asking) Line {
        Txt("Delete the index? Search builds it again when you turn it on.", 13, modifier = Modifier.weight(1f))
        Btn("Cancel", kind = BtnKind.GHOST) { asking = false }
        Btn("Delete index", kind = BtnKind.WARN) { asking = false; tool.deleteIndex() }
    }
    if (ix.off) Line {
        Txt("The index is off", 13, modifier = Modifier.weight(1f))
        Btn("Turn on", primary = true) { tool.buildIndex() }
    }
}

/** What the index card says. Pure. */
internal object IndexWords {
    const val GET = "https://github.com/uukjtisa/filet-explorer"

    /** Filet Explorer's line, and whether something there wants doing. */
    fun explorer(who: WhoIndexes): Pair<String, Boolean> = when (who) {
        WhoIndexes.EXPLORER -> "Connected" to false
        WhoIndexes.EXPLORER_OFF -> "Its index is off. Turn it on in its settings." to true
        WhoIndexes.EXPLORER_STOPPED -> "It doesn't answer. Restart this PC, or install it again." to true
        WhoIndexes.EXPLORER_OTHER -> "Update it or this program: they are too far apart to connect." to true
        WhoIndexes.OWN, WhoIndexes.OFF -> "Not installed" to false
    }

    fun size(i: IndexFacts): String = if (i.off) "Deleted" else if (i.reading) "${Probe.size(i.bytes)} · reading" else Probe.size(i.bytes)
}

/** Uninstall, behind one question: its drives close, sharing stops, and the settings go only when ticked. */
@Composable
private fun ColumnScope.Program(tool: Tool) {
    val f by tool.facts.collectAsState()
    var asking by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf<String?>(null) }
    if (!asking) {
        Line {
            Txt("Filet Desktop Network Tool", 13, modifier = Modifier.weight(1f))
            Btn("Uninstall...", kind = BtnKind.WARN, enabled = f.canUninstall) { asking = true }
        }
        return
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Txt("Uninstall Filet Desktop Network Tool? Its drives close and sharing stops.", 13)
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { data = !data }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt(if (data) "☑" else "☐", 14, if (data) Ink.warn else Ink.muted)
            Txt("Remove its settings and saved phones too", 12.5, Ink.soft)
        }
        why?.let { Txt(it, 12.5, Ink.warn) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { asking = false; why = null }
            Btn("Uninstall", kind = BtnKind.WARN) { tool.uninstall(data) { why = it } }
        }
    }
}
