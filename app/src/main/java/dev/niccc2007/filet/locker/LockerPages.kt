package dev.niccc2007.filet.locker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.InnerBack
import dev.niccc2007.filet.browser.PaneController
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.browser.rememberKept
import dev.niccc2007.filet.home.BY_EXTENSION
import dev.niccc2007.filet.home.CategoryScreen
import dev.niccc2007.filet.home.FeedItem
import dev.niccc2007.filet.home.FileHistoryScreen
import dev.niccc2007.filet.home.HistoryEntry
import dev.niccc2007.filet.home.MediaCategory
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind

/**
 * The pages of the open Locker's top folder: its Home, All Content, and one page per category.
 *
 * Decision: a page kept with the tab and drawn in place, the way a playlist opens inside
 * Music, rather than a pane of its own. A pane of its own would be a new pane kind, route,
 * search plan and refresh plan for three screens that live only inside one folder; in place, the
 * Locker's lock, its gate and its strip stay the one set they are. Back steps out of a page to the
 * Locker's Home before it leaves the Locker ([InnerBack], as Music does), and the path bar says
 * "Locker" on all of them, as it says "Music" inside an open playlist.
 *
 * All Content is the folder's own list, not a copy of it (see [LockerAllTop]); the Home and the
 * category pages are drawn in its place, so no sealed picture is decrypted under an opaque page.
 */
internal sealed interface LockerPage {
    val key: String

    data object Home : LockerPage {
        override val key = "home"
    }

    data object All : LockerPage {
        override val key = "all"
    }

    data class Category(val category: MediaCategory) : LockerPage {
        override val key get() = "cat:" + category.id
    }

    /** New in the Locker: every file, by the day it went in. */
    data object New : LockerPage {
        override val key = "new"
    }

    companion object {
        /** The page a kept key names. Anything unknown, a category a newer Filet added included, is Home. */
        fun parse(key: String?): LockerPage = when {
            key == All.key -> All
            key == New.key -> New
            key != null && key.startsWith("cat:") -> MediaCategory.of(key.removePrefix("cat:"))?.let(::Category) ?: Home
            else -> Home
        }
    }
}

/** Which page a tab is on in the Locker. */
@Stable
class LockerPageState internal constructor(private val kept: MutableState<String>) {
    internal var page: LockerPage
        get() = LockerPage.parse(kept.value)
        set(value) {
            kept.value = value.key
        }

    /** Drawn in place of the folder's list: every page but All Content, which is that list. */
    val covers: Boolean get() = page != LockerPage.All
}

/** The tab's page in the Locker, kept with the tab, with Back returning to the Home first. */
@Composable
fun rememberLockerPage(vm: BrowserViewModel): LockerPageState {
    val kept = rememberKept("locker.page", LockerPage.Home.key, save = { it }, load = { it })
    InnerBack(vm, enabled = kept.value != LockerPage.Home.key) { kept.value = LockerPage.Home.key }
    return remember(kept) { LockerPageState(kept) }
}

/** The Home or a category, in place of the folder's list. All Content draws nothing here. */
@Composable
fun LockerPageView(vm: BrowserViewModel, pane: PaneController, state: LockerPageState) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when (val p = state.page) {
            LockerPage.Home -> LockerHomePage(vm) { state.page = it }
            is LockerPage.Category -> CategoryScreen(vm, pane, p.category, locker = true)
            LockerPage.New -> FileHistoryScreen(vm, pane, locker = true)
            LockerPage.All -> Unit
        }
    }
}

/**
 * All Content's top: the Locker's header named for it, over the folder's own list with the sort
 * and view every folder has. A tap, a hold, a selection and a drag in it behave as in any folder,
 * because it is the folder.
 */
@Composable
fun LockerAllTop(vm: BrowserViewModel) {
    val vault = currentLocker(vm)
    val rev by vault.revision.collectAsState()
    val (count, bytes, folders) = remember(rev) {
        // Outside the bin, as the folder's own listing and the New page count (LockerIndex.shownTotals).
        runCatching { vault.read { i -> i.shownTotals().let { Triple(it.files, it.bytes, it.folders) } } }.getOrDefault(Triple(0, 0L, 0))
    }
    val lock = rememberLockState(vm)
    Column(Modifier.fillMaxWidth()) {
        LockerHead(
            title = "All Content",
            label = rememberHeadLabel(vm),
            sub = LockerCategory.allLine(count, bytes, folders),
            state = lock.words,
            lit = lock.lit,
            fraction = lock.fraction,
            compact = true,
            menu = { LockerMenuButton(vm) },
        )
        FilesHead(vm)
    }
}

/** A category page's header: the Locker's, named for the category, with List or Gallery beside it. */
@Composable
internal fun LockerCategoryHead(vm: BrowserViewModel, category: MediaCategory, count: Int, bytes: Long, switch: (@Composable () -> Unit)?) {
    val lock = rememberLockState(vm)
    LockerHead(
        title = category.label,
        label = rememberHeadLabel(vm),
        sub = LockerCategory.countLine(category, count, bytes),
        state = lock.words,
        lit = lock.lit,
        fraction = lock.fraction,
        compact = true,
        menu = { LockerMenuButton(vm) },
        aside = switch,
    )
}

