package dev.niccc2007.filet.storage

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import dev.niccc2007.filet.browser.FolderTotal
import dev.niccc2007.filet.browser.TreeBranch
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How Disk map draws a row's share (approved storage mock, rounds 2 and 3).
 *
 * One solid colour whichever it is, the accent: the length carries the size. Green to red was
 * offered and turned down, since length already says it, red reads as an error, and red and
 * green are the pair colour-blind eyes lose.
 */
enum class DiskShow(val label: String) {
    /** The row's own card fills with the accent to its share. The default. */
    LIT("Lit card"),

    /** A thin bar along the foot of the row. */
    BAR("Bar"),

    /** The size and its percent at the row's end, nothing drawn. */
    SIZE("Size only"),
    ;

    companion object {
        fun of(s: String?): DiskShow = entries.firstOrNull { it.name == s } ?: LIT
    }
}

/** Whether Disk map lists its rows or lays them out as cards. A tree is always a list. */
enum class DiskLayout(val label: String) {
    LIST("List"),
    GRID("Grid"),
    ;

    companion object {
        fun of(s: String?): DiskLayout = entries.firstOrNull { it.name == s } ?: LIST
    }
}

/**
 * Disk map's two look choices, remembered. Switched from the view menu and Settings › View, not
 * on the strip. Decision: the strip holds only what is read at a glance; a switch used once and
 * then left made it busier for every visit after.
 */
class DiskLookPrefs(private val prefs: Prefs) {
    private val _show = MutableStateFlow(DiskShow.of(prefs.getString(K_DISK_SHOW)))
    val show: StateFlow<DiskShow> = _show.asStateFlow()

    private val _layout = MutableStateFlow(DiskLayout.of(prefs.getString(K_DISK_LAYOUT)))
    val layout: StateFlow<DiskLayout> = _layout.asStateFlow()

    fun setShow(v: DiskShow) {
        _show.value = v
        prefs.putString(K_DISK_SHOW, v.name)
    }

    fun setLayout(v: DiskLayout) {
        _layout.value = v
        prefs.putString(K_DISK_LAYOUT, v.name)
    }

    /**
     * Disk map on or off: a view, like List, Grid and Tree, laid over whichever of them is on.
     * One setting every file tab follows, kept until it is switched off.
     *
     * Bug identified here: it was a state of one pane, entered from Tools and left by Back, and
     * Back then left Disk map instead of going up a folder - normal browsing stopped working
     * while it was on. As a view, Back moves through the folders and the map stays on.
     */
    private val _on = MutableStateFlow(prefs.getString(K_DISK_ON) == ON)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun setOn(v: Boolean) {
        _on.value = v
        prefs.putString(K_DISK_ON, if (v) ON else OFF)
    }

    companion object {
        const val K_DISK_SHOW = "view.disk.show"
        const val K_DISK_LAYOUT = "view.disk.layout"
        const val K_DISK_ON = "view.disk.on"
        private const val ON = "on"
        private const val OFF = "off"
    }
}

/**
 * What a file row reads to draw itself in Disk map: the look, the figures, and which rows the
 * figures are for. Provided by the listing while Disk map is on, null otherwise, so a row outside
 * Disk map pays nothing.
 *
 * [sizes] is a State read in the draw pass and through derived states, never in the row's body,
 * so a tick of the walk repaints fills and recomposes only a percent that moved.
 *
 * In a tree, [focus] is the folder the shares are of (round 3d): rows outside its branch lose
 * their fill and their size, so a sub-folder at 66% never sits under a parent at 66% measured
 * against something else. In a list every row is the folder's, and [focus] is null.
 */
