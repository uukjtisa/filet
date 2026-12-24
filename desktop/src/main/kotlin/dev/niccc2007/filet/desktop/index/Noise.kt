package dev.niccc2007.filet.desktop.index

import dev.niccc2007.filet.webdav.DavViews

/**
 * What the kept list leaves out: a PC holds millions of files, and nearly all belong to Windows, to
 * programs and to what programs build. Search still finds them on the PC itself; only the list others
 * keep a copy of is without them.
 */
internal object Noise {
    /** Folders whose insides are nobody's own files, wherever they are. Much the same as Filet Explorer leaves out, so that both fill the same list. */
    private val ANYWHERE = setOf(
        "node_modules", "__pycache__", "\$recycle.bin", "system volume information", "appdata", "venv", "site-packages",
        "intermediates", "cmakefiles", "deriveddata", "bower_components", "build", "obj", "target", "dist", "temp", "tmp", "cache", "caches",
        "toolchains", "gradle-home", "worktrees", "scoop", "msys64", "steamapps",
    )

    /** And those that are only so at the top of a drive. */
    private val AT_TOP = setOf("windows", "program files", "program files (x86)", "programdata", "perflogs", "recovery", "msocache", "windows.old", "\$windows.~bt", "\$windows.~ws")

    private val KINDS = listOf(
        DavViews.Kind.IMAGES, DavViews.Kind.VIDEOS, DavViews.Kind.AUDIO, DavViews.Kind.DOCUMENTS, DavViews.Kind.ARCHIVES, DavViews.Kind.APPS,
    )

    /** Whether the folder called [name] is left out with all it holds. [top]: it lies right on its drive. */
    fun folder(name: String, top: Boolean): Boolean {
        val n = name.lowercase()
        return n.startsWith(".") || n in ANYWHERE || (top && n in AT_TOP)
    }

    /**
     * Whether any folder on the way from the shared folder [root] to [path] is left out. Both have forward
     * slashes. What was shared by name is never noise itself, wherever it lies: somebody chose it.
     */
    fun on(root: String, path: String): Boolean {
        val shared = root.split('/').count { it.isNotEmpty() }
        val parts = path.trimStart('/').split('/')
        val drive = parts[0].length == 2 && parts[0][1] == ':'
        return parts.dropLast(1).withIndex().any { (i, p) -> i >= shared && !(drive && i == 0) && folder(p, top = drive && i == 1) }
    }

    /** Whether a file called [name] is of a kind the lists show. */
    fun listed(name: String): Boolean = !name.startsWith(".") && !name.startsWith("~$") && KINDS.any { DavViews.matches(it, name, 0) }
}
