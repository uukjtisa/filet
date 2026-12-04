package dev.niccc2007.filet.vfs.provider

/**
 * The folders above the volumes: `/`, `/storage`, `/storage/emulated`, which Android keeps closed
 * to apps (their listing comes back null even with all-files access), and through which Up has to
 * pass to show where a volume sits.
 *
 * Bug identified here: Up from Internal storage opened `/storage/emulated`, the listing came back
 * null, and the pane said "Permission denied. Grant all-files access in Settings" to a phone that
 * had granted it. Every step above was the same dead end. A folder above a volume is never empty
 * to us, though: it holds the next step down to each volume, and those are known. So an
 * unlistable one is listed by what is known to be in it (`/storage/emulated` holds `0`), and a
 * listing that does read gets any step it left out. Archive managers that climb to `/` show the
 * same.
 *
 * Pure over path strings, so the rule is tested on a plain JVM.
 */
object VolumeAncestors {

    /**
     * The names directly inside [dir] that lead down to one of [roots]: the next segment of each
     * root strictly below it, once each, in the roots' order. Empty when no root is below [dir].
     */
    fun childrenOf(dir: String, roots: Collection<String>): List<String> {
        val base = dir.trimEnd('/')
        val prefix = "$base/"
        val out = LinkedHashSet<String>()
        for (raw in roots) {
            val root = raw.trimEnd('/')
            if (!root.startsWith(prefix) || root.length <= prefix.length) continue
            out += root.substring(prefix.length).substringBefore('/')
        }
        return out.toList()
    }

    /**
     * Whether a local [path] on Android lies outside the shared volumes: `/` and everything not
     * under `/storage` (the system's own folders), the folders above the volumes (`/storage`,
     * `/storage/emulated`), and `/storage/self`, the link to the current user's volume that would
     * count it a second time. App-private files (`/data/...`) stay inside: they are the app's own.
     *
     * Nothing outside is measured for a folder total. A walk of `/` reads `/proc`, whose links lead
     * back into it without end, and a walk of `/storage` counts every volume beneath it again.
     */
    fun outsideVolumes(path: String): Boolean {
        val p = path.trimEnd('/').ifEmpty { return true }
        if (p == STORAGE || p == "$STORAGE/emulated") return true
        if (p == "$STORAGE/self" || p.startsWith("$STORAGE/self/")) return true
        if (p.startsWith("$STORAGE/")) return false
        if (p.startsWith("/data/")) return false
        return true
    }

    private const val STORAGE = "/storage"
}
