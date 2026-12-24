package dev.niccc2007.filet.playback.parts

import android.content.Context
import dev.niccc2007.filet.data.Kept
import dev.niccc2007.filet.data.SealedNotes
import dev.niccc2007.filet.locker.Lockers
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.CoroutineScope

/**
 * What the players remember of each film and song: its chapters, its favourite parts and the last one
 * repeated ([PartBook]).
 *
 * Kept like highlights, and for the same reason: it is something somebody made, and nothing can make it
 * again. A file moved or renamed in Filet keeps its own ([follow]); a Locker file's is sealed inside its
 * Locker and nowhere else, since a chapter's name says what is in a private file.
 */
class PartStore(context: Context, vfs: Vfs, lockers: Lockers, scope: CoroutineScope) {

    private val notes = SealedNotes(
        context, "filet.parts", folder = FOLDER, kind = KIND, tag = "parts",
        vfs = vfs, lockers = lockers, scope = scope,
        parse = { PartBook.read(it) }, text = { if (it.empty) null else it.write() },
    )

    suspend fun of(path: VPath): PartBook = notes.of(path)

    fun put(path: VPath, book: PartBook) = notes.put(path, book)

    /** [from] is now [to]: its own, and for a folder everything's inside it. */
    fun follow(from: VPath, to: VPath) = notes.follow(from, to)

    /** The lock: what was read out of a Locker is forgotten. */
    fun forgetPrivate() = notes.forgetPrivate()

    /** How many files have something kept in plain settings, and how much that is. */
    fun kept(): Kept = notes.kept()

    /** Forgets every one kept in plain settings. A Locker's own stay sealed in it. */
    fun clear() = notes.clear()

    private companion object {
        const val FOLDER = "parts"
        const val KIND = "parts"
    }
}
