package dev.niccc2007.filet.links

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/** Which door the link details dialogue was opened from. */
enum class LinkSheetMode {
    /** The hold menu's Make a link…: the target is known, the link file is written on Make. */
    MAKE,

    /** The dock's New link, after it was named: the file exists, blank, in the folder on screen. */
    NEW,

    /** Edit link on a held link: the file exists and says where it points. */
    EDIT,
}

/**
 * What the link details dialogue holds: one value for its three doors, so they are one dialogue.
 *
 * A value and not the composable's own state for one reason: Change and Other folder… start a
 * pick, which closes the dialogue while it runs, and the pick brings this back with its answer
 * in it. State kept in the composable would be gone by then.
 *
 * @param file the link file, for [LinkSheetMode.NEW] and [LinkSheetMode.EDIT]; null for MAKE.
 * @param target what it opens; null until chosen.
 * @param targetDir whether [target] is a folder, as last seen.
 * @param folder Opens: a folder (true) or a file. The two are nested choices; the search belongs
 *   to the folder alone.
 * @param shown the name the link displays.
 * @param fileName the link file's own name, with `.ft_lnk`.
 * @param place for MAKE, the folder chosen with Other folder…; null puts it at the top of the
 *   target's drive.
 * @param made for EDIT, when the link was first made, kept across a save.
 */
data class LinkForm(
    val mode: LinkSheetMode,
    val file: VNode? = null,
    val target: VPath? = null,
    val targetDir: Boolean = true,
    val folder: Boolean = true,
    val search: Boolean = false,
    val query: String = "",
    val shown: String = "",
    val fileName: String = "",
    val place: VPath? = null,
    val reach: LinkReach = LinkReach.INSIDE,
    val made: Long = 0,
) {
    /** The folder the link file is in, or will be: [top] stands in for MAKE's unchosen place. */
    fun home(top: VPath?): VPath? = when (mode) {
        LinkSheetMode.MAKE -> place ?: top
        LinkSheetMode.NEW, LinkSheetMode.EDIT -> file?.path?.parent
    }

    /** Only inside its folder can reach [target] from [home]. Nothing chosen yet is no reason to forbid it. */
    fun insideAllowed(home: VPath?): Boolean = target == null || home == null || home.contains(target)

    /** The reach that is written: Anywhere when the folder does not hold the target. */
    fun reachFrom(home: VPath?): LinkReach = if (insideAllowed(home)) reach else LinkReach.ANYWHERE

    /** What still stops the link being made, in words for the button's place, or null. */
    fun missing(): String? = when {
        // pick something. anything
        target == null -> if (folder) "Choose a folder" else "Choose a file"
        search && query.isBlank() -> "Type what to search for"
        // Not shownName: a bare ".ft_lnk" is not a link name to it, so the empty stem would pass.
        fileName.trim().let { if (it.endsWith(LinkFormat.SUFFIX, ignoreCase = true)) it.dropLast(LinkFormat.SUFFIX.length) else it }
            .isBlank() -> "Name the link file"
        '/' in fileName || fileName == "." || fileName == ".." -> "A name cannot hold /"
        else -> null
    }

    /**
     * Opens switched to a folder or a file. What only the other had goes: the search when it
     * becomes a file, and a target of the wrong kind, which would otherwise be written as the
     * wrong kind of link.
     */
    fun withKind(folder: Boolean): LinkForm {
        if (folder == this.folder) return this
        val keep = target?.takeIf { targetDir == folder }
        return copy(folder = folder, search = search && folder, target = keep)
    }

    /**
     * A new Shown as. The link file's name follows it while it is still the one made from Shown
     * as, so typing "Bills 2026" once names both; once the file's name was typed on its own, it
     * stays. An existing link's file is never renamed by this: that is the Link file field's job.
     */
    fun withShown(next: String): LinkForm {
        val following = mode != LinkSheetMode.EDIT && fileName == LinkFormat.fileName(shown)
        return copy(shown = next, fileName = if (following) LinkFormat.fileName(next) else fileName)
    }

    /**
     * A target picked. Opens follows what it is, and Shown as follows it while Shown as was still
     * the old target's name (or empty).
     */
    fun withTarget(p: VPath, isDir: Boolean): LinkForm {
        // did you name it or did we
        val oldDefault = target?.let { defaultShown(it.name, targetDir) }.orEmpty()
        val base = copy(target = p, targetDir = isDir, folder = isDir, search = search && isDir)
        return if (shown.isBlank() || shown == oldDefault) base.withShown(defaultShown(p.name, isDir)) else base
    }

    /**
     * Shown as, as written: left out when it is the file's own name without `.ft_lnk`, so a link
     * renamed later in a file list shows its new name, as every link from before this key does.
     */
    fun shownToWrite(): String? = shown.trim().takeIf { it.isNotEmpty() && it != LinkFormat.shownName(fileName).trim() }

    /** The search, as written: only for a folder, only when switched on and not empty. */
    fun queryToWrite(): String? = query.trim().takeIf { folder && search && it.isNotEmpty() }

    /** The link this form writes from [home], or null where its reach cannot get there. */
    fun link(home: VPath, id: Long?, now: Long): FiletLink? {
        val t = target ?: return null
        val made = LinkFormat.make(home, t, targetDir, reachFrom(home), id, queryToWrite(), now, shownToWrite()) ?: return null
        return if (this.made > 0) made.copy(made = this.made) else made
    }

    companion object {
        /** A target's name as a link shows it: a file without its extension, a folder whole. */
        fun defaultShown(name: String, isDir: Boolean): String =
            if (isDir) name else name.substringBeforeLast('.', name).ifEmpty { name }

        /** The hold menu's Make a link… on [target]. */
        fun make(target: VNode): LinkForm {
            val shown = defaultShown(target.name, target.isDir)
            return LinkForm(
                LinkSheetMode.MAKE,
                target = target.path,
                targetDir = target.isDir,
                folder = target.isDir,
                shown = shown,
                fileName = LinkFormat.fileName(shown),
            )
        }

        /** A new, blank link [file], just named. */
        fun new(file: VNode): LinkForm =
            LinkForm(LinkSheetMode.NEW, file = file, shown = LinkFormat.shownName(file.name), fileName = file.name)

        /**
         * Edit link on [file], which reads as [link] (null when it is blank or unreadable) and
         * leads to [target] when that is known.
         */
        fun edit(file: VNode, link: FiletLink?, target: VPath?, targetDir: Boolean?): LinkForm {
            val dir = targetDir ?: (link?.kind != LinkKind.FILE)
            return LinkForm(
                LinkSheetMode.EDIT,
                file = file,
                target = target,
                targetDir = dir,
                folder = dir,
                search = link?.kind == LinkKind.SEARCH,
                query = link?.query.orEmpty(),
                shown = link?.shown ?: LinkFormat.shownName(file.name),
                fileName = file.name,
                reach = link?.reach ?: LinkReach.INSIDE,
                made = link?.made ?: 0,
            )
        }
    }
}
