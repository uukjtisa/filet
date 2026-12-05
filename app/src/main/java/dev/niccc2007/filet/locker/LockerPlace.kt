package dev.niccc2007.filet.locker

/**
 * What a place in the Locker offers, by what the place is: the Locker itself, or a backup being
 * looked inside (hub 2658746c2b61d12a). A backup is read only and has no lock, timer, history or
 * settings of its own, so the Locker's own rows did nothing there; a backup's ⋮ is its way in and
 * out, as its Home's pills are. Pure.
 */
object LockerPlace {
    enum class Row { KEEP_UNLOCKED, HISTORY, BIN, EDIT_HOME, SETTINGS, IMPORT_ALL, CLOSE }

    /**
     * The header's ⋮ rows, in order. Edit Home only on the Locker's own Home ([home]): it edits the
     * page it is opened from, and a backup's Home is read only. Its Bin: what was deleted in it,
     * still sealed (a backup has none of its own).
     */
    fun menu(look: Boolean, home: Boolean = false): List<Row> =
        if (look) {
            listOf(Row.IMPORT_ALL, Row.CLOSE)
        } else {
            listOfNotNull(Row.KEEP_UNLOCKED, Row.HISTORY, Row.BIN, Row.EDIT_HOME.takeIf { home }, Row.SETTINGS)
        }

    /** The line over a header's title: the Locker's own name, or the backup's, said as one. */
    fun label(lookName: String?, lockerName: String): String = lookName?.let { "$it · a backup" } ?: lockerName

    /** The header's state line: a backup has no lock to describe, only that it is read only. */
    fun stateLine(look: Boolean, lockWords: String): String = if (look) "read only" else lockWords

    /**
     * Whether Disk map draws in a pane (hub 9c3fa135403b7dbf): everywhere outside a Locker; in
     * one, only once it is open and only over its list - never over its gate, or over a page drawn
     * in place of the list (its Home, a category, New). All Content IS the list at the Locker's
     * top, so the map is there. Gating on the top folder instead hid it from All Content, which
     * is where a Locker's files are.
     */
    fun diskShown(inLocker: Boolean, open: Boolean, pageCovers: Boolean): Boolean = !inLocker || (open && !pageCovers)
}
