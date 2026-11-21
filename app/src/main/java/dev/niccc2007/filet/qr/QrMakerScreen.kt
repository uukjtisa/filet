package dev.niccc2007.filet.qr

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneController
import dev.niccc2007.filet.browser.TabTarget
import dev.niccc2007.filet.link.DriveLink
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.tabs.ChipRow
import dev.niccc2007.filet.ui.tabs.TickRow
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import dev.niccc2007.filet.ui.downCue

/**
 * Tools › QR maker: type anything and turn it into a code. Hub entry "Tools: QR maker".
 *
 * Plain text first, as the simplest use is passing someone a message; then a short form for each
 * kind a phone camera understands, so nobody writes `WIFI:T:WPA;S:…` by hand; then Filet's own
 * network drive. Every code is drawn by [FiletQr], the one maker the rest of Filet uses.
 *
 * Decision: built straight onto the QR sheet's look, without a mock round, under the rule that
 * the code comes first and revisions after. The kinds sit in a sideways row of chips over one
 * form and one code, which updates as it is typed.
 */
@Composable
fun QrMakerScreen(vm: BrowserViewModel, pane: PaneController) {
    var kind by rememberSaveable { mutableStateOf(QrMake.Kind.TEXT) }
    val form = rememberSaveable(saver = MakerForm.SAVER) { MakerForm() }
    var raw by remember { mutableStateOf("") }
    var sealing by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val dav by vm.davState.collectAsState()
    val moved by vm.remotesRevision.collectAsState()

    // The code's text, from the form. A locked message is sealed off the main thread and a beat
    // after typing stops: making its key takes a moment, and a new salt each time means a new code.
    LaunchedEffect(kind, form.version, dav, moved) {
        waiting = null
        if (kind == QrMake.Kind.TEXT && form.lock) {
            // Locked, the plain message is never drawn - not even for the moment before the
            // passphrase is typed. A code still being sealed keeps the last locked one, dimmed.
            if (form.message.isEmpty() || form.pass.isBlank()) {
                sealing = false
                raw = ""
                if (form.message.isNotEmpty()) waiting = "Give it a passphrase, or Generate one."
                return@LaunchedEffect
            }
            if (QrParse.parse(raw) !is QrContent.Locked) raw = ""
            sealing = true
            delay(350)
            raw = withContext(Dispatchers.Default) { QrLock.lock(form.message, form.pass.trim()).link().web() }
            sealing = false
        } else {
            sealing = false
            raw = form.raw(kind, driveLink = { s ->
                DriveLink(
                    name = "${dev.niccc2007.filet.nearby.PairedPeers.selfName(context)} · ${s.share.label}",
                    deviceId = dev.niccc2007.filet.webdav.DavBeacon.deviceId(context),
                    hosts = vm.hostAddresses().filter { it.kind.reachable }.map { it.ip },
                    port = dav.port,
                    share = "a/${s.code}",
                    tls = false,
                ).link().web()
            }, shares = dav.shares.filter { it.running })
        }
    }

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("qr-maker")
    LazyColumn(
        state = cued,
        modifier = Modifier.fillMaxSize().downCue(cued),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "kinds") {
            HScroll(
                contentPadding = 14.dp,
                spacing = 6.dp,
                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
            ) {
                for (k in QrMake.Kind.entries) KindChip(k.label, on = k == kind) { kind = k }
            }
        }
        item(key = "form-$kind") {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Form(kind, form, vm, running = dav.shares.filter { it.running })
            }
        }
        item(key = "code") { Made(vm, kind, raw, sealing, waiting, form) }
        if (kind == QrMake.Kind.TEXT) item(key = "open-locked") { OpenLocked(vm, form) }
    }
}

/** One form's fields, every kind's, kept together so switching kinds loses nothing typed. */
private class MakerForm {
    var version by mutableStateOf(0)
        private set

    /** Snapshot state, so a field redraws when it is typed in: a plain map is read once and skipped after. */
    private val values = androidx.compose.runtime.mutableStateMapOf<String, String>()

