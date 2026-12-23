package dev.niccc2007.filet.browser

import dev.niccc2007.filet.handlers.ShareTarget
import dev.niccc2007.filet.handlers.labelFor
import dev.niccc2007.filet.handlers.shareTargets
import dev.niccc2007.filet.ui.Labels
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * What you can do with a selection, as data.
 *
 * One bar holding the actions worth one tap, with More opening the rest. There used to be a
 * setting choosing between a bar and a menu; see [SelectionBarConfig] for why that was the
 * wrong question and what replaced it.
 *
 * Two renderings of the same thing is exactly how the two drift apart: an action added to the
 * menu and forgotten in the bar, or blocked in one and live in the other. So the list is built
 * once, here, with no Compose in it, and both renderings are just paint over it. Adding an
 * action means adding one entry and it appears in both.
 *
 * The list is also where it is decided which rows exist at all for a selection - see
 * [selectionActions] for the rule. A row that is shown but blocked carries the sentence it
 * answers with, because a phone has no hover and a greyed row with no reason is a guess.
 */
data class SelectionAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    /** Why this cannot run right now, or null when it can. */
    val blocked: String? = null,
    /** Destructive, so it is drawn apart and in the warning colour. */
    val danger: Boolean = false,
    /** Actions are grouped; a divider is drawn where the group changes. */
    val group: Group = Group.FILE,
    /** A line under the label saying what it does, where the label alone does not. */
    val detail: String? = null,
    /**
     * What the row's info circle says, for a row whose reason is not obvious from the menu: a tap
     * on the circle shows it and does not run the row (FILET-STANDARD §4). Null draws no circle.
     */
    val info: String? = null,
    /** The heading this row sits under inside its parent's submenu. */
    val section: String? = null,
    /**
     * The rows of a submenu, or empty for a row that just runs. A menu opens them beside itself
     * (see SubMenu.kt), a bar as a dialogue, so the parent's [run] is never called.
     */
    val children: List<SelectionAction> = emptyList(),
    /**
     * What a surface with no room for a submenu opens in its place, when the rows already have a
     * dialogue of their own: Share's is the one share dialogue every Share in the app opens.
     * Null draws [children] as a dialogue.
     */
    val opens: (() -> Unit)? = null,
    /**
     * A choice of value in a submenu: true on the chosen row, false on the others, null for an
     * action. Drawn as the accent tick at the row's end, in a slot kept even when off
     * (FILET-STANDARD §4, Rows).
     */
    val checked: Boolean? = null,
    /**
     * A choice of colour: a small square of it where the icon would be. Read by a menu's side card
     * and the dialogue that stands in for one ([MenuRow]); a bar draws [icon] as for any action.
     */
    val swatch: androidx.compose.ui.graphics.Color? = null,
    /** A choice that is only words: no icon, and no room kept for one. For side cards, as [swatch] is. */
    val plain: Boolean = false,
    val run: () -> Unit,
) {
    enum class Group { FILE, EDIT, PLACE }
}

/**
 * What a selection is made of, for deciding which actions mean anything.
 *
 * Counted once from the nodes and passed in, so every gate below is decided synchronously and
 * from the same facts: a row that appeared a moment after the menu opened, because its answer
 * needed a disk read, would be worse than a row that is greyed.
 */
