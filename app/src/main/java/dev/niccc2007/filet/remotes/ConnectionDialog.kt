package dev.niccc2007.filet.remotes

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgNote
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgStatus
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgWhy
import dev.niccc2007.filet.ui.dialogs.StatusTone
import dev.niccc2007.filet.ui.dialogs.SuffixChoice
import kotlinx.coroutines.launch
import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol

/**
 * Adding or editing a network place.
 *
 * ## The shape, decided once
 *
 * **A place is an address plus a credential.** That is the whole model, and the form is those two
 * things, in that order, with a name after them.
 *
 * The address is **one field**. `http://192.168.1.9:8321/a/KTR9` is what the other end hands out,
 * and a host, a port and a path are not three separate questions - they are parts of one string.
 * Splitting them across boxes, and then filing the port under "more options", is how this form
 * became incoherent: a port is not optional, it is part of where the thing is.
 *
 * Two parts are not typed by someone who knows the address, and have boxes of their own: a
 * Windows PC's or a NAS's shared folder, which is optional (left empty, the place is the whole
 * server and opens onto its shares) and can be picked with Find shares; and a Filet phone's
 * access code, which is never broadcast and so is the one thing a found phone still needs.
 *
 * ## Found first, then typed
 *
 * A new place's form lists what of its kind is on this Wi-Fi, and a tap fills it in. The box
 * below takes a device's own name (`DESKTOP-7Q2L`, looked up by `NetNames`) or a bare address as
 * well as a full one. **Test** tries the place before it is saved, and when Save is off a line
 * says why (`RemoteKinds.whySaveOff`).
 *
 * Everything under **Advanced** is genuinely optional - a start folder, a timeout, read-only, an
 * SSH key. If leaving it blank stops the place from working, it is not advanced and it belongs
 * above.
 *
 * ## What this replaced
 *
 * Three ways of saying the same thing, on screen at once: a paste box, a full set of host, port
 * and path fields, and an advanced section holding the port a second time - plus a state machine
 * deciding which of them to show, which latched open on the first keystroke and never closed.
 */
@Composable
fun ConnectionDialog(
    vm: dev.niccc2007.filet.browser.BrowserViewModel,
    initial: NetConnection,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (NetConnection) -> Unit,
) {
    var kind by remember { mutableStateOf(RemoteKinds.kindFor(initial)) }
    // The chooser is for a place with nothing in it yet. A discovered host arrives with its
    // address already known, and asking "what are you connecting to" about something that has
    // just announced itself would be a step backwards.
    var chosen by remember { mutableStateOf(!isNew || initial.host.isNotBlank()) }

    if (!chosen) {
        KindChooser(onPick = { kind = it; chosen = true }, onDismiss = onDismiss)
        return
    }

    ConnectionFields(
        vm = vm,
        initial = initial,
        kind = kind,
        isNew = isNew,
        onBack = if (isNew && initial.host.isBlank()) ({ chosen = false }) else null,
        onDismiss = onDismiss,
        onDelete = onDelete,
        onSave = onSave,
    )
}

/** Step one: what is at the other end. */
@Composable
private fun KindChooser(onPick: (RemoteKind) -> Unit, onDismiss: () -> Unit) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Link,
            title = "Add a place",
            sub = "What are you connecting to?",
            onClose = onDismiss,
        )
        DlgBody {
            for (k in RemoteKind.entries) {
                DlgPick(
                    icon = iconForKind(k),
                    label = k.title,
                    detail = k.blurb,
                    onClick = { onPick(k) },
                )
            }
            Spacer(Modifier.height(6.dp))
            DlgNote(
                "Looking for another phone?",
                "Phones on the same Wi-Fi with hosting turned on appear by themselves at the " +
                    "top of the Remotes screen. Adding one by hand is only needed if it is on a " +
                    "different network.",
            )
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
        }
    }
}

