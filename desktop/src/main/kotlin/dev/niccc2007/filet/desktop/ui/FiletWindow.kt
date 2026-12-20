@file:OptIn(ExperimentalLayoutApi::class)

package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.AddressHow
import dev.niccc2007.filet.desktop.Autostart
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.HostService
import dev.niccc2007.filet.desktop.LanAddress
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.mount.DriveLetters
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.WebClientLimit
import dev.niccc2007.filet.desktop.update.Offer
import dev.niccc2007.filet.desktop.update.Updater
import dev.niccc2007.filet.webdav.AccessCode
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The one window, as a dashboard: a status strip, then what this PC offers on the left and what is
 * on the network on the right.
 *
 * No menus and no tabs, so everything the tool does is visible at once. A tab would hide one half
 * of a tool whose point is that the two halves are equal; two columns put them side by side with
 * no scrolling between them.
 */
@Composable
fun FiletWindow(
    host: HostService,
    peers: StateFlow<List<Peer>>,
    mounts: MountController,
    rescan: () -> Unit,
    updater: Updater,
    install: (Offer) -> Unit,
    /** Uninstalls the app, its settings too when asked; null when started, else why not. */
    uninstall: (Boolean) -> String? = { null },
    /** Hides the window to the tray; null where the system has no tray. */
    toTray: (() -> Unit)? = null,
    /** The window's close was asked for: the "Turn off" dialogue is up. */
    askClose: Boolean = false,
    /** Its answer: true turns the tool off, false sends it to the tray, null keeps it as it is. */
    onCloseAnswer: (Boolean?) -> Unit = {},
    /** Settings is open (the header bar's gear). */
    settings: Boolean = false,
    onSettingsDone: () -> Unit = {},
    /** Phones on USB, for Elevated access (the Plugged in card); null where it isn't offered. */
    plugged: dev.niccc2007.filet.desktop.usb.PluggedController? = null,
) {
    val live by peers.collectAsState()
    val known by mounts.known.collectAsState()
    val views by mounts.mounts.collectAsState()
    val swept by mounts.swept.collectAsState()
    // Saved devices stay listed while offline; a share on the network never mounted here follows.
    // Rows are rebuilt from the live list and the OS's drives on every change, so a device that
    // leaves turns its tile offline, and an open mount dialog over it stops offering Mount.
    val rows = MountModel.rows(known, MountModel.seen(live, swept), views.map { it.attached })
    // The mount and letter dialogs sit over the whole window, so they are held here, by row id:
    // the row itself is re-read on every change rather than captured when the dialog opened.
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var picking by remember { mutableStateOf<PickRequest?>(null) }
    // The shared folder whose Edit sheet is open, by path.
    var editingShare by remember { mutableStateOf<String?>(null) }
    val shares by host.shares.collectAsState()

    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        Column(Modifier.fillMaxSize()) {
            StatusStrip(host, rows, views.size)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
            UpdateBar(updater, install)
            // Two columns while they fit; one scrolling column in a narrow window.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth
                if (wide >= 820.dp) {
                    Row(Modifier.fillMaxSize()) {
                        ScrollPane(Modifier.width((wide * 0.42f).coerceIn(380.dp, 480.dp)).fillMaxHeight()) { SharingColumn(host, { picking = it }) { editingShare = it } }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.line))
                        ScrollPane(Modifier.weight(1f).fillMaxHeight()) { NetworkColumn(rows, mounts, rescan, plugged) { sheet = it } }
                    }
                } else {
                    ScrollPane(Modifier.fillMaxSize()) {
                        SharingColumn(host, { picking = it }) { editingShare = it }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
                        NetworkColumn(rows, mounts, rescan, plugged) { sheet = it }
                    }
                }
            }
        }
        sheet?.let { s ->
            val row = rows.firstOrNull { it.id == s.id }
            if (row == null) {
                sheet = null
            } else {
                Box(
                    Modifier.fillMaxSize().background(Color(0x9E04080A))
                        // Swallows clicks, so nothing behind the dialog can be pressed while it is open.
                        .clickable(remember { MutableInteractionSource() }, indication = null) {},
                    contentAlignment = Alignment.Center,
                ) {
                    when (s) {
                        is Sheet.Mount -> MountSheet(row, rows, mounts) { sheet = null }
                        is Sheet.Letter -> LetterSheet(row, rows, mounts) { sheet = null }
                        is Sheet.Edit -> DeviceEditSheet(row, mounts) { sheet = null }
                    }
                }
            }
        }
        editingShare?.let { path ->
            val s = shares.firstOrNull { dev.niccc2007.filet.desktop.Shares.samePath(it.path, path) }
            if (s == null) editingShare = null
            else Scrim { ShareEditSheet(host, s) { editingShare = null } }
        }
        if (settings) Scrim { SettingsSheet(host, updater, mounts, uninstall, onSettingsDone) }
        if (askClose) {
            Box(
                Modifier.fillMaxSize().background(Color(0x9E04080A))
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) {
                // Asked every time the window is closed, by its X, Alt+F4 or the taskbar.
                SheetFrame {
                    Txt("Turn off Filet Desktop Network Tool?", 16, bold = true)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.weight(1f))
                        if (toTray != null) Btn("Send to tray") { onCloseAnswer(false) }
                        Btn("Cancel", kind = BtnKind.GHOST) { onCloseAnswer(null) }
                        Btn("Turn off", kind = BtnKind.WARN) { onCloseAnswer(true) }
                    }
                }
            }
        }
        picking?.let { p ->
            Box(
                Modifier.fillMaxSize().background(Color(0x9E04080A))
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) { FolderPicker(p) { picking = null } }
        }
    }
}

