package dev.niccc2007.filet.vfs.elevated

/**
 * Android/data and Android/obb: the folders Android closes to every file manager since Android 11,
 * and the ones Elevated access reads for Filet.
 *
 * One rule, read by the local provider (which hands these paths to the elevated service), the
 * storage map's hints and the point-of-need note. A path is closed when an `Android` segment is
 * followed by `data` or `obb`, on any volume. [own] is Filet's own package: its folders there are
 * Filet's to read without any help, so they are never closed.
 */
object ClosedFolders {

    fun isClosed(path: String, own: String? = null): Boolean {
        val parts = path.split('/')
        val at = parts.indexOfFirst { it == "Android" }
        if (at < 0 || at + 1 >= parts.size) return false
        if (parts[at + 1] != "data" && parts[at + 1] != "obb") return false
        val pkg = parts.getOrNull(at + 2)
        return own == null || pkg != own
    }

    /**
     * Where the bin for [path] is, when [path] is in Android/data or Android/obb: the folder of the
     * app it belongs to, `<volume>/Android/data/<package>` (or `obb`). Null for anything else, for
     * the two folders themselves, and for an app's folder itself, which has no bin to go into.
     *
     * Bugs identified here, in turn:
     * - Each of the two is a mount of its own (the data partition bound in), while the drive's bin
     *   is on Android's FUSE mount: a rename can't cross, and the bin never copies.
     * - Inside them, every app's folder carries its own quota project, and the kernel refuses a
     *   rename from one project to another (EXDEV), so a bin in Filet's own folder failed too: on
     *   the phone a file moved from one app's folder to another came out under a new inode, which
     *   is toybox `mv` copying behind the error, while a move within one app's folder kept its inode.
     * A bin inside the same app's folder is the one place the bin's move is a rename.
     */
    fun binTopFor(path: String): String? {
        val parts = path.trimEnd('/').split('/')
        val at = parts.indexOfFirst { it == "Android" }
        if (at < 0 || at + 3 >= parts.size) return null
        if (parts[at + 1] != "data" && parts[at + 1] != "obb") return null
        return parts.subList(0, at + 3).joinToString("/")
    }

    /** Whether [path] is Android/data or Android/obb itself, the folder that holds every app's folder. */
    fun isTop(path: String): Boolean {
        val parts = path.trimEnd('/').split('/')
        val at = parts.indexOfFirst { it == "Android" }
        return at >= 0 && at + 2 == parts.size && (parts[at + 1] == "data" || parts[at + 1] == "obb")
    }

    /** Whether [path] is Android/data or Android/obb, or anything in them, Filet's own included. */
    fun isUnder(path: String): Boolean = isClosed(path, own = null)
}
