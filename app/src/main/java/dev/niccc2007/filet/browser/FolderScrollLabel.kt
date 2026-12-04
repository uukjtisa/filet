package dev.niccc2007.filet.browser

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.playback.MusicScrollLabel
import java.util.TimeZone

/**
 * What the folder list's scroll bubble says for a row: the row's place in the folder's own order,
 * so the bubble reads the way the list is sorted (pipe scroll-bar). By name the first letter, by
 * date the day, by size the size, by type the type. All Music's formatting is reused, so the two
 * bubbles read alike.
 *
 * The `when` over [SortKey] is exhaustive on purpose: a new sort key does not compile until it
 * says what its bubble shows.
 */
object FolderScrollLabel {
    /** For a folder in an order that says nothing about it: a size never measured, a type. */
    const val FOLDERS = "Folders"

    /** A file with no extension, which a sort by type puts first. */
    const val NO_TYPE = "No type"

    /** The key that places a row: folders listed first follow their own key when they have one. */
    fun keyFor(sort: SortSpec, dirLike: Boolean): SortKey =
        if (dirLike && sort.foldersFirst) sort.folderKey ?: sort.key else sort.key

    fun of(
        sort: SortSpec,
        name: String,
        dirLike: Boolean,
        extension: String,
        size: Long,
        mtime: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): String = when (keyFor(sort, dirLike)) {
        SortKey.NAME -> MusicScrollLabel.initial(name)
        SortKey.MODIFIED -> MusicScrollLabel.date(mtime, zone)
        SortKey.SIZE -> if (dirLike && size <= 0L) FOLDERS else MusicScrollLabel.size(size)
        SortKey.TYPE -> if (dirLike && sort.foldersFirst) FOLDERS else typeOf(extension)
    }

    /** `PDF` for `pdf`; [NO_TYPE] for none. */
    fun typeOf(extension: String): String {
        val e = extension.trimStart('.')
        return if (e.isEmpty()) NO_TYPE else e.uppercase()
    }
}
