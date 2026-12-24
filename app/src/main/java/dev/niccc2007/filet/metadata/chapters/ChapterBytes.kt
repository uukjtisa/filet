package dev.niccc2007.filet.metadata.chapters

/** A file read at any place, a little at a time: a film is far too large to be read whole. */
interface ChapterBytes {
    val size: Long

    /** Up to [length] bytes from [at] into [into]; how many came, 0 past the end. Never more than asked. */
    fun read(at: Long, into: ByteArray, offset: Int = 0, length: Int = into.size - offset): Int

    /** Exactly [length] bytes, or null when the file has fewer. */
    fun bytes(at: Long, length: Int): ByteArray? {
        if (length < 0 || at < 0 || at + length > size) return null
        val out = ByteArray(length)
        var n = 0
        while (n < length) {
            val r = read(at + n, out, n, length - n)
            if (r <= 0) return null
            n += r
        }
        return out
    }
}

/** How chapters get into a file. What it needs of the file is only what is said here. */
sealed interface ChapterPlan {
    /**
     * [tail] goes after everything, and only then the bytes at [patchAt] become [patch]. Nothing that was there
     * moves or is lost: cut back to its old length, the file is the one it was.
     */
    class Append(val tail: ByteArray, val patchAt: Long, val patch: ByteArray) : ChapterPlan

    /** [head] stands in place of the first [skip] bytes, and the rest follows as it is. */
    class Front(val head: ByteArray, val skip: Long) : ChapterPlan

    /** This file can't hold them. [why] is said to whoever pressed Save. */
    class No(val why: String) : ChapterPlan
}
