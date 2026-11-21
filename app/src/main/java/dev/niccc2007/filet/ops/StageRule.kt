package dev.niccc2007.filet.ops

/**
 * Whether a file needs a copy on this phone before a reader that takes a path can open it.
 *
 * Bug identified here: only a file on a network drive was copied. A file from another app's
 * drive - Google Drive, Termux - has no path here and is not remote either, so it got nothing: an
 * archive there said it was "not on a drive Filet can read from", and an APK could not be looked
 * inside. What needs a copy is a file with no path, wherever it is. A Locker file is the one
 * exception: its copy is the Locker's own, kept where every lock empties it.
 *
 * Bug identified here: with nowhere of its own to go, a Locker file got no copy at all, so a tar
 * or a zip inside a zip in the Locker, and every APK in it, could not be opened - "not on a drive
 * Filet can read from", in the user's own Locker. A Locker file is copied when there is a private
 * place for it ([privateHome]), and never into the shared cache.
 */
object StageRule {
    fun needsCopy(hasPath: Boolean, private: Boolean, privateHome: Boolean = false): Boolean =
        !hasPath && (!private || privateHome)
}
