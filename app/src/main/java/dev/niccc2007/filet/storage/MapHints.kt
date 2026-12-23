package dev.niccc2007.filet.storage

import android.content.Context
import dev.niccc2007.filet.bin.BinItem
import dev.niccc2007.filet.bin.BinRules
import dev.niccc2007.filet.bin.Bins
import dev.niccc2007.filet.vfs.BinPaths
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** An APK's identity: the app it installs and its version. */
data class ApkId(val pkg: String, val version: Long)

/** How a hint's files are to be taken: freely, after a look, or as tidying that frees nothing. */
enum class HintGroup(val label: String) {
    SAFE("Usually safe"),
    CHECK("Check first"),
    TIDY("Tidy only"),
}

enum class HintKind { INSTALLERS, COPIES, THUMBNAILS, OLD_VIDEOS, OLD_DOWNLOADS, EMPTY_FOLDERS, BIN }

/**
 * One place space could come from: what it is, why it is likely spare, and its files.
 *
 * @param count what [sizes] hold, in files (folders for [HintKind.EMPTY_FOLDERS]).
 * @param sizes what Add to basket adds, each with its bytes: the files, the copies that could go,
 *   or the folders.
 * @param query what Show these applies to the map. Null for the copies, which open Duplicates,
 *   for empty folders, which the map cannot show (they hold no files) and the dialogue lists, and
 *   for the bin, which opens the Bin page.
 */
data class MapHint(
    val kind: HintKind,
    val group: HintGroup,
    val title: String,
    val why: String,
    val count: Int,
    val sizes: Map<String, Long>,
    val query: FileQuery?,
) {
    val paths: List<String> get() = sizes.keys.toList()

    val bytes: Long get() = sizes.values.sum()

    /** Whether taking it frees space; empty folders only tidy. */
    val frees: Boolean get() = kind != HintKind.EMPTY_FOLDERS

    /**
     * Whether Add to basket is offered: never for the bin. Its files are the bin's own, named by
     * their ids, and its page restores or empties them with their records; a basket would take
     * the files and leave the records behind.
     */
    val basket: Boolean get() = frees && kind != HintKind.BIN

    /** The bins' drive or Locker tops, for the bin's Show these: the Bin page for that place. */
    val binTops: List<String> get() = if (kind == HintKind.BIN) paths.mapNotNull(Bins::binTopOf).distinct() else emptyList()

    /** "37 files", "64 folders". */
    val countWords: String
        get() = if (kind == HintKind.EMPTY_FOLDERS) {
            if (count == 1) "1 folder" else "${MapFilter.count(count)} folders"
        } else {
            MapFilter.files(count)
        }
}

/**
 * What the hints need from outside the map, behind one door so a test can stand in for it: an
 * APK's identity, a file's bytes, and whether a folder the map counts as empty really is.
 */
interface MapProbe {
    /** The app [path] installs, or null when it is not an APK Android can read. */
    suspend fun apk(path: String): ApkId?

    /** Whether [path] lists, and lists nothing. A folder that cannot be listed is not empty. */
    suspend fun isEmptyFolder(path: String): Boolean

    /** The bytes, for the copies rule. */
    val read: MapRead

    /**
     * What the bin at [top] holds, by its records ([Bins.list]): when each thing was deleted,
     * which the walk cannot know (a file's own time is not its delete time).
     */
    suspend fun binned(top: String): List<BinItem> = emptyList()

    /** Days the bin keeps a thing, [BinRules.KEEP_FOREVER] for ever. */
    val binKeepDays: Int get() = BinRules.KEEP_FOREVER