    operator fun get(k: String): String = values[k].orEmpty()
    operator fun set(k: String, v: String) {
        values[k] = v
        version++
    }

    val message get() = this["message"]
    val pass get() = this["pass"]
    val lock get() = this["lock"] == "1"

    fun raw(kind: QrMake.Kind, driveLink: (dev.niccc2007.filet.webdav.DavShareState) -> String, shares: List<dev.niccc2007.filet.webdav.DavShareState>): String =
        when (kind) {
            QrMake.Kind.TEXT -> message
            QrMake.Kind.LINK -> QrMake.link(this["url"])
            QrMake.Kind.WIFI -> QrMake.wifi(
                this["ssid"],
                QrMake.WifiSecurity.entries.firstOrNull { it.name == this["security"] } ?: QrMake.WifiSecurity.WPA,
                this["wifiPass"],
                this["hidden"] == "1",
            )
            QrMake.Kind.CONTACT -> QrMake.contact(this["name"], this["tel"], this["mail"], this["org"], this["web"], this["adr"])
            QrMake.Kind.PHONE -> QrMake.phone(this["phone"])
            QrMake.Kind.SMS -> QrMake.sms(this["smsTo"], this["smsBody"])
            QrMake.Kind.EMAIL -> QrMake.email(this["to"], this["subject"], this["body"])
            QrMake.Kind.LOCATION -> QrMake.coordinates(this["coords"]).let { c -> QrMake.location(c?.first, c?.second, this["place"]) }
            QrMake.Kind.EVENT -> QrMake.event(this["title"], time(this["start"]), time(this["end"]), this["where"])
            QrMake.Kind.DRIVE -> shares.firstOrNull { it.id.toString() == this["share"] }?.let(driveLink).orEmpty()
        }

    companion object {
        fun time(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s) }.getOrNull()

        val SAVER = androidx.compose.runtime.saveable.Saver<MakerForm, Map<String, String>>(
            save = { HashMap<String, String>(it.values) },
            restore = { m -> MakerForm().also { f -> f.values.putAll(m) } },
        )
    }
}

