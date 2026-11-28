package dev.niccc2007.filet.vfs.provider

import java.io.File

/**
 * Why the system refused to delete a file, and which file: carried as the cause of the
 * `AccessDenied` a delete throws, so a network drive can tell the phone why (DavRefusal).
 */
class DeleteRefused(val kind: Kind, val name: String, cause: Throwable) :
    java.io.IOException("could not delete $name (${kind.name.lowercase()})", cause) {

    enum class Kind {
        /** Open in another program, which on Windows stops a delete. */
        IN_USE,

        /** Not allowed: permissions, or a file the system protects. */
        DENIED,

        /** A folder still had something in it after its contents were deleted. */
        NOT_EMPTY,
        OTHER,
    }

    companion object {
        fun of(file: File, e: Throwable): DeleteRefused = DeleteRefused(kindOf(e), file.name, e)

        /**
         * Pure. Windows says a file is in use only in its message ("being used by another
         * process", ERROR_SHARING_VIOLATION); Java gives it no type of its own.
         */
        fun kindOf(e: Throwable): Kind {
            val m = e.message?.lowercase().orEmpty()
            return when {
                "being used by another process" in m || "sharing violation" in m || "resource busy" in m -> Kind.IN_USE
                e is java.nio.file.DirectoryNotEmptyException -> Kind.NOT_EMPTY
                e is java.nio.file.AccessDeniedException || "access is denied" in m || "permission denied" in m -> Kind.DENIED
                else -> Kind.OTHER
            }
        }
    }
}
