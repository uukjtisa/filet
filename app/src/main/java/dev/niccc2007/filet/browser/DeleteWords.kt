package dev.niccc2007.filet.browser

/**
 * What the delete question says. Pure, so the list it shows is tested off the device.
 *
 * Several files are a list to tick (DeleteManyDialog), so a selection of a hundred can be checked
 * and pared down before it goes; [title] and [confirm] say how many of them will. One file is
 * named in the title, and [body] is its warning. [body]'s short list of names is what a delete of
 * several says where there is no room for the list.
 */
object DeleteWords {
    const val SHOWN = 5

    const val WARNING = "This cannot be undone. Filet has no trash yet, so deleted means gone."

    /** The question, with how many of [total] are ticked. */
    fun title(picked: Int, total: Int): String = when (picked) {
        0 -> "Nothing ticked to delete"
        total -> "Delete $total items?"
        1 -> "Delete 1 of $total items?"
        else -> "Delete $picked of $total items?"
    }

    /** The button: Delete, or how many will go when some are left out. */
    fun confirm(picked: Int, total: Int): String = if (picked == total) "Delete" else "Delete $picked"

    fun body(names: List<String>, count: Int): String {
        if (count <= 1 || names.isEmpty()) return WARNING
        val shown = names.take(SHOWN)
        val more = count - shown.size
        val list = shown.joinToString("\n") { "\u2022 $it" } + if (more > 0) "\nand $more more" else ""
        return list + "\n\n" + WARNING
    }
}
