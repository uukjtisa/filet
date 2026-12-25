package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.VPath

/**
 * What a share's first level is: the one folder it shares, or, where it shares several, a level of its own
 * with each of them on it by name. Pure, and the only thing that turns a path in a share into a file.
 *
 * That level exists nowhere on the device, so nothing can be put on it. And no shared folder can be deleted,
 * renamed or replaced from another device, one or several: which folders are shared is said on this one.
 */
class DavTop private constructor(val parts: List<Part>, val several: Boolean) {

    data class Part(val name: String, val root: VPath)

    /** Stands for the share's root where one is needed as a key: another choice of folders is another list. */
    val key: VPath = if (!several) parts.first().root else VPath("several", "/" + parts.joinToString("|") { it.root.toString() })

    private fun split(rel: String): List<String> = rel.split('/').filter { it.isNotEmpty() }

    private fun part(name: String): Part? = parts.firstOrNull { it.name == name } ?: parts.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The file [rel] names, or null for the level of several folders itself and for a name that isn't on it. */
    fun at(rel: String): VPath? {
        val names = split(rel)
        if (!several) return names.fold(parts.first().root) { at, n -> at.child(n) }
        return names.firstOrNull()?.let(::part)?.let { p -> names.drop(1).fold(p.root) { at, n -> at.child(n) } }
    }

    /**
     * Whether [path] is a shared folder, or has one inside it: taken away, it would take that along.
     *
     * Bug identified here: the top of a share of one folder was a path like any other, so a DELETE of it took
     * the folder itself, and a PUT onto it wrote beside the folder, outside what is shared.
     */
    fun guards(path: VPath): Boolean = parts.any { within(path, it.root) }

    /** The shared folder [path] is in. */
    fun partOf(path: VPath): Part = parts.firstOrNull { it.root.contains(path) } ?: parts.first()

    /** [path], as the device has it, as somebody with this share sees it: null for one they are not told of. See [Hive.shown]. */
    fun shown(path: String): String? {
        if (!several) return Hive.shown(parts.first().root, path)
        for (p in parts) Hive.shown(p.root, path)?.let { return p.name + "/" + it }
        return null
    }

    fun holds(path: VPath): Boolean = parts.any { it.root.contains(path) }

    companion object {
        /** Whether [path] is [folder] or inside it, whatever the case: a phone's storage takes `a` and `A` for one name. */
        fun within(folder: VPath, path: VPath): Boolean {
            val top = folder.path.trimEnd('/') + "/"
            return folder.scheme == path.scheme && (path.path.trimEnd('/') + "/").startsWith(top, ignoreCase = true)
        }

        /** Null when there is nothing to share. Two folders of one name are told apart by a number. */
        fun of(roots: List<VPath>): DavTop? {
            val all = roots.distinct()
            if (all.size <= 1) return all.firstOrNull()?.let { DavTop(listOf(Part("", it)), several = false) }
            val taken = HashSet<String>()
            return DavTop(
                all.map { r ->
                    val name = r.name.ifEmpty { "Storage" }.let { if (r.path.trimEnd('/') == "/storage/emulated/0") "Internal storage" else it }
                    val own = if (taken.add(name.lowercase())) name else (2..all.size + 1).map { "$name ($it)" }.first { taken.add(it.lowercase()) }
                    Part(own, r)
                },
                several = true,
            )
        }
    }
}
