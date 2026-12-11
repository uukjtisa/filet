package dev.niccc2007.filet.remotes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.EmptyNote
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SectionLabel
import dev.niccc2007.filet.settings.SmallButton
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.Pill
import dev.niccc2007.filet.ui.tabs.PillTone
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.provider.RootProvider
import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import dev.niccc2007.filet.webdav.DavHost
import dev.niccc2007.filet.ui.downCue

/**
 * Network shares and root, in one place.
 *
 * They belong together because they are the same idea: a volume this device can reach but
 * does not own. Once added, each one is an ordinary pane - the same rows, the same drag and
 * drop, the same search - because they are all just providers behind the VFS.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemotesScreen(vm: BrowserViewModel) {
    val colors = Filet.colors
    val revision by vm.remotesRevision.collectAsState()
    // MOST RECENTLY USED first, then the never-opened ones by name.
    //
    // Alphabetical put the share somebody uses every day wherever its name happened to fall.
    // On a list of six, the one wanted is almost always the one used last. The tail is sorted
    // by name rather than left in storage order, so a fresh install is not in the arbitrary
    // order entries were created in.
    val saved = remember(revision) {
        vm.connections.all().sortedWith(
            compareByDescending<NetConnection> { it.lastUsedAt }
                .thenBy { it.label.ifEmpty { it.host }.lowercase() },
        )
    }
    // Narrowed by the pane's search box, by name or address - saved and found alike.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    val list = remember(saved, query) {
        saved.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.label, it.host, it.share, it.protocol.scheme) }
    }
    val testing by vm.remoteTesting.collectAsState()
    // What each test found, kept on its row as the tag and the sentence under it.
    val tests by vm.remoteTests.collectAsState()
    var editing by remember { mutableStateOf<NetConnection?>(null) }
    // The held row, by id, so the menu's index switch shows the saved value after it changes.
    var menuFor by remember { mutableStateOf<String?>(null) }
    var forgetting by remember { mutableStateOf<List<NetConnection>>(emptyList()) }
    // Picked shares, by id. Pruned against the list, so a forgotten share cannot stay picked.
    var pickedIds by remember { mutableStateOf(emptySet<String>()) }
    val picked = remember(saved, pickedIds) { saved.filter { it.id in pickedIds } }
    fun toggle(c: NetConnection) {
        pickedIds = if (c.id in pickedIds) pickedIds - c.id else pickedIds + c.id
    }
    dev.niccc2007.filet.browser.InnerBack(vm, enabled = picked.isNotEmpty()) { pickedIds = emptySet() }

    // The network is this screen's subject, so it is where the permission for it is asked - and,
    // on Android 17, nothing below listens until it is given. Without it, every listener raised
    // the system's device picker over the app (issue #38). A share started before the grant was
    // recorded but not announced; the grant announces it.
    val net = dev.niccc2007.filet.nearby.rememberLocalNetwork(onGranted = { vm.davBeacon.readvertiseAll() })

    // This screen's interest in scanning, balanced and refcounted with any other caller's. The app
    // no longer scans on its own while in the foreground - that was a listener started on every
    // launch, which is what put the picker up the moment Filet opened - so a saved remote learns
    // the address its device moved to when this screen is open.
    val beacon = vm.davBeacon
    val found by beacon.state.collectAsState()
    DisposableEffect(net.allowed) {
        if (!net.allowed) return@DisposableEffect onDispose {}
        beacon.startScan()
        // And ask again, now. `startScan` is refcounted, so when the app-wide scan is already
        // running this call returns without sending anything - leaving the screen showing
        // whatever a listener happened to have heard, which may have been minutes ago. mDNS
        // does not re-announce on request, so the only way to get a fresh round is a new
        // listener. This is the "it takes a while to appear" complaint: the hosts were not slow
        // to arrive, nothing had asked for them since the app came to the foreground.
        beacon.restartScan(forget = false)
        onDispose { beacon.stopScan() }
    }

    // And the other half of discovery: servers that are not Filet, which is what somebody is
    // usually trying to reach. mDNS runs while the screen is open because it costs one packet;
    // the subnet sweep is a BUTTON, because it is 254 connects and doing that unasked every
    // time the screen opens wakes the radio for nothing most of the time. See `ServerScan`.
    val scan = vm.serverScan
    val servers by scan.state.collectAsState()
    DisposableEffect(net.allowed) {
        if (!net.allowed) return@DisposableEffect onDispose {}
        scan.hold()
        onDispose { scan.release() }
    }

    // Remotes a discovered Filet host could be. WebDAV only: a beacon is a Filet share, and
    // offering to link one to an SFTP entry would be offering something that cannot work.
    val linkable = remember(revision) { list.filter { it.protocol == NetProtocol.WEBDAV } }
    var linking by remember { mutableStateOf<DavHost?>(null) }

    // Confirmed, because it takes a password with it and there is no undo. Everything else in
    // that menu is reversible by doing it again.
    if (forgetting.isNotEmpty()) {
        val gone = forgetting
        val first = gone.first()
        Dlg(onDismiss = { forgetting = emptyList() }) {
            DlgHeader(
                icon = iconFor(first.protocol),
                title = if (gone.size == 1) {
                    "Forget " + first.label.ifEmpty { first.host } + "?"
                } else {
                    "Forget " + gone.size + " shares?"
                },
                sub = if (gone.size == 1) "The saved password goes with it" else "Their saved passwords go with them",
                onClose = { forgetting = emptyList() },
            )
            DlgBody {
                DlgCaption(
                    "Nothing on the other device is touched. Only what Filet remembers about " +
                        "how to reach it, and anything it had indexed there.",
                )
            }
            DlgFooter {
                DlgBtn(if (gone.size == 1) "Keep it" else "Keep them", BtnKind.PLAIN) { forgetting = emptyList() }
                DlgBtn("Forget", BtnKind.DANGER) {
                    gone.forEach { vm.forgetConnection(it) }
                    pickedIds = pickedIds - gone.map { it.id }.toSet()
                    forgetting = emptyList()
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    val cued = dev.niccc2007.filet.browser.rememberKeptListState("remotes")
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        item { TabHeader("Network and root") }

        // ── everything on this network, in ONE list ─────────────────────────────────
        //
        // This was two sections - "Phones on this network" from the beacon and "Servers on this
        // network" from the scan - and they could each hold the same device. A Filet phone also
        // answering the sweep on 5005 appeared twice, once named and once as a bare address,
        // which asks the reader to work out whether two rows are one machine. Worse, with the
        // beacon list empty the second section's caption said nothing had announced itself while
        // a phone on the same network was announcing.
        //
        // `ServerScan.combine` folds the beacon's resolved hosts through the same merge rule, so
        // one device is one row whichever way it was found.
        item {
            SectionRow(
                "Found on this network",
                note = if (servers.sweeping) {
                    "looking… ${(servers.progress * 100).toInt()}%"
                } else {
                    null
                },
            )
        }
        val onNetwork = ServerScan.combine(servers.found, found.hosts).filter {
            dev.niccc2007.filet.ui.TextMatch.matches(query, it.name, it.host, it.protocol.scheme + "://" + it.host + ":" + it.port)
        }
        items(onNetwork.size) { i ->
            val s = onNetwork[i]
            // A Filet host carries the id of the install that announced it; nothing else does.
            // That is what decides whether this row can be linked to an existing entry, and
            // which of the two "already saved" questions to ask.
            // By the row's own key: one phone can announce several shares on one port, and the
            // first of them by address and port was every row's host.
            val host = remember(found.hosts, s.key) {
                found.hosts.firstOrNull { ServerScan.fromHost(it).key == s.key }
            }
            val already = remember(revision, s.key, host) {
                if (host != null) {
                    vm.savedRemoteFor(host)
                } else {
                    list.firstOrNull { it.host == s.host && it.protocol == s.protocol }
                }
            }
            RemoteLine(
                title = s.name,
                sub = buildString {
                    append(s.protocol.scheme).append("://").append(s.host).append(':').append(s.port)
                    s.path?.let { if (it.isNotEmpty()) append('/').append(it) }
                    host?.scope?.takeIf { it.isNotEmpty() }?.let { append("  ·  ").append(it) }
                    if (s.byName) append("  ·  announced itself")
                },
                icon = if (host != null) FiletIcons.Wifi else iconFor(s.protocol),
                // The row does what its first button does, so the whole row is a target.
                onClick = { if (already != null) vm.openConnection(already) else editing = vm.connectionFromFound(s) },
                trailing = {
                    if (already != null) {
                        Pill("saved", PillTone.Good)
                        SmallBtn("Open") { vm.openConnection(already) }
                    } else {
                        Pill(s.protocol.name, PillTone.Plain)
                        // The form opens with protocol, host, port and - for a Filet host - the
                        // announced base path already filled in, so the only thing left is the
                        // sign-in. For a Filet share that is the access code, which is
                        // deliberately never broadcast.
                        SmallBtn("Add") { editing = vm.connectionFromFound(s) }
                        // For the one case learning cannot reach on its own: an entry with no
                        // device id whose address has already changed has nothing left to match
                        // on. Only offered for a Filet host, and only when there is something
                        // to link to.
                        if (host != null && linkable.isNotEmpty()) {
                            SmallBtn("Link") { linking = host }
                        }
                    }
                },
            )
        }
        item {
            Column(
                Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 2.dp, bottom = 6.dp),
            ) {
                if (!net.allowed) {
                    // Instead of the sweep, not beside it: without the permission every connect
                    // it makes times out, and a button that cannot find anything is a lie.
                    DlgCaption(
                        if (net.refused) {
                            "Filet may not look around this network. If Android no longer asks, " +
                                "allow Nearby devices in this app's settings."
                        } else {
                            "Android asks before an app looks around this network. Until Filet " +
                                "may, nothing here can be found or reached."
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (net.settingsOnly) {
                            SmallButton("Open settings") { vm.onIntent?.invoke(net.settings) }
                        } else {
                            SmallButton("Allow") { net.ask() }
                        }
                    }
                } else if (onNetwork.isEmpty() && !servers.sweeping) {
                    DlgCaption(
                        "Nothing has announced itself. A Windows PC does not - it uses a " +
                            "different protocol for that - so look for it by sweeping the " +
                            "network below.",
                    )
                    Spacer(Modifier.height(6.dp))
                }
                if (net.allowed) {
                    servers.note?.let {
                        DlgCaption(it)
                        Spacer(Modifier.height(6.dp))
                    }
                    if (servers.sweeping) {
                        SmallButton("Stop looking") { scan.stopSweep() }
                    } else {
                        SmallButton("Look for servers") { scan.sweep() }
                    }
                }
            }
        }

        // Named for what it holds, not for the subject it is about. It read "Network", directly
        // under "Servers on this network" - two headings a reader has to disambiguate by
        // guessing, when one is a list of things found and the other a list of things kept.
        item { SectionRow("Saved shares") }
        if (list.isEmpty() && saved.isNotEmpty()) item { dev.niccc2007.filet.ui.NoMatch(query) }
        if (saved.isEmpty()) {
            item {
                EmptyTab(
                    FiletIcons.Device,
                    "No shares yet",
                )
            }
        }
        items(list.size, key = { list[it].id }) { i ->
            val c = list[i]
            val selecting = picked.isNotEmpty()
            val now = remember(c.lastUsedAt) { System.currentTimeMillis() }
            val verdict = tests[c.id]
            val busy = c.id in testing
            Column {
            RemoteLine(
                title = c.label.ifEmpty { c.host },
                sub = RemoteMeta.sub(c, now),
                icon = iconFor(c.protocol),
                busy = busy,
                selected = c.id in pickedIds,
                held = menuFor == c.id,
                // While a selection is live a tap picks, as it does in a file list.
                onClick = { if (selecting) toggle(c) else vm.openConnection(c) },
                onLongClick = { menuFor = c.id },
                onIconClick = { toggle(c) },
                trailing = {
                    val tag = RemoteMeta.tag(c, verdict, busy)
                    Pill(
                        tag.label,
                        when (tag.tone) {
                            RemoteMeta.Tone.RUNNING -> PillTone.Running
                            RemoteMeta.Tone.GOOD -> PillTone.Good
                            RemoteMeta.Tone.BAD -> PillTone.Bad
                            RemoteMeta.Tone.PLAIN -> PillTone.Plain
                        },
                    )
                    SmallBtn("Test") { vm.testConnection(c) }
                },
            ) {
                if (menuFor == c.id) {
                    RemoteMenu(
                        c = c,
                        onDismiss = { menuFor = null },
                        onOpen = { menuFor = null; vm.openConnection(c) },
                        onTest = { menuFor = null; vm.testConnection(c) },
                        onEdit = { menuFor = null; editing = c },
                        onDuplicate = { menuFor = null; editing = vm.duplicateConnection(c) },
                        onSelect = { menuFor = null; pickedIds = pickedIds + c.id },
                        // Stays open, so the switch is seen to move.
                        onIndex = { vm.saveConnection(c.copy(indexed = !c.indexed)) },
                        onForget = { menuFor = null; forgetting = listOf(c) },
                    )
                }
            }
            // The sentence, under the row, and only when there is one: a verdict's value is naming
            // what to change, and that does not fit in a tag. Two lines at most, shrinking and
            // then fading, so a long one never pushes the list about.
            if (verdict != null && verdict.detail.isNotEmpty()) {
                dev.niccc2007.filet.browser.ListNameText(
                    text = androidx.compose.ui.text.AnnotatedString(verdict.detail),
                    color = colors.fg3,
                    startSp = 10.5f,
                    lines = 2,
                    floorSp = 9f,
                    modifier = Modifier.padding(start = 50.dp, end = 15.dp, bottom = 7.dp),
                )
                if (dev.niccc2007.filet.remotes.RemoteProbe.aboutReaching(verdict)) {
                    Box(Modifier.padding(start = 46.dp, bottom = 6.dp)) {
                        dev.niccc2007.filet.ui.tabs.GoText("Check the network") { vm.openNetworkCheck() }
                    }
                }
            }
            }
        }
        item {
            // ONE button.
            //
            // There used to be four, one per protocol, on the reasoning that the form differs by
            // protocol. It does - but a row of +SMB +SFTP +FTP +WEBDAV asks the reader to already
            // know which of four protocols their own PC speaks, which is the question they came
            // here unable to answer. The dialogue asks what the thing IS and picks the protocol
            // itself; see RemoteKinds.
            Column(
                Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 2.dp, bottom = 4.dp),
            ) {
                TabButton("Add a place", FiletIcons.Link, primary = true) {
                    editing = RemoteKinds.blank(RemoteKind.WINDOWS_PC, vm.connections.newId())
                }
            }
        }

        // Filet as the thing being connected TO, rather than the thing connecting.
        // Not "on your PC": the same share is reached by another Filet, a PC, a Mac or a browser.
        item { SectionRow("Host a network drive", note = "WebDAV") }
        item { HostingCard(vm) }

        item { SectionRow("Root") }
        item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface).padding(13.dp),
            ) {
                val granted = remember(revision) { RootProvider.isGranted() }
                Text(
                    if (granted) "Root access granted" else "Root access",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "The whole filesystem, through a superuser shell. Only asked for on this button.",
                    fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.7.sp,
                )
                Spacer(Modifier.height(11.dp))
                TabButton(
                    if (granted) "Open /" else "Request root",
                    if (granted) FiletIcons.Folder else FiletIcons.Key,
                ) { vm.enableRoot() }
            }
        }
        item { Spacer(Modifier.height(if (picked.isEmpty()) 24.dp else PILL_ROOM)) }
    }
    if (picked.isNotEmpty()) {
        val one = picked.singleOrNull()
        RemotesPill(
            count = picked.size,
            total = list.size,
            onClear = { pickedIds = emptySet() },
            onAll = { pickedIds = pickedIds + list.map { it.id } },
            onOpen = { one?.let { pickedIds = emptySet(); vm.openConnection(it) } },
            onTest = { picked.forEach { vm.testConnection(it) } },
            onEdit = { one?.let { pickedIds = emptySet(); editing = it } },
            onDuplicate = { one?.let { pickedIds = emptySet(); editing = vm.duplicateConnection(it) } },
            onForget = { forgetting = picked },
            onBlocked = vm::toast,
            modifier = Modifier.align(Alignment.BottomCenter).padding(dev.niccc2007.filet.browser.PILL_GAP),
        )
    }
    }

    editing?.let { c ->
        ConnectionDialog(
            vm = vm,
            initial = c,
            // A connection the user has never saved starts on the "what are you connecting to"
            // chooser; an existing one goes straight to its fields.
            isNew = vm.connections.all().none { s -> s.id == c.id },
            onDismiss = { editing = null },
            onDelete = { vm.deleteConnection(c.id); editing = null },
            onSave = { vm.saveConnection(it); editing = null },
        )
    }

    linking?.let { h -> LinkHostDialog(vm, h, linkable) { linking = null } }
}

/**
 * Attach a discovered host to a remote that was saved by hand.
 *
 * The gap this closes, stated plainly because it is the one thing automatic learning cannot do:
 * an entry recognises a device by the id it advertises, and an entry typed in by hand has no id
 * until a host is seen at an address it already holds. If the address changed first - a new
 * network, a hotspot - there is nothing left to match on and the entry is stranded, while the
 * same device sits at the top of this screen looking like a stranger.
 *
 * One tap ends it for good. The entry takes the id and the address together, so the next change
 * of network is learned without being asked.
 */
