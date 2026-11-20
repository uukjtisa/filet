package dev.niccc2007.filet.media

/**
 * Add to gallery, and Hide from / Show in gallery apps: when each row is offered, and what
 * pressing one says.
 *
 * Bug identified here: Add to gallery was offered for every picture, video and song on the
 * phone, gallery or not, and pressing it queued a scan up to 8 s later and said "Sent to the
 * media index". Nothing on screen changed, so it read as a row that does nothing.
 *
 * Decision: the row is offered only where it has work to do: a file the media index has no row
 * for, or a stale one ([missing]). Pressing it scans at once and says what came of it
 * ([addReport]). A file a folder hides is not missing - scanning it changes nothing - so the menu
 * names the folder instead ([Rows.hider]), and that folder's own menu can show it again.
 *
 * Pure, so every gate and every sentence is tested without a phone.
 */
object GalleryRule {

    /** `MediaStore.Files.FileColumns.MEDIA_TYPE_NONE`: a row no gallery or music app lists. */
    const val MEDIA_TYPE_NONE = 0

    /** What the media index holds for one file. */
    data class Row(val size: Long, val mediaType: Int)

    /**
     * Whether gallery apps are missing a file: the index has no row for it, or a stale one - 0
     * bytes, or no media type - while the file has bytes; and no folder hides it.
     *
     * A stale row is the shape a file written and never re-read takes: the provider made the row
     * when the file was opened and nothing told it the file was finished. [fileBytes] below 0 is
     * a size nobody has read yet, which counts as having bytes; an empty file's 0-byte row is
     * right, not stale.
     */
    fun missing(row: Row?, fileBytes: Long, hiddenByFolder: Boolean): Boolean {
        if (hiddenByFolder) return false
        if (row == null) return true
        if (fileBytes == 0L) return false
        return row.size <= 0L || row.mediaType == MEDIA_TYPE_NONE
    }

    /** One selected picture, video or song, as gallery apps see it. */
    sealed interface FileFact {
        data object Missing : FileFact
        data object Seen : FileFact

        /**
         * Scanned already, and Android would not count it as media - a format its scanner does
         * not know. Scanning again would change nothing, so nothing is offered.
         */
        data object Refused : FileFact

        data class Hidden(val by: String, val why: NoMedia.Why) : FileFact
    }

    /** One selected folder, as gallery apps see it. */
    data class FolderFact(val path: String, val seen: NoMedia.Seen)

    /**
     * The gallery rows for a selection of [count] items, as the gate table in
     * `docs/design/mockups/filet-viewer-menu-mock.html` has them.
     *
     * @param add Add to gallery, counting what is missing ("· 3 of 4"), or null when nothing is.
     * @param nomedia the folder row's label, or null: for a selection of folders only, "Show in
     *   gallery apps" when every one is hidden by a `.nomedia` of its own, else "Hide from gallery
     *   apps", counting the ones it would hide. Never for a folder Android keeps shown (DCIM,
     *   Download and the other standard folders), since the provider deletes a `.nomedia` there.
     * @param showing true when [nomedia] is Show.
     * @param hider the one folder whose `.nomedia` hides something selected from above it, or null
     *   when there is none or more than one. Its row is dim and says where, in place of Add.
     */
    data class Rows(val add: String?, val nomedia: String?, val showing: Boolean, val hider: String?) {
        companion object {
            fun of(count: Int, files: List<FileFact>, folders: List<FolderFact>): Rows {
                val missing = files.count { it == FileFact.Missing }
                val foldersOnly = folders.isNotEmpty() && folders.size == count
                val showing = foldersOnly && folders.all { ownMarker(it) }
                val hideable = folders.count { val s = it.seen; s is NoMedia.Seen.Shown && s.canHide }
                val hiders = buildSet {
                    for (f in files) if (f is FileFact.Hidden && f.why == NoMedia.Why.MARKER) add(f.by)
                    for (f in folders) {
                        val s = f.seen
                        if (s is NoMedia.Seen.Hidden && s.why == NoMedia.Why.MARKER && s.by != f.path) add(s.by)
                    }
                }
                return Rows(
                    add = if (missing > 0) partOf("Add to gallery", missing, count) else null,
                    nomedia = when {
                        !foldersOnly -> null
                        showing -> "Show in gallery apps"
                        hideable > 0 -> partOf("Hide from gallery apps", hideable, count)
                        else -> null
                    },
                    showing = showing,
                    hider = hiders.singleOrNull(),
                )
            }
        }
    }

    /** Hidden by its own `.nomedia`, so showing it is up to this folder. */
    fun ownMarker(f: FolderFact): Boolean {
        val s = f.seen
        return s is NoMedia.Seen.Hidden && s.why == NoMedia.Why.MARKER && s.by == f.path
    }

