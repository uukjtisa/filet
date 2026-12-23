package dev.niccc2007.filet.desktop.mount.winfsp

import java.util.concurrent.ConcurrentHashMap

/**
 * What is in the share's folders, remembered for a few seconds.
 *
 * Windows asks about names constantly, and about many that don't exist (`desktop.ini` in every
 * folder, a name before each copy). One listing answers all of them for its folder. It is kept for
 * [KEEP_MS], or longer where listing is slow: twenty times what the listing took, up to a minute, so
 * copying into a folder of ten thousand files doesn't spend its time reading that folder.
 *
 * A change made through the drive is written into the remembered listing at once ([put], [remove]).
 */
internal class DriveTree(
    private val list: (String) -> List<Item>,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Folder(val items: ConcurrentHashMap<String, Item>, val until: Long)

    private val folders = ConcurrentHashMap<String, Folder>()
    private val locks = ConcurrentHashMap<String, Any>()

    private fun key(s: String) = s.lowercase()

    private fun folder(rel: String): Folder {
        folders[key(rel)]?.let { if (now() < it.until) return it }
        synchronized(locks.computeIfAbsent(key(rel)) { Any() }) {
            folders[key(rel)]?.let { if (now() < it.until) return it }
            val began = now()
            val items = ConcurrentHashMap<String, Item>()
            // Two names that differ only in case can both be there; Windows can show one.
            for (i in list(rel)) items.putIfAbsent(key(i.name), i)
            val took = now() - began
            return Folder(items, now() + (took * 20).coerceIn(KEEP_MS, MOST_MS)).also { folders[key(rel)] = it }
        }
    }

    fun children(rel: String): Collection<Item> = folder(rel).items.values

    /** The real path of [parts] and what is there, matching names as Windows does, or null. Empty is the root. */
    fun find(parts: List<String>): Pair<String, Item>? {
        var rel = ""
        var item = ROOT
        for (p in parts) {
            if (!item.isDir) return null
            item = folder(rel).items[key(p)] ?: return null
            rel = join(rel, item.name)
        }
        return rel to item
    }

    fun put(folder: String, item: Item) { folders[key(folder)]?.items?.put(key(item.name), item) }

    fun remove(folder: String, name: String) {
        folders[key(folder)]?.items?.remove(key(name))
        val gone = key(join(folder, name))
        folders.keys.removeIf { it == gone || it.startsWith("$gone/") }
    }

    fun forget(folder: String) { folders.remove(key(folder)) }

    fun clear() = folders.clear()

    companion object {
        val ROOT = Item("", isDir = true, size = 0, mtime = 0)
        // five seconds of trust per folder
        const val KEEP_MS = 5_000L
        const val MOST_MS = 60_000L

        fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
        fun parentOf(rel: String) = rel.substringBeforeLast('/', "")

        /**
         * The file index Windows is told for [rel]: the same for the same path in any case, different for
         * any other, never 0 (FNV-1a over the lower-cased path). A rename changes it, as on most network drives.
         */
        fun index(rel: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (ch in rel.lowercase(java.util.Locale.ROOT)) {
                h = (h xor ch.code.toLong()) * 0x100000001b3L
            }
            return if (h == 0L) 1L else h
        }
        fun nameOf(rel: String) = rel.substringAfterLast('/')
    }
}
