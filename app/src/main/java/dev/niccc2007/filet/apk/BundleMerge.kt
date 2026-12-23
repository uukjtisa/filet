package dev.niccc2007.filet.apk

import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlElement
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * An app's APKs (its base and the splits beside it) joined into one unsigned APK.
 *
 * ARSCLib joins what has to be understood, the resource tables and the manifest. Everything else is
 * copied entry by entry the way every APK Filet writes is, so nothing but the table is held in memory.
 * Its own `ApkBundle.mergeModules` isn't used: it finds the base by its launcher activity, so an app
 * with none gets the wrong one, and it is a single call with nothing to tell a person while it runs.
 */
object BundleMerge {

    /** The steps, in order, as [Watch.step] names them. */
    const val READ = "Read the pieces"
    const val CODE = "Join the code"
    const val RESOURCES = "Join pictures and text"
    const val MANIFEST = "Fix the manifest"
    const val WRITE = "Write the new APK"
    val STEPS = listOf(READ, CODE, RESOURCES, MANIFEST, WRITE)

    interface Watch {
        /** On to [name]; throws when the merge was stopped. */
        fun step(name: String)

        /** How much of the new APK is written, in the bytes its files hold; throws when stopped. */
        fun wrote(done: Long, total: Long)
    }

    /** [clashes] is each file two pieces both hold with different contents, where the first one was kept. */
    data class Merged(val pieces: Int, val dexes: Int, val minSdk: Int, val clashes: List<String>)

    private class Source(val zip: ZipFile, val entry: ZipEntry)

    /**
     * What must go for Android to take the result as a whole app: with any of these left it waits
     * for splits that will never come and refuses the install. By id and by name, since ARSCLib's
     * cleaner misses requiredSplitTypes and splitTypes when they carry an id.
     */
    private const val NAME = 0x01010003
    private val SPLIT_META = listOf("com.android.vending.", "com.android.stamp.", "com.android.dynamic.apk.")
    private val SPLIT_CODE = listOf("com.google.android.play.core.missingsplits.", "com.google.android.play.core.assetpacks.")

    /** isSplitRequired, requiredSplitTypes, splitTypes, isFeatureSplit; and extractNativeLibs, so libraries install packed or not. */
    private val SPLIT_IDS = intArrayOf(0x01010591, 0x0101064e, 0x0101064f, 0x0101055b, 0x010104ea)
    private val SPLIT_NAMES = listOf("isSplitRequired", "requiredSplitTypes", "splitTypes")

    fun merge(apks: List<File>, out: File, watch: Watch): Merged {
        require(apks.isNotEmpty()) { "There is nothing to merge." }
        watch.step(READ)
        val zips = ArrayList<ZipFile>()
        val modules = ArrayList<ApkModule>()
        try {
            val ready = Arsc.alone { join(apks, zips, modules, watch) }
            watch.step(WRITE)
            val total = ready.files.values.sumOf { it.entry.size.coerceAtLeast(0) } + (ready.table?.size ?: 0)
            write(out, ready.manifest, ready.table, ready.files, total, watch)
            return Merged(apks.size, ready.dexes, ready.minSdk, ready.clashes)
        } finally {
            zips.forEach { runCatching { it.close() } }
            modules.forEach { runCatching { it.close() } }
        }
    }

    private class Ready(val manifest: ByteArray, val table: ByteArray?, val files: Map<String, Source>, val dexes: Int, val minSdk: Int, val clashes: List<String>)

