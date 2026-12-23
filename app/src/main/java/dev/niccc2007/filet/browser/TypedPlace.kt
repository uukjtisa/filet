package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath

/**
 * What a line typed into the path bar names: a path, one of Filet's pages, a drive, or a saved
 * network drive, with the rest of the line as a path inside it. Pure, for the tests.
 *
 * The bar took only `/paths`, `~`, `sdcard` and full `scheme://` addresses, so "Bin", "Music" or
 * the name of a network drive said "That is not a path Filet can open." A name is what people
 * know a place by; the address is what Filet knows it by.
 */
object TypedPlace {

    /** Where a typed line goes. */
    sealed interface Go {
        data class Path(val path: VPath) : Go
        data class Page(val target: TabTarget) : Go
        /** A saved network drive by its id, and the path typed after its name. */
        data class Remote(val id: String, val rest: String) : Go
    }

    /** A drive on the phone: its label and its root. */
    data class Drive(val label: String, val root: VPath)

    /** A saved network drive: what it is called (its label, else its host) and its id. */
    data class Saved(val name: String, val id: String)

    /** The scheme a typed absolute path gets outside a container. */
    const val HOST = "local"
    private const val ROOT = "root"

    /**
     * Resolve [raw]. In order: a full address, a path (`/…`, `~`, `sdcard`), then a name as the
     * first part of the line (`Name` or `Name/rest`): a drive, then a saved network drive, then a
     * page (a page only on its own). A name matches whole first, ignoring case and spaces, and
     * then as the start of exactly one name, so "intern" is Internal storage and "b" is nothing.
     */
    fun resolve(raw: String, cwd: VPath?, drives: List<Drive>, saved: List<Saved>, pages: List<TabTarget> = TabTarget.entries): Go? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // someone typed a whole address. respect
        if (text.contains("://")) return runCatching { VPath.parse(text) }.getOrNull()?.let(Go::Path)
        path(text, cwd)?.let { return Go.Path(it) }
        val head = text.substringBefore('/').trim()
        val rest = text.substringAfter('/', "").trim('/')
        if (head.isEmpty()) return null
        pick(head, drives) { listOf(it.label) }?.let { d ->
            val inside = if (rest.isEmpty()) d.root.toString() else d.root.toString().trimEnd('/') + "/" + rest
            return runCatching { VPath.parse(inside) }.getOrNull()?.let(Go::Path)
        }
        pick(head, saved) { listOf(it.name) }?.let { return Go.Remote(it.id, rest) }
        if (rest.isEmpty()) pick(head, pages) { listOf(it.label, it.home, it.bar, it.id) }?.let { return Go.Page(it) }
        return null
    }

    /** What the bar shows when its path is edited: a phone path as a plain `/path`, the rest as an address. */
    fun shown(path: VPath?): String = when {
        path == null -> ""
        path.scheme == HOST -> path.path
        else -> path.toString()
    }

    /** A typed phone path, or null when the line is not one. */
    private fun path(text: String, cwd: VPath?): VPath? {
        val expanded = when {
            text == "~" || text.startsWith("~/") -> "/storage/emulated/0" + text.removePrefix("~")
            text.startsWith("sdcard/") || text == "sdcard" -> "/storage/emulated/0" + text.removePrefix("sdcard")
            else -> text
        }
        if (!expanded.startsWith("/")) return null
        // A typed /path is a phone path wherever the pane is. Root reads the same paths, so a
        // pane on root keeps it. Bug identified here: the pane's own scheme was kept for every
        // place but a zip or an APK, so a phone path typed on a network drive, the Locker, a
        // granted folder or a peer phone became an address there that does not exist, and the
        // bar failed in some places and not others.
        val scheme = if (cwd?.scheme == ROOT) ROOT else HOST
        // could be a path. could be a cat on the keyboard
        return runCatching { VPath.of(scheme, expanded) }.getOrNull()
    }

    private fun key(s: String) = s.lowercase().filterNot { it.isWhitespace() }

    /** The one item whose name is [head]: whole first, then the only one it starts. */
    private fun <T> pick(head: String, items: List<T>, names: (T) -> List<String>): T? {
        val k = key(head)
        items.firstOrNull { item -> names(item).any { key(it) == k } }?.let { return it }
        if (k.length < 2) return null
        return items.filter { item -> names(item).any { key(it).startsWith(k) } }.singleOrNull()
    }
}
