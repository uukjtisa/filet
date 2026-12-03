package dev.niccc2007.filet.portal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FileKind
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.link.PortalLink
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.qr.QrLargeStep
import dev.niccc2007.filet.qr.QrShown
import dev.niccc2007.filet.qr.TappableQr
import dev.niccc2007.filet.ui.dialogs.DlgCopyBox
import dev.niccc2007.filet.ui.dialogs.DlgCopyBtn
import dev.niccc2007.filet.ui.dialogs.DlgFact
import dev.niccc2007.filet.ui.dialogs.rememberCopied
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgOption
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.tabs.ChipRow
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.delay

/** A send's sheet, from inside Filet: Open location leads into the file list. See the one below. */
@Composable
fun PortalSendSheet(vm: BrowserViewModel, id: Long, onClose: () -> Unit) =
    PortalSendSheet(
        vm.portal, { text, message -> vm.copyText(text, message) }, id, onClose,
        openPlace = { paths -> vm.showJobItems(paths.map { it.toString() }); onClose() },
        pickPicture = vm::pickPortalPicture,
        saveQr = vm::saveQrPicture,
    )

/**
 * A send, in the state it is in: written (the draft: name, message, picture, one zip, how long),
 * going up (each file and where it went), or done (the message and picture as the receiver sees
 * them, the QR, the link, and every item with its own Open location). The same sheet from the
 * Portal page, from sending in Filet, and over another app by [PortalShareTarget], which has no
 * file list to open a place in, so [openPlace] is null there and Open location is not offered.
 *
 * [pickPicture] is the draft's "Add a picture, GIF or video": always Filet's own picker, through
 * the pane inside Filet and through [dev.niccc2007.filet.pick.FiletPick] over another app, never
 * the system's. The sheet keeps what was typed in the draft first, since it may leave the screen
 * while the picker is up.
 */
@Composable
fun PortalSendSheet(
    portal: Portal,
    copyText: (text: String, message: String) -> Unit,
    id: Long,
    onClose: () -> Unit,
    openPlace: ((List<VPath>) -> Unit)? = null,
    pickPicture: (id: Long) -> Unit,
    saveQr: ((png: ByteArray, name: String) -> Unit)? = null,
) {
    val sends by portal.sends.collectAsState()
    val s = sends.firstOrNull { it.id == id } ?: run { LaunchedEffect(id) { onClose() }; return }
    when {
        s.draft -> ComposeSheet(portal, s, onClose, pickPicture)
        s.running -> SendingSheet(portal, s, onClose)
        else -> ReadySheet(portal, s, copyText, onClose, openPlace, saveQr)
    }
}

// ── writing a send ──

/**
 * The send before anything goes up: its name (filled in from the first item), a message, one
 * picture, GIF or video, what goes, one zip or not with what that costs, and how long it is kept.
 * Any way out but Send drops the draft: nothing was uploaded, so nothing is left.
 */
