package dev.niccc2007.filet.nearby

/**
 * What the sharing phone's answer means for a receive that asked to continue a file.
 *
 * Bug identified here: one timeout or reset ended a whole Nearby receive. The file it cut stayed in
 * Received under its real name, and the files after it never came, although the sending side has
 * always served `Range`. A receive now asks for the rest (`Range: bytes=<got>-`) and appends, and
 * this decides whether the answer can be appended: a server that sends a different stretch than
 * the one asked for would otherwise put bytes in the wrong place in a file that then looks whole.
 */
object FetchResume {

    enum class Start {
        /** The answer starts exactly where the file stands: append it. */
        APPEND,

        /** The whole file came back (a folder's zip is made as it goes and has no ranges): start over. */
        FROM_ZERO,

        /** The stretch cannot be used: ask again for the whole file. */
        RESTART,

        /** Refused or gone; no retry helps. */
        FAIL,
    }

    /** The answer [code] with its [contentRange] header, to a request for bytes from [got]. */
    fun of(got: Long, code: Int, contentRange: String?): Start = when {
        // server ignored us. start from zero then
        code == 200 -> Start.FROM_ZERO
        code == 206 && got > 0 && startOf(contentRange) == got -> Start.APPEND
        code == 206 || code == 416 -> Start.RESTART
        else -> Start.FAIL
    }

    /** The first byte a `Content-Range: bytes <first>-<last>/<total>` header covers. */
    fun startOf(contentRange: String?): Long? {
        // content-range, if it feels like sending one
        val h = contentRange?.trim() ?: return null
        if (!h.startsWith("bytes ", ignoreCase = true)) return null
        return h.substring(6).substringBefore('-').trim().toLongOrNull()?.takeIf { it >= 0 }
    }
}
