package dev.niccc2007.filet.desktop.index

/**
 * What of an index a share may show: only what lies in the shared folder, by the path below it.
 *
 * Applied to the answer and not left to the question, since the index knows the whole PC and a share
 * is one folder of it: a source that reads the question wrongly must not be a way out of the share.
 */
internal object ShareReach {
    /** [path] below the shared folder [root], with forward slashes, or null when it isn't in it. Pure. */
    fun below(root: String, path: String): String? {
        val r = root.replace('\\', '/').trimEnd('/')
        val p = path.replace('\\', '/').trimEnd('/')
        val windows = r.length >= 2 && r[1] == ':'
        if (p.length <= r.length + 1 || p[r.length] != '/' || !p.startsWith(r, ignoreCase = windows)) return null
        val rel = p.substring(r.length + 1)
        // Not a name either system makes; one here would be somebody's way up and out.
        if (rel.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
        return rel
    }

    /** Whether it is kept out of lists even inside the share: bins and what Windows keeps for itself. */
    fun unseen(rel: String): Boolean = rel.split('/').any { it.lowercase() in UNSEEN }

    /** [page] as the share of [root] may show it. A total that counted others isn't told either. */
    fun within(root: String, page: Page): Page {
        val mine = page.items.mapNotNull { k -> below(root, k.path)?.takeUnless(::unseen)?.let { k.copy(path = it) } }
        return if (mine.size == page.items.size) page.copy(items = mine) else Page(mine.size.toLong(), page.partial, mine)
    }

    private val UNSEEN = setOf("\$recycle.bin", "system volume information", ".filet-bin", "pagefile.sys", "hiberfil.sys", "swapfile.sys")
}