@Composable
private fun ComposeSheet(portal: Portal, s: PortalSend, onClose: () -> Unit, pickPicture: (Long) -> Unit) {
    val colors = Filet.colors
    val keep by portal.keep.collectAsState()
    val hostsOn by portal.hosts.collectAsState()
    val scatter by portal.scatter.collectAsState()
    var name by remember(s.id) { mutableStateOf(s.name) }
    // From the draft, so they come back as they were after the sheet stepped aside for a pick.
    var message by remember(s.id) { mutableStateOf(s.message) }
    var oneZip by remember(s.id) { mutableStateOf(s.oneZip) }
    val attaching = s.adding
    val drop = { portal.discard(s.id); onClose() }
    val usable = remember(hostsOn, keep) { portal.usable() }
    val counting = s.files.any { it.size < 0 }
    val folders = s.files.count { it.folder }
    val loose = s.files.size - folders
    Dlg(drop) {
        DlgHeader(
            FiletIcons.Share, "Send with Filet Portal",
            sub = listOfNotNull(
                folders.takeIf { it > 0 }?.let { plural(it, "folder", "folders") },
                loose.takeIf { it > 0 }?.let { plural(it, "file", "files") },
            ).joinToString(" and ") + if (counting) " · counting…" else " · ${humanSize(s.total)}",
        )
        DlgBody {
            DlgField("Name", name, { name = it.take(PortalManifest.MAX_NAME) })
            DlgField("Message", message, { message = it.take(PortalManifest.MAX_MESSAGE) }, hint = "Optional, shown with the files", singleLine = false)
            val a = s.attachment
            if (a != null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 13.dp).clip(RoundedCornerShape(11.dp)).background(colors.sunken).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AttachmentThumb(a.path, a.size, 44)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.name, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${humanSize(a.size)} · shown beside the message", fontSize = 10.5.sp, color = colors.fg3)
                    }
                    SmallBtn("Remove") { portal.detach(s.id) }
                }
            } else {
                DlgAction(
                    FiletIcons.Image,
                    if (attaching) "Adding…" else "Add a picture, GIF or video",
                    sub = "Shown beside the message · up to ${humanSize(PortalAttach.MAX)}",
                    enabled = !attaching,
                ) {
                    portal.keepDraft(s.id, name, message, oneZip)
                    pickPicture(s.id)
                }
            }
            DlgSection("What goes")
            Boxed {
                s.files.take(SHOWN_FILES).forEachIndexed { i, f ->
                    if (i > 0) Rule()
                    FileLine(
                        f.name.removeSuffix(if (f.folder) ".zip" else "\u0000"), f.size,
                        when {
                            f.folder && f.size < 0 -> "folder · counting…"
                            f.folder -> "folder · ${plural(f.inside, "file", "files")} · ${humanSize(f.size)}"
                            else -> humanSize(f.size)
                        },
                        folder = f.folder,
                    )
                }
            }
            if (s.files.size > SHOWN_FILES) DlgCaption("and ${s.files.size - SHOWN_FILES} more")
            if (s.files.size > 1 || folders > 0) {
                Spacer(Modifier.height(10.dp))
                val pieces = PortalRules.pieces(s.total, usable, scatter)
                DlgTick(
                    oneZip, "Pack everything into one zip",
                    sub = if (!oneZip) "Off: each folder goes as its own zip, files go loose."
                    else if (pieces > 1) "On: one ${humanSize(s.total)} zip, which goes up in $pieces pieces, since no host on takes that much in one."
                    else "On: one ${humanSize(s.total)} zip, named “${PortalRules.zipName(name)}”.",
                ) { oneZip = !oneZip }
            }
            DlgSection("Keep for")
            KeepChips(keep) { portal.setKeep(it) }
            // Exactly that long, on every host it goes to: the time picks the hosts (PortalHost).
            val offHosts = PortalHost.offered.filter { it.keeps(keep) && it !in hostsOn }
            if (usable.isNotEmpty()) {
                DlgCaption(
                    "${usable.joinToString(" and ") { it.label }} ${if (usable.size == 1) "keeps" else "keep"} files exactly " +
                        "${Portal.keptLabel(keep).removePrefix("for ")}. Anyone with the link or the QR can download these " +
                        if (keep == NO_END) "for as long as the link is kept." else "until then.",
                )
            } else {
                // The sheet's one banner: why nothing can go for this time.
                val only = offHosts.joinToString(" and ") { it.label }
                val time = Portal.keptLabel(keep)
                DlgWarn(
                    if (offHosts.isNotEmpty()) "Only $only keeps files $time. Turn it on under Hosts, on the Portal page."
                    else "No host keeps files $time. Pick another time.",
                )
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = drop)
            DlgBtn("Send", BtnKind.PRIMARY, enabled = usable.isNotEmpty() && !attaching) {
                portal.start(s.id, name, message, oneZip)
            }
        }
    }
}

// ── going up ──

