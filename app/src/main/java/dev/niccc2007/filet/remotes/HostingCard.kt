package dev.niccc2007.filet.remotes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.link.DriveLink
import dev.niccc2007.filet.qr.QrLargeStep
import dev.niccc2007.filet.qr.QrShown
import dev.niccc2007.filet.qr.TappableQr
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.map
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.tabs.ChipRow
import dev.niccc2007.filet.ui.tabs.MicroLabel
import dev.niccc2007.filet.ui.tabs.NoteStack
import dev.niccc2007.filet.ui.tabs.NLead
import dev.niccc2007.filet.ui.tabs.NRow
import dev.niccc2007.filet.ui.tabs.DotState
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.dialogs.DlgKv
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.CopiedCheck
import dev.niccc2007.filet.ui.dialogs.DlgCopyBox
import dev.niccc2007.filet.ui.dialogs.DlgCopyBtn
import dev.niccc2007.filet.ui.dialogs.DlgFact
import dev.niccc2007.filet.ui.dialogs.rememberCopied
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgNote
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.dialogs.DlgWhy
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.webdav.DavScope
import dev.niccc2007.filet.webdav.DavShare
import dev.niccc2007.filet.webdav.DavShareState
import dev.niccc2007.filet.webdav.DavShares
import dev.niccc2007.filet.webdav.DavState
import dev.niccc2007.filet.webdav.WebDavServer

/**
 * Host a network drive: this phone's folders, offered to anything on the same network.
 *
 * The other half of the Remotes tab. Everything above it on that screen connects Filet TO
 * something; this one makes Filet the thing being connected to, which is why it is here and
 * not on Nearby - Nearby hands a browser a page, this hands Explorer a drive letter.
 *
 * ## Why this is a list
 *
 * There used to be one share, so the card was one set of controls. One share meant one root and
 * one permission for every machine that mounted the phone - share a folder read-write with a
 * desktop and you had shared it read-write with everything else too. Several shares ride one
 * socket, distinguished by the code that was always the first thing in the path, so each row is
 * its own root, its own code, its own permission and its own clock.
 */
