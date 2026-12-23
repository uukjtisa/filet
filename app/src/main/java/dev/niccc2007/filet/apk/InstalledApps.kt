package dev.niccc2007.filet.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One installed app, and where its parts live on disk.
 *
 * @param splitPaths the extra APKs of a split install. Empty for an ordinary app. They are
 *   carried separately from [apkPath] because a split app's base APK **will not install on its
 *   own** - it is deliberately missing the density and ABI resources that live in the splits,
 *   so extracting only the base produces a file that looks complete and fails at install time.
 * @param updatedAt when the package was last installed or updated, from `PackageInfo`. What the
 *   saved list is checked against: a label and a size read at this moment are still right.
 */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val apkPath: String,
    val splitPaths: List<String>,
    val system: Boolean,
    val sizeBytes: Long,
    val updatedAt: Long = 0L,
) {
    val split: Boolean get() = splitPaths.isNotEmpty()
    val parts: Int get() = 1 + splitPaths.size
}

/**
 * Extracting the APK of something already installed.
 *
 * ## Why this is possible at all
 *
 * An installed app's APK sits in `/data/app/...` and is world-readable. Reading it needs no
 * root; what it needs is knowing the path, which `PackageManager` gives as `sourceDir` — and
 * knowing the app exists at all, which needs package visibility. See the manifest note.
 */
object InstalledApps {

    /** Where extracted packages are written, relative to shared storage. */
    const val FOLDER = "Filet/Extracted-Apks"

    /**
     * Every app the platform will admit to, newest label order.
     *
     * System apps are included but flagged rather than hidden: extracting a system APK is a
     * legitimate thing to want and hiding them would be deciding for somebody. The flag is
     * there so the list can be filtered by a reader who does not want four hundred of them.
     */
    suspend fun list(context: Context): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        // Bug identified here: the list took seconds to appear. It asked for every app's
        // metadata bundles it never read, then made one more call to the package manager PER
        // APP for its version, then loaded each app's resources to read its name - four hundred
        // apps, four hundred round trips and four hundred resource tables, every time the page
        // opened. Now it is one call for every package with its version in it, and a name or a
        // size is read again only for an app installed or updated since the list was saved.
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrElse { emptyList() }
        val saved = AppListCache.byPackage(context)
        val fresh = coroutineScope {
            packages.mapNotNull { pkg ->
                val info = pkg.applicationInfo ?: return@mapNotNull null
                val source = info.sourceDir ?: return@mapNotNull null
                // a few at a time or the phone cries
                async(READ_LANE) {
                    val splits = info.splitSourceDirs?.toList().orEmpty()
                    val old = saved[pkg.packageName]
                    val same = AppListCache.reusable(old, pkg.lastUpdateTime, source, splits)
                    InstalledApp(
                        packageName = pkg.packageName,
                        label = if (same) old!!.label else runCatching { pm.getApplicationLabel(info).toString() }
                            .getOrDefault(pkg.packageName),
                        versionName = pkg.versionName ?: "",
                        versionCode = pkg.longVersionCode,
                        apkPath = source,
                        splitPaths = splits,
                        system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        sizeBytes = if (same) old!!.sizeBytes else (listOf(source) + splits).sumOf { runCatching { File(it).length() }.getOrDefault(0L) },
                        updatedAt = pkg.lastUpdateTime,
                    )
                }
            }.awaitAll()
        }.sortedBy { it.label.lowercase() }
        AppListCache.store(context, fresh)
        fresh
    }

    /**
     * The list as it was last read, from memory or from the copy kept on disk, or null when it
     * has never been read. What the page shows on its first frame while [list] checks it.
     */
    suspend fun saved(context: Context): List<InstalledApp>? = AppListCache.load(context)

    /** The list held in memory, without touching the disk: for the very first frame. */
    fun inMemory(): List<InstalledApp>? = AppListCache.peek()

    /**
     * Names are read from each app's own resources, which is the slow part, so a few at once.
     * Not more: each read opens an APK, and a phone's storage is not faster for being asked
     * by sixteen threads.
     */
    private val READ_LANE = Dispatchers.IO.limitedParallelism(4)

    /**
     * The file name an extracted package is written under.
     *
     * Kept pure and tested because a name that collides silently overwrites the previous
     * extraction, and a name with a separator in it writes outside the folder. Both are quiet.
     */
    fun fileNameFor(app: InstalledApp): String {
        val version = app.versionName.ifBlank { app.versionCode.toString() }
        return sanitise("${app.label}-$version") + ".apk"
    }

    /** A split app gets a folder of its own, because its parts only mean anything together. */
    fun folderNameFor(app: InstalledApp): String {
        val version = app.versionName.ifBlank { app.versionCode.toString() }
        return sanitise("${app.label}-$version")
    }

    /**
     * Strip anything that is not a filename.
     *
     * An app's label is arbitrary text chosen by its author: it can hold a slash, a newline, a
     * null, or be entirely emoji. A slash writes outside the destination folder, and an empty
     * result writes a file called `.apk` that the next extraction overwrites.
     */
    fun sanitise(raw: String): String {
        // By character, not by UTF-16 unit, and a mark is part of its letter. Bug identified
        // here: an app called "हिंदी" was saved as `ह__द_`, every vowel sign a `_`, and an emoji
        // was two of them.
        val sb = StringBuilder(raw.length)
        var i = 0
        // letter by letter because emojis exist
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val c = raw[i]
            sb.append(if (dev.niccc2007.filet.text.Clusters.inWord(raw, i) || c == '-' || c == '_' || c == '.' || c == ' ') String(Character.toChars(cp)) else "_")
            i += Character.charCount(cp)
        }
        val cleaned = dev.niccc2007.filet.text.Clusters.take(
            sb.toString().trim().trim('.').replace(Regex(" +"), " "),
            80,
        )
        return cleaned.ifBlank { "package" }
    }
}
