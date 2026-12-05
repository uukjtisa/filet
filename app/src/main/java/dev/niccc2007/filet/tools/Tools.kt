package dev.niccc2007.filet.tools

import androidx.compose.ui.graphics.vector.ImageVector
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneKind
import dev.niccc2007.filet.browser.SpecialPanes
import dev.niccc2007.filet.browser.TabTarget

/**
 * One tool: a row on the Tools page and, pinned, a row in the side bar's Tools fold. [kind] is
 * the pane it opens; null for the two that are not panes, Disk map (a view) and Trawl (another app).
 * [id] is what a pin saves: a pane's [TabTarget.id], which never changes, or the tool's own.
 */
data class Tool(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val section: String,
    val desc: String,
    val kind: PaneKind?,
    /** Its picture: the tab icon mock's id (a tab's [TabTarget.art]), or null for Trawl, which shows its own app icon. */
    val art: String?,
)

/**
 * The one list of tools, read by the Tools page and the side bar's Tools fold, so the two never
 * drift: the fold is this list filtered to the pins.
 *
 * Decision: the side bar shows only the pinned tools and an "All tools" row, because nine tools
 * and growing made the fold the longest thing in the side bar. The page lists every tool,
 * grouped by what it is for, with one line each; the pins are kept as a list of ids, not as a
 * flag per tool, so a tool added later is unpinned for everyone and the side bar does not grow
 * by itself.
 */
object Tools {
    const val DISK_MAP = "diskmap"
    const val TRAWL = "trawl"

    /** The page's groups, in order. */
    val SECTIONS = listOf("Sharing", "On this phone", "QR", "Network")

    /** Pinned until the pins are first changed: the four that are opened on their own most. */
    val DEFAULT_PINS: List<String> = listOf(TabTarget.PORTAL.id, TabTarget.SHARE.id, TabTarget.REMOTES.id, TabTarget.APPS.id)

    /** A pane's pin id: its tab's id, or its kind's name for a pane no tab opens. */
    fun idOf(kind: PaneKind): String = TabTarget.entries.firstOrNull { it.kind == kind }?.id ?: kind.name.lowercase()

    /**
     * Every tool in the page's order: the side bar's Tools destinations ([SpecialPanes.Destination.section]
     * and [SpecialPanes.Destination.desc]), Disk map, and Trawl only when it is installed, since a row
     * that opens a store page is an advertisement.
     */
    fun all(trawl: Boolean): List<Tool> {
        val panes = SpecialPanes.inFold(SpecialPanes.Fold.TOOLS).filter { it.seeAll == null }.map { d ->
            Tool(idOf(d.kind), d.label, d.icon, d.section, d.desc, d.kind, TabTarget.entries.firstOrNull { it.kind == d.kind }?.art)
        }
        val extra = listOfNotNull(
            Tool(DISK_MAP, "Disk map", FiletIcons.DiskMap, "On this phone", "Opens the browser with Disk map on, after asking which drive", null, DISK_MAP),
            if (trawl) Tool(TRAWL, "Trawl", FiletIcons.Trawl, "On this phone", "Saves videos from the web, in its own app", null, null) else null,
        )
        val list = panes + extra
        return SECTIONS.flatMap { s -> list.filter { it.section == s } } + list.filter { it.section !in SECTIONS }
    }

    /** The ids pinned, from what was [saved]: null when the pins were never changed, so the defaults. */
    fun pins(saved: List<String>?): List<String> = saved ?: DEFAULT_PINS

    /** The pinned tools of [all], in the page's order. */
    fun pinned(all: List<Tool>, saved: List<String>?): List<Tool> = pins(saved).toSet().let { ids -> all.filter { it.id in ids } }

    /** The pins after a tap on [id]'s pin: on if it was off, off if it was on. */
    fun toggled(saved: List<String>?, id: String): List<String> = pins(saved).let { if (id in it) it - id else it + id }

    /** What holding [tool] does, or null when a hold does nothing: Disk map asks which drive again. */
    fun hold(vm: BrowserViewModel, tool: Tool): (() -> Unit)? = when (tool.id) {
        DISK_MAP -> { { vm.openDiskMapTool(choose = true) } }
        else -> null
    }

    /** Opens [tool] in the focused pane, or as its own thing for the two that are not panes. */
    fun open(vm: BrowserViewModel, tool: Tool) {
        when (tool.id) {
            DISK_MAP -> vm.openDiskMapTool()
            TRAWL -> vm.openTrawl()
            else -> tool.kind?.let { vm.openPage(dev.niccc2007.filet.browser.Page(it, tool.label)) }
        }
    }
}