/** While it goes up: how far, each file and where it went, and Cancel (which asks) or Minimize. */
@Composable
private fun SendingSheet(portal: Portal, s: PortalSend, onClose: () -> Unit) {
    val colors = Filet.colors
    var asking by remember(s.id) { mutableStateOf(false) }
    // Ticks once a second while it runs, so the time left moves between progress updates.
    val now by produceState(System.currentTimeMillis(), s.running) {
        while (s.running) { value = System.currentTimeMillis(); delay(1000) }
    }
    val frac = if (s.total > 0) (s.doneBytes.toFloat() / s.total).coerceIn(0f, 1f) else 0f
    val left = PortalProgress.left(s.doneBytes, s.total, now - s.at)
    val doneFiles = s.upCount
    Dlg(onClose) {
        DlgHeader(
            FiletIcons.Share, "Sending “${s.title}”",
            // PROSE OK: figures, not prose.
            sub = "$doneFiles of ${plural(s.files.size, "file", "files")} · ${humanSize(s.doneBytes)} of ${humanSize(s.total)}" + (left?.let { " · $it" } ?: ""),
        )
        DlgBody {
            Bar(frac, 7.dp)
            Spacer(Modifier.height(10.dp))
            Boxed {
                PortalRows.order(s.files.size, s.running && s.packed.isEmpty(), s.going.keys, s.up, s.files.indices.filter { s.files[it].failed }.toSet())
                    .take(SHOWN_FILES).forEachIndexed { n, i ->
                        if (n > 0) Rule()
                        SentLine(s, i, s.files[i])
                    }
            }
            if (s.files.size > SHOWN_FILES) DlgCaption("and ${s.files.size - SHOWN_FILES} more")
            if (s.doing.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = colors.accent, strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(9.dp))
                    Text(s.doing, fontSize = 11.sp, color = colors.fg2, lineHeight = 15.sp)
                }
            }
            DlgCaption("Leaving this sheet keeps the send going in Activity.")
        }
        DlgFooter {
            DlgBtn("Cancel") { asking = true }
            DlgBtn("Minimize", BtnKind.PRIMARY, onClick = onClose)
        }
    }
    if (asking) {
        Dlg({ asking = false }) {
            DlgHeader(FiletIcons.Close, "Cancel “${s.title}”?", sub = "$doneFiles of ${plural(s.files.size, "file", "files")} already went up", tone = DlgTone.BAD)
            DlgBody {
                Text("Nothing gets a link. What went up is left unreadable on the hosts until they expire it.", fontSize = 12.5.sp, lineHeight = 18.sp, color = colors.fg2)
            }
            DlgFooter {
                DlgBtn("Keep sending") { asking = false }
                DlgBtn("Cancel it", BtnKind.DANGER) { portal.cancel(s.id); asking = false }
            }
        }
    }
}

/**
 * One item of a send, with how it is going: sent and where, on its way with its own bar and its
 * host, or waiting. Several are on their way at once (PortalUpload.AT_ONCE).
 */
@Composable
private fun SentLine(s: PortalSend, i: Int, f: SentFile) {
    val going = if (s.running && s.packed.isEmpty()) s.going[i] else null
    val state = when {
        f.failed -> "didn't go: every host refused it"
        !s.running -> humanSize(f.size) + if (f.hosts.isNotEmpty()) " · " + f.hosts.joinToString() else ""
        s.packed.isNotEmpty() -> humanSize(f.size) + " · in the zip"
        i in s.up -> humanSize(f.size) + " · sent"
        going != null -> "${humanSize(going.done.coerceIn(0L, f.size))} of ${humanSize(f.size)} · ${going.line}"
        else -> humanSize(f.size) + " · waiting"
    }
    FileLine(
        f.name, f.size, state,
        bad = f.failed,
        done = !f.failed && (if (s.running) i in s.up && s.packed.isEmpty() else s.link.isNotEmpty()),
        bar = if (going != null && f.size > 0) (going.done.toFloat() / f.size).coerceIn(0f, 1f) else null,
    )
}