@Composable
private fun LinkHostDialog(
    vm: BrowserViewModel,
    host: DavHost,
    choices: List<NetConnection>,
    onDismiss: () -> Unit,
) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Link,
            "Which remote is this?",
            sub = "${host.name} at ${host.host}:${host.port}",
            onClose = onDismiss,
        )
        DlgBody {
            DlgCaption(
                "The remote you pick learns this address and remembers which device it is, so " +
                    "it keeps up on its own the next time the network changes.",
            )
            Spacer(Modifier.height(6.dp))
            choices.forEach { c ->
                DlgPick(
                    icon = iconFor(c.protocol),
                    label = c.label.ifEmpty { c.host },
                    detail = (listOf(c.host) + c.altHosts).joinToString(", "),
                    tag = if (c.deviceId.isEmpty()) "no device yet" else null,
                    onClick = { vm.linkRemote(c.id, host); onDismiss() },
                )
            }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", BtnKind.PLAIN, fill = false, onClick = onDismiss)
        }
    }
}

internal fun iconFor(p: NetProtocol) = when (p) {
    NetProtocol.SMB -> FiletIcons.Device
    NetProtocol.SFTP -> FiletIcons.Terminal
    NetProtocol.FTP -> FiletIcons.Link
    NetProtocol.WEBDAV -> FiletIcons.Wifi
}