/** Which dialog is open, over which row. */
private sealed interface Sheet {
    val id: String
    data class Mount(override val id: String) : Sheet
    data class Letter(override val id: String) : Sheet
    data class Edit(override val id: String) : Sheet
}

/** Dims the window and holds a sheet in its middle; nothing behind it can be pressed. */
@Composable
private fun Scrim(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0x9E04080A))
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) { content() }
}

// ── the strip ───────────────────────────────────────────────────────────────────────────────

/** "Is it working", at a glance: sharing, this PC's address, what is on the network. */
@Composable
private fun StatusStrip(host: HostService, rows: List<MountModel.PhoneRow>, drives: Int) {
    val shares by host.shares.collectAsState()
    val running by host.running.collectAsState()
    val chosen by host.chosenAddress.collectAsState()
    val addresses by host.addresses.collectAsState()
    val port by host.port.collectAsState()
    val folders = plural(shares.size, "folder")
    FlowRow(
        Modifier.fillMaxWidth().background(Ink.strip).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Stat("Sharing", if (running) "On · $folders" else "Off · $folders", if (running) Ink.ok else Ink.muted)
        Stat(
            "This PC",
            when {
                !running -> "Not sharing"
                chosen != null -> "${chosen!!.ip}:$port"
                addresses.size > 1 -> "${addresses.size} addresses"
                else -> addresses.firstOrNull()?.let { "${it.ip}:$port" } ?: "No network"
            },
            mono = running && (chosen != null || addresses.size == 1),
        )
        Stat("On this network", "${rows.count { it.online }} online · ${plural(drives, "drive")}")
    }
}

