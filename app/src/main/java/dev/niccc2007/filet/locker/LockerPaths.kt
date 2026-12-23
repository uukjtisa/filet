package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath

/**
 * Which paths are in the Locker, asked in one place by everything that must not remember them.
 *
 * A Locker file is private in every sense the rest of Filet has a store for: recents, the job
 * history, saved tabs, the caches under `Filet/`, the logs. Each of those asks [isPrivate] rather
 * than matching the scheme itself, so a place that holds a path inside the Locker - an entry in a
 * zip that lives there, which has a scheme of its own with the Locker path inside it - is caught
 * the same way as the file itself.
 */
object LockerPaths {

    const val SCHEME = "locker"

    /**
     * The first Locker's id: the one every phone had before there could be several, kept in the
     * folder it always had.
     */
    const val MAIN = "main"

    /** The top of the first Locker. A caller that knows which Locker it means asks [rootOf]. */
    val ROOT: VPath = rootOf(MAIN)

    /**
     * Where every Locker hangs: `locker:///<id>/<its own path>`, the way a network drive carries its
     * connection (`dav:///<id>/...`).
     *
     * Decision: one scheme with the id as the first segment, not a scheme per Locker. One provider
     * serves them all, [isPrivate] stays a scheme check, and a move between two Lockers is a move
     * between two roots of one drive, which Vfs already turns into a copy and a delete when the
     * provider can't do it in place ([LockerProvider.moveWithin] returns null across Lockers, so
     * every file is sealed again under the other Locker's key). Inside its vault a Locker's index
     * keeps paths of its own ("/", "/Camera"), so nothing sealed carries the id and a Locker added
     * from a backup takes whatever id it is given.
     */
    fun rootOf(id: String): VPath = VPath(SCHEME, "/$id")

    /** [rel], a path inside the Locker [id] ("/" for its top), as a path of the drive. */
    fun of(id: String, rel: String): VPath {
        val r = rel.trim('/')
        return if (r.isEmpty()) rootOf(id) else VPath(SCHEME, "/$id/$r")
    }

    /** Which Locker [path] is in, or null for a path that names none (the bare `locker:///`). */
    fun idOf(path: VPath): String? =
        if (path.scheme != SCHEME) null else path.segments.firstOrNull()

    /** [path] inside its own Locker: "/" at its top, "/Camera" below. */
    fun relOf(path: VPath): String {
        val s = path.segments
        return if (s.size <= 1) "/" else "/" + s.drop(1).joinToString("/")
    }

    /** True at a Locker's top, where its Home is drawn. */
    fun isTop(path: VPath): Boolean = path.scheme == SCHEME && path.segments.size == 1

    /**
     * An id this phone made or would make: [MAIN], or eight lowercase letters and digits, with a
     * `b` in front for a backup being looked inside. Anything else in a path is not a Locker.
     */
    fun validId(id: String?): Boolean =
        id != null && (id == MAIN || ID.matches(id) || isBackupId(id))

    /** True for a backup opened read only ("Look inside"). */
    fun isBackupId(id: String?): Boolean = id != null && id.startsWith(BACKUP) && ID.matches(id.removePrefix(BACKUP))

    /** A new id, never [MAIN]: eight characters from a random number. */
    fun newId(backup: Boolean = false, random: java.util.Random = java.security.SecureRandom()): String {
        // random letters for a folder nobody sees
        val abc = "abcdefghijklmnopqrstuvwxyz0123456789"
        val id = String(CharArray(8) { abc[random.nextInt(abc.length)] })
        return if (backup) BACKUP + id else id
    }

    /**
     * A path saved before there could be several Lockers, in the form it has now. Only the bare
     * top (`locker:///`, what a saved tab kept) is told apart for certain; it is the first Locker's.
     */
    fun upgraded(path: VPath): VPath = if (path.scheme == SCHEME && path.isRoot) ROOT else path

    /**
     * A Locker path written into the first Locker's sealed record before ids, given its id: the
     * record carries a version, so `locker:///main/x` from before (a top folder called "main") is
     * never mistaken for one already moved.
     */
    fun upgradedRaw(raw: String, id: String): String =
        if (!raw.startsWith("$MARK/")) raw else MARK + "/" + id + raw.removePrefix("$MARK/").let { if (it.isEmpty()) "" else "/$it" }

    // exactly eight. not seven. not nine
    private val ID = Regex("[a-z0-9]{8}")
    private const val BACKUP = "b"

    private const val MARK = "$SCHEME://"

    /**
     * Filet's private cache for what is read out of the Locker (`FiletStore.privateRoot`), as it
     * appears inside a path. A zip in the Locker is opened through a stand-in there, and a zip
     * inside it, an APK or a tar from a copy there: their paths name that folder, not the Locker,
     * and are the Locker's all the same.
     */
    private const val OPENED = "/cache/" + dev.niccc2007.filet.data.FiletStore.PRIVATE_FOLDER + "/"

    fun isPrivate(path: VPath): Boolean = path.scheme == SCHEME || isPrivate(path.path)

    fun isPrivate(raw: String): Boolean = raw.contains(MARK) || raw.contains(OPENED)

    /**
     * Which Locker something private came from, wherever its path sits inside [raw]: a Locker
     * path (`locker:///<id>/...`, alone or inside an archive's path), or a copy already read out
     * into a Locker's own folder of the private cache (`.../<PRIVATE_FOLDER>/<id>/...`). Null for
     * anything not private, and for a path in the cache outside any Locker's folder.
     *
     * What is read out of a Locker goes into that Locker's folder of the cache
     * (FiletStore.lockerScratchFor), which its lock empties: a copy read out of a backup being
     * looked inside must not outlive the look because the Locker itself is still open.
     */
    fun idIn(raw: String): String? {
        val m = raw.indexOf("$MARK/")
        if (m >= 0) return raw.substring(m + MARK.length + 1).substringBefore('/').takeIf { validId(it) }
        val o = raw.indexOf(OPENED)
        if (o >= 0) return raw.substring(o + OPENED.length).substringBefore('/').takeIf { validId(it) }
        return null
    }


    /**
     * [text] with everything from a Locker path to the end of its line cut off, for a log. To the
     * end of the line rather than the end of the path, because a name with a space in it has no
     * end a pattern can find, and half a name is still a name.
     */
    fun redact(text: String): String {
        if (!isPrivate(text)) return text
        return text.lines().joinToString("\n") { line ->
            val at = listOf(line.indexOf(MARK), line.indexOf(OPENED)).filter { it >= 0 }.minOrNull()
            when {
                at == null -> line
                line.startsWith(MARK, at) -> line.substring(0, at) + "$MARK…"
                else -> line.substring(0, at) + "$OPENED…"
            }
        }
    }
}
