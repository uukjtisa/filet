package dev.niccc2007.filet.handlers

/**
 * Every way Filet can share something, in the one order and under the one set of headings that
 * every Share in the app shows: the Share submenu of the file list's menus, the viewers' menu,
 * and the share dialogue that the selection bar, the viewers' buttons, the categories and New
 * files open.
 *
 * One list because there were two. The dialogue had its own four entries, with its own names
 * and its own order, beside the submenu's three, and the selection bar opened a third drawing
 * of the submenu's rows. Two dialogues for one job, which disagreed about what the job was
 * called. Each entry's [id] is the row id the menus use, so a menu row and a dialogue row are
 * the same entry.
 *
 * Handing files to another app sits last, under Other, rather than first. It was first while it
 * was the only way most people knew, and as Send it was a button of its own beside Share,
 * which said Share was something else. It is one more way to share, so it lives here.
 */
enum class ShareTarget(val id: String, val label: String, val detail: String, val section: String) {
    /** Sealed and sent over the internet: a link that works anywhere, for a while. */
    PORTAL("portal", "Filet Portal", "A link that works anywhere, for a while", SHARE_INTERNET),

    /** A QR any camera downloads at once, or a push to a Filet on this network. */
    FAST("fastshare", "Fast share", "A QR, or straight to a Filet nearby", SHARE_NEARBY),

    /**
     * Filet's own network share: the Share page, which needs no app on the other end and works
     * to a laptop, a console browser, anything that can open a URL.
     */
    NETWORK("nearby", "Add to nearby share", "On the Share page for phones nearby", SHARE_NEARBY),

    /** Android's share sheet, to whatever is installed. Files only: a folder cannot be handed over. */
    APPS("send", "Send to…", "Another app, through Android's share sheet", SHARE_OTHER),
}

/** The headings the ways are grouped under, wherever they are listed. */
const val SHARE_INTERNET = "Over the internet"
const val SHARE_NEARBY = "Nearby"
const val SHARE_OTHER = "Other"

/**
 * The ways to share [files] files and [folders] folders, in [ShareTarget] order.
 *
 * @param local whether every one of them has a real path on this device. Inside an archive or
 *   on a remote, the two ways that serve from this phone are left out: offering something that
 *   cannot work is worse than not offering it (rule R1). Every one and not merely some,
 *   because a share that quietly serves four of six is worse than one that is not offered.
 */
fun shareTargets(files: Int, folders: Int = 0, local: Boolean = true): List<ShareTarget> {
    // sharing nothing with nobody
    if (files + folders <= 0) return emptyList()
    return ShareTarget.entries.filter { t ->
        when (t) {
            ShareTarget.PORTAL -> true
            ShareTarget.FAST, ShareTarget.NETWORK -> local
            ShareTarget.APPS -> files > 0
        }
    }
}

/**
 * What a row for this way says, for [files] files out of [count] things. A folder cannot be
 * handed to another app, so Send to on a mixed selection says how many go, as every row that
 * acts on part of a selection does: "Send to… · 2 of 3".
 */
fun ShareTarget.labelFor(files: Int, count: Int): String =
    if (this == ShareTarget.APPS && files < count) "$label · $files of $count" else label