@Composable
private fun StartToggle(host: HostService, why: String?) {
    // Read back from the OS, not from the saved preference: the switch shows what is written.
    var on by remember { mutableStateOf(Autostart.isEnabled()) }
    var tray by remember { mutableStateOf(host.trayAtStart) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Toggle(on, "Start with this computer", enabled = why == null) { want ->
            on = Autostart.set(want)
            host.autostart = on
        }
        // How that start opens: in the tray with a card, or minimised. Only with it on, and only
        // where there is a tray to start in.
        if (androidx.compose.ui.window.isTraySupported) {
            Toggle(tray, "Start in the tray", enabled = why == null && on) { want ->
                host.trayAtStart = want
                tray = want
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color = Ink.text, mono: Boolean = false) {
    Row(
        Modifier.background(Ink.panel, RoundedCornerShape(8.dp)).border(1.dp, Ink.line, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Txt(label, 12, Ink.dim)
        Txt(value, 12.5, color, bold = true, mono = mono, oneLine = true)
    }
}

private fun plural(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"

// ── left: what this PC offers ───────────────────────────────────────────────────────────────

@Composable
private fun SharingColumn(host: HostService, pick: (PickRequest) -> Unit, onEdit: (String) -> Unit) {
    val shares by host.shares.collectAsState()
    val running by host.running.collectAsState()
    val endpoints by host.endpoints.collectAsState()
    val missing by host.missing.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    // Read again when an address changes (NetCheck.changes), every ten seconds for three minutes
    // after Network settings is pressed, so making it Private clears the warning without a
    // restart, and every ten minutes otherwise.
    var netWarn by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (dev.niccc2007.filet.desktop.mount.Platform.current != dev.niccc2007.filet.desktop.mount.Platform.WINDOWS) return@LaunchedEffect
        val changes = NetCheck.changes
        while (true) {
            netWarn = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { NetCheck.warning(NetCheck.read()) }
            kotlinx.coroutines.withTimeoutOrNull(NetCheck.nextLookMs(System.currentTimeMillis(), NetCheck.lookUntil)) { changes.receive() }
            // Windows writes a network's profile in steps; one read once they've settled.
            kotlinx.coroutines.delay(2_000)
            while (changes.tryReceive().isSuccess) Unit
        }
    }
    // The share whose QR is showing. One at a time: each holds an access code.
    var qr by remember { mutableStateOf<String?>(null) }

    SectionHead("SHARING FROM THIS PC") {
        if (running) Btn("Stop") { host.stop(); note = null }
        // Disabled with nothing to share, rather than pressed and then refused.
        else Btn("Start", enabled = shares.isNotEmpty(), primary = true) { note = host.start() }
        Btn("+ Add a folder", primary = running || shares.isEmpty()) {
            pick(PickRequest("Share a folder", "Share this folder", null) { note = host.addShare(it.path, writable = false) })
        }
    }
    netWarn?.let { w ->
        Panel(border = Ink.warnEdge) {
            Txt(w, 12.5, Ink.warn)
            Btn("Network settings") { NetCheck.openSettings() }
        }
    }
    // Several addresses and no evidence which one other devices reach: said in words, because
    // three unexplained URLs is the state in which the wrong one got copied.
    if (running && endpoints.any { !it.confident && it.urls.size > 1 }) {
        Txt(
            "This PC has more than one network address and Filet cannot tell which one other devices can reach. " +
                "Pick the one on the same network as the phone or PC that will connect, in Settings.",
            12.5, Ink.warn,
        )
    }
    if (shares.isEmpty()) Txt("Nothing shared yet. Add a folder, or a whole drive, to offer it to your devices.", 12.5, Ink.muted)

    for (s in shares) key(s.path) {
        SharePanel(
            host = host,
            s = s,
            e = if (running) endpoints.firstOrNull { it.path == s.path } else null,
            gone = missing.any { it.path == s.path },
            qrOpen = qr == s.path,
            onQr = { qr = if (qr == s.path) null else s.path },
            onNote = { note = it },
            onEdit = { note = null; onEdit(s.path) },
            pick = pick,
        )
    }

    note?.let { Txt(it, 13, Ink.warn) }
}

/**
 * This PC's address and port. The address row says where it came from ([LanAddress.how]) and
 * offers "Let Filet choose" only for one picked by hand; with several and no way to tell, it lists
 * them to pick from. The port row edits in place, and Apply while sharing starts again on it.
 */
@Composable
private fun ConnectionPanel(
    host: HostService,
    running: Boolean,
    port: Int,
    editingPort: Boolean,
    draft: String,
    onDraft: (String) -> Unit,
    onEditPort: (Boolean) -> Unit,
    onNote: (String?) -> Unit,
) {
    val chosen by host.chosenAddress.collectAsState()
    val addresses by host.addresses.collectAsState()
    val how by host.addressHow.collectAsState()
    val label = Modifier.width(64.dp)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("Address", 12.5, Ink.muted, modifier = label)
            val c = chosen
            when {
                how == AddressHow.NOTHING -> Txt("No network", 13, Ink.warn, modifier = Modifier.weight(1f))
                how == AddressHow.UNKNOWN || c == null ->
                    Txt("${addresses.size} addresses. Filet cannot tell which one your devices reach.", 12.5, Ink.warn, modifier = Modifier.weight(1f))
                else -> Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Txt(c.ip, 13, mono = true)
                    Txt(listOfNotNull(c.adapter, LanAddress.howWords(how)).joinToString(" · ", prefix = "· "), 12.5, Ink.muted, oneLine = true)
                }
            }
            if (how == AddressHow.HAND) Btn("Let Filet choose", kind = BtnKind.GHOST) { host.chooseAddress(null) }
        }
        if (how == AddressHow.UNKNOWN) {
            for (a in addresses) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(label)
                Txt(a.ip, 13, mono = true)
                Txt("· " + a.adapter, 12.5, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
                Btn("Use this one", kind = BtnKind.GHOST) { host.chooseAddress(a.ip) }
            }
        }
        if (editingPort) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("Port", 12.5, Ink.muted, modifier = label)
                Field(draft, { v -> onDraft(v.filter { it.isDigit() }.take(5)) }, "1024-65535", Modifier.width(110.dp))
                Spacer(Modifier.weight(1f))
                Btn("Apply", enabled = draft.isNotBlank(), primary = true) {
                    val why = host.setPort(draft.toInt())
                    onNote(why)
                    if (why == null) onEditPort(false)
                }
                Btn("Cancel", kind = BtnKind.GHOST) { onEditPort(false) }
            }
            Txt(
                if (running) "Apply starts sharing again on the new port at once." else "Used the next time sharing starts.",
                12, Ink.muted,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt("Port", 12.5, Ink.muted, modifier = label)
                val shown = if (running && port > 0) port else host.preferredPort
                Txt(shown.toString(), 13, mono = true)
                Txt(
                    if (running && port > 0 && port != host.preferredPort) "· ${host.preferredPort} was taken" else "",
                    12.5, Ink.warn, modifier = Modifier.weight(1f),
                )
                Btn("Change", kind = BtnKind.GHOST) { onEditPort(true) }
            }
        }
        // Stated in the window rather than in a help page: plain HTTP on a LAN is the honest
        // trade, and whoever holds the address holds the share.
        Txt("Plain HTTP on this network. Anyone with a share's address can open that folder.", 12, Ink.muted)
    }
}

/**
 * One shared folder, compact: its name and tags, and its link with Copy. Everything done to it is
 * one menu, from the ⋯ button or a right-click anywhere on the card.
 */
@Composable
private fun SharePanel(
    host: HostService,
    s: Share,
    e: Endpoint?,
    gone: Boolean,
    qrOpen: Boolean,
    onQr: () -> Unit,
    onNote: (String?) -> Unit,
    onEdit: () -> Unit,
    pick: (PickRequest) -> Unit,
) {
    val menu = rememberMenu()
    val link = e?.let { ShareQr.link(host.name, host.deviceId, it) }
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
            pick(PickRequest("Move ${s.name} to another folder", "Use this folder", s.path) { onNote(host.moveShare(s.path, it.path)) })
        })
        add(MenuEntry.Item(if (s.writable) "Make read only" else "Make writable") { host.setWritable(s.path, !s.writable) })
        add(MenuEntry.Sep)
        add(MenuEntry.Item("Remove", danger = true) { host.removeShare(s.path) })
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
        Panel {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Txt(s.name, 15, bold = true, oneLine = true, modifier = Modifier.weight(1f, fill = false))
                    Tag(if (s.writable) "read+write" else "read only")
                    if (s.signIn) Tag("sign-in")
                }
                MoreButton(menu, entries)
            }
            // The folder, only where the name does not already say it, and always when it is gone.
            val folderName = s.path.replace('\\', '/').trimEnd('/').substringAfterLast('/').ifEmpty { s.path }
            if (gone || !folderName.equals(s.name, ignoreCase = true)) {
                Txt(if (gone) "${s.path}  (folder not found)" else s.path, 12.5, if (gone) Ink.warn else Ink.muted, mono = true, oneLine = true)
            }
            if (e != null) {
                if (e.confident || e.urls.size <= 1) {
                    UrlRow(e.url)
                } else {
                    // Not confident: e.url is only the first candidate, so it is never shown alone.
                    // Each listed so the right one can be copied; choosing is in Settings.
                    for (u in e.urls) {
                        Txt(u.adapter, 12, Ink.muted)
                        UrlRow(u.url)
                    }
                }
            }
            if (qrOpen && link != null) QrBlock(link)
        }
        PointerMenu(menu, entries)
    }
}

