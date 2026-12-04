package dev.niccc2007.filet.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.vfs.MountBoundary
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The up row: a folder named "..." above a folder's rows that goes up one folder when tapped
 * (Settings > Browsing > Up row, FILET-STANDARD §7).
 *
 * The toolbar's Up is a small target at the top of the screen. A row in the list is a whole
 * row's width under the thumb, where the list already is, and reads as the folder above because
 * it is drawn as one, the way archive managers have long shown the parent.
 *
 * Not a file: never selected, no hold menu, nothing dropped on it, and outside the rows, so
 * Select all, ranges, counts and the scroll memory never see it (the list counts it in `lead`).
 */
internal object UpRow {

    /** The name it shows. Three dots, as it is asked for and as archive managers draw it. */
    const val NAME = "..."

    /**
     * Whether a folder's list starts with the up row.
     *
     * Only where Up goes somewhere a list can show: not at a drive's root (above it is no
     * folder anyone opens), not in a search (its rows are not this folder's), not in a tree
     * (whose Up moves the focus, and whose top is the drive), not at a Locker's top (it has its
     * own head), and not where there is nothing above.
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
        if (!on || !folder || cwd == null || searching || tree || lockerTop) return false
        if (cwd in driveRoots) return false
        return MountBoundary.up(cwd) != null
    }
}

/** The row itself, the size of a file row at [metrics] so it lines up with the rows under it. */
@Composable
internal fun UpRowView(metrics: PaneMetrics, onUp: () -> Unit) {
    val colors = Filet.colors
    val step = metrics.step
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = metrics.rowHeight.dp)
            .clickable(onClickLabel = "Go up one folder", role = Role.Button, onClick = onUp)
            .padding(
                start = TreeScale.START.dp,
                end = 10.dp,
                top = if (step.twoLine) 6.dp else 3.dp,
                bottom = if (step.twoLine) 6.dp else 3.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A folder's own glyph in a folder's well, so it reads as the folder above.
        Box(Modifier.size(metrics.icon.dp), contentAlignment = Alignment.Center) {
            Icon(
                FiletIcons.Folder, null,
                tint = colors.accent,
                modifier = Modifier.size((metrics.icon * 0.62f).dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                UpRow.NAME,
                fontSize = step.nameSize.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            if (step.twoLine) {
                Text("Up one folder", fontSize = step.metaSize.sp, color = colors.fg3, maxLines = 1)
            }
        }
    }
}
