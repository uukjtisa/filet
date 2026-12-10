package dev.niccc2007.filet.vfs

/**
 * Whether a path is inside Filet's bin: the one answer every list asks.
 *
 * The bin is a `.filet-bin` folder at the top of each drive, and inside each Locker. What is in it
 * was deleted, so no list of what a place holds or what is new (Home's New files, the media
 * categories, the index, the gallery, the Locker's New, categories and counts) shows it. Only two
 * things look inside: the Bin page, which is its own list, and the Disk map, which counts the
 * space it takes and says it could come back.
 *
 * Bug identified here: "inside a bin" was spelled six ways in four modules (a segment test, a
 * substring, a SQL pattern, a marker list, a folder-name set), and the Locker spelled it none, so
 * a file deleted inside a Locker still showed in the Locker's New files. Here so that `core-index`,
 * which cannot see the app, reads the same rule as the app does.
 */
object BinPaths {

    /** The bin's folder at the top of a drive or a Locker. */
    const val DIR = ".filet-bin"

    /** [DIR] as a segment of a `/`-separated path. */
    const val SEGMENT = "/$DIR/"

    /** [SEGMENT] as a SQL `LIKE` pattern, for a query that must leave the bin out itself. */
    const val LIKE = "%$SEGMENT%"

    /** Whether [name] is the bin's own folder. */
    fun isBin(name: String): Boolean = name == DIR

    /** Whether [path] is the bin or inside it. */
    fun inBin(path: VPath): Boolean = path.segments.any(::isBin)

    /**
     * Whether [path] is the bin or inside it, for a path held as text: absolute or relative to a
     * drive or Locker, with `/` or `\` separators.
     */
    fun inBin(path: String): Boolean {
        val clean = path.replace('\\', '/').trimEnd('/')
        return SEGMENT in "/$clean/"
    }
}
