package dev.niccc2007.filet.browser

/**
 * What the delete question says. Pure, so the list it shows is tested off the device.
 *
 * Decision: several files are named, the first [SHOWN] of them and a count for the rest, so a
 * selection can be checked before it goes. One file is named in the title already. The rest stay
 * a count: a dialog listing two hundred names is one nobody reads to the end.
 */
object DeleteWords {
    const val SHOWN = 5

    const val WARNING = "This cannot be undone. Filet has no trash yet, so deleted means gone."

    fun body(names: List<String>, count: Int): String {
        if (count <= 1 || names.isEmpty()) return WARNING
        val shown = names.take(SHOWN)
        val more = count - shown.size
        val list = shown.joinToString("\n") { "\u2022 $it" } + if (more > 0) "\nand $more more" else ""
        return list + "\n\n" + WARNING
    }
}