/**
 * A shared folder's settings in one sheet: its name, access code, writing and sign-in. Each change
 * goes through the same HostService call the old separate editors used; the folder itself is
 * Change folder, in the menu.
 */
@Composable
private fun ShareEditSheet(host: HostService, s: Share, close: () -> Unit) {
    var name by remember(s.path) { mutableStateOf(s.name) }
    val shownCode = host.endpoints.collectAsState().value.firstOrNull { it.path == s.path }?.code.orEmpty()
    var code by remember(s.path) { mutableStateOf(s.code.ifEmpty { shownCode }) }
    var newCode by remember(s.path) { mutableStateOf(false) }
    var writable by remember(s.path) { mutableStateOf(s.writable) }
    var signIn by remember(s.path) { mutableStateOf(s.signIn) }
    var user by remember(s.path) { mutableStateOf(s.user) }
    var password by remember(s.path) { mutableStateOf("") }
    var note by remember(s.path) { mutableStateOf<String?>(null) }
    SheetFrame {
        Txt("Edit ${s.name}", 16, bold = true)
        SheetLabel("Name")
        Field(name, { name = it }, "share name", Modifier.fillMaxWidth())
        SheetLabel("Access code")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(if (newCode) "" else code, { code = AccessCode.typing(it); newCode = false }, if (newCode) "a new random one" else "letters and digits", Modifier.weight(1f))
            Btn("New random", primary = newCode) { newCode = true }
        }
        Toggle(writable, "Allow changes") { writable = it }
        Toggle(signIn, "Ask for a user and password") { signIn = it }
        if (signIn) {
            SheetLabel("User")
            Field(user, { user = it.trim() }, "user name", Modifier.fillMaxWidth())
            SheetLabel("Password")
            Field(password, { password = it }, if (s.signIn) "type a new one to change it" else "password", Modifier.fillMaxWidth(), secret = true)
        }
        note?.let { Txt(it, 12.5, Ink.warn) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { close() }
            Btn("Save", enabled = name.isNotBlank(), primary = true) {
                val signWhy = host.setSignIn(s.path, if (signIn) user else "", password)
                if (signWhy != null) { note = signWhy; return@Btn }
                if (newCode) host.setCode(s.path, null)?.let { note = it; return@Btn }
                else if (code.trim() != shownCode) host.setCode(s.path, code.trim())?.let { note = it; return@Btn }
                if (writable != s.writable) host.setWritable(s.path, writable)
                if (name.trim() != s.name) host.rename(s.path, name)
                close()
            }
        }
    }
}

@Composable
private fun UrlRow(url: String, extra: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Ink.bg, RoundedCornerShape(8.dp)).padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Txt(url, 13.5, Ink.url, mono = true, oneLine = true, modifier = Modifier.weight(1f))
        extra()
        Btn("Copy", kind = BtnKind.GHOST) { copy(url) }
    }
}

/** A share's QR above what it is for. The phone's scanner reads it; so does any camera. */
@Composable
private fun QrBlock(link: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Large on purpose: a share link is a dense code, and a PC screen has far fewer pixels
        // per inch than the phone screen the same code is drawn on there.
        FiletQr(link, Modifier.size(240.dp))
        Txt("Scan with Filet on your phone", 14, bold = true)
        Txt(
            "Adds this folder as a network drive. Scan again after this PC changes address and the drive is updated, not added twice.",
            12.5, Ink.muted,
        )
        Txt("Holds the access code. Show it only to devices that should have this folder.", 12.5, Ink.warn)
    }
}

// ── right: what is on the network ───────────────────────────────────────────────────────────