data class SelectionShape(
    val count: Int,
    /** How many are folders. */
    val folders: Int = 0,
    /** How many the player can open: audio and video. */
    val playable: Int = 0,
    /** How many a gallery or music app could index: pictures, video and audio. */
    val media: Int = 0,
    /**
     * How many are AUDIO specifically.
     *
     * Distinct from [playable], which counts video too. A beat map is measured from a spectrum
     * and means nothing for a film, so offering it over a selection of videos would be a row
     * that runs and produces nothing anybody asked for.
     */
    val audio: Int = 0,
    /** How many are PDFs, by name, as the reader is chosen. */
    val pdf: Int = 0,
    /** Every one of them can go on a Stage. Decided by StageRules.addable and nowhere else. */
    val stageable: Boolean = false,
    /** How many are link files (`.ft_lnk`), by name: a held link offers Edit link. */
    val links: Int = 0,
) {
    /** How many are files rather than folders. */
    val files: Int get() = count - folders

    companion object {
        fun of(nodes: List<dev.niccc2007.filet.vfs.VNode>): SelectionShape {
            var folders = 0
            var playable = 0
            var media = 0
            var audio = 0
            var pdf = 0
            var links = 0
            for (n in nodes) {
                if (dev.niccc2007.filet.links.LinkFormat.isLink(n)) links++
                val kind = FileKind.of(n)
                if (kind == FileKind.FOLDER) folders++
                if (kind == FileKind.AUDIO) audio++
                if (kind == FileKind.AUDIO || kind == FileKind.VIDEO) playable++
                if (kind == FileKind.AUDIO || kind == FileKind.VIDEO || kind == FileKind.IMAGE) media++
                if (kind != FileKind.FOLDER && n.extension.equals("pdf", ignoreCase = true)) pdf++
            }
            val stageable = dev.niccc2007.filet.stage.StageRules.addable(nodes.map { it.name to it.isDir })
            return SelectionShape(nodes.size, folders, playable, media, audio, pdf, stageable, links)
        }

        /** [count] plain files, none of them media. What a caller with no nodes in hand means. */
        fun files(count: Int) = SelectionShape(count)
    }
}

/**
 * Every selection action that means something for this selection, in order.
 *
 * ## The rule: absent when meaningless, blocked only when temporarily impossible
 *
 * A row that can never act on what is selected is not shown. "Add to playlist" on a PDF,
 * "Rename" on five files and "Extract" on a photo are not unavailable - they mean nothing, and a
 * greyed row is a control somebody presses to learn it does nothing. So each row has a gate
 * deciding whether it exists, and only a reason that a different moment could fix (a read-only
 * volume) leaves a row present and blocked.
 *
 * This replaced the earlier rule, "disabled, never hidden", which kept the menu one length for
 * every selection. That bought a stable list at the price of a playlist and a queue row on every
 * document, every archive and every folder in the app, each one answering a press with a
 * sentence about why it would not work. A list that changes length with the selection is the
 * cost of a list where every row does something.
 *
 * ## Mixed selections
 *
 * A row that applies to SOME of the selection is shown and says how many it will act on - "Add
 * to playlist · 11 of 12" for eleven songs and a screenshot. Hiding it there would make a
 * mostly-music selection lose its music actions to one stray file; showing it unqualified would
 * claim the screenshot goes in too.
 *
 * @param readOnly why the volume cannot be written to, or null.
 * @param archive true when the selection is exactly one archive Filet can read.
 * @param otherPane true when the view is split, so there is another pane to extract into.
 * @param picking true while a pick is live. Delete is dropped: somebody who came to CHOOSE a file
 *   should not have a destructive action one tap from the one they meant.
 * @param announceable the selection is on this device's own storage, so Android's index can hold it.
 * @param elsewhere the one selected item lives somewhere other than the folder on screen - a
 *   search hit, a category, New files - so Open location is a step somewhere rather than a
 *   step to where it already is.
 * @param locker the selection is inside the Locker. Only the rows in [IN_LOCKER] are kept, and
 *   Release is added. Every other row writes its path into something Filet keeps in plain
 *   settings (Bookmark, Shortcut, playlists, the queue, folder icons, beat maps, a Stage, a link)
 *   or hands it to Android's index (Send to native index), which no ask can take back. Extract, Compress
 *   and Metadata write inside the Locker, through it, so what they make is sealed as it lands.
 *   Share and every way under it, Open with, Install and Extract to the other pane hand a file
 *   out, and each asks first at its own door (`BrowserViewModel.leaving`), as copying or
 *   extracting out of the Locker does.
 * @param local every selected item has a real path on this device. See [shareTargets].
 * @param beatMapped how many of the selected tracks already have a beat map, or null while that
 *   is not known. See [MusicRows].
 * @param gallery what Android's index and gallery apps make of the selection, or null while that is not known. See
 *   [dev.niccc2007.filet.media.GalleryRule].
 */