@Composable
fun HostingCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    val dav by vm.davState.collectAsState()
    var editing by remember { mutableStateOf<DavShare?>(null) }
    var editingPort by remember { mutableStateOf<String?>(null) }
    val returning by vm.shareDraft.collectAsState()
    LaunchedEffect(returning) {
        returning?.let {
            editing = it
            vm.shareDraftTaken()
        }
    }

    // Walked once per state change rather than on every recomposition: enumerating interfaces
    // is a syscall per interface and this card redraws on every request that arrives.
    // Keyed on the network as well: this is the address somebody types into Explorer, and the
    // whole point of watching for a move is that it changes underneath a card nothing else
    // invalidates.
    val moves by vm.state.map { it.networkMoves }.collectAsState(0L)
    val addresses = remember(dav.running, dav.port, moves) {
        if (dav.running) vm.hostAddresses() else emptyList()
    }
    val reachable = addresses.filter { it.kind.reachable }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface),
    ) {
        HostHeader(dav)
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))

        Column(Modifier.padding(11.dp)) {
            for (s in dav.shares) {
                ShareRow(
                    state = s,
                    port = dav.port,
                    clashing = s.id in dav.clashes,
                    reachable = reachable.map { it.ip },
                    onStart = { vm.startHosting(s.id) },
                    onStop = { vm.stopHosting(s.id) },
                    onEdit = { editing = s.share },
                    onWritable = { vm.setShareWritable(s.id, it) },
                    onCopy = { vm.copyText(it, "Address copied") },
                    onCopyLink = { vm.copyText(it, "Link copied") },
                    onSaveQr = vm::saveQrPicture,
                )
                Spacer(Modifier.height(8.dp))
            }

            if (dav.running && reachable.isEmpty()) {
                DlgWarn("No network address right now. Join a Wi-Fi network or turn on a hotspot.")
                Spacer(Modifier.height(8.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallBtn("Add a share") { editing = vm.newShare() }
                Spacer(Modifier.width(8.dp))
                SmallBtn("Port ${if (dav.preferredPort > 0) dav.preferredPort else WebDavServer.DEFAULT_PORT}") {
                    editingPort = (if (dav.preferredPort > 0) dav.preferredPort else WebDavServer.DEFAULT_PORT).toString()
                }
                Spacer(Modifier.weight(1f))
                if (dav.running) SmallBtn("Stop all") { vm.stopAllHosting() }
            }
        }
    }

    // Who has it mounted, across every share, with a way to cut it off.
    for (c in dav.clients) {
        NRow(
            title = c.address,
            sub = "${c.agent.take(40)} · ${c.reads} read${if (c.reads == 1) "" else "s"}" +
                if (c.writes > 0) " · ${c.writes} written" else "",
            lead = NLead.Dot(DotState.Ok),
            titleMono = true,
            trailing = { SmallBtn("Revoke") { vm.kickHostClient(c.address) } },
        )
    }

    if (dav.running) {
        // Each of these is the only explanation for something that otherwise looks exactly
        // like a broken file or a broken app, so none of them can be deleted. Three of them
        // stacked as boxes turned the card into a page of caveats and pushed the controls off
        // the screen, so they are behind one line instead - shut until somebody wants them.
        Column(Modifier.padding(horizontal = 13.dp)) {
            NoteStack(
                "If Windows misbehaves",
                listOf(
                    "Windows stops WebDAV downloads at 50 MB until its registry limit is " +
                        "raised. A large file fails at exactly that size, which looks like a " +
                        "broken file and is not one. Copy it with a browser link instead, or " +
                        "raise FileSizeLimitInBytes.",
                    "Windows needs its WebClient service running. It is on by default; if the " +
                        "address will not open at all, check that first.",
                    "A mapped drive shows the PC's own free space, not the phone's. Windows " +
                        "asks for the figure, Filet sends it, and Explorer draws the C: drive's " +
                        "instead. Measured on both sides; there is nothing here to fix.",
                ),
            )
        }
    }

    editing?.let { share ->
        ShareDialog(
            share = share,
            existing = dav.shares.map { it.share },
            running = dav.shares.firstOrNull { it.id == share.id }?.running == true,
            onPickFolder = { draft, replacing -> vm.pickShareFolder(draft, replacing); editing = null },
            onDelete = { vm.deleteShare(share.id); editing = null },
            onSave = { vm.saveShare(it); editing = null },
            onDismiss = { editing = null },
        )
    }

    editingPort?.let { current ->
        PortDialog(
            value = current,
            onValue = { editingPort = it },
            onSave = {
                current.toIntOrNull()?.let { vm.setHostPort(it) }
                editingPort = null
            },
            onDismiss = { editingPort = null },
        )
    }
}

@Composable
private fun HostHeader(dav: DavState) {
    val colors = Filet.colors
    val up = dav.liveShares.size
    Row(
        Modifier.fillMaxWidth().padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(9.dp).clip(CircleShape)
                .background(if (dav.running) colors.good else colors.fg3),
        )
        Column(Modifier.weight(1f)) {
            Text(
                if (dav.running) "Hosting" else "Not hosting",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    // The promise, on the line somebody reads before pressing Start. It used
                    // to live in the Windows instructions, which is the wrong place for the
                    // one fact that answers "is my phone being uploaded somewhere".
                    !dav.running -> "Your phone is the server - nothing leaves your network"
                    dav.liveShares.any { it.writable } ->
                        "$up of ${dav.shares.size} sharing · changes allowed"
                    dav.clients.isEmpty() ->
                        "$up of ${dav.shares.size} sharing · nothing mounted yet"
                    dav.clients.size == 1 -> "$up of ${dav.shares.size} sharing · 1 computer"
                    else -> "$up of ${dav.shares.size} sharing · ${dav.clients.size} computers"
                },
                fontSize = 10.5.sp,
                color = colors.fg3,
            )
        }
    }
}

