package dev.niccc2007.filet.storage

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.VolumeInfo
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.ui.downCue

/**
 * What the strip says, read out of the walk at one moment. Pure figures, no lock held.
 *
 * @param here the folder the strip is about: the one you are in, or the tree's focus.
 * @param measured the whole drive as far as the walk has read it.
 */
data class StripFigures(
    val here: Long?,
    val hereSettled: Boolean,
    val filesRead: Int,
    val measured: Long?,
)

/**
 * The drive bar's four parts, in bytes, and what the legend says about them. Pure.
 *
 * It adds up (round 3, flaw 4): this folder, the other folders Filet measured, what Filet cannot
 * read, and free. Since Android 11 a file manager cannot see the apps or Android/data, so on the
 * phone's own storage the used space less everything measured is named "Apps & system". On any
 * other drive the gap is filesystem overhead and is drawn but not named. The vague "Elsewhere"
 * it replaced said neither.
 */
data class DriveParts(val here: Long, val other: Long, val unread: Long, val free: Long, val total: Long) {
    companion object {
        fun of(f: StripFigures, total: Long?, free: Long?): DriveParts? {
            if (total == null || total <= 0) return null
            val freeB = (free ?: 0L).coerceIn(0L, total)
            val used = total - freeB
            val here = (f.here ?: 0L).coerceIn(0L, used)
            val measured = (f.measured ?: here).coerceIn(here, used)
            return DriveParts(here, measured - here, used - measured, freeB, total)
        }
    }
}

/**
 * A Locker's bar (hub 2da5c2e8bb427938, the approved Lockers mock): what the folder holds by
 * type, the largest [named] kinds each a part and everything else as one. A Locker has no drive
 * of its own, so no free space and nothing Filet cannot read: only what is in it. Pure.
 */
data class KindParts(val named: List<Pair<SizeKind, Long>>, val rest: Long, val total: Long) {
    companion object {
        fun of(kinds: List<Pair<SizeKind, Long>>, named: Int = 3): KindParts? {
            val total = kinds.sumOf { it.second }
            if (total <= 0L) return null
            val top = kinds.filter { it.first != SizeKind.OTHER && it.second > 0L }.sortedByDescending { it.second }.take(named)
            return KindParts(top, total - top.sumOf { it.second }, total)
        }
    }
}

/**
 * The strip along the top of a pane in Disk map: two lines with the drive bar between them
 * (round 3, flaw 1).
 *
 * Line one is this folder's total, its share of the drive, By type and the way out. Line two is
 * what the bar is made of or, while the walk runs, the walk with Stop. The three view chips are
 * gone: "Folders" showed files too, and the look choices live in the view menu and Settings.
 */
