package dev.niccc2007.filet.browser

import kotlin.math.abs

/**
 * What makes a tab's screen one page and not another: its kind, which category for a category,
 * which folder for a folder. Two tabs with the same id show the same page.
 */
data class PageId(val kind: PaneKind, val category: String? = null, val folder: String? = null) {
    companion object {
        fun of(s: PaneState): PageId = PageId(
            kind = s.kind,
            category = s.category?.id.takeIf { s.kind == PaneKind.CATEGORY },
            // A Locker's Bin is its own page, beside the drives' one (BinScreen, scoped by cwd).
            folder = s.cwd?.toString().takeIf { s.kind == PaneKind.FOLDER || s.kind == PaneKind.BIN },
        )
    }
}

/**
 * One of Filet's own pages, as a tab is asked to show it: Home, a category, any special pane
 * (Settings, Tools, Activity and the rest) by [kind] and the [title] its tab carries, or a folder
 * place opened from the bar or the side bar, which [PageTabs.where] always opens in the current tab.
 */
data class Page(
    val kind: PaneKind,
    val title: String,
    val category: dev.niccc2007.filet.home.MediaCategory? = null,
    val folder: dev.niccc2007.filet.vfs.VPath? = null,
) {
    val id: PageId get() = PageId(kind, category?.id, folder?.toString())

    companion object {
        val HOME = Page(PaneKind.HOME, "Home")

        fun category(c: dev.niccc2007.filet.home.MediaCategory) = Page(PaneKind.CATEGORY, c.label, c)

        fun folder(path: dev.niccc2007.filet.vfs.VPath) = Page(PaneKind.FOLDER, path.toString(), folder = path)
    }
}

/**
 * Where a page opens: the tab it is already open in, a new tab beside the current one, or the
 * current tab (#81). One decision for every way a page is opened, the bar, the side bar, a menu,
 * a shortcut and a page's own links, all of which come through `BrowserViewModel.openPage`.
 *
 * Decision: a page already open anywhere is switched to, always, with no setting. Two tabs of
 * Settings are two copies of one screen, and the second one hides that the first exists. Opening
 * beside the current tab is the setting (on by default), because some people keep one tab and
 * use the pages as places to pass through; with it off a page replaces the current tab's screen
 * as it always did, and Back returns from it.
 *
 * Decision: the new tab goes right after the current one, not at the end. It is a side trip from
 * this tab; at the end of a long strip it lands out of sight, and the way back is a hunt.
 */
object PageTabs {

    sealed interface Where {
        /** Open already in tab [index]: go there. */
        data class Switch(val index: Int) : Where

        /** A new tab, put in at [index]: just after the current one. */
        data class Beside(val index: Int) : Where

        /** In the current tab, in place of what it shows. */
        data object Here : Where
    }

    /**
     * Where [wanted] opens, from the tabs' pages [shown] (null for a tab whose page is unknown),
     * the [current] tab's index and the setting [newTab].
     *
     * A page the current tab already shows opens there again, as it did. Of several other tabs
     * that show it, the nearest to the current one; of two as near, the one before it.
     *
     * Decision: a folder place (a drive, a bookmark, Quick access, Files on the bar) is not a
     * page. It opens in the current tab, never switched to nor opened beside, whatever the
     * setting says: the current tab is where the work is, and a drive opened from the side bar is
     * a move of that work, not a side trip.
     */
    fun where(shown: List<PageId?>, current: Int, wanted: PageId, newTab: Boolean): Where {
        if (wanted.kind == PaneKind.FOLDER) return Where.Here
        if (current !in shown.indices) return Where.Here
        if (shown[current] == wanted) return Where.Here
        val open = shown.indices
            .filter { it != current && shown[it] == wanted }
            .minWithOrNull(compareBy({ abs(it - current) }, { it }))
        if (open != null) return Where.Switch(open)
        return if (newTab) Where.Beside(current + 1) else Where.Here
    }

    /**
     * Where a new blank tab goes (#87): right after the [current] tab when [beside], else at the
     * end of a strip of [size], as it always went. A current tab that is not one (-1, or past the
     * end) puts it at the end either way.
     */
    fun addAt(current: Int, size: Int, beside: Boolean): Int =
        if (beside && current in 0 until size) current + 1 else size

    /** Where a tab at [index] stands once a new tab is put in at [at]. A pointer of -1 stays -1. */
    fun shifted(index: Int, at: Int): Int = if (index >= at) index + 1 else index

    /**
     * Back with nothing left to go back to, in tab [me], which was opened beside [opener]: the
     * opener's index once [me] is closed, or null when there is no opener to go to (it was
     * closed, or [me] is not a tab), and Back does what it did.
     *
     * Decision: Back closes a tab a page was opened in and returns to the tab it was opened from,
     * as a browser does with a tab a link opened. Without it, Back in a Settings tab opened from a
     * folder left Filet, where it used to return to the folder.
     */
    fun backTo(me: Int, opener: Int): Int? = when {
        me < 0 || opener < 0 || me == opener -> null
        opener > me -> opener - 1
        else -> opener
    }
}
