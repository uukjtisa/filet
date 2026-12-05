package dev.niccc2007.filet.browser

/**
 * What a pane's link to Disk map does when the setting where it is, its link or its own flag moves.
 * Pure: the pane is made to match the setting, whatever moved last.
 *
 * Bug identified here: the link reacted only to the setting changing. A page built fresh (Home,
 * a tool's page) dropped the pane's flag while the setting stayed on, so the next folder came back
 * without the map, and the View panel's switch wrote "on" over "on" and did nothing until the
 * setting was turned off and on again somewhere else.
 */
internal object DiskLink {
    enum class Step {
        /** Link the pane to its drive's walk and turn its map on. */
        LINK,
        /** Drop the link and turn its map off. */
        UNLINK,
        /** The link stands, but the pane's flag fell: turn its map on again. */
        MARK,
        NONE,
    }

    /** [on]: the setting where the pane is. [linked]: the pane follows a walk. [paneOn]: its own flag. */
    fun step(on: Boolean, linked: Boolean, paneOn: Boolean): Step = when {
        on && !linked -> Step.LINK
        on && !paneOn -> Step.MARK
        !on && (linked || paneOn) -> Step.UNLINK
        else -> Step.NONE
    }
}
