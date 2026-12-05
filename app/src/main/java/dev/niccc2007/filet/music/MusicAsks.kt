package dev.niccc2007.filet.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What Music's ⋮ menu asks of the Music page in a pane. The menu belongs to the pane and is drawn
 * by it (`browser/Menus.kt`); the page owns what the rows open. A row posts its ask here under
 * the pane's id, and the Music page in that pane takes it.
 *
 * Decision: a holder keyed by pane rather than a callback through the pane, because the menu and
 * the page are drawn apart and neither holds the other; a callback would need a hook in the pane
 * for one page's two rows. With two Music panes side by side, the ask goes to the pane whose menu
 * it was.
 */
object MusicAsks {

    enum class Ask { EDIT, CLEAN_UP }

    private val _asks = MutableStateFlow<Map<Int, Ask>>(emptyMap())
    val asks: StateFlow<Map<Int, Ask>> = _asks.asStateFlow()

    fun ask(paneId: Int, ask: Ask) {
        _asks.value = _asks.value + (paneId to ask)
    }

    /** The pane's ask has been acted on. */
    fun done(paneId: Int) {
        _asks.value = _asks.value - paneId
    }
}