@Composable
fun DiskStrip(
    map: DiskMap,
    folder: VPath,
    folderName: String,
    volume: VolumeInfo?,
    /**
     * Inside a Locker, its name, and the strip is about the Locker rather than a drive (hub
     * 2da5c2e8bb427938): the share is of the Locker, the bar is what it holds by type, and there
     * is no walk to watch or repeat, as its own list gives every size at once.
     */
    locker: String? = null,
    /** The list is in Size order, whose rows hold still until the walk ends. */
    sizeOrder: Boolean,
    byType: Boolean,
    onByType: () -> Unit,
    /** The largest files under here, as one list: By type's All files, kept a link of its own. */
    largest: Boolean,
    onLargest: () -> Unit,
    /** The chip line under the drive bar (B4): filter parts, hints, duplicates, changes. */
    chips: (@Composable () -> Unit)? = null,
) {
    val colors = Filet.colors
    val walking by map.walking.collectAsState()
    val rev by map.revision.collectAsState()
    val here = folder.toString()
    val root = map.root.toString()
    // Read off the main thread, as everything from the walk is: the read takes the walk's lock.
    val read by produceState<Pair<String, StripFigures>?>(null, map, rev, here) {
        value = here to withContext(Dispatchers.Default) {
            map.read { m -> StripFigures(m.bytes(here), m.settled(here), m.filesRead, m.bytes(root)) }
        }
    }
    val kinds by produceState<Pair<String, KindParts?>?>(null, map, rev, here, locker) {
        if (locker == null) return@produceState
        value = here to withContext(Dispatchers.Default) { map.read { m -> KindParts.of(m.kinds(here)) } }
    }
    val kindParts = kinds?.takeIf { it.first == here }?.second
    // Figures read for another folder are the moment before this one's arrive: shown as not yet
    // known rather than as this folder's.
    val f = read?.takeIf { it.first == here }?.second
    val parts = f?.let { DriveParts.of(it, volume?.total, volume?.free) }
    val pending = f != null && !f.hereSettled

    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                f?.here?.let { humanSize(it) + if (pending) "+" else "" } ?: "…",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.width(7.dp))
            val share = if (locker != null) DiskOrder.percent(f?.here, f?.measured) else DiskOrder.percent(f?.here, volume?.total)
            val whole = if (locker != null) "“$locker”" else volume?.label ?: "the drive"
            Text(
                folderName + if (share.isEmpty()) "" else " · $share of $whole",
                fontSize = 11.sp,
                color = colors.fg2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Lit, a link reads in the text colour on the accent's quiet fill (round 17, B1). The way
            // out of Disk map is the state bar's Turn off above, not a cross here.
            StripLink("By type", byType, onByType)
            if (locker == null) StripLink("Largest", largest, onLargest)
        }
        if (locker != null) {
            KindBar(kindParts)
            Row(
                Modifier.fillMaxWidth().clipToBounds(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                if (kindParts == null) {
                    LineText(if (walking) "…" else "Nothing in here.", colors.fg3)
                } else {
                    val inks = kindInks()
                    kindParts.named.forEachIndexed { i, (kind, bytes) -> Key(inks[i], kind.label + " " + humanSize(bytes), strong = i == 0) }
                    if (kindParts.rest > 0L) Key(colors.fg3, "Other " + humanSize(kindParts.rest))
                }
            }
            return@Column
        }
        DriveBar(parts, walking)
        // Line two: the walk while it runs, else what the bar is made of.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            when {
                walking -> {
                    val files = "%,d".format(f?.filesRead ?: 0)
                    // A share is read folder by folder over the network, which is slow and costs
                    // the other end something, so the strip says so while it runs.
                    val what = if (volume?.remote == true) "Reading every folder over the network · $files files" else "Measuring · $files files read"
                    LineText(what + if (sizeOrder) " · order settles when done" else "", colors.warn, Modifier.weight(1f))
                    LineAct("Stop") { map.stop() }
                }
                map.stopped -> {
                    LineText("Stopped part way. Sizes with + are at least that.", colors.fg3, Modifier.weight(1f))
                    LineAct("Walk again") { map.walk() }
                }
                else -> {
                    Row(
                        Modifier.weight(1f).clipToBounds(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        if (parts != null) Legend(parts, primary = volume?.removable == null && volume?.remote != true)
                        if (map.unreadable > 0) LineText("${map.unreadable} not readable", colors.fg3)
                    }
                    // A delete is taken off at once, but a move or a download made elsewhere is
                    // not, and the way to catch up is to read the drive again.
                    LineAct("Walk again") { map.walk() }
                }
            }
        }
        chips?.invoke()
    }
}

