package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.mount.DriveLetters
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.Field
import dev.niccc2007.filet.desktop.ui.FiletQr
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.Toggle
import dev.niccc2007.filet.desktop.ui.Txt
import dev.niccc2007.filet.webdav.AccessCode
import java.io.File

// The questions the window asks in a sheet over itself: mounting, editing, moving a letter.

/**
 * A shared folder's settings in one sheet: its name, access code, writing and sign-in. Each change
 * goes through the same HostService call the old separate editors used; the folder itself is
 * Change folder, in the menu.
 */
@Composable
internal fun ShareEditSheet(tool: Tool, s: Share, close: () -> Unit) {
    var name by remember(s.path) { mutableStateOf(s.name) }
    val shownCode = tool.endpoints.collectAsState().value.firstOrNull { it.path == s.path }?.code.orEmpty()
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
                val steps = buildList<Pair<String, List<Any?>>> {
                    if (signIn || s.signIn) add("setSignIn" to listOf(s.path, if (signIn) user else "", password))
                    if (newCode) add("setCode" to listOf(s.path, null))
                    else if (code.trim() != shownCode) add("setCode" to listOf(s.path, code.trim()))
                    if (writable != s.writable) add("setWritable" to listOf(s.path, writable))
                    if (name.trim() != s.name) add("renameShare" to listOf(s.path, name))
                }
                tool.inOrder(steps) { why -> if (why == null) close() else note = why }
            }
        }
    }
}

/** A share's QR above what it is for. The phone's scanner reads it; so does any camera. */
@Composable
internal fun QrBlock(link: String) {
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

/** Mounting is a dialog, not a form unfolding inside the list: a name, a letter, the code. */
@Composable
internal fun MountSheet(r: MountModel.PhoneRow, rows: List<MountModel.PhoneRow>, tool: Tool, close: () -> Unit) {
    val facts by tool.facts.collectAsState()
    val taken by tool.taken.collectAsState()
    val problem by tool.problem.collectAsState()
    val busy by tool.busy.collectAsState()
    val errors by tool.errors.collectAsState()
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
    val choices = if (facts.usesLetters) MountModel.letterChoices(taken, filetLetters(rows)) else emptyList()
    val pick = choices.firstOrNull { it.letter == picked } ?: MountModel.firstChoice(choices, r.phone?.letter)
    val blocker = MountModel.mountBlocker(
        r.online, code, problem, !facts.usesLetters || pick != null, working,
        signInMissing = signIn && (user.isBlank() || password.isEmpty()),
    )

    SheetFrame {
        Txt("Mount ${r.label}", 16, bold = true)
        Txt(listOfNotNull(MountModel.addressLine(r).takeIf { it.isNotEmpty() }, r.peer?.scope?.ifBlank { null }).joinToString(" · "), 12.5, Ink.muted)
        SheetLabel(if (facts.usesLetters) "Name in Explorer" else "Name")
        Field(label, { label = it }, r.peer?.name ?: "name", Modifier.fillMaxWidth())
        if (facts.usesLetters) {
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
                tool.mount(r, label, code, pick, user = if (signIn) user else "", password = if (signIn) password else "") { err ->
                    if (err == null) close()
                }
            }
        }
    }
}

/** A saved share, changed in one sheet: its name, address, port, access code and sign-in. */
@Composable
internal fun DeviceEditSheet(r: MountModel.PhoneRow, tool: Tool, close: () -> Unit) {
    val phone = r.phone ?: run { close(); return }
    val busy by tool.busy.collectAsState()
    val errors by tool.errors.collectAsState()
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
                tool.edit(r, label, host, portNo, code, if (signIn) user else "", if (signIn) password else "") { err ->
                    if (err == null) close()
                }
            }
        }
    }
}

/** Moving a mounted drive to another letter: the same chips, without the letter it is on. */
@Composable
internal fun LetterSheet(r: MountModel.PhoneRow, rows: List<MountModel.PhoneRow>, tool: Tool, close: () -> Unit) {
    val facts by tool.facts.collectAsState()
    val taken by tool.taken.collectAsState()
    val busy by tool.busy.collectAsState()
    val errors by tool.errors.collectAsState()
    val views by tool.mounts.collectAsState()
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
                    tool.changeLetter(r, pick!!) { err -> if (err == null) close() }
                }
            } else {
                Btn(pick?.let { "Use ${it.letter}:" } ?: "Use", enabled = pick != null && !working, primary = true) {
                    tool.letterLater(r, pick!!.letter)
                    close()
                }
            }
        }
    }
}

@Composable
internal fun SheetFrame(content: @Composable () -> Unit) {
    Column(
        Modifier.width(460.dp).background(Ink.panel, RoundedCornerShape(14.dp)).border(1.dp, Ink.edge, RoundedCornerShape(14.dp))
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
internal fun SheetLabel(s: String) = Txt(s, 12, Ink.muted, modifier = Modifier.padding(top = 2.dp))

/** Every letter a mount may take as a chip, Filet's own drawn amber as "replace X: (name)". */
@Composable
internal fun LetterChips(choices: List<MountModel.LetterChoice>, pick: MountModel.LetterChoice?, onPick: (Char) -> Unit) {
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
internal fun LetterNote(pick: MountModel.LetterChoice?) {
    Txt(
        if (pick?.replaces != null) "${pick.letter}: is ${pick.replaces}. It is unmounted first."
        else "Free letters from Z: down. Letters held by other drives are not offered.",
        12.5, if (pick?.replaces != null) Ink.warn else Ink.muted,
    )
}

/** Filet's own drive letters, with the name each row shows, for the replace chips. */
internal fun filetLetters(rows: List<MountModel.PhoneRow>): Map<Char, String> =
    rows.mapNotNull { r -> r.drive?.let { d -> DriveLetters.letterOf(d.where)?.let { it to r.label } } }.toMap()

// ── outside the window ──────────────────────────────────────────────────────────────────────

/** Off the event thread: opening a drive whose server just went quiet blocks until it times out. */
internal fun openFolder(where: String) {
    Thread {
        runCatching { java.awt.Desktop.getDesktop().open(File(if (where.endsWith(":")) "$where\\" else where)) }
    }.apply { isDaemon = true }.start()
}