@Composable
private fun NetworkColumn(
    rows: List<MountModel.PhoneRow>,
    ctl: MountController,
    rescan: () -> Unit,
    plugged: dev.niccc2007.filet.desktop.usb.PluggedController?,
    open: (Sheet) -> Unit,
) {
    val mounts by ctl.mounts.collectAsState()
    val problem by ctl.problem.collectAsState()
    val letterFree by ctl.letterFree.collectAsState()
    val busy by ctl.busy.collectAsState()
    val errors by ctl.errors.collectAsState()
    val limit by ctl.limit.collectAsState()
    val notices by ctl.notices.collectAsState()

    // A phone on USB heads the column, for Elevated access; nothing shows while none is.
    plugged?.let { PluggedSection(it) }
    SectionHead("ON THIS NETWORK") {
        // Discovery only hears what is announced; this asks again instead of waiting.
        val looking = "refresh" in busy || "sweep" in busy
        Btn(if (looking) "Looking..." else "Refresh", enabled = !looking) { ctl.refreshNow(rescan) }
    }
    for (n in notices) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt(n, 13, Ink.accent, modifier = Modifier.weight(1f))
                Btn("OK") { ctl.dismiss(n) }
            }
        }
    }
    problem?.let { Txt(it, 13, Ink.warn) }
    if (problem == null && !letterFree) Txt("Every drive letter from D: to Z: is in use. Disconnect one to mount another.", 13, Ink.warn)
    val refused by ctl.driverRefused.collectAsState()
    if (refused && !ctl.ownDrives) {
        Panel(border = Ink.warnEdge) {
            Txt(
                "Windows didn't add the drive driver, so phone drives use Windows' own: C:'s size and a 4 GB file limit.",
                12.5, Ink.warn,
            )
            Btn(if ("driver" in busy) "Adding..." else "Try again", enabled = "driver" !in busy) { ctl.installDriver() }
        }
    }
    // Only Windows' own network drives have the limit; the tool's own drives don't.
    (limit as? WebClientLimit.Verdict.Capped)?.takeIf { !ctl.ownDrives }?.let { c ->
        Panel(border = Ink.warnEdge) {
            Txt(
                "Windows stops any file over ${Probe.size(c.limit)} on a network drive, and the copy looks corrupt. " +
                    "Raising the limit asks for administrator permission and briefly reconnects network drives.",
                12.5, Ink.warn,
            )
            Btn(if ("limit" in busy) "Raising..." else "Raise the limit", enabled = "limit" !in busy) { ctl.raiseLimit() }
        }
    }
    if (rows.isEmpty()) Txt("Looking for phones and PCs running Filet with sharing on...", 13, Ink.muted)

    for (r in rows) key(r.id) {
        DeviceTile(
            r = r,
            view = r.drive?.let { d -> mounts.firstOrNull { it.attached == d } },
            ctl = ctl,
            problem = problem,
            working = r.id in busy,
            addingDriver = "driver" in busy,
            error = errors[r.id],
            open = open,
        )
    }
}

/** One device share: who it is, whether it is a drive here, how full it is, and the one thing to do next. */
@Composable
private fun DeviceTile(
    r: MountModel.PhoneRow,
    view: MountView?,
    ctl: MountController,
    problem: String?,
    working: Boolean,
    addingDriver: Boolean,
    error: MountResult.Failed?,
    open: (Sheet) -> Unit,
) {
    val mounted = r.state == MountModel.State.MOUNTED
    // Amber only for a drive that has stopped answering. A drive no announced share claims but
    // that answers is working, and is shown as working.
    val dead = mounted && view?.answering == false
    val moved = MountModel.movedTo(r)
    val what = r.peer?.let { p -> p.scope.ifBlank { "Shared folder" } + ", " + if (p.writable) "read+write" else "read only" }

    // What is done to it, besides its one main action, is one menu: the ⋯ button or a right-click.
    val menu = rememberMenu()
    val entries = buildList {
        if (mounted && !dead) add(MenuEntry.Item(if (working) "Working..." else "Unmount", enabled = !working) { ctl.unmount(r, view) })
        if (r.phone != null) add(MenuEntry.Item("Edit", enabled = !working) { open(Sheet.Edit(r.id)) })
        // Also for a phone that is away: the letter is kept and taken when it answers (letterLater).
        if (ctl.usesLetters && (mounted || r.phone != null)) add(MenuEntry.Item("Change letter", enabled = !working) { open(Sheet.Letter(r.id)) })
        if (r.phone != null && !mounted) {
            add(MenuEntry.Sep)
            add(MenuEntry.Item("Forget", danger = true, enabled = !working) { ctl.forget(r) })
        }
    }
    Box(Modifier.fillMaxWidth().rightClickMenu(menu)) {
    Panel(Modifier.alpha(if (r.state == MountModel.State.OFFLINE) 0.62f else 1f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DeviceIcon(when { dead -> IconLook.WARN; r.online || mounted -> IconLook.LIVE; else -> IconLook.DIM })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Txt(r.label, 15, bold = true, oneLine = true)
                val name = (r.peer?.name ?: r.phone?.name)?.takeIf { it != r.label }
                Txt(listOfNotNull(name, MountModel.addressLine(r).takeIf { it.isNotEmpty() }).joinToString(" · "), 12.5, Ink.muted, oneLine = true)
            }
            when {
                dead -> Pill("Not answering", PillKind.WARN)
                mounted -> Pill(MountModel.stateLine(r), PillKind.ON)
                r.state == MountModel.State.NOT_MOUNTED -> Pill("Not mounted", PillKind.IDLE)
                else -> Pill("Offline", PillKind.OFF)
            }
        }
        Column(Modifier.padding(start = 52.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val space = view?.space
            if (mounted && space != null && !dead) {
                Meter(if (space.totalBytes > 0) space.usedBytes.toFloat() / space.totalBytes else 0f)
                Txt(
                    listOfNotNull("${Probe.size(space.usedBytes)} used", "${Probe.size(space.availableBytes)} free on the device", what).joinToString(" · "),
                    12.5, Ink.muted,
                )
            } else if (what != null) {
                Txt(what, 12.5, Ink.muted)
            }
            r.phone?.moveTo?.takeIf { mounted }?.let { Txt("Moves to $it: when it answers", 12.5, Ink.accent) }
            when {
                moved != null -> Txt("${r.label} is now at ${moved.host}:${moved.port}.", 12.5, Ink.warn)
                mounted && dead -> Txt(view?.note ?: "Not answering - the device may have left the network or stopped sharing.", 12.5, Ink.warn)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (r.state) {
                    MountModel.State.MOUNTED -> {
                        moved?.let { p -> Btn("Remount at ${p.host}:${p.port}", enabled = !working, primary = true) { ctl.remount(r, view) { } } }
                        // A drive that stopped answering is mostly there to be unmounted.
                        if (dead) Btn(if (working) "Working..." else "Unmount", enabled = !working, kind = BtnKind.WARN) { ctl.unmount(r, view) }
                        else Btn(if (ctl.usesLetters) "Open in Explorer" else "Open", primary = moved == null) { openFolder(r.drive!!.where) }
                    }
                    MountModel.State.NOT_MOUNTED -> Btn(
                        if (working && addingDriver) "Adding the drive driver..." else "Mount",
                        enabled = problem == null && !working, primary = true,
                    ) { open(Sheet.Mount(r.id)) }
                    MountModel.State.OFFLINE -> Unit
                }
                Spacer(Modifier.weight(1f))
                if (entries.isNotEmpty()) MoreButton(menu, entries)
            }
            error?.let { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Txt(f.message, 12.5, Ink.warn, modifier = Modifier.weight(1f))
                    if (f.canForce && r.drive != null) Btn("Unmount anyway", kind = BtnKind.WARN) { ctl.unmount(r, view, force = true) }
                }
            }
        }
    }
    PointerMenu(menu, entries)
    }
}

