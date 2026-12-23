package dev.niccc2007.filet.media

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import dev.niccc2007.filet.vfs.types.FileTypes

/**
 * What Android's own index (MediaStore, "the native index") holds, asked in bulk: by path for a
 * selection (Send to native index), and for every file under a folder (the sweep, [NativeSweep]).
 *
 * The rule the two serve: **if Filet tracks a file, Android's index should hold it.** A file that
 * reached the disk without the provider seeing it finish is invisible to every app that lists
 * files through the index, and nothing on the phone background-scans any more.
 *
 * Bug identified here, in what this used to be: a catch-up sweep that walked up to 4,000 folders
 * through the media provider every six hours and held every path the index knew in memory, to
 * find nothing on a phone in step. The comparison now reads Filet's own index, which already has
 * every row (`NativeIndex`).
 */
object MediaCatchUp {

    /**
     * Whether a gallery or music player would be expected to list this, as the file type table
     * says: whether a row with no media type is stale ([GalleryRule.missing]).
     *
     * A leading dot marks a hidden file, it does not separate an extension: `.mp4` is a hidden
     * file named "mp4" with no extension at all, the same shape as `.nomedia`. Reading it as an
     * extension would count hidden files as media, which is the opposite of what a leading dot
     * means.
     */
    fun isMedia(name: String): Boolean {
        val dot = name.indexOf('.', startIndex = 1)
        if (dot < 0) return false
        return FileTypes.galleryLists(FileTypes.extensionOf(name))
    }

    private val COLS = arrayOf(
        MediaStore.Files.FileColumns.DATA,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
    )

    /**
     * What the index holds for each of [paths]: its size and media type, by path. A path with no
     * row is absent from the answer; null means the index could not be asked, which is not the
     * same as an answer of nothing.
     *
     * Send to native index's gate ([GalleryRule.missing]): asked which rows exist, as above, and
     * never used to read a file. One query per 500 paths, under SQLite's limit on `IN`.
     */
    fun rowsFor(context: Context, paths: Collection<String>): Map<String, GalleryRule.Row>? {
        val out = HashMap<String, GalleryRule.Row>()
        val uri = MediaStore.Files.getContentUri("external")
        for (chunk in paths.distinct().chunked(500)) {
            // ask the gallery what it already knows
            val asked = runCatching {
                val where = COLS[0] + " IN (" + chunk.joinToString(",") { "?" } + ")"
                context.contentResolver.query(uri, COLS, where, chunk.toTypedArray(), null)?.use { c ->
                    val d = c.getColumnIndex(COLS[0])
                    val s = c.getColumnIndex(COLS[1])
                    val m = c.getColumnIndex(COLS[2])
                    while (c.moveToNext()) {
                        val p = c.getString(d) ?: continue
                        out[p] = GalleryRule.Row(
                            size = if (c.isNull(s)) 0L else c.getLong(s),
                            mediaType = if (c.isNull(m)) GalleryRule.MEDIA_TYPE_NONE else c.getInt(m),
                        )
                    }
                } ?: error("no cursor")
            }
            if (asked.isFailure) return null
        }
        return out
    }

    /** Every row under one folder: what each file is in the index, and which rows an app is still writing. */
    class Under(val rows: Map<String, GalleryRule.Row>, val pending: Set<String>)

    /**
     * Every row the index holds under [folder], in one query. Null when the index could not be
     * asked: the sweep then hands nothing over, rather than reading "no rows" as "everything is
     * missing".
     *
     * Rows an app is still writing (`IS_PENDING`, Android 10 and later) are left out of a query
     * unless asked for, and a file whose row was left out reads as missing - so the sweep would
     * scan a download while it is being written. They are asked for, and returned as [Under.pending].
     */
    fun rowsUnder(context: Context, folder: String): Under? = runCatching {
        val base = MediaStore.Files.getContentUri("external")
        val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.IS_PENDING else null
        val cols = if (pendingCol != null) COLS + pendingCol else COLS
        val where = COLS[0] + " LIKE ? ESCAPE '\\'"
        val args = arrayOf(dev.niccc2007.filet.home.CategoryQuery.escapeLike(folder.trimEnd('/')) + "/%")
        val cursor = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val q = android.os.Bundle().apply {
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(base, cols, q, null)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                @Suppress("DEPRECATION")
                val uri = MediaStore.setIncludePending(base)
                context.contentResolver.query(uri, cols, where, args, null)
            }
            else -> context.contentResolver.query(base, cols, where, args, null)
        } ?: error("no cursor")
        val rows = HashMap<String, GalleryRule.Row>()
        val pending = HashSet<String>()
        cursor.use { c ->
            val d = c.getColumnIndex(COLS[0])
            val s = c.getColumnIndex(COLS[1])
            val m = c.getColumnIndex(COLS[2])
            val pc = pendingCol?.let { c.getColumnIndex(it) } ?: -1
            // row by row. it's a big gallery
            while (c.moveToNext()) {
                val p = c.getString(d) ?: continue
                rows[p] = GalleryRule.Row(
                    size = if (c.isNull(s)) 0L else c.getLong(s),
                    mediaType = if (c.isNull(m)) GalleryRule.MEDIA_TYPE_NONE else c.getInt(m),
                )
                if (pc >= 0 && !c.isNull(pc) && c.getInt(pc) != 0) pending += p
            }
        }
        Under(rows, pending)
    }.getOrNull()
}
