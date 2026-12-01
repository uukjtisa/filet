package dev.niccc2007.filet.browser

import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.locker.LockerView
import dev.niccc2007.filet.locker.Lockers
import dev.niccc2007.filet.storage.DiskLayout
import dev.niccc2007.filet.storage.DiskLookPrefs
import dev.niccc2007.filet.storage.DiskShow
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Everything in the View panel, as one place has it. */
data class ViewChoice(
    /** Show as: the view step, 1 (compact list) to 6 (large grid). */
    val step: Int,
    val sort: SortSpec,
    /** Disk map's own order, kept apart from the list's (see Prefs.diskSort). */
    val diskSort: SortSpec,
    val showHidden: Boolean,
    val tree: Boolean,
    val diskMap: Boolean,
    val diskShow: DiskShow,
    val diskLayout: DiskLayout,
) {
    /** The list's order, or Disk map's own while the map is on. */
    fun sortFor(diskMap: Boolean): SortSpec = if (diskMap) diskSort else sort
}

/**
 * Where a pane's view settings come from. Hub 476721a4: the Locker's file view shared its
 * settings with the main file list, so a layout picked in one changed the other; the Locker is
 * meant to be a world of its own. Outside a Locker they are Filet's own (Prefs and DiskLookPrefs); inside one, that Locker's own
 * (LockerView, sealed in its record). A layout picked in one never shows in the other.
 *
 * Every reader and writer of a view setting asks here, saying where it is, so no screen can cross
 * the two by reading Prefs directly. Settings › View is Filet's own, and says so with a null place.
 *
 * [disk] and [lockers] are null for a pane built in a test, which then has Filet's own only.
 */
class ViewSettings(
    private val prefs: Prefs,
    private val disk: DiskLookPrefs? = null,
    private val lockers: Lockers? = null,
) {
    /** The Locker [at] is in, or null where Filet's own settings apply. */
    fun lockerOf(at: VPath?): String? {
        if (at == null || lockers == null || !LockerPaths.isPrivate(at)) return null
        return LockerPaths.idOf(at)
    }

    /** The settings that apply at [at]: a folder or a file in one, or null for Filet's own. */
    fun at(at: VPath?): ViewChoice {
        val id = lockerOf(at) ?: return filet()
        return of(lockers!!.viewOf(id))
    }

    /** Filet's own: the main file list's. */
    fun filet(): ViewChoice = ViewChoice(
        step = prefs.viewStep.value,
        sort = prefs.sort.value,
        diskSort = prefs.diskSort.value,
        showHidden = prefs.showHidden.value,
        tree = prefs.treeView.value,
        diskMap = disk?.on?.value ?: false,
        diskShow = disk?.show?.value ?: DiskShow.of(null),
        diskLayout = disk?.layout?.value ?: DiskLayout.of(null),
    )

    /**
     * Changes the settings at [at] to what [block] makes of them. Filet's own are written one by
     * one, only what moved; a Locker's are sealed in its record, all of it at once. Nothing
     * changes in a locked Locker, where there is no view to change.
     */
    fun change(at: VPath?, block: (ViewChoice) -> ViewChoice) {
        val id = lockerOf(at)
        if (id != null) {
            lockers!!.setView(id) { v -> stored(block(of(v))) }
            return
        }
        val was = filet()
        val now = block(was)
        if (now.step != was.step) prefs.setViewStep(now.step)
        if (now.sort != was.sort) prefs.setSort(now.sort)
        if (now.diskSort != was.diskSort) prefs.setDiskSort(now.diskSort)
        if (now.showHidden != was.showHidden) prefs.setShowHidden(now.showHidden)
        if (now.tree != was.tree) prefs.setTreeView(now.tree)
        if (now.diskMap != was.diskMap) disk?.setOn(now.diskMap)
        if (now.diskShow != was.diskShow) disk?.setShow(now.diskShow)
        if (now.diskLayout != was.diskLayout) disk?.setLayout(now.diskLayout)
    }

    /**
     * Ticks on any change to any place's settings, starting with how they are now: for what has
     * to sort, filter or reshape again when one moves. Read the place's own with [at] on each.
     */
    val changes: Flow<Unit> = combine(
        listOfNotNull<Flow<Any?>>(
            prefs.viewStep, prefs.sort, prefs.diskSort, prefs.showHidden, prefs.treeView,
            disk?.on, disk?.show, disk?.layout, lockers?.viewsNow,
        ),
    ) { }

    /** Every place's Tree view, moving only when one of them does: tabs are reshaped on it. */
    val trees: Flow<Any> = changes
        .map { prefs.treeView.value to lockers?.viewsNow?.value?.mapValues { it.value.tree } }
        .distinctUntilChanged()

    companion object {
        /**
         * A Locker's view with what it leaves unset at Filet's defaults - the defaults, not
         * Filet's current settings, so a new Locker starts plain (the mock) and the main list's
         * choices never seep in. Disk map's order starts from the Locker's own list order, as
         * Filet's does from its own (Prefs.diskSort).
         */
        fun of(v: LockerView): ViewChoice {
            val sort = v.sort ?: Prefs.DEFAULT_SORT
            return ViewChoice(
                step = v.step ?: Prefs.DEFAULT_VIEW_STEP,
                sort = sort,
                diskSort = v.diskSort ?: sort,
                showHidden = v.showHidden ?: false,
                tree = v.tree ?: false,
                diskMap = v.diskMap ?: false,
                diskShow = DiskShow.of(v.diskShow),
                diskLayout = DiskLayout.of(v.diskLayout),
            )
        }

        /** [c] as a Locker keeps it, every field set: once changed, it no longer follows a default. */
        fun stored(c: ViewChoice): LockerView = LockerView(
            step = c.step,
            sort = c.sort,
            diskSort = c.diskSort,
            diskMap = c.diskMap,
            showHidden = c.showHidden,
            tree = c.tree,
            diskShow = c.diskShow.name,
            diskLayout = c.diskLayout.name,
        )
    }
}

/** The view settings at [at], redrawn when they change: a Locker's own inside one. */
@androidx.compose.runtime.Composable
fun rememberView(vm: BrowserViewModel, at: VPath?): ViewChoice =
    androidx.compose.runtime.produceState(vm.views.at(at), vm, at) {
        vm.views.changes.collect { value = vm.views.at(at) }
    }.value
