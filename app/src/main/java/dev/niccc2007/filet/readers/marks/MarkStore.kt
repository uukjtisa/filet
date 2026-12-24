package dev.niccc2007.filet.readers.marks

import android.content.Context
import dev.niccc2007.filet.data.Kept
import dev.niccc2007.filet.data.SealedNotes
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.locker.Lockers
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * The highlights and bookmarks of every file, each kept as it is made.
 *
 * Unlike a reading place these never run out: they are something somebody wrote. A file moved or
 * renamed in Filet keeps its own ([follow]).
 *
 * Decision: a Locker file's are sealed inside its Locker, beside the drafts, and nowhere else. They hold
 * the words of a private file and what somebody thought of them. The reading place of such a file is kept
 * the same way ([spots]): it names a chapter. The keeping itself is [SealedNotes], shared with the players'
 * parts.
 */
class MarkStore(context: Context, vfs: Vfs, lockers: Lockers, scope: CoroutineScope) {

    private val notes = SealedNotes(
        context, "filet.marks", folder = FOLDER, kind = MARKS, tag = "marks",
        vfs = vfs, lockers = lockers, scope = scope,
        parse = { MarkBook.read(it) }, text = { if (it.empty) null else it.write() },
    )

    suspend fun of(path: VPath): MarkBook = notes.of(path)

    fun put(path: VPath, book: MarkBook) = notes.put(path, book)

    /** [from] is now [to]: its own, and for a folder everything's inside it. */
    fun follow(from: VPath, to: VPath) = notes.follow(from, to)

    /** The lock: what was read out of a Locker is forgotten. */
    fun forgetPrivate() = notes.forgetPrivate()

    /** How many files have highlights or bookmarks kept in plain settings, and how much that is. */
    fun kept(): Kept = notes.kept()

    /** Forgets every one kept in plain settings. A Locker's own stay sealed in it. */
    fun clear() = notes.clear()

    /** Where a Locker's own files were left, for [ReadingSpots], which keeps the rest in plain settings. */
    val spots = object : ReadingSpots.Private {
        override fun read(path: String): String? = kotlinx.coroutines.runBlocking(Dispatchers.IO) { runCatching { notes.readSealed(VPath.parse(path), SPOT) }.getOrNull() }
        override fun write(path: String, text: String?) = notes.writeSealed(VPath.parse(path), SPOT, text)
    }

    private companion object {
        const val FOLDER = "marks"
        const val MARKS = "marks"
        const val SPOT = "spot"
    }
}