/**
 * One share: what it is, whether it is up, and the address while it is.
 *
 * The addresses are on the row rather than in a section of their own because they belong to a
 * share and not to the phone - with several shares up there is no such thing as "the address".
 */
@Composable
private fun ShareRow(
    state: DavShareState,
    port: Int,
    clashing: Boolean,
    reachable: List<String>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onWritable: (Boolean) -> Unit,
    onCopy: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onSaveQr: (png: ByteArray, name: String) -> Unit,
) {
    val colors = Filet.colors
    val s = state.share
    val shape = RoundedCornerShape(11.dp)
    var showQr by remember(s.id) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (state.running) colors.accent.copy(alpha = 0.06f) else colors.sunken)
            .border(1.dp, if (state.running) colors.accent else MaterialTheme.colorScheme.outline, shape)
            .padding(11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (state.running) colors.good else colors.fg3),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(s.label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    buildList {
                        add(s.rootLabel)
                        add(if (state.writable) "read and write" else "read only")
                        add(if (s.neverIdles) "stays up" else "stops after ${s.idleMinutes}m")
                        if (s.autoStart && DavShares.canAutoStart(s)) add("opens with Filet")
                        if (s.signIn) add("sign-in")
                        if (!s.views) add("no ${dev.niccc2007.filet.webdav.DavViews.ROOT}")
                    }.joinToString(" · "),
                    fontSize = 9.5.sp,
                    color = colors.fg3,
                )
            }
            SmallBtn("Edit", onClick = onEdit)
            Spacer(Modifier.width(6.dp))
            if (state.running) SmallBtn("Stop", onClick = onStop) else SmallBtn("Start", onClick = onStart)
        }

        if (clashing) {
            Spacer(Modifier.height(8.dp))
            // Two shares on one code means the second is unreachable with no error anywhere, so
            // the card has to be the thing that says it.
            DlgWarn("Another share uses this same code. Give one of them a different code.", bad = true)
        }

        if (state.running && reachable.isNotEmpty()) {
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallBtn("Show QR") { showQr = true }
                Spacer(Modifier.width(6.dp))
                SmallBtn(if (state.writable) "Switch to read only" else "Allow changes") {
                    onWritable(!state.writable)
                }
            }

            // A command rather than a bare UNC path. The bare path told somebody what to type
            // but not where, and the place it works is Command Prompt, not the Explorer
            // address bar. `*` takes the next free letter; the drive only survives a restart
            // when the code is pinned, so `/persistent:yes` is offered only then.
            MicroLabel("Windows · paste into Command Prompt", Modifier.padding(top = 9.dp, bottom = 4.dp))
            for (ip in reachable) {
                UncRow(ip, WindowsMount.command(ip, port, state.code.orEmpty(), s.code != null, s.user.takeIf { s.signIn }), onCopy)
            }

            // One rule for every other device - Filet, a Mac, Linux, a browser: the address,
            // with the access code typed straight after it. The code is printed once, not once
            // per address, because it is the same code on every address.
            // Each part on its own row with its own Copy, the address apart from the port: they are
            // typed into separate boxes on the other end (Add a place has an Address and a Port).
            MicroLabel("Anywhere else", Modifier.padding(top = 9.dp, bottom = 2.dp))
            for (ip in reachable) {
                UncRow("Address", ip, onCopy)
            }
            UncRow("Port", port.toString(), onCopy)
            UncRow("Access code", state.code.orEmpty(), onCopy)
            if (s.signIn) UncRow("User", s.user.orEmpty(), onCopy)
        }
    }

    if (showQr && state.running && reachable.isNotEmpty()) {
        ShareQrDialog(state, port, reachable, onCopyLink, onSaveQr) { showQr = false }
    }
}

/**
 * One share as a Filet link, for another Filet to scan.
 *
 * Per share and never per phone: each share is its own root, code and permission, so a QR for
 * "the phone" would have to pick one of them. Behind a tap rather than on the card, because the
 * code in it is the password, the same as a Wi-Fi QR.
 */
