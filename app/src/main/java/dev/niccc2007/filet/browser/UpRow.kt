package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.icons.Inside
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.MountBoundary
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/**
 * The up row: a folder named ".." above a folder's rows that goes up one folder when tapped
 * (Settings > Browsing > Up row, FILET-STANDARD §7).
 *
 * The toolbar's Up is a small target at the top of the screen. A row in the list is a whole
 * row's width under the thumb, where the list already is, and reads as the folder above because
 * it is drawn as one, the way archive managers have long shown the parent.
 *
 * Not a file: never selected and no hold menu, and outside the rows, so Select all, ranges, counts
 * and the scroll memory never see it (the list counts it in `lead`). Held, it selects everything in
 * the folder: it is the one row that has nothing of its own to select, and the folder it stands at
 * the head of is the one being looked at. Held with everything already selected, it clears the
 * selection, so the same hold undoes itself ([holdClears]).
 */
internal object UpRow {

    /** A hold on the up row clears the selection rather than selecting all: [all] is already chosen. */
    fun holdClears(selected: Set<VPath>, all: Set<VPath>): Boolean = all.isNotEmpty() && selected.containsAll(all)

    /**
     * The name it shows: "..", what the file system itself calls the folder above, and what
     * ZArchiver, Total Commander and MiXplorer show. Three dots read as an ellipsis, a name cut
     * short.
     */
    const val NAME = ".."

    /** Under the name on the Large grid's tile, where the other tiles show their size or count. */
    const val FOOT = "Go to parent folder"

    /** Whether a tile at [step] has the foot. Only the Large grid; the smaller ones show the name alone. */
    fun footOn(step: ViewStep): Boolean = step == ViewStep.LARGE_GRID

    /**
     * The node the up row's folder is drawn for. On a scheme no folder look is ever stored for, so
     * it is a plain folder in whichever look the folders are in: no emblem, no colour, and no
     * pictures from inside, because it stands for "up" and not for the folder above's contents.
     */
    val NODE = VNode(VPath.of("filet-up", "/.."), isDir = true, size = 0L, mtime = 0L)

    /**
     * Whether a folder's list starts with the up row.
     *
     * Wherever Up goes somewhere ([UpTarget]), Internal storage's own top included, where Up opens
     * the folders above the volumes. Not in a search (its rows are not this folder's), not in a
     * tree (whose Up moves the focus, and whose top is the drive), not at a Locker's top (it has
     * its own head), and not where Up goes nowhere: `/`, and a network drive's top.
     */
    fun shows(
        on: Boolean,
        folder: Boolean,
        cwd: VPath?,
        searching: Boolean,
        tree: Boolean,
        lockerTop: Boolean,
        driveRoots: List<VPath>,
    ): Boolean {
        // six reasons not to show one row
        if (!on || !folder || cwd == null || searching || tree || lockerTop) return false
        return UpTarget.of(cwd, driveRoots) != null
    }
}

/**
 * Where Up goes from a folder, or null where it goes nowhere: one answer for the toolbar's Up, the
 * Back button's climb, and the up row ([UpRow.shows]), so the three cannot disagree.
 *
 * On the device's own storage, up to `/`: from Internal storage to `/storage/emulated`, then
 * `/storage`, then `/`, the folders Android keeps closed but which the provider lists by the steps
 * down to the volumes (`VolumeAncestors`). Elsewhere a drive's top is the top: above a network
 * share is the server's address space, which no provider lists.
 *
 * Bug identified here: Up was `VPath.parent`, a string walk that knows nothing of drives, so from
 * a share's top it went to "/a" (the remote's id), a path no provider can open. And the up row
 * was hidden at every drive's top, Internal storage's included, while the toolbar's Up still went
 * above it into a "Permission denied" page.
 */
internal object UpTarget {

    fun of(cwd: VPath, driveRoots: Collection<VPath>): VPath? {
        if (cwd.scheme != dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME && cwd in driveRoots) return null
        val up = MountBoundary.up(cwd) ?: return null
        // Never out of a drive into what holds it: a path from the history may sit under a
        // drive whose top is not in the list, so the climb also stops at the scheme's roots.
        if (up.scheme != dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME) {
            val mine = driveRoots.filter { it.scheme == up.scheme }
            if (mine.isNotEmpty() && mine.none { it.contains(up) }) return null
        }
        return up
    }
}

