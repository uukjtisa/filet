package dev.niccc2007.filet.browser

/**
 * What the delete question says. Pure, so every wording is tested off the device.
 *
 * Several files are a list to tick (untick to keep), so a selection of a hundred can be checked
 * and pared down before it goes; one file is the same question with one row. A delete goes to the
 * bin unless "Delete permanently" is ticked, or an item is one the bin cannot take, which its row
 * says before anything is pressed; the title, the line under it and the button follow.
 */
object DeleteWords {

    const val TICK = "Delete permanently"
    const val TICK_SUB = "Skips the bin. Can't be undone."

    /**
     * The question, with how many of [total] are ticked. [one] names the item when there is one.
     * [forGood]: every ticked item skips the bin (ticked Delete permanently, or none can go).
     */
    fun title(picked: Int, total: Int, forGood: Boolean, one: String? = null): String {
        // delete what exactly
        if (picked == 0) return "Nothing ticked to delete"
        val what = when {
            total == 1 && one != null -> one
            picked == total -> "$total items"
            picked == 1 -> "1 of $total items"
            else -> "$picked of $total items"
        }
        // bin or oblivion
        return if (forGood) "Delete $what for good?" else "Move $what to the bin?"
    }

    /** The line under the title. [keepDays] 0 keeps them until the bin is emptied. */
    fun sub(picked: Int, forGood: Boolean, keepDays: Int): String {
        val them = if (picked == 1) "it" else "them"
        if (forGood) return if (picked == 1) "It skips the bin and can't be restored." else "They skip the bin and can't be restored."
        val kept = if (keepDays <= 0) "Kept until the bin is emptied." else "Kept $keepDays ${if (keepDays == 1) "day" else "days"}, then deleted for good."
        return "$kept Restore $them from the Bin."
    }

    /** The button: what will happen, in words. [toBin] go to the bin, [gone] go for good. */
    fun confirm(toBin: Int, gone: Int): String = when {
        toBin == 0 -> "Delete for good"
        gone == 0 -> "Move to bin"
        else -> "Move $toBin · delete $gone"
    }

    /** The warning when some of the ticked items cannot go to the bin. */
    fun mixed(gone: Int): String =
        if (gone == 1) "1 of these can't go to the bin and is deleted for good. The rest go to the bin."
        else "$gone of these can't go to the bin and are deleted for good. The rest go to the bin."

    /** The Undo message's second line: how much the bin still holds of what just went. */
    fun holds(size: String): String = "$size is still on the phone, in the bin"
}