@Composable
private fun Form(kind: QrMake.Kind, f: MakerForm, vm: BrowserViewModel, running: List<dev.niccc2007.filet.webdav.DavShareState>) {
    when (kind) {
        QrMake.Kind.TEXT -> {
            DlgField("Message", f["message"], { f["message"] = it }, hint = "Hi there, this is a text inside a QR", singleLine = false)
            TickRow(
                on = f.lock,
                title = "Lock with a passphrase",
                sub = "Only Filet opens it, and only with the passphrase. Other scanners see a link.",
            ) { f["lock"] = if (f.lock) "" else "1" }
            if (f.lock) {
                Spacer(Modifier.height(8.dp))
                DlgField("Passphrase", f["pass"], { f["pass"] = it }, tight = true)
                Row(Modifier.padding(top = 6.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionChip(FiletIcons.Key, "Generate") { f["pass"] = QrLock.passphrase() }
                    if (f.pass.isNotEmpty()) ActionChip(FiletIcons.Copy, "Copy passphrase") { vm.copySecret(f.pass, "Passphrase copied") }
                }
                Hint("Send the passphrase another way than the code, or anyone with the picture can read it.")
            }
        }
        QrMake.Kind.LINK -> DlgField("Address", f["url"], { f["url"] = it }, hint = "example.com/page")
        QrMake.Kind.WIFI -> {
            DlgField("Network name", f["ssid"], { f["ssid"] = it })
            val sec = QrMake.WifiSecurity.entries.firstOrNull { it.name == f["security"] } ?: QrMake.WifiSecurity.WPA
            ChipRow("Security", QrMake.WifiSecurity.entries.map { it.label }, sec.label) { label ->
                f["security"] = QrMake.WifiSecurity.entries.first { it.label == label }.name
            }
            if (sec != QrMake.WifiSecurity.NONE) DlgField("Password", f["wifiPass"], { f["wifiPass"] = it }, password = true)
            TickRow(on = f["hidden"] == "1", title = "Hidden network", sub = "It does not announce its name.") {
                f["hidden"] = if (f["hidden"] == "1") "" else "1"
            }
        }
        QrMake.Kind.CONTACT -> {
            DlgField("Name", f["name"], { f["name"] = it })
            DlgField("Phone", f["tel"], { f["tel"] = it })
            DlgField("Email", f["mail"], { f["mail"] = it })
            DlgField("Organisation", f["org"], { f["org"] = it })
            DlgField("Website", f["web"], { f["web"] = it })
            DlgField("Address", f["adr"], { f["adr"] = it }, singleLine = false)
        }
        QrMake.Kind.PHONE -> DlgField("Number", f["phone"], { f["phone"] = it }, hint = "+63 917 123 4567")
        QrMake.Kind.SMS -> {
            DlgField("To", f["smsTo"], { f["smsTo"] = it }, hint = "A phone number")
            DlgField("Message", f["smsBody"], { f["smsBody"] = it }, singleLine = false)
        }
        QrMake.Kind.EMAIL -> {
            DlgField("To", f["to"], { f["to"] = it }, hint = "name@example.com")
            DlgField("Subject", f["subject"], { f["subject"] = it })
            DlgField("Message", f["body"], { f["body"] = it }, singleLine = false)
        }
        QrMake.Kind.LOCATION -> {
            DlgField("Coordinates", f["coords"], { f["coords"] = it }, hint = "14.5995, 120.9842")
            if (f["coords"].isNotBlank() && QrMake.coordinates(f["coords"]) == null) {
                Hint("Two numbers, latitude then longitude: what a maps app shows when a place is held.")
            }
            DlgField("Name", f["place"], { f["place"] = it }, hint = "Optional")
        }
        QrMake.Kind.EVENT -> {
            DlgField("Title", f["title"], { f["title"] = it })
            TimeRow("Starts", MakerForm.time(f["start"])) { f["start"] = it.toString() }
            TimeRow("Ends", MakerForm.time(f["end"])) { f["end"] = it.toString() }
            val s = MakerForm.time(f["start"])
            val e = MakerForm.time(f["end"])
            if (s != null && e != null && e.isBefore(s)) Hint("It ends before it starts.")
            Spacer(Modifier.height(10.dp))
            DlgField("Where", f["where"], { f["where"] = it }, hint = "Optional")
        }
        QrMake.Kind.DRIVE -> {
            if (running.isEmpty()) {
                Hint("A folder shared over this network becomes a code here. None is being shared now.")
                Spacer(Modifier.height(8.dp))
                ActionChip(FiletIcons.Wifi, "Open Remotes") { vm.openTab(TabTarget.REMOTES) }
            } else {
                if (running.none { it.id.toString() == f["share"] }) {
                    LaunchedEffect(running) { f["share"] = running.first().id.toString() }
                }
                Hint("The code carries the share's access code: whoever scans it can open the folder.")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in running) KindChip(s.share.label, on = s.id.toString() == f["share"]) { f["share"] = s.id.toString() }
                }
            }
        }
    }
}