    private fun partOf(label: String, n: Int, of: Int): String = if (n < of) "$label · $n of $of" else label

    /**
     * What pressing Add to gallery says.
     *
     * @param added scanned, and now in the index as media.
     * @param already in the index before the press.
     * @param refused scanned, and Android would not count them as media.
     * @param hiddenBy for each file a folder's `.nomedia` hides, that folder.
     * @param dotted files hidden because their name, or a folder's above them, starts with a dot.
     */
    fun addReport(added: Int, already: Int, refused: Int, hiddenBy: List<String>, dotted: Int = 0): String {
        val total = added + already + refused + hiddenBy.size + dotted
        val parts = mutableListOf<String>()
        when {
            added == 1 -> parts += "Added. It shows in Gallery in a few seconds."
            added > 1 -> parts += "Added $added. They show in Gallery in a few seconds."
        }
        if (already > 0) {
            parts += when {
                already == total -> if (total == 1) "It's already in the gallery." else "They're all already in the gallery."
                already == 1 -> "1 was already there."
                else -> "$already were already there."
            }
        }
        if (refused > 0) {
            parts += if (refused == total && total == 1) {
                "Android doesn't count it as a picture, video or sound, so galleries won't show it."
            } else {
                "Android doesn't count $refused of them as pictures, videos or sounds, so galleries won't show those."
            }
        }
        for ((folder, n) in hiddenBy.groupingBy { it }.eachCount()) {
            val where = NoMedia.shortPath(folder)
            parts += if (n == total) {
                "Not added: $where is hidden from gallery apps. Show that folder in gallery apps first."
            } else {
                "$n not added: $where is hidden from gallery apps."
            }
        }
        if (dotted > 0) {
            parts += if (dotted == total) {
                "Not added: Android keeps a file out of galleries when its name, or its folder's, starts with a dot."
            } else {
                "$dotted not added: their name, or their folder's, starts with a dot, which Android keeps out of galleries."
            }
        }
        return parts.joinToString(" ").ifEmpty { "Nothing here is a picture, video or sound on this phone." }
    }

    /**
     * What pressing Hide from gallery apps ([hide]) or Show in gallery apps says.
     *
     * @param done the folders changed, by name.
     * @param failed the folders that could not be, by name, with why.
     */
    fun folderReport(hide: Boolean, done: List<String>, failed: List<Pair<String, String>>): String {
        val parts = mutableListOf<String>()
        when {
            done.size == 1 && hide -> parts += "${done[0]} is hidden from gallery apps. The files stay where they are."
            done.size > 1 && hide -> parts += "${done.size} folders hidden from gallery apps. The files stay where they are."
            done.size == 1 -> parts += "${done[0]} shows in gallery apps again."
            done.size > 1 -> parts += "${done.size} folders show in gallery apps again."
        }
        failed.firstOrNull()?.let { (name, why) ->
            val more = if (failed.size > 1) " (and ${failed.size - 1} more)" else ""
            parts += "Couldn't ${if (hide) "hide" else "show"} $name$more: $why"
        }
        if (parts.isEmpty()) {
            parts += if (hide) "Nothing to hide: gallery apps can't see these already, or Android keeps them shown."
            else "Nothing to show: these aren't hidden by a .nomedia of their own."
        }
        return parts.joinToString(" ")
    }

    /**
     * The Gallery line in a folder's Details: whether gallery apps see what is in it, and why
     * not when they don't.
     */
    fun folderLine(f: FolderFact): String = when (val s = f.seen) {
        is NoMedia.Seen.Shown ->
            if (s.canHide) "Shown in gallery apps"
            else "Always shown: Android keeps this folder in gallery apps"
        is NoMedia.Seen.Hidden -> when {
            s.why == NoMedia.Why.DOT && s.by == f.path -> "Hidden from gallery apps: its name starts with a dot"
            s.why == NoMedia.Why.DOT -> "Hidden from gallery apps: ${NoMedia.shortPath(s.by)} starts with a dot"
            s.by == f.path -> "Hidden from gallery apps by a .nomedia file in this folder"
            else -> "Hidden from gallery apps by ${NoMedia.shortPath(s.by)}"
        }
    }

    /** The Gallery line in a picture's, video's or song's Details. */
    fun fileLine(f: FileFact): String = when (f) {
        FileFact.Seen -> "In the gallery"
        FileFact.Missing -> "Not in the gallery yet"
        FileFact.Refused -> "Not in the gallery: Android doesn't count it as media"
        is FileFact.Hidden -> when (f.why) {
            NoMedia.Why.DOT -> "Hidden from gallery apps: ${NoMedia.shortPath(f.by).substringAfterLast('/')} starts with a dot"
            NoMedia.Why.MARKER -> "Hidden from gallery apps by ${NoMedia.shortPath(f.by)}"
        }
    }
}
