package dev.niccc2007.filet.nearby

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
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
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fast share: one sheet with both ways. The QR on top, a direct link on this phone's own address
 * that any camera downloads at once and Filet's own scanner fetches in Filet; the Filets on this
 * network under it, each a tap to push to. Opening it starts sharing when sharing is off.
 *
 * A locked file asks first, because the key the QR carries opens it without the lock code.
 */
@Composable
fun FastShareSheet(vm: BrowserViewModel, nodes: List<VNode>, onClose: () -> Unit, hidden: Boolean = false) =
    FastShareSheet(vm.nearby, { text, message -> vm.copyText(text, message) }, nodes, onClose, hidden, vm::saveQrPicture)

/**
 * The fast share dialogue with only what it uses, so it can be drawn over another app by
 * [FastShareTarget] as well as inside Filet: the nearby service, and how to copy the link.
 */
@Composable
fun FastShareSheet(
    nearby: NearbyManager,
    copyText: (text: String, message: String) -> Unit,
    nodes: List<VNode>,
    onClose: () -> Unit,
    /**
     * True while Filet's picker is up for the code's Save image. The share's state stays in
     * composition and only the dialogue is not drawn: [NearbyManager.fastShare] makes a new key on
     * every call, so leaving and coming back would print a different code.
     */
    hidden: Boolean = false,
    /** Save image in the code's large view; null over another app, where there is no Filet picker. */
    saveQr: ((png: ByteArray, name: String) -> Unit)? = null,
    /**
     * Over another app: leaving the screen (Home, another app) is a close, as the X is. Inside
     * Filet the dialogue stays up while Filet is away, and is there when it comes back.
     */
    closeOnLeave: Boolean = false,
) {
    val entries = nearby.shared.entries.value
    val locked = remember(nodes) {
        nodes.any { n -> entries.any { e -> e.locked && (e.path == n.path || e.path.contains(n.path)) } }
    }
    var go by rememberSaveable(nodes) { mutableStateOf(!locked) }
    if (!go) {
        Dlg(onClose) {
            DlgHeader(FiletIcons.Lock, "Fast share", tone = DlgTone.WARN, onClose = onClose)
            DlgBody { DlgWarn("You enabled restricted access for this. Fast share bypasses it.") }
            DlgFooter {
                DlgBtn("Cancel", onClick = onClose)
                DlgBtn("Continue", BtnKind.PRIMARY) { go = true }
            }
        }
        return
    }

    // Kept by its key across the dialogue being made again (a rotation), so it is the same share
    // with the same code. Bug identified here: the share was made in a plain `remember`, so a
    // rotation made a second share and left the first handing its files out for a day.
    val fast = rememberSaveable(nodes, saver = fastSaver(nearby)) { nearby.fastShare(nodes) }
    val server by nearby.state.collectAsState()
    val starting by nearby.starting.collectAsState()
    val refusal by nearby.startRefusal.collectAsState()
    val discovery by nearby.discovery.state.collectAsState()
    val link = remember(fast, server.running, server.address, server.port) { nearby.fastLink(fast) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val pushesAll by nearby.fastPushes.collectAsState()
    val pushes = pushesAll[fast.key].orEmpty()
    val seenAll by nearby.fastSeen.collectAsState()
    val seen = seenAll[fast.key].orEmpty()
    val toldAll by nearby.fastAnswers.collectAsState()
    val told = toldAll[fast.key].orEmpty()
    // A clock for the rows that wait: one nobody answered reads as such after ten minutes.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            // every 15 seconds, still there?
            kotlinx.coroutines.delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    DisposableEffect(Unit) {
        if (LocalNetwork.allowed(context)) nearby.startScan()
        onDispose { nearby.stopScan() }
    }
    val colors = Filet.colors
    val title = nodes.singleOrNull()?.name ?: "${nodes.size} files"

    // The X, Back and leaving close the dialogue; the share ends once every phone it went to is
    // done with it (NearbyManager.closeFast), at once when none is. Stop now ends it at once.
    //
    // Bug identified here: every way out ended the share at once, so a phone still taking the
    // files had the next one refused and kept only part of the send. Before that, closing ended
    // nothing and the share ran for a day; neither is what a close means. The scrim does not
    // close it, so a stray tap beside the dialog does not take the dialogue away mid-send.
    var closed by remember(fast) { mutableStateOf(false) }
    val hide = {
        closed = true
        nearby.closeFast(fast.key)
        onClose()
    }
    val stopNow = {
        closed = true
        nearby.stopFast(fast.key)
        onClose()
    }
    // Gone without a close (Filet's screen taken down for good, or left over another app): a
    // close all the same, never a share left running with nothing on screen. A rotation is not.
    val activity = remember(context) { context.activityOf() }
    DisposableEffect(fast.key) {
        onDispose { if (!closed && activity?.isChangingConfigurations != true) nearby.closeFast(fast.key) }
    }
    if (closeOnLeave) {
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(owner, fast.key) {
            val watch = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && !closed && activity?.isChangingConfigurations != true) hide()
            }
            owner.lifecycle.addObserver(watch)
            onDispose { owner.lifecycle.removeObserver(watch) }
        }
    }
    // The large view is a step of this dialogue with its own way back, so Back and its cross
    // return to the share and never close it.
    var large by rememberSaveable(fast.key) { mutableStateOf(false) }
    if (hidden) return
    Dlg({ if (large) large = false else hide() }, dismissOnScrim = false) {
        if (large && link.isNotEmpty()) {
            val what = nodes.singleOrNull()?.let { "“${it.name}”" } ?: "these ${nodes.size} files"
            QrLargeStep(
                QrShown(
                    link, FiletIcons.Share, title, "Fast share",
                    caption = "Opens $what on this phone, while the share is open.",
                    saveName = "Fast share - $title",
                ),
                onBack = { large = false },
                onSave = saveQr,
            )
            return@Dlg
        }
        DlgHeader(FiletIcons.Share, "Fast share", sub = title, onClose = hide)
        DlgBody {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    link.isNotEmpty() -> TappableQr(link, Modifier.size(196.dp)) { large = true }
                    // Bug identified here: sharing that stopped by itself (idle) or could not
                    // start left this spinning on "Starting the share…" for as long as it was
                    // open. It says so, and starts again.
                    !starting && !server.running -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.size(196.dp),
                    ) {
                        Text(
                            refusal ?: "Sharing over this network stopped.",
                            fontSize = 12.sp, color = colors.fg2, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(10.dp))
                        androidx.compose.foundation.layout.Row {
                            DlgBtn("Start again", BtnKind.PRIMARY, fill = false) { nearby.startForFast() }
                        }
                    }
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.size(196.dp)) {
                        CircularProgressIndicator(Modifier.size(26.dp), color = colors.accent, strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("Starting the share…", fontSize = 12.sp, color = colors.fg2)
                    }
                }
            }
            if (link.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    link, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg2,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
            DlgCaption(
                (if (nodes.size > 1) "A browser gets one zip; Filet gets the separate files. " else "") +
                    "Same Wi-Fi only. Any camera downloads it at once, with no page and no code; " +
                    "Filet's own scanner saves it to Filet/Received.",
            )
            DlgSection("Filets on this network")
            val peers = discovery.peers
            if (peers.isEmpty()) {
                DlgCaption(
                    if (!LocalNetwork.allowed(context)) "Allow Filet to use this network on the Share page to find Filets nearby."
                    else if (discovery.scanning) "Looking for Filets…" else "No Filets found yet. They show up while Filet is open on them.",
                )
            }
            for (p in peers) {
                val host = NetHost.plain(p.host)
                // Each reply is kept with the address it went to: a phone looked up again at a new
                // address starts over at "Tap to send" rather than wearing the old address's failure.
                val said = pushes[host]?.said
                val heard = seen[host]
                val back = told[host]
                val last = maxOf(nearby.lastHeard(fast.key, host) ?: 0L, pushes[host]?.at ?: 0L)
                // quiet for too long. maybe they're done
                val quiet = said != null && now - last >= FastEnd.WAIT_MS
                DlgPick(
                    FiletIcons.Device,
                    p.label,
                    detail = PushRow.detail(said, heard, p.paired, back, quiet),
                    selected = PushRow.answered(said, heard, back, quiet),
                ) {
                    if (link.isEmpty() || said == PushReply.SENDING) return@DlgPick
                    nearby.forgetAnswer(fast.key, p.host)
                    scope.launch { nearby.push(p, fast) }
                }
            }
        }
        DlgFooter {
            // Phones that just opened Filet, or just left, show at once instead of at the next
            // round. Hidden where the network may not be used: there is nothing to scan with.
            if (LocalNetwork.allowed(context)) {
                DlgBtn("Rescan", fill = false) { nearby.rescan() }
                DlgSpacer()
            }
            // Only while closing would wait for a phone; otherwise the X already ends it at once.
            if (nearby.fastWaits(fast.key, now)) DlgBtn("Stop now", onClick = stopNow)
            DlgCopyBtn("Copy link", BtnKind.PRIMARY, enabled = link.isNotEmpty()) { copyText(link, "Link copied") }
        }
    }
}