/** The code, and what can be done with it. */
@Composable
private fun Made(vm: BrowserViewModel, kind: QrMake.Kind, raw: String, sealing: Boolean, waiting: String?, f: MakerForm) {
    val colors = Filet.colors
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val fits = remember(raw) { raw.isEmpty() || Qr.encode(raw, quietZone = 3, badged = true).isNotEmpty() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            when {
                raw.isEmpty() || !fits -> Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(QrLook.CORNER.dp))
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(QrLook.CORNER.dp))
                        .background(colors.sunken)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            sealing -> "Locking…"
                            !fits -> "Too long for one code: ${raw.length} characters. Shorten it."
                            waiting != null -> waiting
                            else -> "Fill in the form and the code appears here."
                        },
                        fontSize = 12.5.sp,
                        color = if (!fits) colors.warn else colors.fg3,
                    )
                }
                else -> Box(
                    Modifier
                        .fillMaxSize()
                        .alpha(if (sealing) 0.3f else 1f)
                        .drawWithContent {
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        },
                ) { FiletQr(raw, Modifier.fillMaxSize()) }
            }
        }
        if (raw.isNotEmpty() && fits && !sealing) {
            Spacer(Modifier.height(12.dp))
            val name = "QR " + kind.label.lowercase().let { if (kind == QrMake.Kind.TEXT && f.lock) "locked message" else if (kind == QrMake.Kind.TEXT) "message" else it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip(FiletIcons.Download, "Save as picture") {
                    scope.launch { png(layer)?.let { vm.saveQrPicture(it, name) } ?: vm.toast("Could not draw the picture.") }
                }
                ActionChip(FiletIcons.Share, "Share") {
                    scope.launch { png(layer)?.let { vm.shareQrPicture(it, name) } ?: vm.toast("Could not draw the picture.") }
                }
                ActionChip(FiletIcons.Copy, "Copy text") { vm.copyText(raw, "Copied") }
            }
            if (kind == QrMake.Kind.TEXT && !f.lock) {
                Spacer(Modifier.height(8.dp))
                Hint("Any phone's camera shows these words; Filet shows them as a message.")
            }
        }
    }
}

private suspend fun png(layer: androidx.compose.ui.graphics.layer.GraphicsLayer): ByteArray? = runCatching {
    val shot = layer.toImageBitmap().asAndroidBitmap()
    // A hardware bitmap cannot always be encoded as it is.
    val soft = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false) else shot
    withContext(Dispatchers.IO) {
        ByteArrayOutputStream().also { soft.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}.getOrNull()

/** The maker can read a locked message back: paste its link, give the passphrase. */
@Composable
private fun OpenLocked(vm: BrowserViewModel, f: MakerForm) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text("Open a locked message", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        Hint("Paste the link a locked code holds, or scan the code with Filet's QR Scanner.")
        Spacer(Modifier.height(8.dp))
        DlgField("Locked message", f["paste"], { f["paste"] = it }, hint = "https://…/filet/l#msg?…")
        val pasted = f["paste"].trim()
        if (pasted.isNotEmpty()) {
            when (val c = QrParse.parse(pasted)) {
                is QrContent.Locked -> LockedMessage(c.message, vm)
                else -> Hint("That is not a locked message from Filet.")
            }
        }
    }
}

@Composable
private fun TimeRow(label: String, at: LocalDateTime?, onPick: (LocalDateTime) -> Unit) {
    val colors = Filet.colors
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .background(colors.sunken)
            .clickable {
                val base = at ?: LocalDateTime.now().withMinute(0).withSecond(0).withNano(0).plusHours(1)
                DatePickerDialog(context, { _, y, m, d ->
                    TimePickerDialog(context, { _, h, min ->
                        onPick(LocalDateTime.of(y, m + 1, d, h, min))
                    }, base.hour, base.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
                }, base.year, base.monthValue - 1, base.dayOfMonth).show()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f))
        Text(
            at?.format(DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm")) ?: "Choose…",
            fontSize = 13.sp,
            color = if (at != null) MaterialTheme.colorScheme.onSurface else colors.fg3,
        )
    }
}

@Composable
private fun KindChip(text: String, on: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 12.5.sp,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        color = if (on) colors.accent else colors.fg2,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (on) colors.accent.copy(alpha = 0.18f) else colors.sunken)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
    )
}

@Composable
private fun ActionChip(icon: ImageVector, text: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(colors.high)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.accent, modifier = Modifier.padding(end = 6.dp).height(15.dp).aspectRatio(1f))
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 11.5.sp, color = Filet.colors.fg3, lineHeight = 15.sp, modifier = Modifier.padding(bottom = 4.dp))
}