/** Used against total, in the mark's two blues. */
@Composable
private fun Meter(used: Float) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0xFF22302F), RoundedCornerShape(3.dp))) {
        Box(
            Modifier.fillMaxWidth(used.coerceIn(0f, 1f)).height(6.dp)
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Ink.primary, Ink.accent)), RoundedCornerShape(3.dp)),
        )
    }
}

private enum class IconLook { LIVE, DIM, WARN }

/** The Filet folder mark for a device, dimmed when it is away; a warning sign for a drive nothing answers on. */
@Composable
private fun DeviceIcon(look: IconLook) {
    Box(
        Modifier.size(40.dp).background(if (look == IconLook.WARN) Color(0xFF2A2116) else Ink.tile, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (look == IconLook.WARN) {
            Canvas(Modifier.size(22.dp)) {
                scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(WARN_SIGN, Ink.warn) }
            }
        } else {
            FolderMark(Modifier.size(22.dp), dim = look == IconLook.DIM)
        }
    }
}

private val WARN_SIGN = PathParser().parsePathString(
    "M12 2 1 21h22L12 2zm0 6 1 7h-2l1-7zm0 9.5a1.2 1.2 0 1 1 0 2.4 1.2 1.2 0 0 1 0-2.4z",
).toPath()

// ── the dialogs ─────────────────────────────────────────────────────────────────────────────

