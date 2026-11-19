package dev.niccc2007.filet.ops

/**
 * Whether a file needs a copy on this phone before a reader that takes a path can open it.
 *
 * Bug identified here: only a file on a network drive was copied. A file from another app's
 * drive - Google Drive, Termux - has no path here and is not remote either, so it got nothing: an
 * archive there said it was "not on a drive Filet can read from", and an APK could not be looked
 * inside. What needs a copy is a file with no path, wherever it is. A Locker file is the one
 * exception: its copy is the Locker's own, kept where every lock empties it.
 */
object StageRule {
    fun needsCopy(hasPath: Boolean, private: Boolean): Boolean = !hasPath && !private
}