/**
 * New in the Locker's header: the Locker's, named for the page, with the page's order, date jump
 * and By day or Flat under it, as Home's New files carries them under its title.
 */
@Composable
internal fun LockerNewHead(vm: BrowserViewModel, count: Int, bytes: Long, controls: @Composable () -> Unit) {
    val lock = rememberLockState(vm)
    LockerHead(
        title = "New in the Locker",
        label = rememberHeadLabel(vm),
        sub = countLine(count, bytes),
        state = lock.words,
        lit = lock.lit,
        fraction = lock.fraction,
        compact = true,
        menu = { LockerMenuButton(vm) },
        controls = controls,
    )
}

/** An empty category in the Locker. Every category is offered even when empty, as on Home. */
@Composable
internal fun LockerCategoryEmpty(category: MediaCategory) {
    EmptyTab(category.icon, "No ${LockerCategory.noun(category, 0)} in the Locker")
}

/** The Locker's files sorted into Home's six categories, for the category pages. */
internal object LockerCategory {
    /**
     * Which of Home's categories a file of this name falls in, or null for none: a .json is in
     * All Content only. Pictures, videos and audio by their type, the rest by Home's own list of
     * extensions, so a file is in the same category inside the Locker as out of it.
     */
    fun of(name: String): MediaCategory? {
        val ext = FileTypes.extensionOf(name).lowercase()
        when (FileTypes.kindOf(ext)) {
            TypeKind.IMAGE -> return MediaCategory.IMAGES
            TypeKind.VIDEO -> return MediaCategory.VIDEOS
            TypeKind.AUDIO -> return MediaCategory.AUDIO
            else -> Unit
        }
        return BY_EXTENSION.entries.firstOrNull { ext in it.value }?.key
    }

    /**
     * The files of [category] as the category page's rows, newest put in first. A file with no
     * time put in (an index from before it was kept) goes by its own time.
     */
    fun entries(id: String, files: List<LockerIndex.Entry>, category: MediaCategory): List<HistoryEntry> =
        files.asSequence()
            .filter { it.listed && of(it.name) == category }
            .map { e ->
                HistoryEntry(
                    path = LockerFeed.node(id, e).path.toString(),
                    name = e.name,
                    bytes = e.size,
                    added = if (e.added > 0) e.added else e.mtime,
                    modified = e.mtime,
                    origin = fromWhere(e),
                )
            }
            .sortedByDescending { it.added }
            .toList()

    /** [category]'s rows, or none while the Locker cannot be read. */
    fun read(vault: LockerVault, category: MediaCategory): List<HistoryEntry> =
        runCatching { vault.read { it.shown() } }.getOrDefault(emptyList()).let { entries(vault.id, it, category) }

    /** What [n] files of [category] are called: "1 photo", "12 audio files". */
    fun noun(category: MediaCategory, n: Int): String {
        val one = n == 1
        return when (category) {
            MediaCategory.IMAGES -> if (one) "photo" else "photos"
            MediaCategory.VIDEOS -> if (one) "video" else "videos"
            MediaCategory.AUDIO -> if (one) "audio file" else "audio files"
            MediaCategory.DOCUMENTS -> if (one) "document" else "documents"
            MediaCategory.ARCHIVES -> if (one) "archive" else "archives"
            MediaCategory.APPS -> if (one) "package" else "packages"
        }
    }

    /** "128 photos · 1.4 GB" */
    fun countLine(category: MediaCategory, n: Int, bytes: Long): String = "$n ${noun(category, n)} · ${humanSize(bytes)}"

    /** "214 files · 3.2 GB · 3 folders", the folders left out when there are none. */
    fun allLine(files: Int, bytes: Long, folders: Int): String =
        dev.niccc2007.filet.locker.countLine(files, bytes) + if (folders > 0) " · $folders folder${if (folders == 1) "" else "s"}" else ""
}

/**
 * The Locker's files as Home's New files rows, for New in the Locker. A file with no time put in
 * (an index from before it was kept) goes by its own time, as on the category pages.
 */
internal object LockerNew {
    fun items(id: String, files: List<LockerIndex.Entry>): List<FeedItem> =
        files.asSequence()
            .filter { it.listed }
            .map { e ->
                FeedItem(
                    node = LockerFeed.node(id, e),
                    at = e.mtime,
                    origin = fromWhere(e),
                    added = if (e.added > 0) e.added else e.mtime,
                )
            }
            .toList()

    /** The open Locker's rows, or none while it cannot be read. */
    fun read(vault: LockerVault): List<FeedItem> =
        runCatching { vault.read { it.shown() } }.getOrDefault(emptyList()).let { items(vault.id, it) }
}