/** Mounting is a dialog, not a form unfolding inside the list: a name, a letter, the code. */
@Composable
private fun MountSheet(r: MountModel.PhoneRow, rows: List<MountModel.PhoneRow>, ctl: MountController, close: () -> Unit) {
    val taken by ctl.taken.collectAsState()
    val problem by ctl.problem.collectAsState()
    val busy by ctl.busy.collectAsState()
    val errors by ctl.errors.collectAsState()
    var label by remember(r.id) { mutableStateOf(r.label) }
    var code by remember(r.id) { mutableStateOf(r.phone?.code.orEmpty()) }
    var picked by remember(r.id) { mutableStateOf<Char?>(null) }
    // A share's sign-in: shown when it says it asks, when it was mounted with one, or when a try
    // was refused for want of one (401); never as a switch to guess at.
    var user by remember(r.id) { mutableStateOf(r.phone?.user.orEmpty()) }
    var password by remember(r.id) { mutableStateOf("") }
    var signIn by remember(r.id) { mutableStateOf(r.peer?.signIn == true || r.phone?.user?.isNotBlank() == true) }
    androidx.compose.runtime.LaunchedEffect(errors[r.id]) { if (errors[r.id]?.code == 401) signIn = true }
    val working = r.id in busy
    val choices = if (ctl.usesLetters) MountModel.letterChoices(taken, filetLetters(rows)) else emptyList()
    val pick = choices.firstOrNull { it.letter == picked } ?: MountModel.firstChoice(choices, r.phone?.letter)
    val blocker = MountModel.mountBlocker(
        r.online, code, problem, !ctl.usesLetters || pick != null, working,
        signInMissing = signIn && (user.isBlank() || password.isEmpty()),
    )

    SheetFrame {
        Txt("Mount ${r.label}", 16, bold = true)
        Txt(listOfNotNull(MountModel.addressLine(r).takeIf { it.isNotEmpty() }, r.peer?.scope?.ifBlank { null }).joinToString(" · "), 12.5, Ink.muted)
        SheetLabel(if (ctl.usesLetters) "Name in Explorer" else "Name")
        Field(label, { label = it }, r.peer?.name ?: "name", Modifier.fillMaxWidth())
        if (ctl.usesLetters) {
            SheetLabel("Drive letter")
            LetterChips(choices, pick) { picked = it }
            LetterNote(pick)
        }
        SheetLabel("Access code")
        Field(code, { code = AccessCode.typing(it) }, "shown on the device's sharing screen", Modifier.fillMaxWidth())
        if (signIn) {
            SheetLabel("User")
            Field(user, { user = it.trim() }, "user name", Modifier.fillMaxWidth())
            SheetLabel("Password")
            Field(password, { password = it }, "password", Modifier.fillMaxWidth(), secret = true)
        }
        errors[r.id]?.let { Txt(it.message, 12.5, Ink.warn) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(blocker ?: "The code is on the device's sharing screen. It is never broadcast.", 12.5, Ink.muted, modifier = Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { close() }
            Btn(if (working) "Mounting..." else "Mount", enabled = blocker == null, primary = true) {
                ctl.mount(r, label, code, pick, user = if (signIn) user else "", password = if (signIn) password else "") { err ->
                    if (err == null) close()
                }
            }
        }
    }
}

/** A saved share, changed in one sheet: its name, address, port, access code and sign-in. */
@Composable
private fun DeviceEditSheet(r: MountModel.PhoneRow, ctl: MountController, close: () -> Unit) {
    val phone = r.phone ?: run { close(); return }
    val busy by ctl.busy.collectAsState()
    val errors by ctl.errors.collectAsState()
    var label by remember(r.id) { mutableStateOf(r.label) }
    var host by remember(r.id) { mutableStateOf(phone.host) }
    var port by remember(r.id) { mutableStateOf(phone.port.toString()) }
    var code by remember(r.id) { mutableStateOf(phone.code) }
    var signIn by remember(r.id) { mutableStateOf(phone.user.isNotBlank() || r.peer?.signIn == true) }
    var user by remember(r.id) { mutableStateOf(phone.user) }
    var password by remember(r.id) { mutableStateOf("") }
    val working = r.id in busy
    val portNo = port.toIntOrNull() ?: 0
    val moves = MountModel.moves(phone, host, portNo, code, if (signIn) user else "", if (signIn) password else "")
    val blocker = MountModel.editBlocker(label, host, port, code, signIn, user, password, moves)
    SheetFrame {
        Txt("Edit ${r.label}", 16, bold = true)
        SheetLabel("Name")
        Field(label, { label = it }, phone.name, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SheetLabel("Address")
                Field(host, { host = it.trim() }, "192.168.1.20", Modifier.fillMaxWidth())
            }
            Column(Modifier.width(110.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SheetLabel("Port")
                Field(port, { v -> port = v.filter { it.isDigit() }.take(5) }, "8321", Modifier.fillMaxWidth())
            }
        }
        SheetLabel("Access code")
        Field(code, { code = AccessCode.typing(it) }, "shown on the device's sharing screen", Modifier.fillMaxWidth())
        Toggle(signIn, "Sign in with a user and password") { signIn = it }
        if (signIn) {
            SheetLabel("User")
            Field(user, { user = it.trim() }, "user name", Modifier.fillMaxWidth())
            SheetLabel("Password")
            Field(password, { password = it }, "password", Modifier.fillMaxWidth(), secret = true)
        }
        errors[r.id]?.let { Txt(it.message, 12.5, Ink.warn) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(blocker ?: "", 12.5, Ink.muted, modifier = Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { close() }
            Btn(if (working) "Saving..." else "Save", enabled = blocker == null && !working, primary = true) {
                ctl.edit(r, label, host, portNo, code, if (signIn) user else "", if (signIn) password else "") { err ->
                    if (err == null) close()
                }
            }
        }
    }
}

/** Settings: how the tool starts, this PC's connection, and its version. */
@Composable
private fun SettingsSheet(host: HostService, updater: Updater, mounts: MountController, uninstall: (Boolean) -> String?, done: () -> Unit) {
    val running by host.running.collectAsState()
    val port by host.port.collectAsState()
    var editingPort by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    SheetFrame {
        Txt("Settings", 16, bold = true)
        SheetLabel("STARTING")
        val why = remember { Autostart.unavailable() }
        StartToggle(host, why)
        why?.let { Txt("Start with this computer: $it", 12, Ink.muted) }
        SheetLabel("CONNECTION")
        ConnectionPanel(
            host = host,
            running = running,
            port = port,
            editingPort = editingPort,
            draft = draft,
            onDraft = { draft = it },
            onEditPort = { on -> editingPort = on; if (on) draft = host.preferredPort.toString(); note = null },
            onNote = { note = it },
        )
        note?.let { Txt(it, 13, Ink.warn) }
        if (mounts.choosesDrives) {
            SheetLabel("DRIVES")
            DriverRow(mounts)
        }
        SheetLabel("ABOUT")
        VersionChip(updater)
        Txt(
            "Drives made with WinFsp ↗", 12.5, Ink.accent,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { browse("https://github.com/winfsp/winfsp") }.padding(vertical = 2.dp),
        )
        if (updater.canUninstall) UninstallRow(uninstall)
        Row {
            Spacer(Modifier.weight(1f))
            Btn("Done", primary = true) { done() }
        }
    }
}

/** Moving a mounted drive to another letter: the same chips, without the letter it is on. */
@Composable
private fun LetterSheet(r: MountModel.PhoneRow, rows: List<MountModel.PhoneRow>, ctl: MountController, close: () -> Unit) {
    val taken by ctl.taken.collectAsState()
    val busy by ctl.busy.collectAsState()
    val errors by ctl.errors.collectAsState()
    val views by ctl.mounts.collectAsState()
    var picked by remember(r.id) { mutableStateOf<Char?>(null) }
    val working = r.id in busy
    val own = DriveLetters.letterOf(r.drive?.where)
    // Moved now only when it answers; otherwise the letter is kept for when it does.
    val now = r.drive != null && views.firstOrNull { it.attached == r.drive }?.answering != false
    val choices = MountModel.letterChoices(taken, filetLetters(rows), own = own)
        .filter { now || it.replaces == null }
    val pick = choices.firstOrNull { it.letter == picked } ?: MountModel.firstChoice(choices, r.phone?.moveTo ?: r.phone?.letter.takeIf { r.drive == null })

    SheetFrame {
        Txt(if (r.drive != null) "Move ${r.label}" else "Drive letter for ${r.label}", 16, bold = true)
        Txt(own?.let { "On $it: now." } ?: "", 12.5, Ink.muted)
        SheetLabel("New drive letter")
        LetterChips(choices, pick) { picked = it }
        LetterNote(pick)
        errors[r.id]?.let { Txt(it.message, 12.5, Ink.warn) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { close() }
            if (now) {
                Btn(if (working) "Moving..." else "Move", enabled = pick != null && !working, primary = true) {
                    ctl.changeLetter(r, pick!!) { err -> if (err == null) close() }
                }
            } else {
                Btn(pick?.let { "Use ${it.letter}:" } ?: "Use", enabled = pick != null && !working, primary = true) {
                    ctl.letterLater(r, pick!!.letter)
                    close()
                }
            }
        }
    }
}

@Composable
private fun SheetFrame(content: @Composable () -> Unit) {
    Column(
        Modifier.width(460.dp).background(Ink.panel, RoundedCornerShape(14.dp)).border(1.dp, Ink.edge, RoundedCornerShape(14.dp))
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun SheetLabel(s: String) = Txt(s, 12, Ink.muted, modifier = Modifier.padding(top = 2.dp))

/** Which drives phones get here: the tool's own (WinFsp) or Windows' network drives, and the way to the first. */
@Composable
private fun DriverRow(mounts: MountController) {
    val busy by mounts.busy.collectAsState()
    val adding = "driver" in busy
    // Read again once an install ends; the driver is looked up in Windows' registry.
    val own = remember(adding) { mounts.ownDrives }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt("Phone drives", 13, modifier = Modifier.weight(1f))
        Txt(if (own) "Filet's own · WinFsp" else "Windows' own · 4 GB file limit", 12.5, Ink.muted)
        if (!own && mounts.canAddDriver) Btn(if (adding) "Adding..." else "Add the driver", enabled = !adding) { mounts.installDriver() }
    }
}

/** Uninstall, behind one question: its drives close, sharing stops, and the settings go only when ticked. */
@Composable
private fun UninstallRow(uninstall: (Boolean) -> String?) {
    var asking by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(false) }
    var why by remember { mutableStateOf<String?>(null) }
    if (!asking) {
        Row {
            Btn("Uninstall...", kind = BtnKind.WARN) { asking = true }
        }
        return
    }
    Panel(border = Ink.warnEdge) {
        Txt("Uninstall Filet Desktop Network Tool? Its drives close and sharing stops.", 13)
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { data = !data }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt(if (data) "☑" else "☐", 14, if (data) Ink.warn else Ink.muted)
            Txt("Remove its settings and saved phones too", 12.5, Ink.soft)
        }
        why?.let { Txt(it, 12.5, Ink.warn) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { asking = false; why = null }
            Btn("Uninstall", kind = BtnKind.WARN) { why = uninstall(data) }
        }
    }
}

/** Every letter a mount may take as a chip, Filet's own drawn amber as "replace X: (name)". */
@Composable
private fun LetterChips(choices: List<MountModel.LetterChoice>, pick: MountModel.LetterChoice?, onPick: (Char) -> Unit) {
    if (choices.isEmpty()) {
        Txt("No letter free.", 12.5, Ink.warn)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (c in choices) {
            val sel = c == pick
            val replace = c.replaces != null
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .background(
                        when { sel && replace -> Ink.warnEdge; sel -> Ink.primary; else -> Ink.btn }, shape,
                    )
                    .border(1.dp, when { replace -> Ink.warnEdge; sel -> Ink.accent; else -> Ink.edge }, shape)
                    .clickable { onPick(c.letter) }
                    .padding(horizontal = if (replace) 8.dp else 0.dp, vertical = 6.dp)
                    .then(if (replace) Modifier else Modifier.width(38.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Txt(c.text, 13, if (sel) Color.White else if (replace) Ink.warn else Ink.soft, mono = true)
            }
        }
    }
}

@Composable
private fun LetterNote(pick: MountModel.LetterChoice?) {
    Txt(
        if (pick?.replaces != null) "${pick.letter}: is ${pick.replaces}. It is unmounted first."
        else "Free letters from Z: down. Letters held by other drives are not offered.",
        12.5, if (pick?.replaces != null) Ink.warn else Ink.muted,
    )
}

/** Filet's own drive letters, with the name each row shows, for the replace chips. */
private fun filetLetters(rows: List<MountModel.PhoneRow>): Map<Char, String> =
    rows.mapNotNull { r -> r.drive?.let { d -> DriveLetters.letterOf(d.where)?.let { it to r.label } } }.toMap()

// ── outside the window ──────────────────────────────────────────────────────────────────────

/** Off the event thread: opening a drive whose server just went quiet blocks until it times out. */
private fun openFolder(where: String) {
    Thread {
        runCatching { java.awt.Desktop.getDesktop().open(File(if (where.endsWith(":")) "$where\\" else where)) }
    }.apply { isDaemon = true }.start()
}
