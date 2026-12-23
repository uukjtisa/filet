package dev.niccc2007.filet.apk

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The installed-apps list as it was last read, kept in memory for the life of the process and
 * on disk between runs, so the Apps page has its rows on the first frame instead of after a
 * read of every package.
 *
 * Decision: shown at once and checked after, rather than hidden until checked. An app installed
 * a minute ago appears a moment late; every other open of the page is instant. The check itself
 * reuses a saved name and size only for a package whose install time and files are unchanged
 * ([reusable]), so a stale name cannot outlive the next check.
 *
 * In `noBackupFilesDir`: it is a cache of what is on this phone, meaningless on another one.
 */
object AppListCache {

    private const val FILE = "installed-apps.tsv"
    private const val HEADER = "filet-apps 1"

    @Volatile
    private var memory: List<InstalledApp>? = null

    /** The list in memory, or null when this process has not read one. */
    fun peek(): List<InstalledApp>? = memory

    /** The list in memory, else the one on disk, else null. */
    suspend fun load(context: Context): List<InstalledApp>? {
        memory?.let { return it }
        val read = withContext(Dispatchers.IO) {
            // cache is broken? then there is no cache
            runCatching { File(context.noBackupFilesDir, FILE).takeIf { it.isFile }?.readText() }.getOrNull()
        } ?: return null
        return decode(read).takeIf { it.isNotEmpty() }?.also { if (memory == null) memory = it }
    }

    /** Every saved app by its package name, for [InstalledApps.list] to reuse. */
    suspend fun byPackage(context: Context): Map<String, InstalledApp> =
        load(context).orEmpty().associateBy { it.packageName }

    /** Keeps [apps] in memory and writes them to disk, whole or not at all. */
    suspend fun store(context: Context, apps: List<InstalledApp>) {
        memory = apps
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = context.noBackupFilesDir
                val tmp = File(dir, "$FILE.tmp")
                tmp.writeText(encode(apps))
                if (!tmp.renameTo(File(dir, FILE))) tmp.delete()
            }
        }
    }

    /**
     * Whether [saved]'s name and size still hold for a package now updated at [updatedAt] with
     * these files. The install time alone is not enough: a package moved to another volume keeps
     * its time and changes its paths, and the size was measured on the old ones.
     */
    fun reusable(saved: InstalledApp?, updatedAt: Long, apkPath: String, splitPaths: List<String>): Boolean =
        saved != null && updatedAt != 0L && saved.updatedAt == updatedAt &&
            saved.apkPath == apkPath && saved.splitPaths == splitPaths

    // One app a line, fields split by tabs, split APK paths by the unit separator. A label is
    // the only free text, and a tab or a line break in it becomes a space.

    // the least typed character on earth
    private const val SPLIT_SEP = '\u001F'

    fun encode(apps: List<InstalledApp>): String = buildString {
        append(HEADER).append('\n')
        for (a in apps) {
            append(clean(a.packageName)).append('\t')
            append(clean(a.label)).append('\t')
            append(clean(a.versionName)).append('\t')
            append(a.versionCode).append('\t')
            append(clean(a.apkPath)).append('\t')
            append(a.splitPaths.joinToString(SPLIT_SEP.toString()) { clean(it) }).append('\t')
            append(if (a.system) '1' else '0').append('\t')
            append(a.sizeBytes).append('\t')
            append(a.updatedAt).append('\n')
        }
    }

    /** The apps in [text]; a line that does not read is skipped, and another version reads as none. */
    fun decode(text: String): List<InstalledApp> {
        val lines = text.split('\n')
        if (lines.firstOrNull() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val f = line.split('\t')
            if (f.size != 9 || f[0].isEmpty() || f[4].isEmpty()) return@mapNotNull null
            InstalledApp(
                packageName = f[0],
                label = f[1],
                versionName = f[2],
                versionCode = f[3].toLongOrNull() ?: return@mapNotNull null,
                apkPath = f[4],
                splitPaths = if (f[5].isEmpty()) emptyList() else f[5].split(SPLIT_SEP),
                system = f[6] == "1",
                sizeBytes = f[7].toLongOrNull() ?: return@mapNotNull null,
                updatedAt = f[8].toLongOrNull() ?: return@mapNotNull null,
            )
        }
    }

    private fun clean(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').replace(SPLIT_SEP, ' ')
}