@Composable
private fun ShareQrDialog(
    state: DavShareState,
    port: Int,
    hosts: List<String>,
    onCopyLink: (String) -> Unit,
    onSaveQr: (png: ByteArray, name: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val link = remember(state.code, port, hosts) {
        DriveLink(
            name = "${dev.niccc2007.filet.nearby.PairedPeers.selfName(context)} · ${state.share.label}",
            deviceId = dev.niccc2007.filet.webdav.DavBeacon.deviceId(context),
            hosts = hosts,
            port = port,
            share = "a/${state.code.orEmpty()}",
            tls = false,
        ).link().web()
    }
    val warning = "Holds the access code. Show it only to devices that should have this share."
    // Portal's ready sheet is the model: the code and its facts side by side, the link in a box
    // that copies, the warning, and Done alone in the middle at its own width (a stretched Done
    // beside a stretched spacer took half the row for no reason). The large view is a step.
    var large by remember { mutableStateOf(false) }
    Dlg(onDismiss = { if (large) large = false else onDismiss() }) {
        if (large) {
            QrLargeStep(
                QrShown(link, FiletIcons.Wifi, state.share.label, "Remotes share", warning, "Remotes - " + state.share.label),
                onBack = { large = false },
                // The picker opens over the file list, so this card closes first: left standing on
                // the other half of a split screen, it would cover the picker.
                onSave = { png, name -> onDismiss(); onSaveQr(png, name) },
            )
            return@Dlg
        }
        DlgHeader(
            icon = FiletIcons.Wifi,
            title = state.share.label,
            sub = "Shared on this network · scan with Filet or any camera",
            onClose = onDismiss,
        )
        DlgBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TappableQr(link, Modifier.size(124.dp)) { large = true }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DlgFact("Address", hosts.joinToString(", ") + " · port " + port)
                    DlgFact("Access", "code inside the link")
                    DlgFact("Reach", "this network only")
                }
            }
            Spacer(Modifier.height(10.dp))
            DlgCopyBox(link) { onCopyLink(link) }
            DlgCaption(warning)
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Done", kind = BtnKind.PRIMARY, fill = false, onClick = onDismiss)
            DlgSpacer()
        }
    }
}

/**
 * The editor for one share.
 *
 * Ordered by what somebody actually decides: what to call it, what is in it, who may change it,
 * and only then the endpoint details that most people never touch.
 */