@Composable
private fun StripLink(text: String, lit: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (lit) MaterialTheme.colorScheme.onSurface else colors.accent,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .then(if (lit) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * The state bar under the toolbar while Disk map is on (approved mock round 17, A2): what the
 * pane is showing and the one way out. Turn off leaves Disk map where you are.
 */
@Composable
fun DiskStateBar(onTurnOff: () -> Unit) {
    val colors = Filet.colors
    val edge = colors.accent.copy(alpha = 0.25f)
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(colors.accent.copy(alpha = 0.12f))
            .drawBehind {
                drawRect(edge, Offset.Zero, Size(size.width, 1.dp.toPx()))
                drawRect(edge, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            }
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(FiletIcons.DiskMap, null, tint = colors.accent, modifier = Modifier.size(13.dp))
        Text("Disk map", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent, maxLines = 1)
        Text(
            "sizes of everything below here",
            fontSize = 10.5.sp,
            color = colors.fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "Turn off",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .border(1.dp, colors.accent.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
                .clickable(onClick = onTurnOff)
                .padding(horizontal = 9.dp, vertical = 3.dp),
        )
    }
}

/** The inks of a Locker's named kinds, largest first: the palette's, so every theme has them. */
@Composable
private fun kindInks(): List<Color> = Filet.colors.let { listOf(it.accent, it.good, it.warn) }

/** A Locker's bar: its kinds side by side, everything else after them. See [KindParts]. */
@Composable
private fun KindBar(parts: KindParts?) {
    val colors = Filet.colors
    val inks = kindInks()
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 2.dp.toPx() }
    Box(
        Modifier
            .padding(top = 7.dp, bottom = 5.dp)
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(colors.high)
            .drawBehind {
                if (parts == null) return@drawBehind
                var x = 0f
                fun part(bytes: Long, ink: Color) {
                    val w = size.width * (bytes.toDouble() / parts.total).toFloat()
                    if (w > gap) drawRect(ink, Offset(x, 0f), Size(w - gap, size.height))
                    x += w
                }
                parts.named.forEachIndexed { i, (_, bytes) -> part(bytes, inks[i]) }
                if (parts.rest > 0L) part(parts.rest, colors.fg3)
            },
    )
}

@Composable
private fun DriveBar(parts: DriveParts?, walking: Boolean) {
    val colors = Filet.colors
    val still = dev.niccc2007.filet.ui.reduceMotion()
    val sweep = if (walking && !still) {
        // ENDLESS: only while the drive is being walked
        val t = rememberInfiniteTransition(label = "driveSweep")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    } else {
        null
    }
    val shine = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    Box(
        Modifier
            .padding(top = 7.dp, bottom = 5.dp)
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(colors.high)
            .drawBehind {
                if (parts != null) {
                    var x = 0f
                    fun part(bytes: Long, draw: DrawScope.(Float, Float) -> Unit) {
                        val w = size.width * (bytes.toDouble() / parts.total).toFloat()
                        if (w > 0f) draw(x, w)
                        x += w
                    }
                    part(parts.here) { at, w -> drawRect(colors.accent, Offset(at, 0f), Size(w, size.height)) }
                    part(parts.other) { at, w -> drawRect(colors.fg3, Offset(at, 0f), Size(w, size.height)) }
                    part(parts.unread) { at, w -> hatch(at, w, colors.fg3) }
                }
                sweep?.let { s ->
                    val band = 40.dp.toPx()
                    val left = -band + (size.width + band) * s.value
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, shine, Color.Transparent), startX = left, endX = left + band),
                        Offset(left, 0f),
                        Size(band, size.height),
                    )
                }
            },
    )
}