fun selectionActions(
    count: Int,
    readOnly: String?,
    icons: SelectionIcons,
    on: SelectionCallbacks,
    archive: Boolean = false,
    otherPane: Boolean = false,
    picking: Boolean = false,
    installable: Boolean = false,
    hasMetadata: Boolean = false,
    announceable: Boolean = false,
    shape: SelectionShape = SelectionShape.files(count),
    elsewhere: Boolean = false,
    locker: Boolean = false,
    /** Inside a backup being looked inside: Release copies into the Locker instead, and says so. */
    look: Boolean = false,
    local: Boolean = true,
    beatMapped: Int? = null,
    gallery: dev.niccc2007.filet.media.GalleryRule.Rows? = null,
    tree: Boolean = false,
    /** Merge, Split and Check for the one archive selected; null when it is not one on this device. */
    archiveTools: ArchiveTools? = null,
): List<SelectionAction> {
    val single = shape.count == 1
    val oneFile = single && shape.files == 1

    /** "Label · 3 of 5" when a row acts on only part of the selection. */
    fun partOf(label: String, n: Int): String = if (n < shape.count) "$label · $n of ${shape.count}" else label

    return buildList {
        // Open location heads the list: it is about where the thing is, so it belongs with what
        // acts on the thing and not under "Put somewhere", where it sat and read as wrong.
        // Only where it goes somewhere: from a folder, the item is already in its folder.
        if (single && elsewhere) {
            on.reveal?.let { run ->
                add(SelectionAction("reveal", Labels.OPEN_LOCATION, icons.folder, run = run))
            }
        }
        // Open in new tab: one folder, in a tab of its own, the drive menu's action. An Open, so
        // it sits with Open location at the head of the list (FILET-STANDARD §4, Order). A file
        // opens in a viewer rather than a tab, so it has no row.
        if (single && shape.folders == 1) {
            on.openNewTab?.let { run ->
                add(SelectionAction(NEW_TAB_ID, Labels.OPEN_IN_NEW_TAB, icons.newTab ?: icons.folder, run = run))
            }
        }
        // Copy and Move apply to anything that can be selected.
        add(SelectionAction("copy", "Copy", icons.copy, run = on.copy))
        add(SelectionAction("move", "Move", icons.cut, blocked = readOnly, run = on.move))
        // Install: one package. A `.xapk` opens the archive browser when tapped, so this row is
        // the only route to installing one.
        if (single && installable) {
            add(SelectionAction("install", "Install", icons.apk, run = on.install))
        }
        // One place merges, the bundle's own screen: this opens it with the question up.
        if (single) {
            on.mergeBundle?.let { run ->
                add(SelectionAction("mergebundle", "Merge into one APK…", icons.merge ?: icons.apk, run = run))
            }
        }
        // Metadata: one file in a format the writer can read.
        if (single && hasMetadata) {
            add(SelectionAction("metadata", "Metadata", icons.cog, run = on.metadata))
        }
        // Add to basket: Disk map's, offered only while the pane is in it (F1). Gathers the
        // selection for one delete later; nothing is moved or deleted by this row.
        on.toBasket?.let { run ->
            add(SelectionAction(BASKET_ID, "Add to basket", icons.basket ?: icons.delete, run = run))
        }
        // Send to native index: any file on this phone's own storage. Filet announces what it
        // writes; this is for files that arrived some other way and that Android's index never
        // heard of, so no gallery, music app or file picker lists them. Every file type: a
        // document missing from the index is as invisible to the apps that list files through it
        // as a photo is to a gallery. A file on a share is not on this phone, so has no row.
        //
        // Only where the index is missing one, by [gallery]'s count (GalleryRule): it was on
        // every picture, video and song, indexed or not. While that is not known yet the row
        // shows counting every file, and the press checks again. The id stays "gallery": a bar
        // configured before the rename keeps its button.
        if (announceable && shape.files > 0) {
            val label = if (gallery == null) partOf(dev.niccc2007.filet.media.GalleryRule.SEND, shape.files) else gallery.add
            if (label != null) {
                add(
                    SelectionAction(
                        "gallery", label, icons.star,
                        group = SelectionAction.Group.PLACE,
                        info = dev.niccc2007.filet.media.GalleryRule.SEND_INFO,
                        run = on.announce,
                    ),
                )
            }
        }
        // Hide from / Show in gallery apps: folders only, by a `.nomedia` of their own. Show when
        // every selected folder has one, else Hide. Never on DCIM, Download and the other
        // standard folders, which Android keeps shown whatever is in them, and only once the
        // folders have been looked at. Blocked rather than absent on a read-only volume, as
        // Rename is: that is the place, not the selection.
        if (announceable && gallery != null) {
            gallery.nomedia?.let { label ->
                val run = if (gallery.showing) on.showInGallery else on.hideFromGallery
                if (run != null) {
                    add(
                        SelectionAction(
                            "nomedia", label,
                            (if (gallery.showing) icons.eye else icons.eyeOff) ?: icons.star,
                            blocked = readOnly,
                            group = SelectionAction.Group.PLACE,
                            detail = if (gallery.showing) null else "Gallery and music apps stop showing what's inside. The files stay where they are.",
                            run = run,
                        ),
                    )
                }
            }
            // In place of Send to native index, when a folder further up hides what is selected: dim,
            // and it says which folder, whose own menu has Show. A Show here could not take away
            // another folder's .nomedia.
            gallery.hider?.let { hider ->
                add(
                    SelectionAction(
                        "hiddenby", "Hidden from gallery by this folder", icons.eyeOff ?: icons.star,
                        blocked = "${dev.niccc2007.filet.media.NoMedia.shortPath(hider)}. Its menu has Show in gallery apps.",
                        group = SelectionAction.Group.PLACE,
                        run = {},
                    ),
                )
            }
        }
        // Compress takes files and folders alike.
        add(
            SelectionAction(
                "compress", "Compress", icons.zip,
                blocked = readOnly, group = SelectionAction.Group.EDIT, run = on.compress,
            ),
        )
        // One archive, one Extract.
        //
        // There were two rows, "Extract here" and "Extract to…", differing only in where the
        // extraction pointed. The ghosts follow the folder now, so standing still is "here"
        // and walking is "to" - the second row described a difference that no longer exists,
        // and two rows for one action is two things to read before choosing.
        if (archive) {
            // NOT blocked by this folder being read-only, and that is deliberate.
            //
            // "Extract here" was blocked and "Extract to..." was not, because the second one
            // put the files somewhere else. Merging them naively would have taken that with
            // it: browsing an archive inside a read-only volume - which is exactly when
            // extracting elsewhere is wanted - would have left the only row greyed out.
            //
            // So the row always starts, and the DESTINATION decides. The card refuses, names
            // the volume, and goes live the moment you walk somewhere writable. A refusal that
            // can be answered by moving belongs where the moving happens.
            add(
                SelectionAction(
                    "extract", "Extract", icons.zip,
                    group = SelectionAction.Group.EDIT, run = on.extractHere,
                ),
            )
            if (otherPane) {
                add(
                    SelectionAction(
                        "extractother", "Extract to the other pane", icons.share,
                        group = SelectionAction.Group.EDIT, run = on.extractToOtherPane,
                    ),
                )
            }
        }
        // Merge, Split and Check (archive tools mock §8). Not blocked by a read-only folder: each
        // sheet has a Saves to of its own, as Extract's card has, and Check writes nothing.
        if (archiveTools != null) {
            if (archiveTools.set) {
                add(
                    SelectionAction(
                        "mergeparts", "Merge parts", icons.merge ?: icons.zip,
                        blocked = archiveTools.mergeBlocked, group = SelectionAction.Group.EDIT, run = on.mergeParts,
                    ),
                )
            }
            // A RAR set has no Split: re-cutting RAR volumes would need a RAR writer.
            if (!archiveTools.rar && archiveTools.canSplit) {
                add(
                    SelectionAction(
                        "splitparts", "Split into parts…", icons.split ?: icons.zip,
                        blocked = archiveTools.splitBlocked, group = SelectionAction.Group.EDIT, run = on.splitParts,
                    ),
                )
            }
            add(
                SelectionAction(
                    "checkarchive", "Check", icons.verify ?: icons.zip,
                    group = SelectionAction.Group.EDIT, run = on.checkArchive,
                ),
            )
        }
        // Rename: one item, file or folder. Blocked rather than absent on a read-only volume,
        // because that is the place, not the selection, and moving the file elsewhere fixes it.
        if (single) {
            add(
                SelectionAction(
                    "rename", "Rename", icons.rename,
                    blocked = readOnly, group = SelectionAction.Group.EDIT, run = on.rename,
                ),
            )
        }
        // Open with: one FILE. A folder opens as a folder; there is nothing to choose.
        if (oneFile) {
            add(
                SelectionAction(
                    "openwith", "Open with", icons.open,
                    group = SelectionAction.Group.EDIT, run = on.openWith,
                ),
            )
        }
        // PDF password: one PDF. Whether it has one is read when the row is pressed, so the row
        // names the subject rather than a verb - see `PdfPasswordFlow`. Blocked on a read-only
        // volume, since the file is saved over; never in the Locker (not in IN_LOCKER), whose
        // files are not rewritten in place.
        if (oneFile && shape.pdf == 1) {
            on.pdfPassword?.let { run ->
                add(
                    SelectionAction(
                        "pdfpassword", "PDF password", icons.lock ?: icons.cog,
                        blocked = readOnly, group = SelectionAction.Group.EDIT,
                        detail = "Lock it, or change or remove the one it has",
                        run = run,
                    ),
                )
            }
        }
        // Change icon: folders only, any number of them, and nothing but folders. The look is kept
        // in Filet rather than in the folder, so a read-only volume does not block it.
        if (shape.count > 0 && shape.folders == shape.count) {
            on.folderIcon?.let { run ->
                add(
                    SelectionAction(
                        "foldericon", "Change icon", icons.folder,
                        group = SelectionAction.Group.EDIT, run = run,
                    ),
                )
            }
        }
        // Music ›: the playlist, the queue and the beat, under one row that shows only when audio
        // is selected. They were three rows at the top level, and Make beat maps stayed after
        // every track had its map. The rules are MusicRows'.
        //
        // Measuring the beat is here rather than only inside the player, which is where it used
        // to be reachable and only for the track already open: the useful moment is before
        // anything is playing, over a folder of tracks, so the pulse is ready when they are
        // opened rather than measured one at a time while somebody waits. It runs away from any
        // screen - see `BeatMaker` - so this row starts it and nothing has to stay open.
        MusicRows.of(shape, beatMapped)?.let { music ->
            val rows = buildList {
                add(SelectionAction("playlist", music.playlist, icons.audio, group = SelectionAction.Group.EDIT, run = on.addToPlaylist))
                add(SelectionAction("queue", music.queue, icons.rows, group = SelectionAction.Group.EDIT, run = on.enqueue))
                music.beatMaps?.let {
                    add(SelectionAction("beatmap", it, icons.audio, group = SelectionAction.Group.EDIT, run = on.makeBeatMaps))
                }
            }
            add(SelectionAction("music", "Music", icons.audio, group = SelectionAction.Group.EDIT, children = rows, run = {}))
        }
        // Details describe one item, or sum up several: their size together, and the type,
        // folder and dates they share.
        add(
            SelectionAction(
                "details", "Details", icons.info,
                group = SelectionAction.Group.EDIT, run = on.details,
            ),
        )
        // Any number of files and folders, one path a line - what is wanted on the way to pasting
        // them into a script.
        on.copyPath?.let { run ->
            add(SelectionAction("copypath", "Copy as path", icons.copy, group = SelectionAction.Group.EDIT, run = run))
        }
        // Invert selection is not in this list. It changes the selection rather than acting on
        // it, so it sits with Select all in the strip over the selection pill (SelectionStrip),
        // which is on screen whenever a selection is, this menu included.
        // Bookmark and Share take any number of files and folders.
        add(
            SelectionAction(
                "bookmark", "Bookmark", icons.star,
                group = SelectionAction.Group.PLACE, run = on.bookmark,
            ),
        )
        // Every way to share, under one entry: over the internet with Portal, to phones nearby,
        // and Send to another app under Other. The ways, their order and their headings are
        // ShareTarget's, the same list the share dialogue draws, so a submenu and the dialogue
        // can never offer different things. Portal and Fast share only where the surface has
        // wired them, so neither is ever a row that does nothing.
        //
        // Send was a button of its own beside this one, which said Share was something else.
        val ways = shareTargets(shape.files, shape.folders, local).mapNotNull { way ->
            val run = when (way) {
                ShareTarget.PORTAL -> on.portal
                ShareTarget.FAST -> on.fastShare
                ShareTarget.NETWORK -> on.nearby
                ShareTarget.APPS -> on.send
            } ?: return@mapNotNull null
            SelectionAction(
                way.id,
                way.labelFor(shape.files, shape.count),
                when (way) {
                    ShareTarget.PORTAL -> icons.link ?: icons.share
                    ShareTarget.FAST -> icons.fast ?: icons.share
                    ShareTarget.NETWORK -> icons.wifi
                    ShareTarget.APPS -> icons.share
                },
                group = SelectionAction.Group.PLACE,
                detail = way.detail,
                section = way.section,
                run = run,
            )
        }
        if (ways.isNotEmpty()) {
            add(
                SelectionAction(
                    "share", "Share", icons.nodes ?: icons.wifi,
                    group = SelectionAction.Group.PLACE, children = ways, opens = on.share, run = {},
                ),
            )
        }
        // Add to Stage ›: New Stage, then each Stage. Only when every one selected can go on a
        // Stage, which the shape knows from StageRules.addable, so this menu, the picker and the
        // Stage itself never disagree about what a Stage takes.
        if (!picking && !locker && shape.stageable) {
            on.toStage?.let { offer ->
                val rows = buildList {
                    add(SelectionAction("stage:new", "New Stage", icons.stage ?: icons.folder, group = SelectionAction.Group.PLACE, run = { offer.run(null) }))
                    for (st in offer.stages) {
                        add(
                            SelectionAction(
                                "stage:" + st.id, st.name, icons.stage ?: icons.folder,
                                group = SelectionAction.Group.PLACE,
                                detail = if (st.tiles == 1) "1 tile" else "${st.tiles} tiles",
                                section = "Stages",
                                run = { offer.run(st.id) },
                            ),
                        )
                    }
                }
                add(SelectionAction("tostage", offer.label, icons.stage ?: icons.folder, group = SelectionAction.Group.PLACE, children = rows, run = {}))
            }
        }
        // Into the Locker, from anywhere outside it. Blocked where the files cannot be taken
        // away, since a move that cannot delete is a copy left in the open.
        if (!picking && !locker) {
            on.toLocker?.let { run ->
                add(
                    SelectionAction(
                        "tolocker", "Move to Locker", icons.lock ?: icons.folder,
                        blocked = readOnly, group = SelectionAction.Group.PLACE, run = run,
                    ),
                )
            }
        }
        // Out of the Locker, back to where each came from. In a backup being looked inside the
        // same row copies into the Locker instead: a backup is never written to.
        if (locker) {
            on.release?.let { run ->
                add(SelectionAction("release", if (look) "Copy to Locker" else "Release", icons.lock ?: icons.folder, group = SelectionAction.Group.PLACE, run = run))
            }
        }
        // A home-screen shortcut points at one thing.
        if (single) {
            add(
                SelectionAction(
                    "shortcut", "Shortcut", icons.home,
                    group = SelectionAction.Group.PLACE, run = on.shortcut,
                ),
            )
            // Beside it, a link file: a shortcut kept in a folder rather than on the home screen.
            // A held link offers Edit link instead: a link to a link is refused anyway, and its
            // details are edited in the same dialogue Make a link… opens, never the code editor.
            if (!picking && !locker) {
                if (shape.links == 1) {
                    on.editLink?.let { run ->
                        add(SelectionAction(EDIT_LINK_ID, "Edit link", icons.link ?: icons.home, group = SelectionAction.Group.PLACE, run = run))
                    }
                } else {
                    on.linkFile?.let { run ->
                        add(SelectionAction("linkfile", "Make a link…", icons.link ?: icons.home, group = SelectionAction.Group.PLACE, run = run))
                    }
                }
            }
        }
        // New inside ›: in Tree view a folder opens in place, so the dock's New makes things in
        // the folder being worked in, not in the one being held. See [NewInside.offered].
        on.newInside?.let { make ->
            if (NewInside.offered(tree, shape, picking, locker, readOnly)) {
                add(
                    SelectionAction(
                        NewInside.ROW_ID, "New inside", icons.folder, group = SelectionAction.Group.PLACE,
                        children = NewInside.entries.map { k ->
                            SelectionAction("newinside:${k.name.lowercase()}", k.label, icons.folder, run = { make(k) })
                        },
                        run = {},
                    ),
                )
            }
        }
        // Last and on its own, because it cannot be undone - which is also why it is absent
        // entirely while picking rather than merely blocked.
        if (!picking) {
            add(
                SelectionAction(
                    "delete", "Delete", icons.delete,
                    blocked = readOnly, danger = true,
                    group = SelectionAction.Group.PLACE, run = on.delete,
                ),
            )
        }
    }.let { all -> if (locker) all.filter { it.id in IN_LOCKER } else all }
}

