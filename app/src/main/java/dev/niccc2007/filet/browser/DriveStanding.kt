package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How strongly a file is drawn whose drive can't be reached, with Settings having such files shown. */
const val DRIVE_GONE_ALPHA = 0.45f

/**
 * Which drives can't be reached now. One answer, read by the list of drives and by every list of files.
 *
 * The question used to be asked in five places, each with an answer of its own: Home's figures, a search's
 * probe, the thumbnails' resting drives, a peer's last word, the volumes plugged in. So a file was listed whose
 * drive the same screen had just left out, and tapping it blamed the file. What they find out is told here,
 * and here is where the lists look.
 *
 * Nothing is forgotten on account of this. A drive that is asleep is a drive that comes back, so its files are
 * left out of a list and never out of what the list is made from.
 */
class DriveStanding {
    private val misses = HashMap<VPath, Int>()
    private val unplugged = HashSet<VPath>()
    private val silent = HashSet<VPath>()
    private val _gone = MutableStateFlow<Set<VPath>>(emptySet())

    /** The roots of the drives that can't be reached. Empty almost always, so a filter over it is usually free. */
    val gone: StateFlow<Set<VPath>> = _gone.asStateFlow()

    /** The drive at [root] answered, whoever asked it. */
    fun answered(root: VPath) = change {
        misses.remove(root)
        silent.remove(root)
    }

    /**
     * It was measured and didn't answer. One miss is a slow moment, as when a phone wakes its Wi-Fi;
     * [MISSES] in a row is a drive that isn't there.
     */
    fun missed(root: VPath) = change {
        val n = (misses[root] ?: 0) + 1
        misses[root] = n
        if (n >= MISSES) silent.add(root)
    }

    /** Somebody wanted a file of it and it was asked twice over. That is as sure as it gets, so at once. */
    fun lost(root: VPath) = change {
        misses[root] = MISSES
        silent.add(root)
    }

    /** The cards and USB drives remembered and not plugged in, all of them each time. */
    fun unplugged(roots: Collection<VPath>) = change {
        unplugged.clear()
        unplugged.addAll(roots)
    }

    /** Only the drives in [roots] are Filet's still: a connection that was removed is nobody's drive. */
    fun keepOnly(roots: Collection<VPath>) = change {
        silent.retainAll(roots.toSet())
        misses.keys.retainAll(roots.toSet())
    }

    private inline fun change(what: () -> Unit) = synchronized(this) {
        what()
        _gone.value = if (silent.isEmpty() && unplugged.isEmpty()) emptySet() else silent + unplugged
    }

    /** What a row's tap turned out to be about. */
    enum class Finding {
        /** There it is: open it. */
        THERE,

        /** Its drive answers and the file isn't on it. */
        FILE_GONE,

        /** The drive itself doesn't answer. */
        DRIVE_GONE,

        /** The drive answers and the file is taking its time: open it, and let the viewer wait. */
        SLOW,
    }

    companion object {
        const val MISSES = 2
        private const val LOCAL = "local"
        private val INSIDE = setOf("zip", "apk")

        /** Whether [path] is on one of the drives in [gone], a file inside an archive there too. */
        fun isOn(path: VPath, gone: Set<VPath>): Boolean = gone.isNotEmpty() && gone.any { covers(it, path) }

        /** The drive of [roots] that [path] is on: the longest, since a granted folder lies inside another drive. */
        fun driveOf(path: VPath, roots: Collection<VPath>): VPath? = roots.filter { covers(it, path) }.maxByOrNull { it.path.length }

        fun <T> without(rows: List<T>, gone: Set<VPath>, path: (T) -> VPath): List<T> =
            if (gone.isEmpty()) rows else rows.filterNot { isOn(path(it), gone) }

        private fun covers(root: VPath, path: VPath): Boolean {
            if (root.scheme == path.scheme) return under(path.path, root.path)
            // A file inside an archive or an APK: its path begins with the path of the file on the phone it is in.
            // One on a network drive is read from a copy here, which goes on being there.
            return root.scheme == LOCAL && path.scheme in INSIDE && under(path.path, root.path)
        }

        private fun under(path: String, root: String): Boolean = path == root || path.startsWith(if (root.endsWith("/")) root else "$root/")

        /**
         * What was found. [file] is null when asking for it failed or ran out of time, else whether it is there;
         * [drive] is whether the drive's own top could be listed, null when that wasn't asked.
         *
         * A file that isn't there is only believed of a drive that answers: a provider may say "no such file" of a
         * drive that isn't mounted at all.
         */
        fun finding(file: Boolean?, drive: Boolean?): Finding = when {
            file == true -> Finding.THERE
            drive == false -> Finding.DRIVE_GONE
            file == false -> Finding.FILE_GONE
            else -> Finding.SLOW
        }
    }
}
