package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.data.Bookmark
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.tabs.DayBuckets
import dev.niccc2007.filet.ui.tabs.DayLabel
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.TRow
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.tabs.Trailing
import dev.niccc2007.filet.ui.theme.Capacity
import dev.niccc2007.filet.ui.theme.Filet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dev.niccc2007.filet.ui.downCue

/**
 * Starred locations. Tapping one navigates the pane it is shown in, not some other pane.
 *
 * A bookmark can be a file - bookmarks can point at a .pptx - so a tap goes through
 * [BrowserViewModel.openPlace] rather than straight to `navigateTo`.
 */
@Composable
fun BookmarksBody(vm: BrowserViewModel, pane: PaneController) {
    val all by vm.bookmarks.items.collectAsState()
    // Narrowed by the pane's search box: name or where it is.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    // search in a list of six things
    val items = remember(all, query) { all.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.label, it.path.path) } }
    var menuFor by remember { mutableStateOf<Bookmark?>(null) }
    menuFor?.let { b -> BookmarkMenu(vm, b) { menuFor = null } }
    // Each bookmark as it is on disk now, for its icon: a folder's peek is kept by its mtime, so
    // a made-up one would draw the folder as it first looked for as long as Filet runs. Read off
    // the main thread. Local ones only: a share is never dialled just to draw a row.
    val onDisk by androidx.compose.runtime.produceState(emptyMap<dev.niccc2007.filet.vfs.VPath, dev.niccc2007.filet.vfs.VNode>(), all) {
        for (b in all) {
            if (b.isDir == null || vm.vfs.isRemote(b.path)) continue
            val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { vm.vfs.stat(b.path) }.getOrNull() }
            if (n != null) value = value + (b.path to n)
        }
    }
    val cued2 = rememberKeptListState("bookmarks")
    LazyColumn(Modifier.fillMaxSize().downCue(cued2), state = cued2) {
        item { TabHeader("Bookmarks", detail = if (all.isEmpty()) null else if (all.size == 1) "1 place" else "${all.size} places") }
        if (items.isEmpty() && all.isNotEmpty()) item { dev.niccc2007.filet.ui.NoMatch(query) }
        if (all.isEmpty()) {
            item {
                EmptyTab(
                    FiletIcons.Star,
                    "No bookmarks yet",
                    "Tap the star in any folder",
                )
            }
        }
        items(items, key = { it.path.toString() }) { b ->
            TRow(
                // A star on every row said "this is a place" and nothing about what it is.
                // Unknown keeps the star, which is honest: nobody recorded it yet.
                icon = when (b.isDir) {
                    true -> FiletIcons.Folder
                    false -> FiletIcons.File
                    null -> FiletIcons.Star
                },
                name = b.label,
                sub = b.path.path,
                accent = b.isDir == true,
                // Drawn as the file list draws it: the folder with what is in it and the look
                // chosen for it, or the file's picture or type. The glyph above is for a bookmark
                // nobody recorded the kind of, and for one on a share: drawing a folder looks
                // inside it, and a row is no reason to connect to a server.
                thumbOf = if (b.isDir == null || vm.vfs.isRemote(b.path)) null
                else onDisk[b.path] ?: dev.niccc2007.filet.vfs.VNode(b.path, isDir = b.isDir, size = -1, mtime = 0),
                onClick = { vm.openPlace(b.path, b.isDir, pane) },
                onLongClick = { menuFor = b },
                trailing = if (b.quickAt > 0) {
                    { Icon(FiletIcons.Pin, "In Quick access", tint = Filet.colors.fg3, modifier = Modifier.size(14.dp)) }
                } else {
                    null
                },
            )
        }
    }
}

/**
 * Hold a bookmark: Quick access in or out, or remove it. A hold used to delete outright, which
 * left no way to say anything else about a bookmark - and Quick access is managed here and
 * nowhere else. Files are never offered Quick access; see `QuickAccess`.
 */
