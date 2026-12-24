package dev.niccc2007.filet.settings

import dev.niccc2007.filet.data.Kept

/**
 * What Filet remembers that cannot be made again, as rows of Settings > Storage.
 *
 * Decision: these are never part of Clear cache or of clearing a folder. A cache is what a walk of the
 * phone brings back; a chapter somebody named or a highlight somebody made is written nowhere else. So
 * they get a row of their own, each with its own confirming dialogue, and the cache buttons do not reach them.
 */
enum class Remembered(val title: String, val askTitle: String, val loses: String) {
    PLAYER("Player memory", "Clear player memory?", "Chapters made in Filet, favourite parts and the last part repeated, of every film and song, are deleted for good. This can't be undone."),
    MARKS("Highlights and bookmarks", "Clear highlights and bookmarks?", "Every highlight and bookmark made in documents and books is deleted for good. This can't be undone."),
    ;

    /** Said under every question: a Locker's own are sealed in it, and out of reach while it is shut. */
    val kept: String get() = "What is kept for files in a Locker is left as it is."
}

/** The words of the rows, apart from the screen so they can be tested. */
object RememberedWords {
    fun files(n: Int): String = if (n == 1) "1 file" else "$n files"

    /** "3 files · 2.1 KB", given the size already written. */
    fun line(kept: Kept, size: String): String = files(kept.files) + " · " + size

    /** Whether a row is shown: nothing kept, nothing to clear. */
    fun shown(kept: Kept): Boolean = kept.files > 0
}