// ── the link ──

/**
 * The finished send: the message and picture as the receiver sees them, the QR with the facts
 * beside it, the link, and every item with its own Open location (a folder opens its parent with
 * it selected; something moved or deleted since says "Not there any more"; something shared in
 * from another app has none). A warning line only when something failed.
 */
@Composable
private fun ReadySheet(
    portal: Portal,
    s: PortalSend,
    copyText: (String, String) -> Unit,
    onClose: () -> Unit,
    openPlace: ((List<VPath>) -> Unit)?,
    saveQr: ((png: ByteArray, name: String) -> Unit)?,
) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    val live = s.link.isNotEmpty()
    // The code's large view and Share again are steps this sheet turns into; Back returns from them.
    var large by remember(s.id) { mutableStateOf(false) }
    var again by remember(s.id) { mutableStateOf(false) }
    val r = s.report
    Dlg({ if (large) large = false else if (again) again = false else onClose() }) {
        if (again && live) {
            AgainStep(portal, s, onBack = { again = false }, onDone = onClose)
            return@Dlg
        }
        if (large && live) {
            QrLargeStep(
                QrShown(
                    s.link, FiletIcons.Share, s.title, "Portal link",
                    caption = when {
                        s.expires == NO_END -> "Anyone with this picture can open these files. They have no end date."
                        s.expires > now -> "Anyone with this picture can open these files until ${until(s.expires, now)}."
                        else -> "This link has expired."
                    },
                    saveName = "Portal - " + s.title,
                ),
                onBack = { large = false },
                onSave = saveQr,
            )
            return@Dlg
        }
        DlgHeader(
            FiletIcons.Share, s.title,
            sub = filesLine(s) + if (live) " · ${lasts(s.expires, now)}" else "",
            tone = if (!live) DlgTone.WARN else DlgTone.NORMAL,
        )
        DlgBody {
            // One banner: a send with no link, what its last check found gone, or the files of a
            // live one that did not go.
            val warn = when {
                !live -> s.error.ifEmpty { "This send has no link." }
                r != null && !r.running && PortalCheck.headline(r) != null -> PortalCheck.headline(r)
                s.failed.isNotEmpty() -> "${plural(s.failed.size, "file", "files")} didn't go: ${s.failed.joinToString { it.name }}"
                else -> null
            }
            warn?.let { DlgWarn(it) }
            MessageBlock(s.message, s.attachment?.let { it.path to it.size })
            if (live) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TappableQr(s.link, Modifier.size(124.dp)) { large = true }
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val on = s.files.flatMap { it.hosts }.distinct()
                        // Each host with its time. Every host of a send keeps the same time now;
                        // an older send's is its shortest host's, and says nothing more.
                        val kept = PortalRules.keptFor(s.at, s.expires)?.let { " · " + Portal.keepLabel(it).lowercase() }.orEmpty()
                        if (on.isNotEmpty()) DlgFact(if (on.size > 1) "Scattered over" else "Kept on", on.joinToString(", ") + kept)
                        DlgFact("Sealed", "only the link opens it")
                        DlgFact(
                            "Time left",
                            when {
                                s.expires == NO_END -> "no end date"
                                s.expires > now -> PortalRules.timeLeft(s.expires - now)
                                else -> "expired"
                            },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                DlgCopyBox(s.link) { copyText(s.link, "Link copied") }
            }
            if (live && r != null && r.lists.isNotEmpty()) {
                DlgSection("The list of files", action = if (r.running) "Checking" else "Checked ${until(r.at, now)} · ${PortalCheck.took(r.ms)}")
                Boxed { CheckLine("The file list", PortalCheck.list(r)) }
            }
            DlgSection(
                "What was sent",
                action = if (!live) null else if (r == null) "Check" else "Check again",
                busy = live && r?.running == true,
                onAction = { portal.checkSend(s.id) },
            )
            val sentOk = s.files.filterNot { it.failed }
            if (!live || r == null || r.files.isEmpty()) {
                Boxed {
                    s.files.take(SHOWN_FILES).forEachIndexed { i, f ->
                        if (i > 0) Rule()
                        PlacedLine(portal, f, openPlace)
                    }
                }
                if (s.files.size > SHOWN_FILES) DlgCaption("and ${s.files.size - SHOWN_FILES} more")
            } else {
                // A row each for what is wrong and the first few that are fine; the rest share one.
                val (single, tail) = PortalCheck.rows(r.files)
                val matched = s.packed.isEmpty() && sentOk.size == r.files.size
                Boxed {
                    single.forEachIndexed { k, i ->
                        if (k > 0) Rule()
                        val v = PortalCheck.file(r.files[i])
                        if (matched) PlacedLine(portal, sentOk[i], openPlace, v) else CheckLine(r.files[i].name, v)
                    }
                    if (tail.isNotEmpty()) {
                        if (single.isNotEmpty()) Rule()
                        CheckLine("${r.files[tail[0]].name} … and ${tail.size - 1} more", PortalCheck.tail(r.files, tail))
                    }
                    r.attachment?.let { a ->
                        Rule()
                        CheckLine("The picture with the message", PortalCheck.file(a))
                    }
                }
                if (s.failed.isNotEmpty()) DlgCaption("Didn't go, so not in the link: ${s.failed.joinToString { it.name }}")
            }
            if (s.packed.isNotEmpty()) DlgCaption("Packed into one zip, “${s.packed}”: the list above is what went into it.")
        }
        // Share again takes Share link's place once something is gone: a link with pieces
        // gone is not worth sharing.
        val gone = live && r != null && !r.running && r.anyGone
        DlgFooter {
            if (!s.running && !gone && (s.failed.isNotEmpty() || !live)) {
                DlgBtn("Send again", fill = false) { portal.resend(s, all = !live); onClose() }
            }
            if (live) {
                if (gone) DlgBtn("Share again") { again = true } else DlgBtn("Share link") { shareLink(ctx, s) }
                DlgCopyBtn("Copy link") { copyText(s.link, "Link copied") }
            }
            DlgBtn("Done", BtnKind.PRIMARY, onClick = onClose)
        }
    }
}

