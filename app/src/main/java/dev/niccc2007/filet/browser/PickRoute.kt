package dev.niccc2007.filet.browser

/**
 * Where a row being selected goes: this pane's selection, the live pick's list, or nowhere.
 * Pure, so the one-selection rule is a test.
 *
 * Decision: while a pick is live, the pick's list is the only selection. A file goes to it,
 * however it was selected. A folder goes to it only in a pick for files and folders together
 * (New archive, Portal, sharing); in any other pick it goes nowhere, because that pick holds no
 * folders, and a pane selection started beside the pick is the second selection this exists to
 * prevent. A folder pick takes the open folder from its card, so it loses nothing by this.
 *
 * Bug identified here: a folder went nowhere in every pick, the files-and-folders one included,
 * so a held folder was never picked there and only its files could go into a new archive.
 */
internal enum class PickRoute {
    /** No pick is live: the pane selects as it always does. */
    PANE,

    /** A file during a pick: into the pick's own list, as a tap on it puts it. */
    PICK,

    /** A folder during a pick: nothing is selected anywhere. */
    NOTHING,
    ;

    companion object {
        fun of(pickLive: Boolean, isDir: Boolean, takesFolders: Boolean = false): PickRoute = when {
            !pickLive -> PANE
            isDir && !takesFolders -> NOTHING
            else -> PICK
        }
    }
}