/** What Filet cannot read, striped so it does not read as a folder: the mock's 135° hatch. */
private fun DrawScope.hatch(at: Float, w: Float, ink: Color) {
    drawRect(ink.copy(alpha = 0.35f), Offset(at, 0f), Size(w, size.height))
    val step = 6.dp.toPx()
    clipRect(left = at, right = at + w) {
        var x = at - size.height
        // draw the bar piece by piece till it ends
        while (x < at + w) {
            drawLine(ink.copy(alpha = 0.7f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 3.dp.toPx() / 2f)
            x += step
        }
    }
}

@Composable
private fun RowScope.Legend(parts: DriveParts, primary: Boolean) {
    val colors = Filet.colors
    Key(colors.accent, "Here", strong = true)
    Key(colors.fg3, "Other " + humanSize(parts.other))
    if (parts.unread > 0) Key(colors.fg3.copy(alpha = 0.55f), (if (primary) "Apps & system " else "Not counted ") + humanSize(parts.unread))
    LineText(humanSize(parts.free) + " free", colors.fg3)
}

@Composable
private fun Key(ink: Color, text: String, strong: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(ink))
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            fontSize = 10.5.sp,
            color = if (strong) Filet.colors.fg2 else Filet.colors.fg3,
            fontWeight = if (strong) FontWeight.Medium else null,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LineText(text: String, ink: Color, modifier: Modifier = Modifier) {
    Text(text, fontSize = 10.5.sp, color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

@Composable
private fun LineAct(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 11.sp,
        color = Filet.colors.accent,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/**
 * The column header under the strip: it names the sort and what the percent is of (round 3,
 * flaw 2). Name, Date and Size sort the list, tapped twice they turn round; "% of Download" is
 * the folder every share is measured against, or the tree's focus.
 */
@Composable
fun DiskHead(spec: SortSpec, ofName: String, onSort: (SortKey) -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeadKey("Name", SortKey.NAME, spec, onSort)
        Spacer(Modifier.width(12.dp))
        HeadKey("Date", SortKey.MODIFIED, spec, onSort)
        Spacer(Modifier.weight(1f))
        HeadKey("Size", SortKey.SIZE, spec, onSort)
        Text(
            " · % OF " + ofName.uppercase(),
            fontSize = 9.5.sp,
            letterSpacing = 0.9.sp,
            color = colors.fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp).weight(1f, fill = false),
        )
    }
}

@Composable
private fun HeadKey(label: String, key: SortKey, spec: SortSpec, onSort: (SortKey) -> Unit) {
    val on = spec.key == key
    // The arrow says which way it runs: up for A to Z, down for newest or largest first.
    val arrow = when {
        !on -> ""
        key == SortKey.NAME -> if (spec.descending) " ↑" else " ↓"
        else -> if (spec.descending) " ↓" else " ↑"
    }
    Text(
        label.uppercase() + arrow,
        fontSize = 9.5.sp,
        letterSpacing = 0.9.sp,
        color = if (on) Filet.colors.fg2 else Filet.colors.fg3,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSort(key) }.padding(horizontal = 2.dp, vertical = 4.dp),
    )
}

/**
 * What a tap on a header key does to the sort: that key, or the same key turned round. Pure.
 *
 * Bug identified here: with Folders first and a separate order for folders, a tap changed only the
 * files' order. A drive's top is nearly all folders, so Name, Date and Size moved nothing on
 * screen. A header orders the rows under it, so a tap orders the folders too: a separate folder
 * order follows the key tapped, and stays separate for the menu to change again.
 */
object DiskSort {
    fun tapped(spec: SortSpec, key: SortKey): SortSpec {
        val turned = spec.key == key
        val descending = if (turned) !spec.descending else true
        val next = spec.copy(key = key, descending = descending)
        return if (spec.foldersFirst && spec.folderKey != null) next.copy(folderKey = key, folderDescending = descending) else next
    }
}

/** The header while By type is open: the way back, and what it covers. */
@Composable
fun DiskTypesHead(folderName: String, back: String, onBack: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().height(24.dp).background(MaterialTheme.colorScheme.background).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "‹ $back",
            fontSize = 11.5.sp,
            color = colors.accent,
            maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onBack).padding(horizontal = 2.dp, vertical = 3.dp),
        )
        Spacer(Modifier.weight(1f))
        Text(
            "UNDER " + folderName.uppercase() + " · LARGEST FIRST",
            fontSize = 9.5.sp,
            letterSpacing = 0.9.sp,
            color = colors.fg3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A segmented choice, for the view menu and Settings: Lit card · Bar · Size only, List · Grid.
 * Off when it cannot apply, with the reason said beside it by the caller rather than hidden.
 */
@Composable
fun DiskSeg(options: List<String>, selected: Int, enabled: Boolean = true, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp)),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .then(if (on) Modifier.background(colors.accent.copy(alpha = 0.22f)) else Modifier)
                    .then(if (enabled) Modifier.clickable { onPick(i) } else Modifier)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 11.5.sp,
                    color = when {
                        !enabled -> colors.fg3.copy(alpha = 0.5f)
                        on -> MaterialTheme.colorScheme.onSurface
                        else -> colors.fg2
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * By type, for the folder on screen and below it: All files first, then each kind. Interim, on
 * the walk's own figures, until the sizes engine's queries land and the approved By type screens
 * (kinds opening to extensions, Select all at every level) are built on them.
 */
@Composable
fun DiskTypes(map: DiskMap, folder: VPath, onAllFiles: () -> Unit) {
    val colors = Filet.colors
    val rev by map.revision.collectAsState()
    val here = folder.toString()
    val read = rememberRead(map, rev, here) { it.kinds(here) to it.bytes(here) } ?: return
    val (kinds, total) = read
    if (kinds.isEmpty()) {
        Empty(if (map.walking.value) "Reading…" else "No files here.")
        return
    }
    val cued2 = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().downCue(cued2), state = cued2) {
        item(key = "all") { TypeRow("All files", "Largest first, anywhere under here", total, total, colors.accent, onAllFiles) }
        items(kinds, key = { it.first.name }) { (kind, bytes) -> TypeRow(kind.label, DiskOrder.percent(bytes, total) + " of this folder", bytes, total, null, null) }
    }
}

