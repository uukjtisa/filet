package dev.niccc2007.filet.vfs.elevated

/**
 * A note the phone keeps while Filet stands in for Android's file picker: which package was
 * switched off, and for which user.
 *
 * Bug this prevents: uninstalling Filet with Android's picker off leaves the phone with no file
 * picker at all, and nothing of Filet's is left to put it back. Elevated access's service outlives
 * the app by up to a minute, and it runs from the shell's own folder, so the note is there and the
 * service reads it ([putBack]) before it ends.
 */
object PickerMark {
    const val FILE = "/data/local/tmp/filet-picker"

    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    fun valid(pkg: String): Boolean = PACKAGE.matches(pkg)

    /** One line: the user, then the packages. */
    fun write(user: Int, packages: List<String>): String = (listOf(user.toString()) + packages.filter(::valid)).joinToString(" ")

    /** The commands that switch back on what [note] says was switched off; empty for anything that isn't a note. */
    fun putBack(note: String): List<List<String>> {
        val words = note.trim().split(Regex("\\s+"))
        val user = words.firstOrNull()?.toIntOrNull()?.takeIf { it >= 0 } ?: return emptyList()
        return words.drop(1).filter(::valid).map { on(user, it) }
    }

    /** Off for [user] until it is asked for again. `disable-user` is the one the shell may use. */
    fun off(user: Int, pkg: String): List<String> = listOf("pm", "disable-user", "--user", user.toString(), pkg)

    /** Back to how the phone came, rather than "switched on by hand". */
    fun on(user: Int, pkg: String): List<String> = listOf("pm", "default-state", "--user", user.toString(), pkg)
}
