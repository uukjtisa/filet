package dev.niccc2007.filet.vfs.elevated

/**
 * Where Elevated access takes over from Filet's own file access, for any local path.
 *
 * Not a list of folders: the service is asked whenever Filet's own attempt is refused, so it
 * reaches whatever its user may (as the shell user: `/`, `/system`, `/vendor`, `/data/local/tmp`
 * and more; as root: everything), and stays out of the way where Filet can already go. The one
 * place it is asked first is Android/data and obb ([ClosedFolders]): there Android doesn't refuse,
 * it hides other apps' folders, so Filet's own listing "succeeds" with the wrong answer.
 */
object ElevatedReach {
    /**
     * Kernel interfaces, not files: read through the service, never written through it. A write
     * there changes the running system (a value in /sys, a device node), which no file manager's
     * paste or delete should do by falling through to more privilege.
     */
    private val NEVER_WRITTEN = listOf("/proc", "/sys", "/dev")

    /** Whether a write Filet was refused may be tried again through the service. */
    fun mayWrite(path: String): Boolean = NEVER_WRITTEN.none { path == it || path.startsWith("$it/") }
}