/**
 * The up row's folder: the folders' own look (FileThumb), bare inside, with the up badge on its
 * bottom corner, where a link's badge sits on a link (LinkBadge's disc, size and place).
 */
@Composable
private fun UpFolder(size: Dp, glyph: Dp, badge: Dp, inset: Dp) {
    val colors = Filet.colors
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalSampleInside provides { Inside.Bare }) {
            FileThumb(
                node = UpRow.NODE,
                size = size,
                glyphSize = glyph,
                fallbackTint = colors.accent,
                enabled = false,
            )
        }
        UpBadge(badge, Modifier.align(Alignment.BottomEnd).offset(x = inset, y = inset))
    }
}

/** An up arrow on the accent disc: LinkBadge with its arrow turned to point up. */
@Composable
private fun UpBadge(size: Dp, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    Box(modifier.size(size).clip(CircleShape).background(colors.accent)) {
        val ink = colors.sunken
        Canvas(Modifier.size(size).padding(size * 0.25f)) {
            val w = this.size.width
            val stroke = w * 0.2f
            drawLine(ink, Offset(w / 2f, w), Offset(w / 2f, 0f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(w * 0.14f, w * 0.36f), Offset(w / 2f, 0f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(w * 0.86f, w * 0.36f), Offset(w / 2f, 0f), stroke, StrokeCap.Round)
        }
    }
}

/**
 * The row in a list: a file row's own sizes at [metrics] (its icon, height, padding and name
 * size), so it lines up with the rows under it. Only its name, also on the two-line step: the
 * arrow says what it does. [dropTarget] lights it as a folder row is lit while a drag is over it:
 * files dropped on it go where Up goes.
 */
@Composable
internal fun UpRowView(metrics: PaneMetrics, onUp: () -> Unit, onHold: () -> Unit, dropTarget: Boolean = false, modifier: Modifier = Modifier) {
    val step = metrics.step
    val icon = metrics.icon
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(modifier)
            .background(if (dropTarget) colors.drop else androidx.compose.ui.graphics.Color.Transparent)
            .defaultMinSize(minHeight = metrics.rowHeight.dp)
            .combinedClickable(onClickLabel = "Go up one folder", onLongClickLabel = "Select all", role = Role.Button, onLongClick = onHold, onClick = onUp)
            .padding(
                start = TreeScale.START.dp,
                end = 10.dp,
                top = if (step.twoLine) 6.dp else 3.dp,
                bottom = if (step.twoLine) 6.dp else 3.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UpFolder(
            size = icon.dp,
            glyph = icon.dp,
            badge = (icon * 0.42f).coerceIn(11f, 16f).dp,
            inset = 3.dp,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            UpRow.NAME,
            fontSize = step.nameSize.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The tile in a grid: the first cell, the size of every other tile at [metrics] (FileTile's
 * padding, picture slot and name), named [UpRow.NAME], with [UpRow.FOOT] under it on the Large grid.
 */
@Composable
internal fun UpTile(metrics: PaneMetrics, onUp: () -> Unit, onHold: () -> Unit, dropTarget: Boolean = false, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val step = metrics.step
    val picture = TileGrid.picture(metrics.widthDp - 12f, step)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(if (dropTarget) colors.drop else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClickLabel = "Go up one folder", onLongClickLabel = "Select all", role = Role.Button, onLongClick = onHold, onClick = onUp)
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        UpFolder(
            size = picture.slot.dp,
            glyph = picture.glyph.dp,
            badge = (picture.glyph * 0.36f).coerceIn(13f, 20f).dp,
            inset = 0.dp,
        )
        Spacer(Modifier.height(7.dp))
        TileNameWithFoot(
            name = UpRow.NAME,
            isDir = true,
            startSp = TileName.startFor(step),
            color = MaterialTheme.colorScheme.onSurface,
            wide = step.tile != null && TileGrid.columns(metrics.widthDp - 12f, step.tile.toFloat()) >= 5,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (UpRow.footOn(step)) Text(UpRow.FOOT, fontSize = step.metaSize.sp, color = colors.fg3, maxLines = 1)
        }
    }
}