    // glue. it's all just glue
    private fun join(apks: List<File>, zips: MutableList<ZipFile>, modules: MutableList<ApkModule>, watch: Watch): Ready {
        for (f in apks) {
            val m = ApkModule.loadApkFile(f, f.name)
            modules += m
            m.setLoadDefaultFramework(false)
            checkNotNull(m.androidManifest) { "${f.name} has no manifest." }
        }
        val bases = modules.indices.filter { modules[it].split.isNullOrEmpty() }
        check(bases.isNotEmpty()) { "The main APK is missing, so the pieces have nothing to join." }
        check(bases.size == 1) { "There are ${bases.size} main APKs here. Only pieces of one app can be merged." }
        // The base first, then the rest in one fixed order, so the same bundle always merges the same.
        val order = bases + modules.indices.filter { it !in bases }.sortedBy { modules[it].split }
        val base = modules[order[0]]
        val manifest = base.androidManifest
        for (i in order.drop(1)) {
            val m = modules[i].androidManifest
            check(m.packageName == manifest.packageName) { "${apks[i].name} belongs to another app." }
            check(m.versionCode == manifest.versionCode) { "${apks[i].name} is from another version of the app." }
        }
        for (i in order) zips += ZipFile(apks[i])

        watch.step(CODE)
        val files = LinkedHashMap<String, Source>()
        val clashes = ArrayList<String>()
        var dexes = 0
        for (zip in zips) {
            val held = HashSet<String>()
            // first one wins. i don't care who
            for (e in zip.entries().asSequence().filter { !it.isDirectory && held.add(it.name) }.sortedBy { dexNumber(it.name) }) {
                when {
                    e.name == TABLE || e.name == WorkingCopy.MANIFEST || WorkingCopy.isSignature(e.name) -> Unit
                    dexNumber(e.name) > 0 -> {
                        dexes++
                        files[if (dexes == 1) "classes.dex" else "classes$dexes.dex"] = Source(zip, e)
                    }
                    else -> {
                        val had = files.putIfAbsent(e.name, Source(zip, e))
                        if (had != null && had.entry.crc != e.crc) clashes += e.name
                    }
                }
            }
        }

        watch.step(RESOURCES)
        for (i in order.drop(1)) {
            val m = modules[i]
            if (!m.hasTableBlock()) continue
            if (base.hasTableBlock()) base.tableBlock.merge(m.tableBlock) else base.setTableBlock(m.tableBlock)
        }

        watch.step(MANIFEST)
        forgetPieces(manifest.manifestElement)
        val minSdk = manifest.minSdkVersion ?: ApkSign.MIN_SDK
        val table = if (base.hasTableBlock()) base.tableBlock.let { it.refresh(); it.bytes } else null
        manifest.refresh()
        val manifestBytes = manifest.bytes

        return Ready(manifestBytes, table, files, dexes, minSdk, clashes)
    }

    /**
     * Takes out of [root] everything that says the app comes in pieces, or Android and the app's own
     * checks wait for pieces that never come.
     *
     * Not the library's cleaner: it also deletes the resources these elements point at, and on one
     * browser's bundle of 19 APKs it met an empty entry doing that and ended the merge. What made the
     * entry empty isn't known: a reference to nothing, or to several languages, doesn't. The list of
     * language splits they point at is small and nothing reads it once they are gone, so it stays.
     */
    private fun forgetPieces(root: ResXmlElement) {
        val all = root.recursiveElements().asSequence().toList()
        for (e in all) {
            val name = e.searchAttributeByResourceId(NAME)?.valueAsString.orEmpty()
            val told = e.name == "meta-data" && SPLIT_META.any(name::startsWith)
            val waits = (e.name == "activity" || e.name == "service") && SPLIT_CODE.any(name::startsWith)
            // store apps love to complain. shut it up
            if (told || waits) e.removeSelf()
        }
        for (e in listOf(root) + all) {
            SPLIT_IDS.forEach { e.removeAttributesWithId(it) }
            SPLIT_NAMES.forEach { e.removeAttributesWithName(it) }
        }
    }

    private fun write(out: File, manifest: ByteArray, table: ByteArray?, files: Map<String, Source>, total: Long, watch: Watch) {
        out.parentFile?.mkdirs()
        var done = 0L
        val buffer = ByteArray(256 * 1024)
        ZipOutputStream(out.outputStream().buffered()).use { zos ->
            zos.putNextEntry(ZipEntry(WorkingCopy.MANIFEST))
            zos.write(manifest)
            zos.closeEntry()
            if (table != null) {
                // Stored: Android 11 and later refuse an app whose table is compressed.
                val crc = CRC32().apply { update(table) }.value
                zos.putNextEntry(stored(TABLE, table.size.toLong(), crc))
                zos.write(table)
                zos.closeEntry()
                done += table.size
            }
            for ((name, s) in files) {
                val e = s.entry
                zos.putNextEntry(if (e.method == ZipEntry.STORED) stored(name, e.size, e.crc) else ZipEntry(name))
                s.zip.getInputStream(e).use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        zos.write(buffer, 0, n)
                        done += n
                        watch.wrote(done, total)
                    }
                }
                zos.closeEntry()
            }
        }
    }

    private fun stored(name: String, size: Long, crc: Long) = ZipEntry(name).apply {
        method = ZipEntry.STORED
        this.size = size
        compressedSize = size
        this.crc = crc
    }

    /** 1 for classes.dex, 2 for classes2.dex; 0 for anything else. */
    internal fun dexNumber(name: String): Int {
        if (!name.startsWith("classes") || !name.endsWith(".dex")) return 0
        val n = name.removePrefix("classes").removeSuffix(".dex")
        return if (n.isEmpty()) 1 else n.toIntOrNull()?.takeIf { it > 1 } ?: 0
    }

    private const val TABLE = "resources.arsc"
}