/** A fast share kept by its key; one that has ended by the time it is restored is made again. */
private fun fastSaver(nearby: NearbyManager) = androidx.compose.runtime.saveable.Saver<FastShare, String>(
    save = { it.key },
    restore = { nearby.shared.fastByKey(it) },
)

/** The activity this context belongs to, through any wrappers; null outside one. */
private fun android.content.Context.activityOf(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/** The files a push or a scanned share offers: the first six, and where they will land. */
@Composable
private fun OfferedFiles(files: List<PushFile>) {
    for (f in files.take(6)) {
        DlgPick(
            if (f.dir) FiletIcons.Folder else dev.niccc2007.filet.browser.FileKind.of(
                VNode(dev.niccc2007.filet.vfs.VPath.of("local", "/" + f.name), isDir = false, size = f.size, mtime = 0),
            ).icon,
            f.name + if (f.dir) ".zip" else "",
            detail = if (f.size >= 0 && !f.dir) dev.niccc2007.filet.browser.humanSize(f.size) else null,
        ) {}
    }
    if (files.size > 6) DlgCaption("and ${files.size - 6} more")
    DlgCaption(if (files.size == 1) "It goes to Filet/Received." else "They go to Filet/Received.")
}

/**
 * A fast share's QR, read by Filet's scanner: what it holds, and Download or Cancel. Nothing is
 * fetched until Download - a code read by pointing a camera is not a decision to take its files,
 * any more than a push is, and a push asks.
 */
@Composable
fun ScannedShareAsk(vm: BrowserViewModel, link: FastLink.Parsed, onClose: () -> Unit) {
    val inbox = vm.nearby.inbox
    // Unknown until the sharing phone answers; then what it holds, or null when it did not answer.
    var asked by remember(link) { mutableStateOf(false) }
    var peek by remember(link) { mutableStateOf<FastPeek?>(null) }
    LaunchedEffect(link) {
        peek = withContext(Dispatchers.IO) { inbox.peek(link.base, link.key) }
        asked = true
    }
    val p = peek
    val who = p?.device?.ifEmpty { null } ?: link.host
    Dlg(onClose) {
        DlgHeader(
            FiletIcons.Download,
            when {
                p != null -> "$who is sharing " + if (p.files.size == 1) "a file" else "${p.files.size} files"
                asked -> "This share has stopped"
                else -> "A fast share"
            },
            sub = "A Filet on this network",
            onClose = onClose,
        )
        DlgBody {
            when {
                p != null -> OfferedFiles(p.files)
                asked -> DlgCaption("$who is not sharing it any more, or this phone is on a different Wi-Fi.")
                else -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            }
        }
        DlgFooter {
            if (p == null && asked) {
                DlgBtn("Close", onClick = onClose)
                // Nothing answered: find out whether it is the share or the network.
                DlgBtn("Check the network", BtnKind.PRIMARY) {
                    onClose()
                    vm.openNetworkCheck()
                }
            } else if (p == null) {
                DlgBtn("Cancel", onClick = onClose)
            } else {
                DlgBtn("Cancel", onClick = onClose)
                DlgBtn("Download", BtnKind.PRIMARY) {
                    vm.toast(
                        if (inbox.fetch(link.base, link.key, who)) "Downloading to Filet/Received"
                        else "Already downloading this one",
                    )
                    onClose()
                }
            }
        }
    }
}

/** Another Filet asking to pair: the same four digits show on both phones. */
@Composable
fun PairAskDialog(vm: BrowserViewModel, ask: PairAsk) {
    val inbox = vm.nearby.inbox
    Dlg({ inbox.answerPair(ask, false) }) {
        DlgHeader(FiletIcons.Device, "Pair with ${ask.name}?", sub = "Check that both phones show the same code", onClose = { inbox.answerPair(ask, false) })
        DlgBody {
            Text(
                ask.code, fontSize = 30.sp, fontFamily = FontFamily.Monospace, color = Filet.colors.accent,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            DlgCaption("A paired phone can be set to Always accept, and no other phone can borrow its name to do it.")
        }
        DlgFooter {
            DlgBtn("Not this one") { inbox.answerPair(ask, false) }
            DlgBtn("Pair", BtnKind.PRIMARY) {
                inbox.answerPair(ask, true)
                vm.toast("Paired with ${ask.name}")
            }
        }
    }
}

/**
 * Another Filet asking to pair, wherever Filet is. A push asking is not here: it is the incoming
 * card, drawn by [IncomingHost] in the same look as over other apps.
 */
@Composable
fun NearbyPopups(vm: BrowserViewModel) {
    val pairing by vm.nearby.inbox.pairing.collectAsState()
    pairing?.let { PairAskDialog(vm, it) }
}