/** The hold menu's Edit link row, for a held link file. */
const val EDIT_LINK_ID = "editlink"

/**
 * What New inside › makes in the one folder held in Tree view: the dock's three New flows,
 * aimed at that folder instead of the one being worked in.
 */
enum class NewInside(val label: String) {
    FOLDER("New folder"),
    FILE("New file"),
    ARCHIVE("New archive");

    companion object {
        const val ROW_ID = "newinside"

        /**
         * Offered for exactly one folder held in Tree view, writable, outside a pick and the
         * Locker.
         *
         * Decision: Tree view only. In a list or a grid a folder is opened by a tap and the
         * dock's New then makes things in it, so the row would be a second way to the same
         * place; in a tree the folder opens in place and New lands in the folder being worked
         * in, which is the gap this fills.
         */
        fun offered(tree: Boolean, shape: SelectionShape, picking: Boolean, locker: Boolean, readOnly: String?): Boolean =
            tree && shape.count == 1 && shape.folders == 1 && !picking && !locker && readOnly == null
    }
}

/**
 * Merge, Split and Check, as the menus offer them for one archive (archive tools mock §8). Worked
 * out from what the listing already knows (PartLooks), so the menu draws with no disk read.
 *
 * @param set it is a part of a split set, so Merge is offered.
 * @param mergeBlocked why Merge cannot run: a part missing, or RAR.
 * @param splitBlocked why Split cannot run: a part missing.
 * @param rar RAR volumes, which have no Split row at all.
 */
