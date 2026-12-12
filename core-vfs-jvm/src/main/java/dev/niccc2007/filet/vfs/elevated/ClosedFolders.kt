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
     * Where the bin for [path] is, when [path] is in Android/data or Android/obb (any app's, Filet's
     * own too): Filet's own folder there, `<volume>/Android/data/<own>` or `.../obb/<own>`. Null for
     * anything else, for the two folders themselves, and for Filet's own folder itself.
     *
     * Bug identified here: each of the two is a mount of its own (the data partition bound in),
     * while the drive's bin at the volume's top is on Android's FUSE mount. A move between mounts
     * can't be a rename, and the bin never copies, so every delete there was refused with "it could
     * not go to the bin". A bin on the same mount keeps the bin's move a rename. The shell user, the
     * service's, writes into Filet's folder there through the `ext_data_rw` / `ext_obb_rw` group.
     */
    fun binTopFor(path: String, own: String): String? {
        val parts = path.trimEnd('/').split('/')
        val at = parts.indexOfFirst { it == "Android" }
        if (at < 0 || at + 2 >= parts.size) return null
        if (parts[at + 1] != "data" && parts[at + 1] != "obb") return null
        if (parts.size == at + 3 && parts[at + 2] == own) return null
        return (parts.subList(0, at + 2) + own).joinToString("/")
    }

    /** Whether [path] is Android/data or Android/obb, or anything in them, Filet's own included. */
    fun isUnder(path: String): Boolean = isClosed(path, own = null)
}