/**
 * Share again, as the step the send's sheet turns into: Only what's gone when it can be done
 * ([Portal.againFor]), with what it sends and until when, and Everything again. When only what is
 * gone cannot go, the warning says why and Everything again is the one answer.
 */
@Composable
private fun ColumnScope.AgainStep(portal: Portal, s: PortalSend, onBack: () -> Unit, onDone: () -> Unit) {
    val colors = Filet.colors
    val now = System.currentTimeMillis()
    val keep by portal.keep.collectAsState()
    val a by produceState<PortalCheck.Again?>(null, s.report) { value = portal.againFor(s) }
    var only by remember(a) { mutableStateOf(a?.onlyGone == true) }
    DlgHeader(FiletIcons.Refresh, "Share “${s.title}” again?", sub = "A new link: the old one can't be mended", tone = DlgTone.WARN, onClose = onBack)
    DlgBody {
        val x = a
        if (x == null) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = colors.accent, strokeWidth = 1.5.dp)
                Spacer(Modifier.width(10.dp))
                Text("Looking at what is still on this phone", fontSize = 12.sp, color = colors.fg2)
            }
        } else {
            if (x.onlyGone) {
                DlgOption(only, "Only what's gone", PortalCheck.againLine(x, humanSize(x.bytes), if (s.expires == NO_END) null else until(s.expires, now))) { only = true }
            } else {
                DlgWarn("Only what's gone can't be sent: ${x.why.replaceFirstChar { it.lowercase() }}")
            }
            DlgOption(
                !only || !x.onlyGone,
                "Everything again",
                "All ${plural(s.files.size, "file", "files")} go up (${humanSize(s.total)}), kept ${Portal.keptLabel(keep)}" +
                    (if (keep == NO_END) "." else " from now.") + " This send leaves the list.",
            ) { only = false }
            DlgCaption("The old link stops being useful once pieces are gone; send the new one to whoever had it.")
        }
    }
    DlgFooter {
        DlgBtn("Cancel", onClick = onBack)
        DlgBtn("Share again", BtnKind.PRIMARY, enabled = a != null) {
            portal.shareAgain(s, onlyGone = only && a?.onlyGone == true)
            onDone()
        }
    }
}