@Stable
class DiskLook(
    val show: DiskShow,
    val sizes: State<DiskSizes?>,
    val focus: VPath?,
    /** What is in the map's basket: its rows, and what is inside a folder in it, are filled in [basketInk] (D2). */
    val basket: List<BasketItem> = emptyList(),
    val basketInk: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Transparent,
    /** Changes since a kept map, row by row, or null: the right column says the change instead (I1). */
    val changes: Map<VPath, MapChanges.Change>? = null,
) {
    /** Whether [node] is in the basket, itself or inside a folder that is. */
    fun inBasket(node: VNode): Boolean = basket.any { it.path == node.path || (it.isDir && it.path.contains(node.path)) }

    /** [node]'s change since the kept map, while Changes is lit. */
    fun changeOf(node: VNode): MapChanges.Change? = changes?.get(node.path)

    /** Whether [node] keeps its share and size. */
    fun inFocus(node: VNode): Boolean = DiskFocus.inBranch(focus, node.path)

    /** The focused folder's own row, which reads "the whole" and is not filled. */
    fun isHead(node: VNode): Boolean = focus != null && node.path == focus

    /** [node]'s share, 0 to 1, for the draw pass. */
    fun share(node: VNode): Float = sizes.value?.share(node) ?: 0f

    /** Whether [node]'s figure can still grow: a folder the walk has not finished. */
    fun pending(node: VNode): Boolean =
        node.isDir && sizes.value?.totalOf(node.path).let { it == null || it !is FolderTotal.Settled }

    /**
     * The line Disk map puts under a row's name in place of the row's own, or null to keep it:
     * with Changes lit, "new since then" on what the kept map did not have (I1); with a filter,
     * how many matching files the row holds (G2).
     */
    fun note(node: VNode): DiskNote? {
        if (changes != null) return changeOf(node)?.takeIf { it.isNew }?.let { DiskNote(DiskNotes.NEW, warn = true) }
        val n = sizes.value?.matchesOf(node) ?: return null
        return DiskNote(DiskNotes.matching(node.isDir, n), warn = false)
    }

    /** What the row's end says under the size: its percent, "…" while it grows, "the whole" at the head. */
    fun percent(node: VNode): String = when {
        changes != null -> changeOf(node)?.let { MapChanges.label(it) { b -> dev.niccc2007.filet.browser.humanSize(b) } }.orEmpty()
        isHead(node) -> "the whole"
        pending(node) && sizes.value?.walking == true -> "…"
        else -> sizes.value?.percent(node).orEmpty()
    }
}

/** A row's Disk map line under its name; [warn] colours it as news. */
data class DiskNote(val text: String, val warn: Boolean)

/** The words of [DiskNote] and the order Changes puts rows in. Pure. */
object DiskNotes {
    const val NEW = "new since then"

    /** "3 matching files inside" on a folder; "matches" or "doesn't match" on a file. */
    fun matching(isDir: Boolean, n: Int): String = when {
        !isDir -> if (n > 0) "matches" else "doesn't match"
        n == 0 -> "no matching files inside"
        n == 1 -> "1 matching file inside"
        else -> "$n matching files inside"
    }

    /**
     * [rows] with Changes lit: what grew most first, through the unchanged, to what shrank most
     * last; a row with no figure at the end, a tie in the order they were in. Unchanged without [changes].
     */
    fun byChange(rows: List<VNode>, changes: Map<VPath, MapChanges.Change>?): List<VNode> =
        if (changes == null) rows else rows.sortedByDescending { n -> changes[n.path]?.delta ?: Long.MIN_VALUE }
}

/** Which rows of a tree keep their figures. Pure. */
object DiskFocus {
    /** Everything when nothing is focused; else the focused folder and what is under it. */
    fun inBranch(focus: VPath?, path: VPath): Boolean =
        focus == null || path == focus || TreeBranch.under(focus, path)
}

/** The listing's Disk map look, or null outside Disk map. */
val LocalDiskLook = staticCompositionLocalOf<DiskLook?> { null }

/** The lit card's fill: the accent at this strength, and fainter for a figure still growing. */
const val LIT_ALPHA = 0.2f
const val LIT_PENDING_ALPHA = 0.09f

/** The bar's opacity while its figure still grows. */
const val BAR_PENDING_ALPHA = 0.45f

/** What Disk map shows under its strip: the list, By type, or By type's All files. */
enum class DiskPage { LIST, TYPES, ALL_FILES }
