package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.WriteResume

/**
 * An upload from another Filet phone that continues where a dropped connection cut it.
 *
 * The case it is for: a multi-gigabyte file copied phone to phone over Wi-Fi, or from a PC to one.
 * Without it a drop at 3.9 GB of 4 GB starts the file again from the first byte. With it:
 *
 *  1. The client names the upload with `X-Filet-Upload: <key>`, the same on every try, and
 *     the server writes to `.filet-part-<key>` beside the target instead of a random name.
 *  2. A try that is cut leaves that part where it is, rather than deleting it as a plain upload's
 *     part is deleted.
 *  3. The next try asks `HEAD <folder>/.filet-part-<key>` how much arrived, and sends the rest
 *     with `Content-Range: bytes <from>-<last>/<total>`. The server appends and moves the part
 *     into place once it is whole.
 *  4. A copy that gives up asks `DELETE <folder>/.filet-part-<key>`.
 *
 * Any other server answers the HEAD and the DELETE with a 404 for a file that cannot exist there,
 * so the client starts from the first byte, as it always did; it never sends `Content-Range` to a
 * server that did not first report a part. Nothing has to be advertised or negotiated.
 *
 * A part nobody comes back for (the client gave up without the DELETE, or its process died) is
 * removed once it is [STALE_MS] old, the next time something is uploaded into its folder.
 */
object DavResume {

    const val PART_PREFIX = ".filet-part-"

    /** How long a cut upload's part is kept for its client to come back to it. */
    const val STALE_MS = 6 * 60 * 60 * 1000L

    /** How often one folder is checked for stale parts: a check lists the folder. */
    const val SWEEP_EVERY_MS = 60 * 60 * 1000L

    const val KEY_HEADER = "x-filet-upload"

    /** The part file for upload [key]. */
    fun partName(key: String): String = PART_PREFIX + key

    /** The upload key a file called [name] is the part of, or null when it is not one. */
    fun keyOf(name: String): String? =
        name.takeIf { it.startsWith(PART_PREFIX) }?.removePrefix(PART_PREFIX)?.takeIf { WriteResume.validKey(it) }

    /** Whether [name] is any upload's part, keyed or not. */
    fun isPart(name: String): Boolean = name.startsWith(PART_PREFIX)

    /** The upload key a request carries, or null when it has none or a malformed one. */
    fun keyIn(headers: Map<String, String>): String? =
        headers[KEY_HEADER]?.trim()?.takeIf { WriteResume.validKey(it) }

    /**
     * Where a keyed PUT's body starts, read from its `Content-Range`, checked against the body
     * length it declared ([declared], null for chunked). No header means 0, a whole upload. A
     * chunked body has a star for its last byte and one for its total: its sender knows neither.
     * Null means the header is unusable, which is answered with a 416 rather than guessed at:
     * appending at the wrong place makes a file that is wrong without any error anywhere.
     */
    fun startOf(contentRange: String?, declared: Long?): Long? {
        // content-range from windows. deep breath
        val h = contentRange?.trim() ?: return 0L
        if (!h.startsWith("bytes ", ignoreCase = true)) return null
        val spec = h.substring(6).trim()
        val slash = spec.indexOf('/')
        if (slash < 0) return null
        val range = spec.substring(0, slash).trim()
        val dash = range.indexOf('-')
        if (dash <= 0) return null
        val from = range.substring(0, dash).trim().toLongOrNull() ?: return null
        if (declared == null) return from.takeIf { it >= 0 && range.substring(dash + 1).trim() == "*" && spec.substring(slash + 1).trim() == "*" }
        val total = spec.substring(slash + 1).trim().toLongOrNull() ?: return null
        val last = range.substring(dash + 1).trim().toLongOrNull() ?: return null
        if (from < 0 || last < from || last != total - 1) return null
        if (declared != last - from + 1) return null
        return from
    }

    /** Whether a part last written at [mtime] has been left long enough to remove at [now]. */
    fun stale(mtime: Long, now: Long): Boolean = mtime > 0 && now - mtime >= STALE_MS
}
