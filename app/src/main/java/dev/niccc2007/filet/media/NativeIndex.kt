package dev.niccc2007.filet.media

import dev.niccc2007.filet.vfs.VPath

/**
 * The native index sweep's rules: which folders it covers, and which of the files Filet's own
 * index holds there it hands to Android's own index (MediaStore, "the native index"). Pure;
 * [NativeSweep] reads the two indexes for it.
 *
 * ## Why it rides on Filet's index
 *
 * Android stopped background-scanning shared storage years ago. A file that reaches the disk
 * without the media provider seeing it finish - written by an app that bypasses it, pushed over
 * adb, restored by a backup app, or left by a writer the provider never heard close - has no row,
 * or a 0-byte one, and is invisible to every app that lists files through the index: galleries,
 * music apps, the system picker's Recent, and Filet's own New files and categories. The fault
 * presented as a download missing from New files until the menu's Add to gallery (now Send to
 * native index) was pressed on it.
 *
 * Filet's index already reads those folders, on its own schedule. So the sweep compares what a
 * pass of it read with what Android's index holds, and hands over the difference. It has no
 * schedule of its own: it runs after each pass of the index, over the part of the chosen folders
 * that pass read, and not at all when the index is not kept up to date on its own.
 *
 * Decision: read Filet's index rather than walk the folders. The walk it replaces (the old
 * catch-up sweep) listed up to 4,000 folders through the media provider every six hours to find
 * nothing on a phone in step; the index has every row already, so the comparison costs one
 * query on each side.
 *
 * ## What it never hands over
 *
 * - anything hidden: a name starting with a dot, or under a folder whose name does;
 * - anything a `.nomedia` hides, by the provider's own rules ([NoMedia]);
 * - a file still being written: a download's partial name ([partial]), a row an app holds pending,
 *   or a file written in the last [SETTLE_MS] (counted in [Plan.later] and looked at again);
 * - app folders (Android/data, Android/obb, [MediaAnnounce.worthAnnouncing]) and Filet's own
 *   working folders (`FeedExclusions.ownPaths`), and anything outside the chosen folders.
 *
 * A file it handed over before and that has not changed since is not handed over again: one the
 * scanner refuses would otherwise be sent on every pass.
 */
object NativeIndex {

    /** Apps' shared media on the phone's own storage: messengers' photos, voice notes, downloads. */
    const val ANDROID_MEDIA = "Android/media"

    /** How long after its last write a file is left alone, in case an app is still writing it. */
    const val SETTLE_MS = 20_000L

    /** Most files one sweep hands over. The rest are still missing at the next pass, which takes them. */
    const val LIMIT = 2_000

    /**
     * The endings browsers and download apps give a file while they write it, renaming it once it
     * is whole: Chrome's `.crdownload`, Firefox's `.part`, Opera's `.opdownload`, and the rest.
     */
    private val PARTIAL = setOf(
        "crdownload", "part", "partial", "download", "opdownload", "tmp", "temp", "aria2", "filepart", "!ut", "bc!",
    )

    /**
     * The folders covered out of the box: Android's standard folders ([NoMedia.STANDARD]) on the
     * phone's own storage and on each SD card, the phone's [ANDROID_MEDIA], and [received], where
     * fast shares land.
     *
     * @param drives the tops of this phone's volumes ("/storage/emulated/0", "/storage/1A2B-3C4D");
     *   anything that is not the top of one is ignored.
     */
    fun defaults(drives: List<String>, received: String?): List<String> {
        val tops = drives.map { it.trimEnd('/') }.filter { NoMedia.chain(it)?.size == 1 }.distinct()
        val phone = tops.filter { it.startsWith("/storage/emulated/") }
        val cards = tops.filter { it !in phone }
        return buildList {
            for (p in phone) {
                NoMedia.STANDARD.forEach { add("$p/$it") }
                add("$p/$ANDROID_MEDIA")
            }
            received?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { add(it) }
            for (c in cards) NoMedia.STANDARD.forEach { add("$c/$it") }
        }.distinct()
    }

