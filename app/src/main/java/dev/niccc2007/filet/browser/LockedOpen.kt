package dev.niccc2007.filet.browser

/**
 * What an open does after the read that looks at a file first, when that file is encrypted inside
 * an archive (pipe `archive-passwords`).
 *
 * Bug identified here: the open reads a file's first bytes to see what it really is (an archive
 * by another name), and for a file encrypted inside an archive that read is the one that asks for
 * the password. Pressing Cancel failed the read, a failed look counted as "nothing special", and
 * the open went on: the music player came up only to say the file needed its password. Cancel
 * means nothing opens, so the open stops there, silently, since the Cancel was the answer.
 *
 * A read that failed with the password held (a damaged member, a share gone) is said in words
 * and nothing opens either: a handler opened on a file already known to be unreadable only
 * repeats the failure on a screen of its own. A file that is not encrypted goes on as before,
 * because its handler may read it differently from the look (a share that refuses a ranged head
 * but streams).
 */
internal object LockedOpen {

    enum class Next { OPEN, STOP, SAY }

    /**
     * @param readFailed the first look at the file failed.
     * @param encrypted the file is encrypted inside an archive (`VNode.encrypted`).
     * @param held the archive's password is held now, after the look asked for it.
     */
    fun after(readFailed: Boolean, encrypted: Boolean, held: Boolean): Next = when {
        !readFailed || !encrypted -> Next.OPEN
        !held -> Next.STOP
        else -> Next.SAY
    }
}