@Composable
private fun ConnectionFields(
    vm: dev.niccc2007.filet.browser.BrowserViewModel,
    initial: NetConnection,
    kind: RemoteKind,
    isNew: Boolean,
    onBack: (() -> Unit)?,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (NetConnection) -> Unit,
) {
    val prefilled = initial.host.isNotBlank()
    val spec = RemoteKinds.specFor(kind)
    val scope = rememberCoroutineScope()

    // A Windows PC or a NAS has its shared folder in a box of its own, optional, with Find shares
    // beside it; a Filet phone has its access code in a box of its own, always there. Every other
    // kind keeps the one address box, path and all.
    val splitShare = kind == RemoteKind.WINDOWS_PC || kind == RemoteKind.NAS
    // A Filet phone or a PC running Filet: one shape, an access-code box and a sign-in only where
    // the share asks for one.
    val phone = kind == RemoteKind.FILET_PHONE || kind == RemoteKind.FILET_DESKTOP
    val ownBoxes = splitShare || phone

    // The address box. For a kind with its own boxes it holds the device alone, with the port in
    // a box beside it; otherwise the whole address, as before.
    var address by remember {
        mutableStateOf(
            when {
                !prefilled -> ""
                ownBoxes -> initial.host
                else -> RemoteAddress.compose(
                    initial.protocol,
                    initial.host,
                    if (initial.port > 0) initial.port else spec.defaultPort,
                    initial.share,
                    initial.useTls,
                )
            },
        )
    }
    var portBox by remember {
        mutableStateOf(if (prefilled && ownBoxes && initial.port > 0) initial.port.toString() else "")
    }
    var shareBox by remember {
        mutableStateOf(TextFieldValue(if (splitShare) initial.share else ""))
    }
    var code by remember {
        mutableStateOf(if (phone) RemoteKinds.codeFromShare(RemoteKind.FILET_PHONE, initial.share) else "")
    }

    var user by remember { mutableStateOf(initial.user) }
    var password by remember { mutableStateOf(initial.password) }
    var domain by remember { mutableStateOf(initial.domain) }
    var anonymous by remember {
        mutableStateOf(if (isNew && !prefilled) !spec.needsCredentials else initial.anonymous)
    }
    var label by remember { mutableStateOf(initial.label) }
    var others by remember {
        mutableStateOf(
            dev.niccc2007.filet.vfs.provider.net.Endpoints.format(initial.altHosts),
        )
    }

    var startPath by remember { mutableStateOf(initial.startPath) }
    var readOnly by remember { mutableStateOf(initial.readOnly) }
    var passive by remember { mutableStateOf(initial.passive) }
    var timeout by remember { mutableStateOf(initial.timeoutSeconds.toString()) }
    var privateKey by remember { mutableStateOf(initial.privateKey) }
    var keyPass by remember { mutableStateOf(initial.keyPassphrase) }
    var advanced by remember { mutableStateOf(false) }

    // What was tapped in the found list, for the device id it carries and the name it gives.
    var picked by remember { mutableStateOf<ServerScan.Found?>(null) }
    // A Filet share's sign-in fields: shown when the share says it asks (its announcement, or a
    // Test it refused), or when this place already signs in; never as a switch to guess at.
    // A new place arrives signing in only from a found share that asked (connectionFromFound); an
    // old one only when it has a user, since a saved PC place once defaulted to an empty account.
    var signInShown by remember {
        mutableStateOf(phone && !initial.anonymous && (initial.user.isNotBlank() || isNew))
    }

    val parsed = RemoteAddress.parse(address, bareName = true)
    val protocol = parsed?.protocol
        ?: initial.protocol.takeIf { prefilled }
        ?: spec.protocol

    // The share, from its own box when there is one, else from the address: `\\PC\Shared` typed
    // into the address box still names Shared.
    val sharePath = when {
        splitShare -> shareBox.text.trim().trim('/', '\\').ifEmpty { parsed?.share.orEmpty() }
        phone -> RemoteKinds.shareFromCode(
            RemoteKind.FILET_PHONE,
            code.trim().ifEmpty { RemoteKinds.codeFromShare(RemoteKind.FILET_PHONE, parsed?.share.orEmpty()) },
        )
        else -> parsed?.share.orEmpty()
    }

    // Discovery can fill in everything except the code, so a found phone arrives without one.
    // That is not connectable, and saving it produces a place that opens an empty folder.
    val phoneNeedsCode = phone && RemoteKinds.codeFromShare(kind, sharePath).isBlank()
    val why = RemoteKinds.whySaveOff(
        kind, address, parsed?.usable == true, phoneNeedsCode,
        signInMissing = phone && signInShown && (user.isBlank() || password.isEmpty()),
    )
    val canSave = why == null

    // A typed name, looked up: DNS, then NetBIOS, then `.local` (NetNames). Shown under the box,
    // and a name only NetBIOS knows is saved as its address, since nothing else can ask for it.
    val typedHost = parsed?.host?.takeIf { parsed.usable }
    var lookedUp by remember { mutableStateOf<String?>(null) }
    var resolved by remember { mutableStateOf<NetNames.Found?>(null) }
    val asking = typedHost != null && !RemoteAddress.isIp(typedHost) && lookedUp != typedHost
    LaunchedEffect(typedHost) {
        resolved = null
        lookedUp = null
        val h = typedHost ?: return@LaunchedEffect
        if (RemoteAddress.isIp(h)) return@LaunchedEffect
        // Typing settles first: a lookup per keystroke would broadcast for "D", "DE", "DES".
        kotlinx.coroutines.delay(700)
        resolved = vm.findName(h)
        lookedUp = h
    }
    val found = resolved?.takeIf { lookedUp == typedHost }

    // The Test result, cleared when anything it was about changes.
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RemoteProbe.Verdict?>(null) }
    LaunchedEffect(address, portBox, sharePath, user, password, domain, anonymous) { result = null }
    LaunchedEffect(result) { if (result?.needsSignIn == true) signInShown = true }

    // Find shares, as the next step of this dialogue (FILET-STANDARD §2: never a dialogue on top).
    var choosing by remember { mutableStateOf(false) }
    // Back from that step, the form does not raise the keyboard again (Dlg's focusFirst).
    var returned by remember { mutableStateOf(false) }

    /** The place as the form now describes it, or null when there is no address yet. */
    fun build(): NetConnection? {
        val p = parsed?.takeIf { it.usable } ?: return null
        val nameOnly = found != null && !found.keepName
        val host = if (nameOnly) found!!.ip else p.host
        val pickedHere = picked?.takeIf { it.host.equals(p.host, ignoreCase = true) }
        // What to call it when nothing is typed: the name it announced or was looked up by.
        val defaultName = pickedHere?.name?.takeIf { it != pickedHere.host } ?: p.host
        return initial.copy(
            protocol = protocol,
            label = RemoteKinds.nameFor(label, defaultName, kind),
            host = host,
            // Typed alternates. Anything discovery has learned is already in here and
            // round-trips through the same field, so editing the entry never silently throws a
            // learned address away.
            altHosts = dev.niccc2007.filet.vfs.provider.net.Endpoints
                .parse(others)
                .filterNot { it.equals(host, ignoreCase = true) },
            // A kind's own port when nothing else is said: a Filet phone typed as a bare IP is on
            // the hosting port, not on WebDAV's 80.
            port = portBox.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: p.port ?: if (protocol == spec.protocol) spec.defaultPort else RemoteKinds.defaultPortFor(protocol),
            user = if (p.user.isNotBlank()) p.user else user.trim(),
            password = password,
            share = sharePath,
            domain = domain.trim(),
            anonymous = if (phone) !signInShown else anonymous,
            useTls = p.tls,
            startPath = startPath.trim(),
            readOnly = readOnly,
            passive = passive,
            timeoutSeconds = timeout.toIntOrNull()?.coerceIn(3, 120) ?: 15,
            privateKey = privateKey.trim(),
            keyPassphrase = keyPass,
            deviceId = pickedHere?.deviceId?.takeIf { it.isNotBlank() } ?: initial.deviceId,
        )
    }

    if (choosing) {
        ShareStep(
            vm = vm,
            place = build(),
            hostShown = typedHost ?: address,
            chosen = shareBox.text.trim(),
            user = user,
            password = password,
            onUser = { user = it },
            onPassword = { password = it },
            onSignIn = { anonymous = false },
            onPick = { name ->
                shareBox = TextFieldValue(name, TextRange(name.length))
                choosing = false
                returned = true
            },
            onBack = { choosing = false; returned = true },
            onDismiss = onDismiss,
        )
        return
    }

    Dlg(onDismiss = onDismiss, focusFirst = !returned) {
        DlgHeader(
            icon = iconForKind(kind),
            title = if (isNew) kind.title else initial.label.ifBlank { kind.title },
            sub = protocol.label,
            onClose = onDismiss,
        )
        DlgBody {
            // Shut. Worth having once, and not about the state of this form, so it does not earn
            // a banner - see DlgWarn for the one-per-surface rule. Not for a Filet phone: the
            // access-code field says where the code comes from, at the moment it is needed.
            if (spec.setupHint.isNotBlank() && isNew && !phone) {
                DlgNote("First, on the other device", spec.setupHint)
            }

            // Found first: what of this kind is already on this Wi-Fi. A tap fills it in.
            if (isNew) {
                FoundOnWifi(vm, kind, picked?.key) { f ->
                    picked = f
                    if (ownBoxes) {
                        address = f.host
                        portBox = f.port.toString()
                    } else {
                        val usual = f.port == RemoteKinds.defaultPortFor(f.protocol)
                        address = if (usual) f.host else f.host + ":" + f.port
                    }
                    if (phone && f.signIn) signInShown = true
                }
            }

            DlgSection(if (isNew) "Or type it" else "Address")
            if (ownBoxes) {
                // The port apart from the address: the hosting card copies them as two.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        DlgField("Address", address, { address = it }, hint = addressHintFor(kind), tight = true)
                    }
                    Column(Modifier.width(92.dp)) {
                        DlgField(
                            "Port",
                            portBox,
                            { v -> portBox = v.filter { it.isDigit() }.take(5) },
                            hint = spec.defaultPort.toString(),
                            numeric = true,
                            tight = true,
                        )
                    }
                }
            } else {
                DlgField("", address, { address = it }, hint = addressHintFor(kind), tight = true)
            }

            // Feedback on what was typed - not a warning and not news. A quiet line under the
            // field, where a hint would sit.
            val understood = when {
                address.isBlank() -> null
                parsed == null || !parsed.usable -> "Not an address yet"
                asking -> "Looking for " + parsed.host + " on this Wi-Fi…"
                found != null -> parsed.host + " · " + found.ip + ", found by its name"
                lookedUp == parsed.host && RemoteAddress.isBareName(parsed.host) ->
                    "Nothing on this Wi-Fi answers to " + parsed.host + " yet. Its IP works where a name does not."
                else -> parsed.host +
                    (parsed.port?.let { ":" + it } ?: "") +
                    (if (!ownBoxes && parsed.share.isNotEmpty()) "  ·  " + parsed.share else "")
            }
            // A bare address read back as itself says nothing the box does not.
            if (understood != null && understood != address.trim()) DlgCaption(understood)

            if (splitShare) {
                DlgSection("Shared folder")
                DlgField(
                    "",
                    shareBox,
                    { shareBox = it },
                    hint = spec.middleHelp,
                    suffix = "Find shares",
                    suffixChoice = SuffixChoice(open = false, onTap = { choosing = true }, menu = {}),
                )
            }

            if (phone) {
                DlgSection("Access code")
                DlgField("", code, { code = it.trim() }, hint = spec.middleHelp)
            }

            if (phone && signInShown) {
                DlgSection("Sign-in")
                DlgField("User", user, { user = it.trim() })
                DlgField("Password", password, { password = it }, password = true, reveal = true)
            }

            if (spec.needsCredentials && !phone) {
                DlgSection("Signing in")
                DlgSegments(listOf("Account", "No account"), if (anonymous) 1 else 0) { anonymous = it == 1 }
                Spacer(Modifier.height(10.dp))
                if (!anonymous) {
                    DlgField("User", user, { user = it })
                    DlgField("Password", password, { password = it }, password = true, reveal = true)
                    if (protocol == NetProtocol.SMB) {
                        // A domain-joined NAS refuses a correct username without this, and the
                        // error it gives back is an ordinary access denied.
                        DlgField("Domain or workgroup (optional)", domain, { domain = it })
                    }
                }
            }

            val shown = result
            when {
                testing -> DlgStatus(StatusTone.QUIET, "Trying " + (typedHost ?: address) + "…")
                shown != null -> DlgStatus(
                    if (shown.ok) StatusTone.GOOD else StatusTone.BAD,
                    if (shown.ok) shown.label else shown.detail.ifBlank { shown.label },
                )
            }

            DlgSection("Name")
            // Labelled, because it was not. The field was here all along with an empty label
            // and the hint "Optional", so the storage card kept showing the access code and the
            // name set here was never visible anywhere.
            DlgField(
                "What to call it",
                label,
                { label = it },
                hint = picked?.name ?: parsed?.host ?: "Sarah's tablet",
                tight = true,
            )
            DlgCaption("Shown on the storage card and in the remotes list.")

            DlgSection("Other addresses")
            DlgField(
                "",
                others,
                { others = it },
                hint = "192.168.43.1\ntablet.local",
                singleLine = false,
                tight = true,
            )
            DlgCaption(
                "One per line. The same device on another network - a hotspot, a second " +
                    "Wi-Fi. Filet uses whichever answers and remembers it.",
            )

            Spacer(Modifier.height(10.dp))
            DlgTick(
                on = advanced,
                label = "Advanced",
                // Everything in here is genuinely optional. Anything whose absence stops the
                // place from working lives above - which is why the port is not here.
                sub = "Start folder, timeout, read only" + when (protocol) {
                    NetProtocol.SFTP -> ", SSH key"
                    NetProtocol.FTP -> ", passive mode"
                    else -> ""
                },
            ) { advanced = !advanced }

            if (advanced) {
                Spacer(Modifier.height(10.dp))
                DlgField(
                    "Open at",
                    startPath,
                    { startPath = it },
                    hint = "A folder inside, or blank for the top",
                )
                DlgField(
                    "Timeout, seconds",
                    timeout,
                    { timeout = it.filter(Char::isDigit).take(3) },
                    numeric = true,
                )
                Spacer(Modifier.height(4.dp))
                DlgTick(
                    on = readOnly,
                    label = "Read only",
                    sub = "Filet refuses writes. The server still decides what is really allowed.",
                ) { readOnly = !readOnly }
                if (protocol == NetProtocol.FTP) {
                    Spacer(Modifier.height(8.dp))
                    DlgTick(
                        on = passive,
                        label = "Passive mode",
                        sub = "Leave on behind NAT. Active mode asks the server to connect back.",
                    ) { passive = !passive }
                }
                if (protocol == NetProtocol.SFTP) {
                    Spacer(Modifier.height(10.dp))
                    DlgField(
                        "Private key",
                        privateKey,
                        { privateKey = it },
                        hint = "Paste an OpenSSH or PEM key to use instead of a password",
                        singleLine = false,
                    )
                    if (privateKey.isNotBlank()) {
                        DlgField("Key passphrase", keyPass, { keyPass = it }, password = true)
                    }
                }
            }

            // The honest note. Shut: it is true of the PROTOCOL rather than of anything the
            // reader is in the middle of, and it is the same sentence every time.
            //
            // Left off for a Filet phone, where it would say that plain HTTP sends the code in
            // clear text. True, and already stated on the hosting card of the device being
            // connected to - which is where the decision to host over plain HTTP is actually
            // made, and where `check-webdav` requires the warnings to stay.
            if (parsed != null && parsed.usable && !phone) {
                Spacer(Modifier.height(10.dp))
                val tls = parsed.tls
                DlgNote(
                    if (tls) "About this connection" else "Worth knowing",
                    when (protocol) {
                        NetProtocol.FTP ->
                            if (tls) "FTPS encrypts the connection."
                            else "Plain FTP sends your password in clear text over the network."
                        NetProtocol.SFTP ->
                            "Host key not pinned - a hostile network could impersonate this server."
                        NetProtocol.WEBDAV ->
                            if (tls) "HTTPS encrypts the connection."
                            else "Plain HTTP sends your password in clear text."
                        NetProtocol.SMB -> "SMB2 and SMB3 only. SMB1 is disabled."
                    },
                )
            }
        }
        why?.let { DlgWhy(it) }
        DlgFooter {
            if (!isNew) DlgBtn("Delete", kind = BtnKind.DANGER, fill = false, onClick = onDelete)
            if (onBack != null) DlgBtn("Back", fill = false, onClick = onBack)
            DlgBtn("Test", fill = false, enabled = canSave && !testing, onClick = {
                val c = build() ?: return@DlgBtn
                testing = true
                result = null
                scope.launch {
                    result = vm.tryPlace(c, filet = phone)
                    testing = false
                }
            })
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                "Save",
                kind = BtnKind.PRIMARY,
                enabled = canSave,
                onClick = { build()?.let(onSave) },
            )
        }
    }
}