data class ArchiveTools(
    val set: Boolean,
    val mergeBlocked: String? = null,
    val splitBlocked: String? = null,
    val rar: Boolean = false,
    /** False for an app file, which is one app and is never cut into parts. Check still applies. */
    val canSplit: Boolean = true,
)

/** The rows a selection inside the Locker keeps. See the `locker` parameter of [selectionActions]. */
val IN_LOCKER = setOf(
    "reveal", NEW_TAB_ID, "copy", "move", "rename", "details", "copypath", "release", "delete",
    "extract", "compress", "metadata",
    "share", "openwith", "install", "extractother",
)

/** The icons, passed in so this file stays free of the icon set and testable on the JVM. */
data class SelectionIcons(
    val copy: ImageVector,
    val cut: ImageVector,
    val share: ImageVector,
    val delete: ImageVector,
    val zip: ImageVector,
    val rename: ImageVector,
    val open: ImageVector,
    val info: ImageVector,
    val star: ImageVector,
    val wifi: ImageVector,
    val home: ImageVector,
    val apk: ImageVector,
    val cog: ImageVector,
    val audio: ImageVector,
    val rows: ImageVector,
    val folder: ImageVector = open,
    val fast: ImageVector? = null,
    val lock: ImageVector? = null,
    /** Filet Portal. */
    val link: ImageVector? = null,
    /** The Share entry, apart from the glyph of Send to under it. */
    val nodes: ImageVector? = null,
    /** Add to Stage. */
    val stage: ImageVector? = null,
    /** Show in gallery apps. */
    val eye: ImageVector? = null,
    /** Hide from gallery apps, and the dim row naming the folder that hides something. */
    val eyeOff: ImageVector? = null,
    /** Merge parts. */
    val merge: ImageVector? = null,
    /** Split into parts. */
    val split: ImageVector? = null,
    /** Check an archive. */
    val verify: ImageVector? = null,
    /** Disk map's basket. */
    val basket: ImageVector? = null,
    /** Open in new tab. */
    val newTab: ImageVector? = null,
)

