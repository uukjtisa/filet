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
}