@Composable
private fun BookmarkMenu(vm: BrowserViewModel, b: Bookmark, onClose: () -> Unit) {
    Dlg(onDismiss = onClose) {
        DlgHeader(
            icon = if (b.isDir == false) FiletIcons.File else FiletIcons.Folder,
            title = b.label,
            sub = b.path.path,
            onClose = onClose,
        )
        DlgBody {
            if (b.isDir != false) {
                val inQuick = b.quickAt > 0
                DlgPick(FiletIcons.Pin, if (inQuick) "Remove from Quick access" else "Add to Quick access") {
                    onClose()
                    vm.bookmarks.setQuick(b.path, !inQuick)
                    vm.toast(if (inQuick) "Removed from Quick access" else "Added to Quick access")
                }
            }
            DlgPick(FiletIcons.Delete, "Remove bookmark") {
                onClose()
                vm.bookmarks.remove(b.path)
                vm.toast("Bookmark removed")
            }
        }
    }
}

/** Recently opened, newest first. Survives with no index at all, which is why it exists. */
@Composable
fun RecentBody(vm: BrowserViewModel, pane: PaneController) {
    val kept by vm.recents.items.collectAsState()
    val hidden by vm.filesHidden.collectAsState()
    val dimmed by vm.filesDimmed.collectAsState()
    val all = remember(kept, hidden) { DriveStanding.without(kept, hidden) { it.path } }
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    val items = remember(all, query) {
        all.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.label.ifEmpty { it.path.name }, it.path.path) }
    }
    // Read once per list rather than per row, so a list that straddles midnight while it is on
    // screen cannot put two entries from the same minute under two different headings.
    val now = remember(all) { System.currentTimeMillis() }
    val cued = rememberKeptListState("recent")
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        item {
            TabHeader("Recently opened", detail = if (all.isEmpty()) null else if (all.size == 1) "1 file" else "${all.size} files") {
                TabButton("Clear", FiletIcons.Delete, enabled = kept.isNotEmpty()) {
                    vm.recents.clear(); vm.toast("Recent list cleared")
                }
            }
        }
        if (items.isEmpty() && all.isNotEmpty()) item { dev.niccc2007.filet.ui.NoMatch(query) }
        if (all.isEmpty()) {
            item {
                EmptyTab(
                    FiletIcons.Clock,
                    "Nothing opened yet",
                )
            }
        }
        // Newest first is the order the store already keeps, so headings are emitted where the
        // run changes rather than by sorting the list a second time into buckets.
        var lastKey: String? = null
        items.forEach { r ->
            val key = DayBuckets.keyOf(r.at, now)
            if (key != lastKey) {
                lastKey = key
                item(key = "day-" + key) { DayLabel(DayBuckets.label(key, r.at)) }
            }
            item(key = r.path.toString()) {
                TRow(
                    icon = if (r.isDir) FiletIcons.Folder else FiletIcons.File,
                    name = r.label.ifEmpty { r.path.name },
                    sub = r.path.parent?.path ?: r.path.path,
                    accent = r.isDir,
                    dim = DriveStanding.isOn(r.path, dimmed),
                    // A folder drawn as a folder, as the Bookmarks list above draws one; not one on
                    // a share, since drawing a folder looks inside it.
                    thumbOf = if (r.isDir && vm.vfs.isRemote(r.path)) null
                    else dev.niccc2007.filet.vfs.VNode(r.path, isDir = r.isDir, size = -1, mtime = r.at),
                    onClick = { vm.openRecent(r, pane) },
                    // Symmetric with the bookmarks list above, which removes on a long press.
                    // This one claimed the gesture and dropped it, so a stale entry could only
                    // be cleared by clearing every one of them.
                    onLongClick = { vm.recents.remove(r.path); vm.toast("Removed from recents") },
                    trailing = { Trailing(ago(r.at, now)) },
                )
            }
        }
    }
}

/**
 * A section heading used by the Home overview and the rail.
 *
 * Two lines at most, and cut rather than wrapped past that. Unbounded, a heading squeezed by
 * the links beside it broke mid-word - the Home screen in a split read "STORA / GE" - and a
 * heading hyphenated by accident looks like damage rather than like a heading.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(Locale.US),
        fontSize = 9.5.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = Filet.colors.fg3,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 7.dp),
    )
}


private val STAMP = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0) return ""
    val d = now - at
    return when {
        d < 60_000 -> "just now"
        d < 3_600_000 -> "${d / 60_000} min ago"
        d < 86_400_000 -> "${d / 3_600_000} h ago"
        d < 172_800_000 -> "yesterday"
        d < 604_800_000 -> "${d / 86_400_000} days ago"
        else -> STAMP.format(Date(at))
    }
}
