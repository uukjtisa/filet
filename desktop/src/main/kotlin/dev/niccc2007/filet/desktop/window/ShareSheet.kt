package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.Shares
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.BtnKind
import dev.niccc2007.filet.desktop.ui.Glyph
import dev.niccc2007.filet.desktop.ui.GlyphButton
import dev.niccc2007.filet.desktop.ui.GlyphIcon
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.PickRequest
import dev.niccc2007.filet.desktop.ui.Txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Which drives a new share begins with. Pure. */
internal object ShareStart {
    /**
     * Every drive but the one the system is on: a whole share of that one hands its programs' keys and
     * passwords to anybody with the code. It can still be ticked.
     */
    fun ticked(roots: List<String>, system: String): Set<String> = roots.filterNot { Shares.samePath(it, system) }.toSet()

    fun system(): String = (System.getenv("SystemDrive") ?: "").ifBlank { "/" }
}

/** A drive that can be shared whole. Not those that are somebody else's: other PCs' and phones'. */
private class Whole(val path: String, val fixed: Boolean) {
    companion object {
        /** Asks nothing of the drives themselves: one whose phone went quiet answers after a minute, or never. */
        fun all(): List<Whole> = File.listRoots().orEmpty().mapNotNull {
            when (if (Platform.current == Platform.WINDOWS) Kernel32.INSTANCE.GetDriveType(it.path) else WinBase.DRIVE_FIXED) {
                WinBase.DRIVE_FIXED -> Whole(it.path, fixed = true)
                WinBase.DRIVE_REMOVABLE -> Whole(it.path, fixed = false)
                else -> null
            }
        }
    }
}

/** Offers this PC to other devices: whole drives, or under More options only some folders. */
@Composable
internal fun ShareSheet(tool: Tool, shares: List<Share>, pick: (PickRequest) -> Unit, close: () -> Unit) {
    var drives by remember { mutableStateOf<List<Whole>?>(null) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var more by remember { mutableStateOf(false) }
    var some by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(emptyList<String>()) }
    var why by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun shared(path: String) = shares.any { Shares.samePath(it.path, path) }

    // Total and free, each as its drive answers. A card reader with nothing in it has no size.
    val sizes = remember { mutableStateMapOf<String, Pair<Long, Long>>() }

    LaunchedEffect(Unit) {
        val found = withContext(Dispatchers.IO) { Whole.all() }
        ticked = ShareStart.ticked(found.filter { it.fixed }.map { it.path }, ShareStart.system()).filterNot(::shared).toSet()
        drives = found
        for (d in found) launch(Dispatchers.IO) { File(d.path).let { sizes[d.path] = it.totalSpace to it.usableSpace } }
    }
    fun choose(at: Int?) = pick(PickRequest("Share a folder", "Share this folder", at?.let(folders::get)) { f ->
        folders = (if (at == null) folders + f.path else folders.mapIndexed { i, old -> if (i == at) f.path else old }).distinct()
    })

    val chosen = if (some) folders else ticked.toList()
    SheetFrame {
        Txt("Share this PC", 16, bold = true)
        Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (drives == null) Txt("Reading...", 13, Ink.muted)
            for (d in drives.orEmpty()) {
                val already = shared(d.path)
                val size = sizes[d.path]
                if (!d.fixed && !already && (size == null || size.first == 0L)) continue
                Choice(
                    Glyph.DRIVE, d.path.trimEnd('\\').ifEmpty { "/" }, if (already) "Already shared" else size?.let { (all, free) -> "${Probe.size(all - free)} of ${Probe.size(all)} used" }.orEmpty(),
                    on = already || (!some && d.path in ticked), enabled = !already,
                ) {
                    ticked = if (some) setOf(d.path) else if (d.path in ticked) ticked - d.path else ticked + d.path
                    some = false
                }
            }
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).clickable { more = !more }.padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Txt(if (more) "⌄" else "›", 13, Ink.muted)
                Txt("More options", 13, Ink.dim)
            }
            if (more) {
                Choice(Glyph.FOLDER, "Only some folders", "", on = some) { some = !some }
                if (some) {
                    folders.forEachIndexed { i, f ->
                        Choice(Glyph.FOLDER, f, "", on = false, inner = true, onDrop = if (folders.size > 1) ({ folders = folders - f }) else null) { choose(i) }
                    }
                    Choice(Glyph.PLUS, "Add a folder", "", on = false, inner = true, ink = Ink.accent) { choose(null) }
                }
            }
        }
        why?.let { Txt(it, 12.5, Ink.warn) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            Btn("Cancel", kind = BtnKind.GHOST) { close() }
            Btn("Share", primary = true, enabled = chosen.isNotEmpty() && !busy) {
                busy = true
                tool.addShares(chosen.filterNot(::shared)) { w -> busy = false; why = w; if (w == null) close() }
            }
        }
    }
}

@Composable
private fun Choice(
    glyph: Glyph, name: String, note: String, on: Boolean, enabled: Boolean = true, inner: Boolean = false, ink: Color = Ink.text,
    onDrop: (() -> Unit)? = null, onClick: () -> Unit,
) {
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    val shape = RoundedCornerShape(9.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = if (inner) 22.dp else 0.dp).alpha(if (enabled) 1f else 0.6f).clip(shape)
            .background(if (on) Color(0xFF1F3640) else if (hot && enabled) Ink.btn else Ink.bg).border(1.dp, if (on) Ink.primary else Ink.edge, shape)
            .hoverable(hover).clickable(enabled = enabled, onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(glyph, if (ink == Ink.text) Ink.dim else ink)
        Txt(name, 13, ink, oneLine = true, modifier = Modifier.weight(1f))
        if (note.isNotEmpty()) Txt(note, 12, Ink.muted, oneLine = true)
        if (onDrop != null) GlyphButton(Glyph.CLOSE, "Remove", onClick = onDrop)
        else if (on) GlyphIcon(Glyph.DONE, Ink.accent) else Spacer(Modifier.width(15.dp))
    }
}