@Composable
private fun TypeRow(name: String, sub: String, bytes: Long?, total: Long?, ink: Color?, onClick: (() -> Unit)?) {
    val colors = Filet.colors
    val share = DiskOrder.share(bytes, total)
    Row(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .drawBehind { if (share > 0f) drawRect(colors.accent.copy(alpha = LIT_ALPHA), size = Size(size.width * share, size.height)) }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.5.sp, color = ink ?: MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(sub, fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(72.dp)) {
            Text(bytes?.let(::humanSize) ?: "", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(DiskOrder.percent(bytes, total), fontSize = 10.5.sp, color = colors.fg3, maxLines = 1)
        }
    }
}

/**
 * The largest files anywhere under [folder], flat. A tap goes to the file's own folder, still in
 * Disk map, where it can be acted on like any row.
 */
@Composable
fun DiskLargest(map: DiskMap, folder: VPath, onGo: (VPath) -> Unit) {
    val colors = Filet.colors
    val rev by map.revision.collectAsState()
    val here = folder.toString()
    val read = rememberRead(map, rev, here) { it.largestUnder(here, 200) to it.bytes(here) } ?: return
    val (big, total) = read
    if (big.isEmpty()) {
        Empty(if (map.walking.value) "Reading…" else "No files here.")
        return
    }
    val cued = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        items(big, key = { it.path }) { b ->
            val name = b.path.substringAfterLast('/')
            val where = b.path.removePrefix(here).trimStart('/').substringBeforeLast('/', "").ifEmpty { "Here" }
            val share = DiskOrder.share(b.bytes, total)
            Row(
                Modifier
                    .fillMaxWidth()
                    .drawBehind { if (share > 0f) drawRect(colors.accent.copy(alpha = LIT_ALPHA), size = Size(size.width * share, size.height)) }
                    .clickable { onGo(VPath.parse(b.path)) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                    Text(where, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.fg3)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(humanSize(b.bytes), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(DiskOrder.percent(b.bytes, total), fontSize = 10.5.sp, color = colors.fg3)
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, fontSize = 12.sp, color = Filet.colors.fg3)
    }
}

/**
 * A read of the map, again whenever the map's revision or the folder moves - off the main thread,
 * since it takes the lock the walk holds while it adds a folder. Null until the first read for
 * [folder] lands; a tick after that keeps showing the last read until the next one does.
 */
@Composable
private fun <T : Any> rememberRead(map: DiskMap, rev: Int, folder: String, read: (SizeMap) -> T): T? {
    val got by produceState<Pair<String, T>?>(null, map, rev, folder) {
        value = folder to withContext(Dispatchers.Default) { map.read(read) }
    }
    return got?.takeIf { it.first == folder }?.second
}
