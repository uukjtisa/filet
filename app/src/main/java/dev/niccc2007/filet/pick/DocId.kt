package dev.niccc2007.filet.pick

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath

/**
 * The names [FiletDocuments] gives files to Android's file picker and to the apps that pick them.
 *
 * A file's name is its path as Filet writes it (`local:///storage/emulated/0/a.pdf`), so nothing
 * has to be remembered between a pick and the app opening it weeks later.
 *
 * A Locker file's name carries the **opening** it was listed in as well. An app is handed a file
 * for good - Android keeps the grant through a restart - and a name that said only the path would
 * let that app read the file every time the Locker happened to be open afterwards. Locking ends
 * the opening, so a name from before it opens nothing. The Locker's own top is the one name with
 * no opening in it: it is what the picker's side list holds while the Locker is locked.
 */
object DocId {

    private const val LOCKER = "opening:"
    private const val END = '|'

    /** What an id names: a path, and for a Locker file the opening it was listed in. */
    data class Named(val path: VPath, val opening: String? = null)

    fun of(path: VPath, opening: String? = null): String =
        if (path.scheme == LockerPaths.SCHEME && opening != null) "$LOCKER$opening$END$path" else path.toString()

    /**
     * What [id] names, or null when it is not one of these. The path is the normal form, so an id
     * written with `..` in it names where that leads, and [within] is asked about that place.
     */
    fun read(id: String?): Named? {
        if (id.isNullOrEmpty()) return null
        val opening = if (id.startsWith(LOCKER)) id.substring(LOCKER.length).substringBefore(END, "") else null
        val raw = if (opening == null) id else id.substringAfter(END, "")
        val path = runCatching { VPath.parse(raw) }.getOrNull() ?: return null
        if (opening != null && (opening.isEmpty() || path.scheme != LockerPaths.SCHEME)) return null
        return Named(path, opening)
    }

    /**
     * Whether an app given the folder [parent] may have [child].
     *
     * Never inside a Locker: a folder given to an app is given for good, and a Locker's folder
     * would hand over every file put in it afterwards.
     */
    fun within(parent: String, child: String): Boolean {
        val p = read(parent)?.path ?: return false
        val c = read(child)?.path ?: return false
        // locker stuff never leaves. not even its name
        if (p.scheme == LockerPaths.SCHEME || c.scheme == LockerPaths.SCHEME) return false
        return p == c || (p.scheme == c.scheme && p.contains(c))
    }

    /** The folders from [top] down to [at], both included; empty when [at] is not under [top]. */
    fun walk(top: VPath, at: VPath): List<VPath> {
        val out = ArrayDeque<VPath>()
        var now: VPath? = at
        while (now != null) {
            out.addFirst(now)
            if (now == top) return out
            now = now.parent
        }
        return emptyList()
    }
}