@Composable
private fun ShareDialog(
    share: DavShare,
    existing: List<DavShare>,
    running: Boolean,
    onPickFolder: (DavShare, replacing: String?) -> Unit,
    onDelete: () -> Unit,
    onSave: (DavShare) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(share.id) { mutableStateOf(share) }
    var code by remember(share.id) { mutableStateOf(share.code.orEmpty()) }
    // Only a hash of the password is kept, so the box starts empty; empty keeps the one set.
    var signIn by remember(share.id) { mutableStateOf(share.signIn) }
    var user by remember(share.id) { mutableStateOf(share.user.orEmpty()) }
    var password by remember(share.id) { mutableStateOf("") }
    val signInSaved = dev.niccc2007.filet.webdav.SignInRule.saved(
        signIn, user, password, share.user.takeIf { share.signIn }, share.ha1.takeIf { share.signIn },
    )
    val signInRefused = (signInSaved as? dev.niccc2007.filet.webdav.SignInRule.Saved.No)?.why
    val others = existing.filter { it.id != share.id }
    val codeTaken = code.isNotBlank() && !DavShares.codeAvailable(others, code)
    val isNew = existing.none { it.id == share.id }
    var more by remember(share.id) { mutableStateOf(false) }
    // What leaves for the picker is everything typed so far, the code included, so the editor
    // that comes back is this one with a folder in it.
    val pickFolder = { replacing: String? -> onPickFolder(draft.copy(code = code.trim().takeIf { it.isNotEmpty() }), replacing) }

    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Wifi,
            title = if (isNew) "New share" else draft.label,
            sub = "What this phone offers to the network",
            onClose = onDismiss,
        )
        DlgBody {
            DlgField("Name", draft.label, { draft = draft.copy(label = it) }, hint = "Photos")

            DlgSection("What is in it")
            val whole = draft.customRoot == null && draft.scope == DavScope.WHOLE_PHONE
            DlgPick(FiletIcons.Storage, DavScope.WHOLE_PHONE.label, selected = whole) { draft = draft.copy(scope = DavScope.WHOLE_PHONE).withFolders(emptyList()) }
            // Only for a share made that way: a new one is the whole phone or a folder of one's choosing.
            if (share.customRoot == null && share.scope == DavScope.SHARED_FOLDER) {
                DlgPick(FiletIcons.Folder, DavScope.SHARED_FOLDER.label, selected = draft.customRoot == null && draft.scope == DavScope.SHARED_FOLDER) {
                    draft = draft.copy(scope = DavScope.SHARED_FOLDER).withFolders(emptyList())
                }
            }
            if (more || draft.customRoot != null) {
                DlgPick(FiletIcons.Folder, "Only some folders", selected = draft.customRoot != null) { if (draft.customRoot == null) pickFolder(null) }
                if (draft.customRoot != null) Column(Modifier.padding(start = 18.dp)) {
                    for (f in draft.folders) DlgPick(
                        FiletIcons.Folder,
                        folderShown(f).trimEnd('/').substringAfterLast('/').ifEmpty { "/" },
                        detail = folderShown(f),
                        onRemove = if (draft.folders.size > 1) ({ draft = draft.withFolders(draft.folders - f) }) else null,
                    ) { pickFolder(f) }
                    DlgAction(FiletIcons.Plus, "Add a folder") { pickFolder(null) }
                }
            } else {
                Spacer(Modifier.height(6.dp))
                SmallBtn("More options") { more = true }
            }
            DlgKv("Found by search", draft.rootLabel)

            DlgSection("While it is running")
            DlgTick(
                on = draft.writable,
                label = "Allow changes",
                sub = "Off means whatever mounts this can read and copy, but not write, rename " +
                    "or delete. Remembered, so a share that opens with Filet opens the same way.",
            ) { draft = draft.copy(writable = !draft.writable) }
            Spacer(Modifier.height(8.dp))
            DlgTick(
                on = draft.views,
                label = "Show the ${dev.niccc2007.filet.webdav.DavViews.ROOT} folders",
                sub = "Recent, Images, Videos and Documents, flattened out of the index - a " +
                    "phone is miserable to navigate as a plain tree from a desktop.",
            ) { draft = draft.copy(views = !draft.views) }

            DlgSection("Sign-in")
            DlgTick(on = signIn, label = "Ask for a user and password") { signIn = !signIn }
            if (signIn) {
                Spacer(Modifier.height(6.dp))
                DlgField("User", user, { user = it.trim() })
                DlgField(
                    "Password",
                    password,
                    { password = it },
                    hint = if (share.signIn) "type a new one to change it" else null,
                    password = true,
                    reveal = true,
                )
                if (signInRefused != null && (user.isNotEmpty() || password.isNotEmpty())) DlgWhy(signInRefused)
            }

            DlgSection("When it stops")
            ChipRow(
                "Idle",
                IDLE_CHOICES.map { if (it <= 0) "Never" else "${it}m" },
                if (draft.neverIdles) "Never" else "${draft.idleMinutes}m",
            ) { picked ->
                draft = draft.copy(
                    idleMinutes = if (picked == "Never") 0 else picked.removeSuffix("m").toIntOrNull() ?: 30,
                )
            }
            if (draft.neverIdles) {
                Spacer(Modifier.height(6.dp))
                // Asked for, and worth being plain about: this is a socket that stays open until
                // it is stopped by hand or the app is closed.
                // A consequence of the choice just made, not a fault standing in the way.
                DlgCaption("Stays up for as long as Filet is running. Stop it yourself when done.")
            }

            DlgSection("Opening on its own")
            DlgTick(
                on = draft.autoStart,
                label = "Start this share when Filet opens",
                sub = if (code.isBlank()) {
                    "Needs a fixed code below - a new code each time means a new address, " +
                        "which is what breaks a saved drive on the PC."
                } else {
                    "Comes up on its own, on the same address every time."
                },
                enabled = code.isNotBlank(),
            ) { draft = draft.copy(autoStart = !draft.autoStart) }

            DlgSection("Address")
            DlgField(
                "Access code",
                code,
                // The one rule the PC's mount box checks too: see AccessCode.
                { code = dev.niccc2007.filet.webdav.AccessCode.typing(it) },
                hint = "leave empty for a new one each time",
            )
            if (codeTaken) {
                DlgWarn("Another share already uses this code.", bad = true)
                Spacer(Modifier.height(8.dp))
            }
            DlgNote(
                "What the code is for",
                "It is the password, and it is part of the address: " +
                    "http://phone:port/a/CODE. Pinning it keeps a mapped drive on a PC working " +
                    "between restarts. Leaving it empty is safer and means a new address each time.",
            )

            if (running && DavShares.needsRestart(share, draft.copy(code = code.trim().takeIf { it.isNotEmpty() }))) {
                Spacer(Modifier.height(10.dp))
                // Only the endpoint waits. Saying this about every setting is what made the
                // write toggle look saved-and-ignored.
                // Informational: the save works, it applies on the next start.
                DlgCaption("This changes the address. Restart this share for it to take effect.")
            }
        }
        DlgFooter {
            if (!isNew) {
                DlgBtn("Delete", kind = BtnKind.DANGER, onClick = onDelete)
            }
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                "Save",
                kind = BtnKind.PRIMARY,
                enabled = !codeTaken && signInSaved is dev.niccc2007.filet.webdav.SignInRule.Saved.Ok,
                onClick = {
                    val wanted = code.trim().takeIf { it.isNotEmpty() }
                    val kept = signInSaved as? dev.niccc2007.filet.webdav.SignInRule.Saved.Ok ?: return@DlgBtn
                    onSave(
                        draft.copy(
                            code = wanted,
                            // A switch that cannot be honoured is not stored as on. The condition
                            // is in DavShares so the card and the server cannot disagree about it.
                            autoStart = draft.autoStart && wanted != null,
                            user = kept.user,
                            ha1 = kept.ha1,
                        ),
                    )
                },
            )
        }
    }
}

