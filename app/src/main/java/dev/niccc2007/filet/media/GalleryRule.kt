package dev.niccc2007.filet.media

/**
 * Send to native index, and Hide from / Show in gallery apps: when each row is offered, and what
 * pressing one says.
 *
 * The native index is Android's own index of shared storage (MediaStore). It is not only for
 * galleries: a document, an archive or an APK with no row in it is invisible to every app that
 * lists files through it (the system file picker's Recent, office apps, "attach a file" sheets),
 * and only a file manager reading the disk sees it. So the row is offered for every file type,
 * and named for the index rather than for the gallery. The folder rows keep "gallery apps": a
 * `.nomedia` hides media from galleries and does nothing else.
 *
 * Bug identified here: the row was offered for every picture, video and song on the phone, in
 * the index or not, and pressing it queued a scan up to 8 s later and said "Sent to the media
 * index". Nothing on screen changed, so it read as a row that does nothing.
 *
 * Decision: the row is offered only where it has work to do: a file the index has no row for,
 * or a stale one ([missing]). Pressing it scans at once and says what came of it ([addReport]).
 * A file a folder hides is not missing - scanning it changes nothing - so the menu names the
 * folder instead ([Rows.hider]), and that folder's own menu can show it again. The automatic
 * sweep (`NativeSweep`) asks the same [missing] about the files Filet's own index holds.
 *
 * Pure, so every gate and every sentence is tested without a phone.
 */
object GalleryRule {

    /** The row's name. Sentence case, as every menu row is (FILET-STANDARD §1.7). */
    const val SEND = "Send to native index"

    /** What the row's info circle says (FILET-STANDARD §4). */
    const val SEND_INFO =
        "Android only sees this inside file managers for now. Send it to the native index so your apps can see it too."

    /** `MediaStore.Files.FileColumns.MEDIA_TYPE_NONE`: a row no gallery or music app lists. */
    const val MEDIA_TYPE_NONE = 0

    /** What the media index holds for one file. */
    data class Row(val size: Long, val mediaType: Int)

    /**
     * Whether the native index is missing a file: it has no row for it, or a stale one - 0 bytes,
     * or, for a picture, video or song ([expectsMedia]), no media type - while the file has
     * bytes; and no folder hides it.
     *
     * A stale row is the shape a file written and never re-read takes: the provider made the row
     * when the file was opened and nothing told it the file was finished. [fileBytes] below 0 is
     * a size nobody has read yet, which counts as having bytes; an empty file's 0-byte row is
     * right, not stale. A document's row has no media type by nature, so for anything that is not
     * media a row with bytes is a whole one.
     */
    fun missing(row: Row?, fileBytes: Long, hiddenByFolder: Boolean, expectsMedia: Boolean = true): Boolean {
        if (hiddenByFolder) return false
        if (row == null) return true
        if (fileBytes == 0L) return false
        return row.size <= 0L || (expectsMedia && row.mediaType == MEDIA_TYPE_NONE)
    }

    /** One selected file, as the native index sees it. */
    sealed interface FileFact {
        data object Missing : FileFact
        data object Seen : FileFact

        /**
         * Sent already, and the scanner made no row for it ([untyped] false), or made one with no
         * media type for a picture, video or song ([untyped] true) - a format it does not know.
         * Sending again would change nothing, so nothing is offered.
         */
        data class Refused(val untyped: Boolean) : FileFact

        data class Hidden(val by: String, val why: NoMedia.Why) : FileFact
    }

    /** One selected folder, as gallery apps see it. */
    data class FolderFact(val path: String, val seen: NoMedia.Seen)

    /**
     * The gallery rows for a selection of [count] items, as the gate table in
     * `docs/design/mockups/filet-viewer-menu-mock.html` has them.
     *
     * @param add Send to native index, counting what is missing ("· 3 of 4"), or null when nothing is.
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
                    // check every parent. the .nomedia is hiding
                    for (f in folders) {
                        val s = f.seen
                        if (s is NoMedia.Seen.Hidden && s.why == NoMedia.Why.MARKER && s.by != f.path) add(s.by)
                    }
                }
                return Rows(
                    add = if (missing > 0) partOf(SEND, missing, count) else null,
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
     * What pressing Send to native index says.
     *
     * @param added sent, and now in the index (as media, for a picture, video or song).
     * @param already in the index before the press.
     * @param refused sent, and the scanner made no row for them.
     * @param hiddenBy for each file a folder's `.nomedia` hides, that folder.
     * @param dotted files hidden because their name, or a folder's above them, starts with a dot.
     * @param untyped pictures, videos or songs sent and indexed with no media type: in the index,
     *   and in no gallery.
     */
    fun addReport(
        added: Int,
        already: Int,
        refused: Int,
        hiddenBy: List<String>,
        dotted: Int = 0,
        untyped: Int = 0,
    ): String {
        val total = added + already + refused + untyped + hiddenBy.size + dotted
        val parts = mutableListOf<String>()
        when {
            added == 1 -> parts += "Sent to the native index. Your apps can see it in a few seconds."
            added > 1 -> parts += "Sent $added to the native index. Your apps can see them in a few seconds."
        }
        if (already > 0) {
            parts += when {
                already == total -> if (total == 1) "It's already in the native index." else "They're all already in the native index."
                already == 1 -> "1 was already there."
                else -> "$already were already there."
            }
        }
        if (refused > 0) {
            parts += if (refused == total && total == 1) "Android's index wouldn't take it."
            else "Android's index wouldn't take $refused of them."
        }
        if (untyped > 0) {
            parts += if (untyped == total && total == 1) {
                "Android took it in, but not as a picture, video or sound, so galleries won't show it."
            } else {
                "Android took $untyped of them in, but not as pictures, videos or sounds, so galleries won't show those."
            }
        }
        for ((folder, n) in hiddenBy.groupingBy { it }.eachCount()) {
            val where = NoMedia.shortPath(folder)
            parts += if (n == total) {
                "Not sent: $where is hidden from gallery apps. Show that folder in gallery apps first."
            } else {
                "$n not sent: $where is hidden from gallery apps."
            }
        }
        if (dotted > 0) {
            parts += if (dotted == total) {
                "Not sent: Android keeps a file out of its index when its name, or its folder's, starts with a dot."
            } else {
                "$dotted not sent: their name, or their folder's, starts with a dot, which Android keeps out of its index."
            }
        }
        return parts.joinToString(" ").ifEmpty { "Nothing here is on this phone's own storage." }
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

    /** The Native index line in a file's Details. */
    fun fileLine(f: FileFact): String = when (f) {
        FileFact.Seen -> "In the native index"
        FileFact.Missing -> "Not in the native index yet"
        is FileFact.Refused ->
            if (f.untyped) "In the native index, not as media: galleries won't show it"
            else "Not in the native index: Android's index wouldn't take it"
        is FileFact.Hidden -> when (f.why) {
            NoMedia.Why.DOT -> "Hidden from gallery apps: ${NoMedia.shortPath(f.by).substringAfterLast('/')} starts with a dot"
            NoMedia.Why.MARKER -> "Hidden from gallery apps by ${NoMedia.shortPath(f.by)}"
        }
    }
}
