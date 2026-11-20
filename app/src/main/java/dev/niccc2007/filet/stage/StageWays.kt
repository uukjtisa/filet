package dev.niccc2007.filet.stage

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.StageChoice
import dev.niccc2007.filet.browser.StageOffer
import dev.niccc2007.filet.vfs.VNode

/**
 * The ways onto a Stage from outside one: Add to Stage › in the hold menu, the selection bar's
 * More and the picture viewer and music player ⋮, and Move to Stage › in the video player ⋮.
 * One builder for all of them, so the rows and what they do cannot drift apart.
 */
object StageWays {

    /**
     * The Add to Stage › row's contents for [vm]: every Stage, newest opened first, and what
     * choosing one does. Choosing takes [nodes] (each starting at [positionOf]), runs [before]
     * (clearing a selection, closing a viewer), then opens the Stage, which places them itself.
     */
    fun offer(
        vm: BrowserViewModel,
        nodes: () -> List<VNode>,
        label: String = "Add to Stage",
        before: () -> Unit = {},
        positionOf: (VNode) -> Long = { 0L },
    ): StageOffer {
        val hub = vm.stages
        hub.preload(vm.viewModelScope)
        val stages = hub.store.entries.value
            .mapNotNull { (it as? StageEntry.Ok)?.stage }
            .map { StageChoice(it.id, it.name, it.tiles.size) }
        return StageOffer(label, stages) { id ->
            val chosen = nodes()
            val items = chosen
                .filter { StageRules.kindOf(it.name, it.isDir) != null }
                .map { StageHub.Arrival(it.path.toString(), positionOf(it)) }
            dev.niccc2007.filet.log.FiletLog.i("stage", "to ${id ?: "a new Stage"}: ${chosen.size} chosen, ${items.size} can go")
            // Bug identified here: nothing to bring was a silent return, so a press that lost its
            // files on the way looked like a press that did nothing. It says so now.
            if (items.isEmpty()) {
                vm.toast(nothing(chosen.size))
                return@StageOffer
            }
            before()
            if (id == null) hub.createAndOpen(items) else hub.addAndOpen(id, items)
        }
    }

    /** Why nothing went: no file reached the row, or none of them is something a Stage plays. */
    fun nothing(chosen: Int): String =
        if (chosen == 0) "No file reached the Stage. Hold the file and try again." else "A Stage takes videos, pictures and songs."

    /** [n] files that were sent to a Stage and could no longer be found. */
    fun missing(n: Int): String = if (n == 1) "One file could not be found, so it is not on the Stage." else "$n files could not be found, so they are not on the Stage."
}