/**
 * What of this kind is on this Wi-Fi, listed while the form is open: the scan's finds and the
 * Filet hosts the beacon heard, one row per device and share (`ServerScan.combine`), filtered to
 * the kind (`RemoteKinds.lists`). The subnet sweep starts with it for the kinds a sweep can find;
 * a Filet phone announces itself.
 */
@Composable
private fun FoundOnWifi(
    vm: dev.niccc2007.filet.browser.BrowserViewModel,
    kind: RemoteKind,
    pickedKey: String?,
    onPick: (ServerScan.Found) -> Unit,
) {
    val net = dev.niccc2007.filet.nearby.rememberLocalNetwork()
    val scan = vm.serverScan
    val servers by scan.state.collectAsState()
    val beacon = vm.davBeacon
    val heard by beacon.state.collectAsState()
    val sweeps = kind != RemoteKind.FILET_PHONE && kind != RemoteKind.FILET_DESKTOP
    DisposableEffect(net.allowed) {
        if (!net.allowed) return@DisposableEffect onDispose {}
        scan.hold()
        beacon.startScan()
        if (sweeps && !scan.state.value.sweeping) scan.sweep()
        onDispose {
            beacon.stopScan()
            scan.release()
        }
    }
    val rows = ServerScan.combine(servers.found, heard.hosts).filter { RemoteKinds.lists(kind, it) }
    val looking = net.allowed && servers.sweeping
    DlgSection(
        "Found on this Wi-Fi",
        action = when {
            !net.allowed -> null
            looking -> "Looking"
            rows.isEmpty() -> "None yet"
            else -> null
        },
    )
    if (!net.allowed) {
        DlgPick(
            icon = FiletIcons.Wifi,
            label = "Look on this Wi-Fi",
            detail = "Without the nearby devices permission, Filet cannot list what is here.",
            onClick = { if (net.settingsOnly) vm.onIntent?.invoke(net.settings) else net.ask() },
        )
        return
    }
    for (f in rows) {
        DlgPick(
            icon = iconForKind(kind),
            label = f.name,
            detail = f.host + when (f.protocol) {
                NetProtocol.SMB -> " · Windows sharing"
                NetProtocol.SFTP -> " · SSH"
                NetProtocol.FTP -> " · FTP"
                NetProtocol.WEBDAV -> if (f.port == 8321 || f.port == 8322) "" else ":" + f.port
            },
            selected = f.key == pickedKey,
            onClick = { onPick(f) },
        )
    }
    if (rows.isEmpty() && !looking) {
        DlgCaption(
            when (kind) {
                RemoteKind.WINDOWS_PC -> "Nothing answered. A PC appears here once file sharing is on."
                RemoteKind.FILET_PHONE -> "No phone is hosting on this Wi-Fi. On the other phone: Remotes, Host a network drive."
                else -> "Nothing answered yet."
            },
        )
    }
}

