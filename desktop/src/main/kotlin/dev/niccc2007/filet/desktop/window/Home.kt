package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.Shares
import dev.niccc2007.filet.desktop.core.Shown
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.desktop.promo.PcPromoHost
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.FolderPicker
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.NetCheck
import dev.niccc2007.filet.desktop.ui.PickRequest
import dev.niccc2007.filet.desktop.ui.Txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Which question is open, over which row. */
internal sealed interface Sheet {
    val id: String
    data class Mount(override val id: String) : Sheet
    data class Letter(override val id: String) : Sheet
    data class Edit(override val id: String) : Sheet
}

/** Everything under the title bar: the dashboard, or Settings in its place, and the sheets over either. */
@Composable
internal fun Home(tool: Tool, shown: Shown) {
    val peers by tool.peers.collectAsState()
    val known by tool.known.collectAsState()
    val views by tool.mounts.collectAsState()
    val swept by tool.swept.collectAsState()
    val shares by tool.shares.collectAsState()
    // Saved devices stay listed while offline; a share on the network never mounted here follows.
    val rows = remember(peers, known, views, swept) { MountModel.rows(known, MountModel.seen(peers, swept), views.map { it.attached }) }
    var settings by remember { mutableStateOf<String?>(null) }
    // The tray opens the window on a page of its own choosing.
    LaunchedEffect(shown.n) { if (shown.up) settings = shown.page }
    // Held here by row id, so a sheet's row is the live one and goes when its device does.
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var picking by remember { mutableStateOf<PickRequest?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    val networks = rememberNetworks()

    Box(Modifier.fillMaxSize()) {
        val page = settings
        if (page != null) SettingsPage(tool, rows, networks, page) { settings = null }
        else Dashboard(tool, rows, networks, onSettings = { settings = "" }, pick = { picking = it }, onShare = { sharing = true }, onEditShare = { editing = it }, open = { sheet = it })

        sheet?.let { s ->
            val row = rows.firstOrNull { it.id == s.id }
            if (row == null) sheet = null
            else Scrim {
                when (s) {
                    is Sheet.Mount -> MountSheet(row, rows, tool) { sheet = null }
                    is Sheet.Letter -> LetterSheet(row, rows, tool) { sheet = null }
                    is Sheet.Edit -> DeviceEditSheet(row, tool) { sheet = null }
                }
            }
        }
        editing?.let { path ->
            val s = shares.firstOrNull { Shares.samePath(it.path, path) }
            if (s == null) editing = null else Scrim { ShareEditSheet(tool, s) { editing = null } }
        }
        // Under the folder picker, which it opens and which hands its folder back to it.
        if (sharing) Scrim { ShareSheet(tool, shares, pick = { picking = it }) { sharing = false } }
        picking?.let { p -> Scrim { FolderPicker(p) { picking = null } } }
        val clear = shown.up && !shown.small && page == null && sheet == null && editing == null && !sharing && picking == null
        PcPromoHost(clear, still = remember { reduceMotion() })
    }
}

/** Dims the window and holds a sheet in its middle; nothing behind it can be pressed. */
@Composable
internal fun Scrim(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0x9E04080A)).clickable(remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Asked every time, whichever way it was reached: everything the tool does ends with it. */
@Composable
internal fun ShutDownQuestion(onAnswer: (Boolean) -> Unit) = Scrim {
    SheetFrame {
        Txt("Shut down Filet Desktop?", 16, bold = true)
        Txt("Sharing stops and its drives close.", 13, Ink.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { onAnswer(false) }
            Btn("Shut down", kind = BtnKind.WARN) { onAnswer(true) }
        }
    }
}

/**
 * Whether Windows calls this network Private or Public, read when an address changes, every ten
 * seconds for a while after Network settings is pressed, and every ten minutes otherwise. Null until read.
 */
@Composable
private fun rememberNetworks(): List<NetCheck.Profile>? {
    var found by remember { mutableStateOf<List<NetCheck.Profile>?>(null) }
    LaunchedEffect(Unit) {
        if (Platform.current != Platform.WINDOWS) return@LaunchedEffect
        // Starting PowerShell costs an old processor a second or two: not while the window is opening.
        delay(2_500)
        while (true) {
            found = withContext(Dispatchers.IO) { NetCheck.read() }
            withTimeoutOrNull(NetCheck.nextLookMs(System.currentTimeMillis(), NetCheck.lookUntil)) { NetCheck.changes.receive() }
            // Windows writes a network's profile in steps; one read once they've settled.
            delay(2_000)
            while (NetCheck.changes.tryReceive().isSuccess) Unit
        }
    }
    return found
}