@Composable
private fun Field(
    label: String,
    value: String,
    password: Boolean = false,
    multiline: Boolean = false,
    hint: String? = null,
    onChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            label = { Text(label, fontSize = 11.sp) },
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        )
        // A hint under the field it belongs to, not a paragraph at the top of the form. It
        // says what to type, which is the only thing worth saying next to an input.
        if (hint != null) {
            Text(
                hint,
                fontSize = 10.sp,
                color = Filet.colors.fg3,
                lineHeight = 13.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }
    }
}

/**
 * "yesterday", "3h ago", or nothing at all.
 *
 * Nothing, and not "never opened": a remote that has not been used yet is the ordinary state
 * of one just added, and labelling it is a reproach rather than information. Pure, so the
 * wording can be tested without a screen.
 */
fun agoWords(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0L) return ""
    val minutes = (now - at) / 60_000L
    return when {
        minutes < 0L -> ""
        minutes < 2L -> "just now"
        minutes < 60L -> "${minutes}m ago"
        minutes < 60L * 24 -> "${minutes / 60}h ago"
        minutes < 60L * 48 -> "yesterday"
        minutes < 60L * 24 * 30 -> "${minutes / (60 * 24)}d ago"
        else -> "a while ago"
    }
}

/** Under the last row while the pill is up: its height and the gaps round it. */
private val PILL_ROOM = 88.dp