/** A row of a check's report that is not one sent item: the list of files, the rest, the picture. */
@Composable
private fun CheckLine(name: String, v: PortalCheck.Verdict) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(v.line, fontSize = 10.5.sp, color = lineInk(v), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        VerdictMark(v)
    }
}

/** A verdict's tag, or the spinner while it is being worked out (FILET-STANDARD §7, Tag). */
@Composable
internal fun VerdictMark(v: PortalCheck.Verdict?) {
    val tag = v?.tag
    if (v == null || tag == null) {
        CircularProgressIndicator(Modifier.size(14.dp), color = Filet.colors.accent, strokeWidth = 1.5.dp)
    } else {
        dev.niccc2007.filet.ui.tabs.FiletTag(
            tag,
            when (v.tone) {
                PortalCheck.Tone.GOOD -> dev.niccc2007.filet.ui.tabs.TagTone.GOOD
                PortalCheck.Tone.WARN -> dev.niccc2007.filet.ui.tabs.TagTone.WARN
                PortalCheck.Tone.BAD -> dev.niccc2007.filet.ui.tabs.TagTone.BAD
            },
        )
    }
}

@Composable
private fun lineInk(v: PortalCheck.Verdict) = when (v.lineTone) {
    PortalCheck.Tone.BAD -> Filet.colors.bad
    PortalCheck.Tone.WARN -> Filet.colors.warn
    else -> Filet.colors.fg3
}

/**
 * An item of a finished send, with where it came from and its Open location. After a check, [v]
 * is what was found: its line replaces the facts, and its tag sits above Open location.
 */
@Composable
private fun PlacedLine(portal: Portal, f: SentFile, openPlace: ((List<VPath>) -> Unit)?, v: PortalCheck.Verdict? = null) {
    val colors = Filet.colors
    val path = remember(f.path) { f.path.takeIf { it.isNotEmpty() }?.let { runCatching { VPath.parse(it) }.getOrNull() } }
    val sharedIn = path != null && portal.sharedIn(path)
    val there by produceState<Boolean?>(null, path) { value = if (path == null || sharedIn) null else portal.exists(path) }
    val from = when {
        f.path.isEmpty() -> "from the Locker"
        sharedIn -> "shared in from another app"
        else -> path?.parent?.let { it.name.ifEmpty { it.path } } ?: ""
    }
    val detail = listOfNotNull(
        if (f.folder) "folder" + if (f.inside > 0) " · ${plural(f.inside, "file", "files")}" else "" else null,
        from.takeIf { it.isNotEmpty() },
        humanSize(f.size),
    ).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        KindIcon(f.name, f.folder)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            dev.niccc2007.filet.browser.ListNameText(f.name.removeSuffix(if (f.folder) ".zip" else "\u0000"), MaterialTheme.colorScheme.onSurface, startSp = 12.5f)
            if (v != null) Text(v.line, fontSize = 10.5.sp, color = lineInk(v), maxLines = 2, overflow = TextOverflow.Ellipsis)
            else Text(detail, fontSize = 10.5.sp, color = if (f.failed) colors.bad else colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (v != null) Box(Modifier.padding(start = 8.dp)) { VerdictMark(v) }
            when {
                openPlace == null || path == null || sharedIn -> Unit
                there == false -> Text("Not there any more", fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.padding(start = 8.dp))
                there == true -> Text(
                    "Open location", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                    modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).clickable { openPlace(listOf(path)) }.padding(horizontal = 4.dp, vertical = 3.dp),
                )
            }
        }
    }
}