    companion object {
        /** Android's package reader and the Vfs. */
        fun of(context: Context, vfs: Vfs): MapProbe = object : MapProbe {
            override suspend fun apk(path: String): ApkId? = MapHints.apkOf(context, vfs, path)

            override suspend fun isEmptyFolder(path: String): Boolean = withContext(Dispatchers.IO) {
                try {
                    vfs.list(VPath.parse(path)).isEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }

            override val read: MapRead = MapRead.of(vfs)

            override suspend fun binned(top: String): List<BinItem> = withContext(Dispatchers.IO) {
                try {
                    dev.niccc2007.filet.FiletApp.graphOf(context).bins.list(VPath.parse(top))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }

            override val binKeepDays: Int
                get() = dev.niccc2007.filet.FiletApp.graphOf(context).prefs.binKeepDays.value
        }
    }
}

/**
 * Where space could come from (H2): seven rules over the map already read. Each is a pure function
 * of what the walk saw, tested on its own; [find] runs them and does the reading they need.
 *
 * The bin's files are a rule of their own ([bin]) and every other rule leaves them out: what is
 * in the bin was deleted already, so it is not an old video, a copy or an empty folder to take
 * again. The Disk map is the one place outside the Bin page that counts them ([BinPaths]).
 *
 * Decision: a hint only points. It names files and why they are likely spare, and Show these puts
 * exactly those on the map; nothing here deletes, and nothing is put in the basket without a tap.
 * The ones that might be the only copy of something (old videos, old downloads) are "Check
 * first", never "Usually safe", however big they are.
 */
object MapHints {
    const val DAY = MapFilter.DAY
    // 100 mb. that's a big video
    const val BIG_VIDEO = 100L shl 20
    const val VIDEO_DAYS = 365
    const val DOWNLOAD_DAYS = 182

    /** The folders Android and gallery apps keep thumbnails in, made again when needed. */
    val THUMB_FOLDERS = setOf(".thumbnails", ".thumbs", ".thumbcache", ".thumbdata")

    private const val PAGE = 5_000

    /**
     * Every hint for [under] and below, in the order the dialogue shows them, the empty ones left
     * out. [installed] is every app on the phone with its version ([installed]); [folderFiles] is
     * every folder the walk saw with the files under it ([folderFiles]).
     */
    suspend fun find(
        files: MapFiles,
        under: String,
        installed: Map<String, Long>,
        now: Long,
        folderFiles: Map<String, Int>,
        probe: MapProbe,
    ): List<MapHint> = withContext(Dispatchers.IO) {
        val (binned, all) = everything(files, under).partition { BinPaths.inBin(it.path) }
        val apks = ArrayList<Pair<MapFile, ApkId?>>()
        for (f in all) {
            if (f.ext != "apk" && f.ext !in dev.niccc2007.filet.apk.BundleRoute.BUNDLE_EXTENSIONS) continue
            currentCoroutineContext().ensureActive()
            apks += f to probe.apk(f.path)
        }
        val copies = Duplicates.scan(files, under, probe.read, whole = false, known = all)
        val empty = ArrayList<String>()
        for (p in emptyCandidates(folderFiles.filterKeys { !BinPaths.inBin(it) }, under)) {
            currentCoroutineContext().ensureActive()
            if (probe.isEmptyFolder(p)) empty += p
        }
        listOfNotNull(
            bin(binned, binRecords(binned, probe), probe.binKeepDays, now),
            installers(apks, installed, under),
            copies(copies),
            thumbnails(all, under),
            oldVideos(all, under, now),
            oldDownloads(all, under, now),
            emptyFolders(empty, under),
        )
    }

    /**
     * The bin's hint alone, for a Locker's Disk map: the other rules read a drive (installers
     * against the phone's apps, copies by their bytes, Android's folders) and a Locker's own map
     * shows none of them.
     */
    suspend fun findBin(files: MapFiles, under: String, now: Long, probe: MapProbe): List<MapHint> = withContext(Dispatchers.IO) {
        val binned = everything(files, under).filter { BinPaths.inBin(it.path) }
        listOfNotNull(bin(binned, binRecords(binned, probe), probe.binKeepDays, now))
    }

    /** Each bin's records, by its top, for the bins [binned] is in. */
    private suspend fun binRecords(binned: List<MapFile>, probe: MapProbe): Map<String, List<BinItem>> {
        val out = LinkedHashMap<String, List<BinItem>>()
        for (top in binned.mapNotNull { Bins.binTopOf(it.path) }.distinct()) {
            currentCoroutineContext().ensureActive()
            out[top] = probe.binned(top)
        }
        return out
    }

    private fun everything(files: MapFiles, under: String): List<MapFile> {
        val out = ArrayList<MapFile>()
        var offset = 0
        while (true) {
            val page = files.files(FileQuery(under), PAGE, offset)
            out += page
            if (page.size < PAGE) break
            offset += PAGE
        }
        return out
    }

    /**
     * The bin: what was deleted with Filet and is kept so it can be restored, all of it space that
     * comes back when the bin is emptied. "Old" is past half its keep time ([BinRules.old]), so it
     * follows the bin's own setting; with Keep for ever nothing is called old.
     *
     * @param binned the walk's files inside a bin, records included: what the bin takes up.
     * @param records each bin's things by its top ([Bins.binTopOf]), for when each was deleted.
     */
    fun bin(binned: List<MapFile>, records: Map<String, List<BinItem>>, keepDays: Int, now: Long): MapHint? {
        // The things themselves, not their records: a bin holding only records is empty.
        val held = binned.filter { Bins.itemIdOf(it.path) != null }
        if (held.isEmpty()) return null
        val old = HashSet<String>()
        // been in the bin forever. let go
        for ((top, items) in records) for (i in items) if (BinRules.old(i, keepDays, now)) old += "$top\u0000${i.id}"
        val oldBytes = held.filter { f -> "${Bins.binTopOf(f.path)}\u0000${Bins.itemIdOf(f.path)}" in old }.sumOf { it.bytes }
        val why = "Deleted with Filet and kept so it can be restored." +
            if (oldBytes > 0) " ${dev.niccc2007.filet.browser.humanSize(oldBytes)} of it was deleted over ${keepDays / 2} days ago." else ""
        return MapHint(HintKind.BIN, HintGroup.SAFE, "Files in the bin", why, held.size, sizesOf(binned), null)
    }

    /** Installers for apps already installed, at the same version or older than the installed one. */
    fun installers(apks: List<Pair<MapFile, ApkId?>>, installed: Map<String, Long>, under: String): MapHint? {
        val spare = apks.filter { (_, id) -> id != null && (installed[id.pkg] ?: -1L) >= id.version }.map { it.first }
        if (spare.isEmpty()) return null
        val n = spare.size
        val why = (if (n == 1) "1 APK file in " else "${MapFilter.count(n)} APK files in ") + where(spare, under) +
            (if (n == 1) "; its app is installed at the same or a newer version." else "; each app is installed at the same or a newer version.")
        val title = "Installers for apps you already have"
        return MapHint(
            HintKind.INSTALLERS, HintGroup.SAFE, title, why, n, sizesOf(spare),
            FileQuery(under, only = spare.map { it.path }.toSet(), label = "Installers you already have"),
        )
    }

    /** Copies with the same content: what Duplicates would pick, by the print alone. */
    fun copies(scan: DupScan): MapHint? {
        val picked = scan.groups.flatMap { it.picked }
        if (picked.isEmpty()) return null
        return MapHint(
            HintKind.COPIES, HintGroup.SAFE, "Copies with the same content",
            "Files whose bytes match another file. One copy of each stays.",
            picked.sumOf { if (it.isDir) it.files else 1 }, picked.associate { it.path to it.bytes }, null,
        )
    }

    /** Whether [folder] is a thumbnail cache, or inside one. */
    fun isThumbFolder(folder: String): Boolean = folder.split('/').any { it.lowercase() in THUMB_FOLDERS }

    fun thumbnails(all: List<MapFile>, under: String): MapHint? {
        val thumbs = all.filter { isThumbFolder(it.folder) || it.name.lowercase().startsWith(".thumbdata") }
        if (thumbs.isEmpty()) return null
        val caches = thumbs.groupBy { cacheOf(it.folder) }.entries.sortedByDescending { e -> e.value.sumOf { it.bytes } }
        val first = rel(caches[0].key, under)
        val why = (if (caches.size == 1) "$first." else "$first and the like.") + " Android makes them again when needed."
        return MapHint(
            HintKind.THUMBNAILS, HintGroup.SAFE, "Thumbnail caches", why, thumbs.size, sizesOf(thumbs),
            FileQuery(under, only = thumbs.map { it.path }.toSet(), label = "Thumbnail caches"),
        )
    }

    /** The thumbnail folder [folder] is in: its path up to the first thumbnail segment. */
    private fun cacheOf(folder: String): String {
        val parts = folder.split('/')
        val at = parts.indexOfFirst { it.lowercase() in THUMB_FOLDERS }
        return if (at < 0) folder else parts.subList(0, at + 1).joinToString("/")
    }

    /** Big videos not changed for a year: the filter the dialogue would make, exactly. */
    fun oldVideos(all: List<MapFile>, under: String, now: Long): MapHint? {
        val q = FileQuery(under, changedBefore = now - VIDEO_DAYS * DAY, atLeast = BIG_VIDEO, kinds = setOf(SizeKind.VIDEOS))
        val hits = all.filter(q::matches)
        if (hits.isEmpty()) return null
        return MapHint(
            HintKind.OLD_VIDEOS, HintGroup.CHECK, "Big videos not changed for a year",
            "Over 100 MB, in ${where(hits, under)}. They may be the only copy.",
            hits.size, sizesOf(hits), q,
        )
    }

    /** The topmost Download folders at or under [under]. */
    fun downloadFolders(all: List<MapFile>, under: String): List<String> {
        val found = HashSet<String>()
        for (f in all) {
            val parts = f.folder.split('/')
            val at = parts.indexOfFirst { it.equals("Download", true) || it.equals("Downloads", true) }
            if (at < 0) continue
            val d = parts.subList(0, at + 1).joinToString("/")
            if (FileQuery.inside(d, under) || FileQuery.inside(under, d)) found += if (FileQuery.inside(under, d)) under else d
        }
        return found.sorted()
    }

    /** Everything in Download not changed for 6 months. */
    fun oldDownloads(all: List<MapFile>, under: String, now: Long): MapHint? {
        val before = now - DOWNLOAD_DAYS * DAY
        val folders = downloadFolders(all, under)
        if (folders.isEmpty()) return null
        val hits = all.filter { f -> f.mtime in 1 until before && folders.any { FileQuery.inside(f.folder, it) } }
        if (hits.isEmpty()) return null
        // One Download folder is a filter the strip can say ("Not changed for 6 months") in that
        // folder; several are a set of files under the hint's name.
        val q = if (folders.size == 1) FileQuery(folders[0], changedBefore = before)
        else FileQuery(under, only = hits.map { it.path }.toSet(), label = "Downloads untouched for 6 months")
        return MapHint(
            HintKind.OLD_DOWNLOADS, HintGroup.CHECK, "Downloads untouched for 6 months",
            "Everything in Download not changed since ${month(before, now)}. Some may be documents you keep.",
            hits.size, sizesOf(hits), q,
        )
    }

    /**
     * The folders the map counts as holding no file, topmost only (a folder of empty folders is
     * one), and never Android's closed folders: a walk that is refused Android/data counts it as
     * empty, and it is not. Each is listed again ([MapProbe.isEmptyFolder]) before it is a hint.
     */
    fun emptyCandidates(folderFiles: Map<String, Int>, under: String): List<String> {
        val u = SizeMap.norm(under)
        val empty = folderFiles.filter { (p, n) -> n == 0 && SizeMap.norm(p) != u && FileQuery.inside(p, u) && !closed(p) }.keys
            .map { SizeMap.norm(it) }.sorted()
        val out = ArrayList<String>()
        for (p in empty) if (out.none { FileQuery.inside(p, it) }) out += p
        return out
    }

    /** Android/data and Android/obb, which no file manager may list since Android 11. */
    fun closed(path: String): Boolean {
        val parts = path.split('/')
        val at = parts.indexOfFirst { it == "Android" }
        return at >= 0 && at + 1 < parts.size && (parts[at + 1] == "data" || parts[at + 1] == "obb")
    }

    fun emptyFolders(empty: List<String>, under: String): MapHint? {
        if (empty.isEmpty()) return null
        return MapHint(
            HintKind.EMPTY_FOLDERS, HintGroup.TIDY, "Empty folders", "Folders with nothing in them, here and below.",
            empty.size, empty.associateWith { 0L }, null,
        )
    }

    private fun sizesOf(files: List<MapFile>): Map<String, Long> = files.associateTo(LinkedHashMap()) { it.path to it.bytes }

    /** What [hints] free together: each file once, however many hints name it. */
    fun total(hints: List<MapHint>): Long = distinct(hints.filter { it.frees })

    /** A group's total, each file once. */
    fun groupTotal(hints: List<MapHint>, group: HintGroup): Long = distinct(hints.filter { it.group == group && it.frees })

    /**
     * Bytes of everything [hints] name, each once: a file two hints name counts once, and so does
     * a file inside a folder another hint names (the copies rule names whole folders).
     */
    fun distinct(hints: List<MapHint>): Long {
        val all = LinkedHashMap<String, Long>()
        for (h in hints) for ((p, b) in h.sizes) all.putIfAbsent(SizeMap.norm(p), b)
        var sum = 0L
        for ((p, b) in all) {
            var up = p.substringBeforeLast('/', "")
            var inside = false
            while (up.isNotEmpty() && !up.endsWith(":/") && !up.endsWith("://")) {
                if (up in all) { inside = true; break }
                up = up.substringBeforeLast('/', "")
            }
            if (!inside) sum += b
        }
        return sum
    }

    /** The strip's chip (B4): "N hints · size". */
    fun chip(hints: List<MapHint>): String {
        val n = hints.count { it.frees }
        return (if (n == 1) "1 hint" else "$n hints") + " · " + dev.niccc2007.filet.browser.humanSize(total(hints))
    }

    /** "Download", "DCIM and Movies", "DCIM, Movies and Music", "DCIM, Movies and 3 more places". */
    fun where(files: List<MapFile>, under: String): String {
        val tops = files.groupBy { topOf(it.folder, under) }.entries.sortedByDescending { e -> e.value.sumOf { it.bytes } }.map { it.key }
        return when (tops.size) {
            0 -> "here"
            1 -> tops[0]
            2 -> "${tops[0]} and ${tops[1]}"
            3 -> "${tops[0]}, ${tops[1]} and ${tops[2]}"
            else -> "${tops[0]}, ${tops[1]} and ${tops.size - 2} more places"
        }
    }

    /** The first folder below [under] that [folder] is in, by name; "here" for [under] itself. */
    private fun topOf(folder: String, under: String): String {
        val child = FileQuery.childOf(folder, under) ?: return "here"
        return if (child.isEmpty()) "here" else child.substringAfterLast('/')
    }

    /** [path] below [under], as "DCIM/.thumbnails". */
    fun rel(path: String, under: String): String {
        val u = SizeMap.norm(under)
        val p = SizeMap.norm(path)
        if (p == u) return "here"
        val prefix = if (u.endsWith("/")) u else "$u/"
        return if (p.startsWith(prefix)) p.substring(prefix.length) else p.substringAfterLast('/')
    }

    /** "June", or "June 2025" when that is not this year. */
    fun month(at: Long, now: Long): String {
        val zone = ZoneId.systemDefault()
        val then = Instant.ofEpochMilli(at).atZone(zone)
        val year = Instant.ofEpochMilli(now).atZone(zone).year
        val m = then.format(DateTimeFormatter.ofPattern("MMMM", Locale.UK))
        return if (then.year == year) m else "$m ${then.year}"
    }

    /** Every app on the phone and its version: one call to the package manager. */
    suspend fun installed(context: Context): Map<String, Long> = withContext(Dispatchers.IO) {
        runCatching { context.packageManager.getInstalledPackages(0) }.getOrElse { emptyList() }
            .associate { it.packageName to it.longVersionCode }
    }

    /** Every folder the walk of [map] saw, with the files under it: what [emptyCandidates] reads. */
    fun folderFiles(map: DiskMap): Map<String, Int> = map.read { m -> m.folderTotals().keys.associateWith { m.files(it) } }

    /** The app the APK or bundle at [path] installs; null off the device's own storage or when unreadable. */
    suspend fun apkOf(context: Context, vfs: Vfs, path: String): ApkId? = withContext(Dispatchers.IO) {
        try {
            val os = vfs.osPath(VPath.parse(path)) ?: return@withContext null
            if (dev.niccc2007.filet.apk.BundleRoute.isBundle(os)) {
                return@withContext dev.niccc2007.filet.apk.BundleReader.Zipped(os).use { zip ->
                    val b = dev.niccc2007.filet.apk.BundleReader.read(zip, os, dev.niccc2007.filet.apk.BundleReader.phone(context))
                    ApkId(b.packageName, b.versionCode)
                }
            }
            context.packageManager.getPackageArchiveInfo(os, 0)?.let { ApkId(it.packageName, it.longVersionCode) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
