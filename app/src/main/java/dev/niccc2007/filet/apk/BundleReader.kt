package dev.niccc2007.filet.apk

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Why a bundle couldn't be read, as a sentence for the screen. */
class BundleUnreadable(message: String) : Exception(message)

/**
 * Reads what a bundle holds: the one place that does, for the APK screen, an install, a merge, the
 * workspace, its picture and search.
 *
 * Nothing is unpacked. Each APK is streamed only as far as its manifest, which is the first thing in
 * one built by Android's tools, so a bundle of any size costs a few kilobytes a piece.
 */
object BundleReader {

    data class Entry(val name: String, val size: Long)

    /** Where the APKs are. [entries] lists files only, by their whole path inside it. */
    interface Source {
        suspend fun entries(): List<Entry>
        suspend fun open(name: String): InputStream
    }

    /** A bundle already mounted as an archive ([dev.niccc2007.filet.vfs.provider.ArchiveProvider.mount]). */
    class Mounted(private val vfs: Vfs, private val mount: VPath) : Source {
        private val paths = HashMap<String, VPath>()

        override suspend fun entries(): List<Entry> {
            val out = ArrayList<Entry>()
            val folders = ArrayDeque(listOf("" to mount))
            while (folders.isNotEmpty() && out.size < MAX_ENTRIES) {
                currentCoroutineContext().ensureActive()
                val (at, folder) = folders.removeFirst()
                for (n in vfs.list(folder)) {
                    val name = at + n.name
                    if (n.isDir) folders += "$name/" to n.path
                    else {
                        out += Entry(name, n.size)
                        paths[name] = n.path
                    }
                }
            }
            return out
        }

        override suspend fun open(name: String): InputStream {
            if (paths.isEmpty()) entries()
            val at = paths[name] ?: throw BundleUnreadable("$name isn't in this bundle.")
            return withContext(Dispatchers.IO) { vfs.openRead(at) }
        }
    }

    /** A bundle that is a file here. Close it when done. */
    class Zipped(file: File) : Source, AutoCloseable {
        constructor(path: String) : this(File(path))

        private val zip = ZipFile(file)
        override suspend fun entries() = zip.entries().asSequence().filter { !it.isDirectory }.take(MAX_ENTRIES).map { Entry(it.name, it.size) }.toList()
        override suspend fun open(name: String): InputStream =
            zip.getInputStream(zip.getEntry(name) ?: throw BundleUnreadable("$name isn't in this bundle."))
        override fun close() = zip.close()
    }

    /** An installed app's own APKs, or any set of them lying loose. */
    class Loose(files: List<File>) : Source {
        private val byName = files.associateBy { it.name }
        override suspend fun entries() = byName.map { (n, f) -> Entry(n, f.length()) }
        override suspend fun open(name: String): InputStream = (byName[name] ?: throw BundleUnreadable("$name isn't there.")).inputStream()
    }

    /** This phone, with every language it is set to and not only the first. */
    fun phone(context: Context): BundlePhone {
        val locales = context.resources.configuration.locales
        return BundlePhone(
            Build.VERSION.SDK_INT,
            SplitInstall.deviceAbis(),
            SplitInstall.deviceDensity(context.resources.displayMetrics.densityDpi),
            (0 until locales.size()).map { locales[it].language }.distinct(),
        )
    }