    /** Whether [path] is [folder] or inside it. */
    fun under(path: String, folder: String): Boolean =
        folder == "/" || path == folder || path.startsWith("$folder/")

    /**
     * What a sweep after a pass that read [read] covers: each chosen folder the pass reached all
     * of, and the part of a chosen folder it read when it read less. A pass over one folder
     * inside Download sweeps that folder; a pass over the whole phone sweeps every chosen folder
     * on it. A scope inside another is covered by that one and dropped.
     */
    fun scopes(read: List<String>, folders: Collection<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (r0 in read) {
            val r = r0.trimEnd('/').ifEmpty { "/" }
            for (f0 in folders) {
                val f = f0.trimEnd('/').ifEmpty { "/" }
                when {
                    under(f, r) -> out += f
                    under(r, f) -> out += r
                }
            }
        }
        return out.filter { s -> out.none { o -> o != s && under(s, o) } }
    }

    /** Whether [name] is a download still being written, by the ending its app gives it until it is whole. */
    fun partial(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        return dot > 0 && name.substring(dot + 1).lowercase() in PARTIAL
    }

    /** One entry Filet's index holds, by its absolute path. */
    data class Held(val path: String, val isDir: Boolean, val size: Long, val mtime: Long) {
        val name: String get() = path.substringAfterLast('/')

        /** What a handed-over file is remembered by: changed since, it counts as a new file. */
        val key: String get() = "$path|$size|$mtime"
    }

    /**
     * One sweep's answer.
     *
     * @param send the files to hand over, at most the limit asked for.
     * @param later files left alone because they were written in the last [SETTLE_MS].
     */
    data class Plan(val send: List<Held>, val later: Int)

    /**
     * What one sweep of a scope hands over.
     *
     * @param held every entry Filet's index holds under the scope ([dev.niccc2007.filet.index.FileIndex.entriesUnder]).
     * @param rows what Android's index holds for the files under the scope, by path.
     * @param pending files whose row an app is still writing (the provider's `IS_PENDING`).
     * @param markedAbove the folders from the top of the volume down to the scope that hold a
     *   `.nomedia`. Read off the disk: Filet's index holds nothing above the scope.
     * @param own Filet's own working folders and files, never handed over.
     * @param tried [Held.key] of every file handed over before.
     * @param modern Android 11 or later, whose provider ignores a `.nomedia` in its standard folders.
     */
    fun plan(
        held: List<Held>,
        rows: Map<String, GalleryRule.Row>,
        pending: Set<String>,
        markedAbove: Set<String>,
        own: Set<String>,
        tried: Set<String>,
        now: Long,
        modern: Boolean,
        limit: Int = LIMIT,
    ): Plan {
        val marked = HashSet(markedAbove)
        for (h in held) if (!h.isDir && h.name == NoMedia.MARKER) marked += h.path.substringBeforeLast('/')
        val seen = HashMap<String, Boolean>()
        fun shown(dir: String): Boolean = seen.getOrPut(dir) {
            val chain = NoMedia.chain(dir) ?: return@getOrPut false
            NoMedia.folder(chain.map { NoMedia.Folder(it, it in marked) }, modern) is NoMedia.Seen.Shown
        }
        val send = ArrayList<Held>()
        var later = 0
        for (h in held) {
            if (send.size >= limit) break
            if (h.isDir || h.name.startsWith(".") || partial(h.name) || h.path in pending) continue
            if (!MediaAnnounce.worthAnnouncing(VPath.of("local", h.path))) continue
            if (own.any { under(h.path, it) }) continue
            if (!shown(h.path.substringBeforeLast('/'))) continue
            val missing = GalleryRule.missing(
                rows[h.path], h.size, hiddenByFolder = false, expectsMedia = MediaCatchUp.isMedia(h.name),
            )
            if (!missing || h.key in tried) continue
            // too fresh. it might still be cooking
            if (h.mtime > now - SETTLE_MS) {
                later++
                continue
            }
            send += h
        }
        return Plan(send, later)
    }
}