/**
 * Find shares: the shared folders of the PC typed in, signed in with what is typed, as the next
 * step of the form. Hidden admin shares are left out (`SmbShares.disks`). A refused sign-in asks
 * for the account here, so the reader does not have to go back to find out what was wrong.
 */
@Composable
private fun ShareStep(
    vm: dev.niccc2007.filet.browser.BrowserViewModel,
    place: NetConnection?,
    hostShown: String,
    chosen: String,
    user: String,
    password: String,
    onUser: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSignIn: () -> Unit,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    var round by remember { mutableIntStateOf(0) }
    var shares by remember { mutableStateOf<List<dev.niccc2007.filet.vfs.provider.net.SmbShares.Share>?>(null) }
    var refusal by remember { mutableStateOf<RemoteProbe.Verdict?>(null) }
    var asked by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(place)
    LaunchedEffect(round) {
        val c = current ?: return@LaunchedEffect
        shares = null
        refusal = null
        vm.findShares(c).fold(
            onSuccess = { shares = it },
            onFailure = {
                val v = RemoteProbe.tried(it, anonymous = c.anonymous, smb = true)
                refusal = v
                if (v.label == "refused") asked = true
            },
        )
    }
    val list = shares
    val no = refusal
    Dlg(onDismiss = onDismiss) {
        DlgHeader(icon = FiletIcons.Device, title = "Shared folders", sub = hostShown, onClose = onDismiss)
        DlgBody {
            when {
                place == null -> DlgStatus(StatusTone.QUIET, "Type the PC's name or IP first, then Find shares.")
                no != null -> {
                    DlgStatus(StatusTone.BAD, no.detail.ifBlank { no.label })
                    if (asked) {
                        DlgSection("Signing in")
                        DlgField("User", user, onUser)
                        DlgField("Password", password, onPassword, password = true, reveal = true)
                    }
                }
                list == null -> DlgStatus(StatusTone.QUIET, "Signing in to $hostShown…")
                else -> {
                    DlgPick(
                        icon = FiletIcons.Grid,
                        label = "Every shared folder",
                        detail = "Leave it empty: opening the PC shows them all",
                        selected = chosen.isEmpty(),
                        onClick = { onPick("") },
                    )
                    for (s in list) {
                        DlgPick(
                            icon = FiletIcons.Folder,
                            label = s.name,
                            detail = s.remark.ifBlank { null },
                            selected = s.name.equals(chosen, ignoreCase = true),
                            onClick = { onPick(s.name) },
                        )
                    }
                    if (list.isEmpty()) DlgCaption("The PC answered and shares no folders yet.")
                }
            }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Back", onClick = onBack)
            if (asked && no != null) {
                DlgBtn("Try again", kind = BtnKind.PRIMARY, enabled = user.isNotBlank(), onClick = {
                    onSignIn()
                    round++
                })
            }
        }
    }
}

/** What goes in this kind's address box, shown under it until something is typed. */
private fun addressHintFor(kind: RemoteKind): String = when (kind) {
    RemoteKind.WINDOWS_PC, RemoteKind.NAS, RemoteKind.FILET_PHONE, RemoteKind.MAC_OR_LINUX,
    RemoteKind.FTP_SERVER,
    -> RemoteKinds.specFor(kind).hostHint
    RemoteKind.FILET_DESKTOP -> "http://192.168.1.5:8322/pc"
    RemoteKind.OTHER -> "http://192.168.1.5/path"
}

private fun iconForKind(k: RemoteKind) = when (k) {
    RemoteKind.WINDOWS_PC -> FiletIcons.Device
    RemoteKind.FILET_DESKTOP -> FiletIcons.Device
    RemoteKind.FILET_PHONE -> FiletIcons.Wifi
    RemoteKind.NAS -> FiletIcons.Device
    RemoteKind.MAC_OR_LINUX -> FiletIcons.Terminal
    RemoteKind.FTP_SERVER -> FiletIcons.Download
    RemoteKind.OTHER -> FiletIcons.Link
}
