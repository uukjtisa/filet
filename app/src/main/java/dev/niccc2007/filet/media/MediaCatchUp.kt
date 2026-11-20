package dev.niccc2007.filet.media

import android.content.Context
import android.provider.MediaStore
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.types.FileTypes

/**
 * Register media that is on the device but missing from the gallery.
 *
 * Bug identified: announcing a file as Filet writes it only helps files written after the fix.
 * Everything already on the disk stays invisible to the gallery, which presented as videos listed
 * perfectly by every file manager and absent from the gallery.
 *
 * So the rule is: **if Filet tracks a file, Filet registers it.** Stated as a
 * reconcile rather than a hook, because a hook can only ever catch what happens next.
 *
 * ## Why it is a set difference and not a scan
 *
 * MediaStore can be asked, in one query, for every path it already holds. Everything Filet can
 * see that is not in that answer is the work. Handing the scanner the whole device instead
 * would re-read hundreds of thousands of files to discover that it already knew about nearly
 * all of them.
 *
 * The comparison itself is a pure function, because both ways of getting it wrong are silent:
 * miss a file and the gallery stays wrong with no error, re-announce everything and the device
 * grinds with nothing to show for it.
 */
object MediaCatchUp {

    /**
     * Whether a gallery or music player would be expected to list this, as the file type table
     * says.
     *
     * Deliberately not every type Filet can open. A document is not missing from the gallery
     * when the gallery was never going to show it, and announcing one is work for nothing.
     *
     * A leading dot marks a hidden file, it does not separate an extension: `.mp4` is a hidden
     * file named "mp4" with no extension at all, the same shape as `.nomedia`. Reading it as an
     * extension would announce hidden files to the gallery, which is the opposite of what a
     * leading dot means.
     */
    fun isMedia(name: String): Boolean {
        val dot = name.indexOf('.', startIndex = 1)
        if (dot < 0) return false
        return FileTypes.galleryLists(FileTypes.extensionOf(name))
    }

    /**
     * Whether a folder should be walked at all.
     *
     * A name beginning with a dot is hidden, and everything under it is hidden with it.
     * Android's own scanner will not index any of it, so announcing it achieves nothing - and
     * it would be the wrong thing to attempt even if it worked. A folder called `.private` is
     * somebody saying what they want, and a file manager that quietly published its contents
     * to the gallery would be doing the opposite of its job.
     *
     * The files inside such a folder often have perfectly ordinary names, so filtering on the
     * FILE name would let every one of them through. This is what makes it a privacy rule
     * rather than a wasted walk.
     */
    fun worthWalking(folderName: String): Boolean = !folderName.startsWith(".")

    /**
     * What the media index has not been told about.
     *
     * @param onDisk every media path Filet can see.
     * @param known every path MediaStore already holds.
     */
    fun missing(onDisk: Collection<String>, known: Set<String>): List<String> =
        onDisk.asSequence().filterNot { it in known }.distinct().toList()

    /**
     * Every path MediaStore currently holds.
     *
     * One query over the whole external volume. `DATA` is deprecated for *writing* and is still
     * the only column that answers "which file on disk is this row", which is the question here.
     */
    fun knownToMediaStore(context: Context): Set<String> {
        val out = HashSet<String>()
        runCatching {
            val uri = MediaStore.Files.getContentUri("external")
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns.DATA),
                null,
                null,
                null,
            )?.use { c ->
                val col = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                if (col >= 0) while (c.moveToNext()) c.getString(col)?.let(out::add)
            }
        }
        return out
    }

    /**
     * What the index holds for each of [paths]: its size and media type, by path. A path with no
     * row is absent from the answer; null means the index could not be asked, which is not the
     * same as an answer of nothing.
     *
     * Add to gallery's gate ([GalleryRule.missing]): asked which rows exist, as above, and never
     * used to read a file. One query per 500 paths, under SQLite's limit on `IN`.
     */
    fun rowsFor(context: Context, paths: Collection<String>): Map<String, GalleryRule.Row>? {
        val out = HashMap<String, GalleryRule.Row>()
        val uri = MediaStore.Files.getContentUri("external")
        val cols = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        for (chunk in paths.distinct().chunked(500)) {
            val asked = runCatching {
                val where = cols[0] + " IN (" + chunk.joinToString(",") { "?" } + ")"
                context.contentResolver.query(uri, cols, where, chunk.toTypedArray(), null)?.use { c ->
                    val d = c.getColumnIndex(cols[0])
                    val s = c.getColumnIndex(cols[1])
                    val m = c.getColumnIndex(cols[2])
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

    /**
     * Walk [roots] and register whatever the gallery is missing.
     *
     * @param limit a ceiling on one pass. A device that has never been scanned could otherwise
     *   hand the scanner tens of thousands of files at once; the remainder is picked up by the
     *   next sweep, because the ones already done stop being missing.
     * @param maxFolders a ceiling on the WALK, which [limit] is not. On a device already in step
     *   nothing is ever found, so a limit on finds never stops the walk and the pass reads every
     *   folder on the phone - each listing a request to the media provider, which serves shared
     *   storage on Android 11 and later. Four thousand folders is a large photo library's worth;
     *   a later pass starts from the roots again, which is acceptable for a sweep whose only job
     *   is the stragglers.
     * @return how many were announced.
     */
    suspend fun sweep(
        context: Context,
        vfs: Vfs,
        roots: List<VPath>,
        limit: Int = 2_000,
        maxFolders: Int = 4_000,
    ): Int {
        // Only while somebody is looking. This queries the whole of MediaStore and walks the
        // disk; behind a foreground service, nobody is waiting for the result.
        if (!MediaAnnounce.visible()) return 0
        val known = knownToMediaStore(context)
        val found = ArrayList<VPath>()
        val budget = intArrayOf(maxFolders)
        for (root in roots) {
            if (found.size >= limit || budget[0] <= 0) break
            walk(vfs, root, found, limit, known, budget)
        }
        if (found.isEmpty()) return 0
        // FOUND, not written: anything Filet itself wrote moments ago is still in the scanner's
        // hands and missing from MediaStore only because the scan has not landed yet.
        MediaAnnounce.announceFound(context, found)
        return found.size
    }

    /**
     * Depth-first, stopping at [limit].
     *
     * Guarded per directory: one unreadable folder must not end the sweep, because the folder
     * most likely to refuse is somebody else's app data and the interesting ones are usually
     * further along.
     */
    private suspend fun walk(
        vfs: Vfs,
        dir: VPath,
        into: MutableList<VPath>,
        limit: Int,
        known: Set<String>,
        budget: IntArray,
    ) {
        if (into.size >= limit || budget[0] <= 0) return
        if (!worthWalking(dir.name)) return
        budget[0]--
        val children = runCatching { vfs.list(dir) }.getOrNull() ?: return
        // A folder holding .nomedia is deliberately hidden from galleries, and that applies to
        // THIS folder and everything under it - announcing any of it would override a choice
        // somebody made on purpose.
        if (children.any { it.name == ".nomedia" }) return
        for (child in children) {
            if (into.size >= limit) return
            if (child.isDir) {
                walk(vfs, child.path, into, limit, known, budget)
            } else if (isMedia(child.name) &&
                child.path.path !in known &&
                MediaAnnounce.worthAnnouncing(child.path)
            ) {
                into += child.path
            }
        }
    }
}
