package dev.niccc2007.filet.handlers

import androidx.compose.ui.graphics.vector.ImageVector
import dev.niccc2007.filet.browser.SelectionAction

/**
 * Which viewer or editor a three-dot menu belongs to.
 *
 * Reported 2026-11-16: every viewer's ⋮ had been handed the hold menu's whole list, so the video
 * player's ran off the bottom of the screen and an editor offered to delete the file being
 * edited. What each viewer gets was surveyed one column per viewer in
 * `docs/design/mockups/filet-viewer-menu-mock.html` and approved; [ViewerRows.of] is that survey.
 *
 * A new viewer has to say what it is here, and the `when`s below are exhaustive, so it cannot
 * arrive without deciding whether it edits and which rows it lifts.
 */
enum class ViewerKind {
    PICTURE, VIDEO, MUSIC, CODE, HEX, PDF, DOCUMENT, SHEET, BOOK, WEB, APK, MANIFEST, METADATA;

    /**
     * The file can be changed here. An editor never offers Delete: the thing being edited cannot
     * be deleted from under itself. A document is a viewer until Edit text is on.
     */
    val edits: Boolean
        get() = when (this) {
            CODE, HEX, MANIFEST, METADATA -> true
            PICTURE, VIDEO, MUSIC, PDF, DOCUMENT, SHEET, BOOK, WEB, APK -> false
        }

    /**
     * The file's own rows this kind lifts to the top level, after the four every viewer has. At
     * most two are taken. Media with tags gets Metadata; the music player's Add to a playlist is
     * a row of its own already, and an APK's Install is the button in its body.
     */
    val kindRows: List<String>
        get() = when (this) {
            PICTURE, VIDEO, MUSIC -> listOf("metadata", "tostage")
            CODE, HEX, PDF, DOCUMENT, SHEET, BOOK, WEB, APK, MANIFEST, METADATA -> emptyList()
        }
}

/**
 * What a viewer's ⋮ holds below the viewer's own rows: a few quick rows, then **This file ›**.
 *
 * @param quick Share ›, Open location, Details, Open with, then the kind's own (at most two).
 * @param thisFile a row whose children are everything else that can be done to the file, opened
 *   as a card beside the menu so no level runs off the screen. Null when there is nothing in it.
 */
data class ViewerRows(val quick: List<SelectionAction>, val thisFile: SelectionAction?) {

    companion object {
        /** The rows every viewer has at the top level, in this order. */
        val QUICK = listOf("share", "reveal", "details", "openwith")

        /** This file ›, in this order: what is most often done to the file on screen first. */
        val THIS_FILE = listOf(
            "rename", "move", "copy", "bookmark", "shortcut", "copypath", "gallery", "tolocker", "release", "delete",
        )

        /**
         * Rows of the hold menu that no viewer offers, each for a reason. Change icon means
         * nothing for one open file. Compress asks for a name in a dialogue that
         * reads the pane's selection when confirmed, so from a viewer it would compress whatever
         * is selected behind it. Extract walks the browser to where the files go, and the viewer
         * covers the browser. Install is the APK inspector's own button. PDF password is the PDF
         * viewer's own rows. Music › is the hold menu's: the music player has its own rows for
         * playlists and the queue. Hide from / Show in gallery apps is for folders, which no
         * viewer opens, and Hidden from gallery by this folder needs the gallery gate, which the
         * list works out as a selection changes and a viewer does not. Make a link… makes a new
         * file in a folder chosen in its dialogue, which is browsing rather than something done to
         * the file on screen; Shortcut, beside it in This file ›, stays. Edit link is for a link
         * file, which no viewer opens: a tap follows it.
         *
         * Every row of the registry is in [QUICK], [THIS_FILE], some kind's [ViewerKind.kindRows]
         * or here; `ViewerRowsTest` fails when a new one is in none of them.
         */
        val LEFT_OUT = setOf(
            "foldericon", "compress", "extract", "extractother", "install", "pdfpassword", "music",
            "nomedia", "hiddenby", "linkfile", dev.niccc2007.filet.browser.EDIT_LINK_ID,
        )

        /**
         * Rows that close the viewer or change which file it is. With an edit unsaved each would
         * drop it, or leave it to be saved under a name that no longer exists, so each stays
         * listed and says to save first.
         */
        val LOSES_EDITS = setOf("reveal", "rename", "move", "delete", "metadata", "tolocker", "release")

        /**
         * The rows for one viewer, from the registry's rows for its file.
         *
         * @param all the hold menu's rows for the open file (`selectionActions`), already bound to it.
         * @param editing the file can be changed here now: an editor, or a document with Edit text on.
         * @param unsaved an edit is held that is not saved yet.
         * @param skip rows the screen's own bar already carries - the picture viewer's Share and
         *   Delete - so the menu does not offer them twice.
         * @param inRun the file is one of a run of pictures or videos, where a move or a delete
         *   goes on to the next one instead of closing.
         * @param inViewer the rows are a viewer's, which a move closes. False for the same rows on
         *   a list (a playlist's song), where there is nothing to close and Move to… says nothing
         *   under it.
         */
        fun of(
            kind: ViewerKind,
            all: List<SelectionAction>,
            thisFileIcon: ImageVector,
            editing: Boolean = kind.edits,
            unsaved: Boolean = false,
            skip: Set<String> = emptySet(),
            inRun: Boolean = false,
            inViewer: Boolean = true,
        ): ViewerRows {
            val byId = all.associateBy { it.id }
            // unsaved work. you don't get to delete it yet
            fun guarded(a: SelectionAction) = if (unsaved && a.id in LOSES_EDITS) a.copy(blocked = SAVE_FIRST) else a
            val quick = (QUICK + kind.kindRows.take(2))
                .filter { it !in skip }
                .mapNotNull { byId[it] }
                .map(::guarded)
            val rows = THIS_FILE
                .filter { it !in skip }
                .filterNot { it == "delete" && editing }
                .mapNotNull { byId[it] }
                .map { a ->
                    when (a.id) {
                        // Done at once, with the folder picked in Filet: see copyOpenTo.
                        "move" -> a.copy(label = MOVE_TO, detail = if (!inViewer) null else if (inRun) THEN_NEXT else CLOSES)
                        "copy" -> a.copy(label = COPY_TO)
                        "delete" -> if (inRun) a.copy(detail = THEN_NEXT) else a
                        else -> a
                    }
                }
                .map(::guarded)
            val thisFile = if (rows.isEmpty()) {
                null
            } else {
                SelectionAction(THIS_FILE_ID, THIS_FILE_LABEL, thisFileIcon, children = rows, run = {})
            }
            return ViewerRows(quick, thisFile)
        }

        const val THIS_FILE_ID = "thisfile"
        const val THIS_FILE_LABEL = "This file"
        const val MOVE_TO = "Move to…"
        const val COPY_TO = "Copy to…"
        const val CLOSES = "Closes the viewer"
        const val THEN_NEXT = "Then the next one"
    }
}

/** What a row that would lose an unsaved edit says instead of running. */
internal const val SAVE_FIRST = "Save or discard your changes first."