/** A shared folder's path as it is read, without the scheme it is kept with. */
private fun folderShown(root: String): String = root.substringAfter("://")

@Composable
private fun PortDialog(
    value: String,
    onValue: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Wifi,
            title = "Port",
            sub = "Shared by every share on this phone",
            onClose = onDismiss,
        )
        DlgBody {
            DlgField("Port", value, { onValue(it.filter { c -> c.isDigit() }.take(5) ) }, numeric = true)
            DlgNote(
                "If it will not bind",
                "Anything from 1024 to 65535. If the port is already taken, Filet takes any " +
                    "free one instead rather than refusing to start - the card shows what it " +
                    "actually got.",
            )
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                "Save",
                kind = BtnKind.PRIMARY,
                enabled = value.toIntOrNull()?.let { it in 1024..65535 } == true,
                onClick = onSave,
            )
        }
    }
}

/**
 * An address, whole, with a copy button.
 *
 * Deliberately wrapped rather than ellipsised: truncating the middle of an address with an
 * ellipsis is fine for a label you tap and useless for one you have to read out.
 */
@Composable
private fun UncRow(kind: String, text: String, onCopy: (String) -> Unit) {
    val colors = Filet.colors
    val copied = rememberCopied()
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.raised)
                .clickable { copied.fire(); onCopy(text) }
                .padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(kind, fontSize = 8.5.sp, color = colors.fg3)
                Text(
                    text,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Icon(FiletIcons.Copy, null, Modifier.size(15.dp), tint = colors.fg3)
        }
        CopiedCheck(copied.shown)
    }
}

/** Zero is Never, and it is first because "stays up" is the thing people go looking for. */
private val IDLE_CHOICES = listOf(0, 10, 30, 120)