/** What each action does. Separate from the list so the list can be built in a test. */
/**
 * Add to Stage ›, as a surface offers it: what the row says (the video player says Move to
 * Stage), the Stages to list, and what choosing one does. A null id is New Stage.
 */
data class StageOffer(
    val label: String,
    val stages: List<StageChoice>,
    val run: (String?) -> Unit,
)

/** One Stage in Add to Stage ›. */
data class StageChoice(val id: String, val name: String, val tiles: Int)

data class SelectionCallbacks(
    val copy: () -> Unit,
    val move: () -> Unit,
    /** Send to another app: the way under Share, Other. */
    val send: () -> Unit,
    val delete: () -> Unit,
    val compress: () -> Unit,
    val rename: () -> Unit,
    val openWith: () -> Unit,
    val details: () -> Unit,
    val bookmark: () -> Unit,
    val nearby: () -> Unit,
    val shortcut: () -> Unit,
    /** Make a link file to it: null where a surface does not offer the row. */
    val linkFile: (() -> Unit)? = null,
    /** Edit link, for a held link file: null where a surface does not offer the row. */
    val editLink: (() -> Unit)? = null,
    /** New inside ›, in Tree view: null where a surface does not offer it. See [NewInside]. */
    val newInside: ((NewInside) -> Unit)? = null,
    /** Add to Stage ›: null where a surface does not offer it. */
    val toStage: StageOffer? = null,
    /** Fast share: null where the surface does not offer it. */
    val fastShare: (() -> Unit)? = null,
    /** Send with Filet Portal: null where the surface does not offer it. */
    val portal: (() -> Unit)? = null,
    /**
     * Opens the one share dialogue for the selection, for a surface with no room for the Share
     * submenu: the selection bar. Null where the submenu opens instead.
     */
    val share: (() -> Unit)? = null,
    val extractHere: () -> Unit = {},
    val extractToOtherPane: () -> Unit = {},
    val install: () -> Unit = {},
    /** Merge a bundle into one APK; null for anything that isn't a bundle. */
    val mergeBundle: (() -> Unit)? = null,
    val metadata: () -> Unit = {},
    val announce: () -> Unit = {},
    val addToPlaylist: () -> Unit = {},
    val makeBeatMaps: () -> Unit = {},
    val enqueue: () -> Unit = {},
    // Null where a surface does not offer the row at all, rather than an empty lambda that would
    // draw a row which does nothing.
    val copyPath: (() -> Unit)? = null,
    val reveal: (() -> Unit)? = null,
    val folderIcon: (() -> Unit)? = null,
    /** Move to Locker, from outside it; null where a surface does not offer it. */
    val toLocker: (() -> Unit)? = null,
    /** Release, from inside the Locker. */
    val release: (() -> Unit)? = null,
    /** Lock, change or remove a PDF's password; null where a surface has its own (the reader). */
    val pdfPassword: (() -> Unit)? = null,
    /** Hide from gallery apps, for folders; null where a surface does not offer it. */
    val hideFromGallery: (() -> Unit)? = null,
    /** Show in gallery apps, for folders hidden by their own `.nomedia`. */
    val showInGallery: (() -> Unit)? = null,
    /** The Merge parts sheet for the selected part's set. */
    val mergeParts: () -> Unit = {},
    /** The Split into parts sheet for the selected archive or set. */
    val splitParts: () -> Unit = {},
    /** Check the selected archive, as an Activity job. */
    val checkArchive: () -> Unit = {},
    /** Add to basket, while the pane is in Disk map; null elsewhere, where the row is not offered. */
    val toBasket: (() -> Unit)? = null,
    /** Open in new tab, for one folder; null where a surface does not offer it. */
    val openNewTab: (() -> Unit)? = null,
)

/** Open in new tab's id. Inside the Locker it stays: a tab is Filet's own, and its save is scrubbed. */
const val NEW_TAB_ID = "newtab"

/** Add to basket's id: the selection pill puts it on its bar while Disk map is on (E4). */
const val BASKET_ID = "basket"