    /**
     * What [source] holds, for [phone]. [name] is the bundle's file name.
     * @throws BundleUnreadable when it holds no app, with the reason in words.
     */
    suspend fun read(source: Source, name: String, phone: BundlePhone): AppBundle {
        val entries = source.entries()
        var apks = entries.filter { it.name.endsWith(".apk", true) }
        if (apks.isEmpty()) throw BundleUnreadable("There are no APKs inside this bundle.")

        // bundletool's own .apks holds a build per range of Android versions, which must not be mixed.
        val index = entries.firstOrNull { it.name == BundleIndex.NAME }
        val chosen = index?.let { attempt { source.open(it.name).use { s -> BundleIndex.choose(s.readBytes(), phone) } } }
        apks = when {
            !chosen.isNullOrEmpty() -> apks.filter { it.name in chosen }.ifEmpty { apks }
            apks.any { it.name.startsWith("splits/") } -> apks.filter { it.name.startsWith("splits/") }
            else -> apks
        }

        val found = apks.map { e ->
            currentCoroutineContext().ensureActive()
            SplitPackage.Found(e.name, e.size, attempt { source.open(e.name).use(::manifest) })
        }
        val pieces = SplitPackage.pieces(found, phone)
        if (pieces.isEmpty()) throw BundleUnreadable("There is no main APK inside this bundle.")
        val base = found.first { it.entry == pieces.first().entry }.manifest
        val pkg = base?.packageName ?: throw BundleUnreadable("The main APK in this bundle couldn't be read.")
        return AppBundle(
            type = name.substringAfterLast('.', "").lowercase(),
            packageName = pkg,
            versionCode = base.versionCode,
            pieces = pieces,
            gameData = entries.filter { it.name.endsWith(".obb", true) }
                .map { AppBundle.GameData(it.name, it.size, SplitPackage.obbTarget(it.name, pkg)) },
            icon = entries.firstOrNull { it.name.equals(ICON, true) }?.name,
            oneBuild = !chosen.isNullOrEmpty(),
        )
    }

    /**
     * The icon of the bundle at [os], for a list: the picture it carries, else its main APK's. Android
     * reads an icon from a file and nothing else, so without a picture the main APK is copied out for
     * as long as that takes. Not a very large one: a picture in a list isn't worth a gigabyte of
     * writing. A broken bundle throws, and its row keeps the plain icon.
     *
     * Blocking, like every decode of [Thumbnails], which calls it on its own lanes.
     */
    fun icon(context: Context, os: String, px: Int): Bitmap? = Zipped(os).use { zip ->
        runBlocking {
            zip.entries().firstOrNull { it.name.equals(ICON, true) }
                ?.let { e -> attempt { zip.open(e.name).use { Thumbnails.bundlePicture(it, px) } } }
                ?.let { return@runBlocking it }
            val base = read(zip, os, phone(context)).base
            if (base.size > BASE_MOST) return@runBlocking null
            val copy = File.createTempFile("bundle", ".apk", context.cacheDir)
            try {
                zip.open(base.entry).use { i -> copy.outputStream().use { i.copyTo(it, 256 * 1024) } }
                Thumbnails.apkIcon(context, copy.absolutePath, px)
            } finally {
                copy.delete()
            }
        }
    }

    /** The manifest of the APK in [apk], read no further than it. Null when it has none that reads. */
    private fun manifest(apk: InputStream): SplitPackage.Manifest? {
        val zip = ZipInputStream(apk.buffered())
        while (true) {
            val e = zip.nextEntry ?: return null
            if (e.name != "AndroidManifest.xml") continue
            val block = AndroidManifestBlock.load(zip)
            val root = block.manifestElement ?: return null
            return SplitPackage.Manifest(
                packageName = block.packageName,
                versionCode = block.versionCode?.toLong() ?: 0L,
                split = block.split?.takeIf { it.isNotEmpty() },
                feature = root.searchAttributeByResourceId(AndroidManifest.ID_isFeatureSplit)?.valueAsBoolean == true,
                configForSplit = root.searchAttributeByName("configForSplit")?.valueAsString,
            )
        }
    }

    /** One bad piece doesn't stop the rest; a cancel does. */
    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Whether [head], the first bytes of an `.apkm`, is APKMirror's old encrypted format rather than a
     * zip: a byte, the key method (1 or 2), then two 8-byte limits and the block size, little end first.
     * They have been plain zips since 2021.
     */
    fun isOldEncrypted(head: ByteArray): Boolean {
        if (head.size < HEAD || (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte())) return false
        if (head[1].toInt() !in 1..2) return false
        fun long(at: Int) = (7 downTo 0).fold(0L) { v, i -> (v shl 8) or (head[at + i].toLong() and 0xff) }
        return long(2) in 1..1_000 && long(10) in 8_192..0x4000_0000 && long(18) in 1..0x1000_0000
    }

    const val HEAD = 26
    const val OLD_APKM = "This is an old, encrypted .apkm that only APKMirror's own app opens. Newer downloads from APKMirror aren't encrypted, so download it again."
    private const val ICON = "icon.png"
    private const val BASE_MOST = 400L * 1024 * 1024
    private const val MAX_ENTRIES = 20_000
}
