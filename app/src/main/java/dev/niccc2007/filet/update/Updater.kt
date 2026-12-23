package dev.niccc2007.filet.update

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import dev.niccc2007.filet.BuildConfig
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A published release, as much of it as matters here. */
data class Release(
    val tag: String,
    val name: String,
    val notes: String,
    val url: String,
    val apkUrl: String?,
    val apkBytes: Long,
    val preRelease: Boolean,
    /** Set when [apkUrl] is the APK for this phone's processor: the one for every phone, taken when that one fails. */
    val universal: ApkFile? = null,
) {
    val version: Version get() = Version.parse(tag)
}

/**
 * A semantic version, comparable, tolerant of the ways a tag gets written.
 *
 * `v0.1.3`, `0.1.3`, `0.2.0-beta.1` all parse. Anything unparseable sorts lowest rather than
 * throwing: a malformed tag on the server must not stop the check, it must just lose.
 */
data class Version(
    val major: Int = 0,
    val minor: Int = 0,
    val patch: Int = 0,
    /** Empty for a stable release. A pre-release sorts BELOW the same numbers without one. */
    val pre: String = "",
) : Comparable<Version> {

    override fun compareTo(other: Version): Int {
        major.compareTo(other.major).let { if (it != 0) return it }
        minor.compareTo(other.minor).let { if (it != 0) return it }
        patch.compareTo(other.patch).let { if (it != 0) return it }
        // 1.0.0 beats 1.0.0-rc.2, and 1.0.0-rc.2 beats 1.0.0-rc.1.
        return when {
            pre.isEmpty() && other.pre.isEmpty() -> 0
            pre.isEmpty() -> 1
            other.pre.isEmpty() -> -1
            else -> comparePre(pre, other.pre)
        }
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (pre.isEmpty()) "" else "-$pre"

    companion object {
        // A pre-release follows "-"; build metadata follows "+" and is ignored, as semver says,
        // so a debug build named for its commit ("0.4.0+3c9667f") is the same version as 0.4.0
        // rather than a pre-release below it.
        private val RE = Regex("""v?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?""")

        fun parse(raw: String?): Version {
            val m = RE.find(raw.orEmpty().trim()) ?: return Version()
            return Version(
                major = m.groupValues[1].toIntOrNull() ?: 0,
                minor = m.groupValues[2].toIntOrNull() ?: 0,
                patch = m.groupValues[3].toIntOrNull() ?: 0,
                pre = m.groupValues[4],
            )
        }
    }
}

/** What the UI is showing while an update is being fetched. */
sealed interface Download {
    data class Progress(val percent: Int, val bytes: Long, val total: Long) : Download
    data class Finished(val bytes: Long) : Download
    data class Failed(val reason: String) : Download
}

/**
 * The in-app updater, GitHub Releases only.
 *
 * ## Why it exists at all, and only on one flavour
 *
 * There is no store listing, so without this the only way to learn a fix shipped is to go and
 * look. The `fdroid` flavour compiles it out entirely (`BuildConfig.UPDATER_ENABLED`) because
 * F-Droid forbids an app that updates itself, and their build would be rejected for it.
 *
 * ## No new dependencies
 *
 * `HttpURLConnection` and `org.json`, both already in the app. An updater is a few hundred
 * lines and one endpoint; adding an HTTP stack and a serialisation library to the APK so that
 * those lines read slightly better is a poor trade in a file manager.
 *
 * ## It never installs anything by itself
 *
 * The download is explicit, and installing hands off to the system package installer, which
 * asks the user in its own UI. Filet cannot and should not install silently.
 */
object Updater {

    private const val OWNER = "uukjtisa"
    private const val REPO = "filet"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases"
    private const val FEED = "https://github.com/$OWNER/$REPO/releases.atom"

    /**
     * Where the last successful download landed.
     *
     * Held here rather than handed up through the UI state so no layer above this one has to
     * name a `java.io.File` (rule R3). Cleared by [sweep]; null after a process restart,
     * which is correct - a download that did not survive the process should not be offered
     * for install as though it had.
     */
    @Volatile private var downloaded: File? = null

    /** The version running right now, or the debug override - see [UpdateGate.installedFor]. */
    val installed: Version get() = UpdateGate.installedFor(Version.parse(BuildConfig.VERSION_NAME), pretend, BuildConfig.DEBUG)

    /** Set by [UpdateGate.prepare] in a debug build only. */
    @Volatile var pretend: String? = null

    /**
     * The newest release on the channel, newer than installed or not.
     *
     * Returning it either way is deliberate: a page whose job is to show what changed still
     * has to work for somebody already up to date, and "you are current" is only believable
     * beside the notes it refers to.
     *
     * @param includePreRelease follow the pre-release channel as well as stable.
     */
    suspend fun latest(includePreRelease: Boolean = false): Result<Release?> =
        withContext(Dispatchers.IO) {
            // Result, not a nullable Release. "Nothing is published yet" and "the network is
            // down" are different answers and a null cannot tell them apart - reporting the
            // first as the second is a lie the user would act on by checking their wifi.
            runCatching {
                // The API first, for the asset's exact name and size. It allows 60 unsigned
                // requests an hour per network address, shared by every device behind the
                // router, so a refusal there falls back to the website's feed (ReleaseFeed).
                val releases = fromApi(includePreRelease)
                    ?: get(FEED, "application/atom+xml")?.let { ReleaseFeed.parse(it, OWNER, REPO, includePreRelease).takeIf { r -> r.isNotEmpty() } }
                    ?: error("GitHub did not answer")
                ReleaseTags.newestApp(releases)?.let { fitted(it) }
            }
        }

    /**
     * The live watcher's read ([UpdateWatch]): `releases.atom` sent with If-None-Match [etag], so an
     * unchanged feed costs a 304 and no body. Never the REST API.
     */
    suspend fun pollFeed(etag: String?, includePreRelease: Boolean = false): FeedPoll =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = open(FEED).apply {
                    setRequestProperty("Accept", "application/atom+xml")
                    useCaches = false
                    if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
                }
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
                when (val read = ReleaseFeed.poll(code, conn.getHeaderField("ETag"), body, OWNER, REPO, includePreRelease)) {
                    is FeedPoll.Read -> read.copy(newest = read.newest?.let { fitted(it) })
                    else -> read
                }
            }.getOrDefault(FeedPoll.Failed)
        }

    /** Every listed release from the REST API, or null when it refused or could not be read. */
    private fun fromApi(includePreRelease: Boolean): List<Release>? = runCatching {
        val body = get(API + "?per_page=20", "application/vnd.github+json") ?: return null
        val arr = JSONArray(body)
        (0 until arr.length())
            .map { arr.getJSONObject(it) }
            .filter { !it.optBoolean("draft", false) }
            .filter { includePreRelease || !it.optBoolean("prerelease", false) }
            .map { it.toRelease() }
    }.getOrNull()

    /**
     * A release read from the feed, which lists no files, with this phone's APK in front if the
     * release has one. Asked with a HEAD at the release's own download address, never the REST API,
     * whose allowance is shared. Only for a release that will be offered; any doubt leaves the APK
     * for every phone.
     */
    private fun fitted(release: Release): Release {
        val universal = release.apkUrl
        // The API's answer has its sizes, and its pick made already.
        if (universal == null || release.apkBytes > 0 || release.universal != null || release.version <= installed) return release
        val small = ApkPick.abiFor(Build.SUPPORTED_ABIS.toList())?.let { ApkPick.smallUrl(universal, it) } ?: return release
        return runCatching {
            val conn = open(small).apply { requestMethod = "HEAD" }
            try {
                ApkPick.fromHead(release, small, conn.responseCode, conn.contentLengthLong)
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(release)
    }

    /** The newest release if it is newer than this build, otherwise null. */
    suspend fun check(includePreRelease: Boolean = false): Release? {
        val r = latest(includePreRelease).getOrNull() ?: return null
        return if (r.version > installed) r else null
    }

    /**
     * Fetch the APK, reporting progress.
     *
     * Downloaded into the visible `Filet` folder rather than app-private storage. The
     * package installer is a different process and has to read the file through the
     * FileProvider, which `file_paths.xml` already covers for the whole external root - so
     * being somewhere reachable costs nothing and means a download that then fails to install
     * leaves a file somebody can find, check and delete instead of one they cannot.
     *
     * This phone's own APK first; if it can't be fetched, or turns out wrong ([ApkPick.refused]), the
     * one for every phone once, and only that one's failure is told.
     */
    fun download(context: Context, release: Release): Flow<Download> = flow {
        val url = release.apkUrl
        if (url == null) {
            emit(Download.Failed("That release has no APK attached."))
            return@flow
        }
        val target = File(
            dev.niccc2007.filet.data.FiletStore.dir(context, dev.niccc2007.filet.data.FiletStore.Area.UPDATES),
            "filet-${release.tag}.apk",
        )
        target.parentFile?.mkdirs()

        val files = listOfNotNull(ApkFile(url, release.apkBytes), release.universal)
        for ((i, file) in files.withIndex()) {
            val why = fetch(file.url, target) { emit(it) } ?: refused(context, target, release)
            if (why == null) {
                downloaded = target
                emit(Download.Finished(target.length()))
                return@flow
            }
            target.delete()
            dev.niccc2007.filet.log.FiletLog.w("update", "${file.url.substringAfterLast('/')}: $why")
            if (i == files.lastIndex) emit(Download.Failed(why))
        }
    }.flowOn(Dispatchers.IO)

    /** The bytes at [url] into [target], whole. Null when they are, else why not, with nothing left behind. */
    private suspend fun fetch(url: String, target: File, progress: suspend (Download) -> Unit): String? {
        // A part-file from a previous attempt is worse than no file: the installer would
        // reject it with a parse error that reads like a corrupt release.
        target.delete()
        var ok = false
        try {
            val conn = open(url)
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    // download it piece by piece like everyone else
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val percent = if (total > 0) ((done * 100) / total).toInt() else -1
                        // Emitting every 64 KB is thousands of recompositions on a 30 MB APK.
                        if (percent != lastPercent) {
                            lastPercent = percent
                            progress(Download.Progress(percent, done, total))
                        }
                    }
                    if (total > 0 && done != total) throw IllegalStateException("truncated download")
                }
            }
            ok = true
            return null
        } catch (e: CancellationException) {
            // Stopped, not failed: the other APK must not start in its place.
            throw e
        } catch (e: Throwable) {
            return e.message ?: "download failed"
        } finally {
            if (!ok) target.delete()
        }
    }

    /** Why the downloaded APK is wrong, by the facts the APK screen reads. Null when it is right, or when it can't be read. */
    private suspend fun refused(context: Context, target: File, release: Release): String? {
        val facts = try {
            FiletApp.graphOf(context.applicationContext).apkTools.installRead(VPath.of("local", target.absolutePath))
                ?.let { ApkPick.Facts(it.packageName, it.apk, it.installed, it.phone) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
        // A debug build is another package, and fetches the release beside itself.
        return ApkPick.refused(facts, BuildConfig.APPLICATION_ID.removeSuffix(".debug"), release.version)
    }

    /** Hand the downloaded APK to the system installer. It asks the user; Filet does not. */
    fun install(context: Context): Intent? = runCatching {
        val apk = downloaded ?: return null
        if (!apk.isFile) return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()

    /** Clear anything left in the update folder. Called after a successful hand-off. */
    fun sweep(context: Context) {
        downloaded = null
        runCatching {
            dev.niccc2007.filet.data.FiletStore.dir(context, dev.niccc2007.filet.data.FiletStore.Area.UPDATES)
                .listFiles()?.forEach { it.delete() }
        }
    }

    // ── wire ──

    private fun JSONObject.toRelease(): Release {
        val assets = optJSONArray("assets")
        val files = (0 until (assets?.length() ?: 0)).mapNotNull { i ->
            val a = assets!!.getJSONObject(i)
            a.optString("browser_download_url").ifEmpty { null }?.let { a.optString("name") to ApkFile(it, a.optLong("size", 0L)) }
        }
        val tag = optString("tag_name").ifEmpty { optString("name") }
        val pick = ApkPick.fromAssets(tag.removePrefix("v"), files, Build.SUPPORTED_ABIS.orEmpty().toList())
        return Release(
            tag = tag,
            name = optString("name").ifEmpty { tag },
            notes = optString("body"),
            url = optString("html_url"),
            apkUrl = pick?.apk?.url,
            apkBytes = pick?.apk?.bytes ?: 0L,
            preRelease = optBoolean("prerelease", false),
            universal = pick?.universal,
        )
    }

    // ask github nicely
    private fun get(url: String, accept: String): String? = runCatching {
        val conn = open(url).apply { setRequestProperty("Accept", accept) }
        if (conn.responseCode !in 200..299) return null
        conn.inputStream.bufferedReader().use { it.readText() }
    }.getOrNull()

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            // GitHub rate-limits by User-Agent and rejects requests without one.
            setRequestProperty("User-Agent", "Filet/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
}

/**
 * Semver's order for two pre-release parts: dot-separated identifiers compared one by one, numbers
 * as numbers, words as text, a number below a word, and a shorter list below a longer one it starts.
 *
 * Bug identified here: the parts were compared as one string, so "beta.10" sorted below "beta.9"
 * and a tenth beta on the pre-release channel would never be offered over the ninth.
 */
internal fun comparePre(a: String, b: String): Int {
    val x = a.split('.')
    val y = b.split('.')
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i].toLongOrNull()
        val q = y[i].toLongOrNull()
        val c = when {
            p != null && q != null -> p.compareTo(q)
            p != null -> -1
            q != null -> 1
            else -> x[i].compareTo(y[i])
        }
        if (c != 0) return c
    }
    return x.size.compareTo(y.size)
}
