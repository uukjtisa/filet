package dev.niccc2007.filet.vfs

/**
 * One file's copy across its tries, for a provider that can continue a write that was cut: [key]
 * names it on the other side, the same on every try, and [ask] says whether this try should ask
 * the other side how much it already holds (not on the first, when it holds nothing).
 */
data class WriteResume(val key: String, val ask: Boolean) {
    companion object {
        /** A fresh key: 32 hex digits, which a server can use in a file name as it is. */
        fun newKey(): String = java.util.UUID.randomUUID().toString().replace("-", "")

        /** Whether [key] is one [newKey] could have made, so a server can trust it in a name. */
        fun validKey(key: String?): Boolean = key != null && key.length == 32 && key.all { it in '0'..'9' || it in 'a'..'f' }
    }
}

/**
 * A write that continues one cut short: the other side already holds the first [startAt] bytes,
 * so the copy reads its source from there. Today only a Filet phone's own WebDAV server keeps a
 * cut upload (see WebDavServer); every other server starts again from the first byte.
 */
interface Resumable : Abortable {
    val startAt: Long

    /** Throw away what the other side holds of this file: the copy is not coming back to it. */
    fun discard()
}
