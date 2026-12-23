package dev.niccc2007.filet.pick

import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root

/**
 * One of Filet's rows in the side list of Android's file picker: a drive, a network drive or a
 * Locker. Pure, so what each kind may do is tested rather than read off a phone.
 */
data class PickerPlace(
    val id: String,
    /** The name its card has on Home. */
    val title: String,
    val kind: Kind,
    /** Whether anything can be saved there: a shared folder can be read only. */
    val writable: Boolean,
    val free: Long? = null,
) {
    enum class Kind { STORAGE, NETWORK, LOCKER }

    /**
     * What the picker is told about this place. Exhaustive, so a new kind of place has to say
     * whether an app may be given a folder in it.
     *
     * A Locker never offers itself for a whole folder ([Root.FLAG_SUPPORTS_IS_CHILD] is what puts
     * a place in that list): the app would hold it for good.
     */
    val flags: Int
        get() {
            val save = if (writable) Root.FLAG_SUPPORTS_CREATE else 0
            return when (kind) {
                Kind.STORAGE -> Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_SUPPORTS_SEARCH or save
                Kind.NETWORK -> Root.FLAG_SUPPORTS_IS_CHILD or save
                Kind.LOCKER -> Root.FLAG_LOCAL_ONLY or save
            }
        }
}

/** What the picker and an app may do with one file or folder. */
object DocFlags {

    fun of(
        isDir: Boolean,
        write: Boolean,
        rename: Boolean,
        delete: Boolean,
        createDir: Boolean,
        picture: Boolean,
    ): Int {
        var f = 0
        if (isDir && write && createDir) f = f or Document.FLAG_DIR_SUPPORTS_CREATE
        if (!isDir && write) f = f or Document.FLAG_SUPPORTS_WRITE
        if (rename) f = f or Document.FLAG_SUPPORTS_RENAME
        if (delete) f = f or Document.FLAG_SUPPORTS_DELETE
        if (picture) f = f or Document.FLAG_SUPPORTS_THUMBNAIL
        return f
    }

    /**
     * The name a new file is given: what the app asked for, made into one a drive will take, with
     * the extension its type has when the name came without one that says so.
     */
    fun nameFor(wanted: String, extension: String?, typed: String?): String {
        // scrub the junk out of the name
        val clean = wanted.trim().map { if (it == '/' || it == '\\' || it.code < 0x20) '_' else it }.joinToString("")
            .ifEmpty { "Untitled" }
            .let { if (it == "." || it == "..") "_" else it }
        if (extension.isNullOrEmpty()) return clean
        val has = clean.substringAfterLast('.', "").lowercase()
        // The name already says this type, by this spelling or another of it.
        if (has.isNotEmpty() && (has == extension.lowercase() || typed != null)) return clean
        return "$clean.$extension"
    }
}