// ── receiving ──

/**
 * A Portal link opened in Filet: the sender's name for it, the message and picture, ticks per
 * file with sizes, where to save, and Download. Only the list of files is fetched to show this
 * (a few hundred bytes); the files themselves wait for Download. While the list is on its way the
 * sheet says which host it is asking and for how long, so a slow host reads as a slow host.
 */
@Composable
fun PortalReceiveSheet(vm: BrowserViewModel, link: PortalLink, onClose: () -> Unit) {
    val portal = vm.portal
    var manifest by remember(link) { mutableStateOf<PortalManifest?>(null) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    var asking by remember(link) { mutableStateOf<List<String>>(emptyList()) }
    var chosen by remember(link) { mutableStateOf<Set<Int>?>(null) }
    val into by vm.portalInto.collectAsState()
    val started = remember(link) { System.currentTimeMillis() }
    LaunchedEffect(link) {
        runCatching { portal.look(link) { asking = it } }
            .onSuccess { manifest = it }
            .onFailure { problem = it.message ?: "These files could not be opened." }
    }
    val m = manifest
    val waited by produceState(0L, m, problem) {
        while (m == null && problem == null) { value = (System.currentTimeMillis() - started) / 1000; delay(1000) }
    }
    val picture by produceState<VPath?>(null, m) { value = m?.let { portal.attachment(link, it) } }
    val colors = Filet.colors
    val now = System.currentTimeMillis()
    Dlg(onClose) {
        DlgHeader(
            FiletIcons.Download,
            when {
                m == null -> "Filet Portal"
                m.name.isNotEmpty() -> "“${m.name}”" + if (m.from.isNotEmpty()) " from ${m.from}" else ""
                else -> "Files from ${m.from.ifEmpty { "a Filet" }}"
            },
            sub = when {
                m == null -> "Files sent over the internet"
                m.expires in 1..now -> "via Filet Portal · may have expired"
                else -> "via Filet Portal · ${lasts(m.expires, now)}"
            },
            tone = if (problem != null) DlgTone.WARN else DlgTone.NORMAL,
        )
        DlgBody {
            when {
                problem != null -> DlgWarn(problem!!)
                m == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = colors.accent, strokeWidth = 2.dp)
                    Text(
                        (if (asking.isEmpty()) "Opening the list of files" else "Asking ${asking.distinct().joinToString(" and ")} for the list of files") +
                            if (waited >= 2) " · ${waited}s" else "…",
                        fontSize = 12.sp, color = colors.fg2, lineHeight = 16.sp,
                    )
                }
                else -> {
                    MessageBlock(m.message, picture?.let { it.path to (m.attachment?.size ?: 0L) }, waiting = m.attachment != null && picture == null)
                    val picked = chosen ?: m.files.indices.toSet()
                    val several = m.files.size > 1
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        Text("FILES", fontSize = 9.5.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold, color = colors.fg3, modifier = Modifier.weight(1f))
                        if (several) {
                            Text(
                                "All", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { chosen = m.files.indices.toSet() }.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                            Text("·", fontSize = 11.sp, color = colors.fg3)
                            Text(
                                "None", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { chosen = emptySet() }.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Boxed {
                        m.files.take(SHOWN_FILES).forEachIndexed { i, f ->
                            if (i > 0) Rule()
                            FileLine(
                                f.name, f.size,
                                humanSize(f.size) + if (f.inside > 0) " · ${plural(f.inside, "file", "files")}" else "",
                                picked = if (several) i in picked else null,
                                onClick = if (several) ({ chosen = if (i in picked) picked - i else picked + i }) else null,
                            )
                        }
                    }
                    if (m.files.size > SHOWN_FILES) DlgCaption("and ${m.files.size - SHOWN_FILES} more, in or out with All and None")
                    Spacer(Modifier.height(4.dp))
                    val other = into?.let { it.name.ifEmpty { it.toString() } }
                    ChipRow(
                        "Save to",
                        listOfNotNull("Filet/Received", other, "Choose folder…"),
                        other ?: "Filet/Received",
                    ) { pickedChip ->
                        when (pickedChip) {
                            "Filet/Received" -> vm.setPortalInto(null)
                            "Choose folder…" -> vm.pickPortalFolder()
                            else -> Unit
                        }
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
                    if (m.files.size == 1) "Download · ${humanSize(some.total)}" else "Download ${some.files.size} · ${humanSize(some.total)}",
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

// ── parts ──

/** The message as the receiver sees it, with the picture beside it. Nothing when there is neither. */
@Composable
private fun MessageBlock(message: String, picture: Pair<String, Long>?, waiting: Boolean = false) {
    if (message.isEmpty() && picture == null && !waiting) return
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(11.dp)).background(colors.sunken).padding(9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (picture != null) {
            AttachmentThumb(picture.first, picture.second, if (message.isEmpty()) 160 else 72)
            if (message.isNotEmpty()) Spacer(Modifier.width(10.dp))
        } else if (waiting) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(colors.raised), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(16.dp), color = colors.accent, strokeWidth = 1.5.dp)
            }
            if (message.isNotEmpty()) Spacer(Modifier.width(10.dp))
        }
        if (message.isNotEmpty()) {
            Text(
                message, fontSize = 12.5.sp, fontStyle = FontStyle.Italic, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f),
            )
        }
    }
}

/** A picture, GIF or video kept on this phone, drawn as its thumbnail. */
@Composable
private fun AttachmentThumb(path: String, size: Long, sizeDp: Int) {
    val node = remember(path) { VNode(VPath.of("local", path.replace('\\', '/')), isDir = false, size = size, mtime = 0) }
    Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp)).background(Filet.colors.raised)) {
        FileThumb(node, sizeDp.dp, Filet.colors.fg2, Modifier.size(sizeDp.dp))
    }
}

