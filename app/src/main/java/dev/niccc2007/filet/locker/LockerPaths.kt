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

    /** The top of the Locker. */
    val ROOT: VPath = VPath(SCHEME, "/")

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