@Composable
private fun KindIcon(name: String, folder: Boolean) {
    Icon(
        if (folder) FiletIcons.Folder else FileKind.of(VNode(VPath.of("local", "/" + name), isDir = false, size = 0, mtime = 0)).icon,
        null, tint = Filet.colors.fg2, modifier = Modifier.size(16.dp),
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
    folder: Boolean = false,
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
        KindIcon(name, folder)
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

/** The thin line between the lines of a [Boxed] list. */
@Composable
private fun Rule() {
    HorizontalDivider(thickness = 1.dp, color = Filet.colors.fg3.copy(alpha = 0.22f))
}

/**
 * How many items a sheet lists one by one. A send can hold thousands; the ones past this are
 * named as a count.
 */
private const val SHOWN_FILES = 200

/**
 * The times a send can be kept, as choice chips that wrap: seven do not fit across a phone. The
 * Portal page's Hosts card and the send's sheet draw the same chips.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun KeepChips(keep: Long, onPick: (Long) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (t in Portal.KEEPS) dev.niccc2007.filet.ui.dialogs.DlgChip(Portal.keepLabel(t), t == keep) { onPick(t) }
    }
}

/** Portal's sheets, wherever Filet is. */
@Composable
fun PortalPopups(vm: BrowserViewModel) {
    val shown by vm.portalShown.collectAsState()
    val receiving by vm.portalReceiving.collectAsState()
    // A send's sheet is a pick's caller (its picture, its code's Save image), so it steps aside
    // while the picker is up and comes back when it closes.
    val picking = vm.inAppPick.collectAsState().value != null
    shown?.takeUnless { picking }?.let { PortalSendSheet(vm, it, vm::closePortalSend) }
    receiving?.let { PortalReceiveSheet(vm, it, vm::closePortalReceive) }
}
