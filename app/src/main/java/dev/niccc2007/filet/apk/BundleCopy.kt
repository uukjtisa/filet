package dev.niccc2007.filet.apk

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * A bundle's workspace: a folder for each APK in it, and each of those an ordinary [WorkingCopy].
 *
 * ```
 * base/              the main app
 * split_maps/        a feature module
 * pieces/arm64_v8a/  a processor, screen or language piece
 * .filet/            the APKs as they were, and what each folder is
 * ```
 *
 * Nothing about editing an APK is here: a folder is taken apart, compared, reset and built by the
 * same code a lone APK's workspace is. This only takes the bundle apart, and puts the pieces back
 * together as Android will accept them: every one signed by one key, and all of them saying the same
 * package and version as the main one, whatever was edited in it.
 *
 * Holds `java.io.File` for the reason [WorkingCopy] does (rule R3).
 */
class BundleCopy(val dir: File) {

    /** One APK of the bundle: [place] is its folder here, [entry] its name in the bundle. */
    data class Module(val place: String, val entry: String, val split: String?, val kind: AppBundle.Kind)

    data class State(
        val source: String,
        val size: Long,
        val mtime: Long,
        val decompiledAt: Long,
        val modules: List<Module>,
        val builtAt: Long = 0,
        val builtTo: String = "",
    ) {
        fun staleFor(bundle: File): Boolean = bundle.length() != size || bundle.lastModified() != mtime
    }

    private val meta get() = File(dir, WorkingCopy.META)

    fun state(): State? = runCatching {
        val p = Properties().apply { File(meta, RECORD).inputStream().use { load(it) } }
        fun n(k: String) = p.getProperty(k)?.toLongOrNull() ?: 0L
        val modules = (0 until n("modules").toInt()).map { i ->
            Module(
                p.getProperty("place.$i"), p.getProperty("entry.$i"), p.getProperty("split.$i")?.ifEmpty { null },
                AppBundle.Kind.entries.first { it.name == p.getProperty("kind.$i") },
            )
        }
        if (modules.isEmpty()) return null
        State(p.getProperty("source") ?: return null, n("size"), n("mtime"), n("decompiledAt"), modules, n("builtAt"), p.getProperty("builtTo").orEmpty())
    }.getOrNull()

    private fun write(s: State, into: File = meta) {
        into.mkdirs()
        val p = Properties()
        p["source"] = s.source
        p["size"] = s.size.toString()
        p["mtime"] = s.mtime.toString()
        p["decompiledAt"] = s.decompiledAt.toString()
        p["builtAt"] = s.builtAt.toString()
        p["builtTo"] = s.builtTo
        p["modules"] = s.modules.size.toString()
        s.modules.forEachIndexed { i, m ->
            p["place.$i"] = m.place
            p["entry.$i"] = m.entry
            p["split.$i"] = m.split.orEmpty()
            p["kind.$i"] = m.kind.name
        }
        File(into, RECORD).outputStream().use { p.store(it, null) }
    }

    /** The workspace of the APK whose folder is [m]'s. */
    fun copyOf(m: Module) = WorkingCopy(File(dir, m.place))

    /** The APK [m] was made from, kept because a build starts from it. */
    fun apkOf(m: Module, root: File = dir) = File(root, "${WorkingCopy.META}/$APKS/${m.place.replace('/', '.')}.apk")

    fun delete(): Boolean = dir.deleteRecursively()

    fun built(to: File, now: Long = System.currentTimeMillis()) {
        write((state() ?: return).copy(builtAt = now, builtTo = to.path))
    }

    /**
     * [bundle]'s [pieces] each taken apart into a folder. Built beside the workspace and swapped in
     * once whole, so one that is cancelled or fails leaves the workspace there was.
     */
    suspend fun decompile(
        bundle: File,
        pieces: List<AppBundle.Piece>,
        now: () -> Long = System::currentTimeMillis,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): State = withContext(Dispatchers.IO) {
        val part = File(dir.parentFile, dir.name + ".part")
        part.deleteRecursively()
        try {
            val places = places(pieces)
            val modules = pieces.map { Module(places.getValue(it), it.entry, it.split, it.kind) }
            val bar = ApkProgress(pieces.map { it.size.toDouble() })
            ZipFile(bundle).use { zip ->
                for ((i, m) in modules.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    onProgress(m.place, bar.at(i, 0.0))
                    val apk = apkOf(m, part).apply { parentFile?.mkdirs() }
                    val e = zip.getEntry(m.entry) ?: throw BundleUnreadable("${m.entry} isn't in this bundle.")
                    zip.getInputStream(e).use { from -> apk.outputStream().use { from.copyTo(it) } }
                    val into = File(part, m.place).apply { parentFile?.mkdirs() }
                    WorkingCopy(into).decompile(apk, now) { words, f -> onProgress("${m.place} · $words", bar.at(i, (f ?: 0f).toDouble())) }
                }
            }
            val s = State(bundle.path, bundle.length(), bundle.lastModified(), now(), modules)
            write(s, File(part, WorkingCopy.META))
            dir.deleteRecursively()
            Files.move(part.toPath(), dir.toPath())
            s
        } catch (e: Throwable) {
            part.deleteRecursively()
            throw e
        }
    }

    /** Files changed, added or deleted, by module folder; one with none isn't in it. */
    fun changes(): Map<Module, Int> = state()?.modules.orEmpty().associateWith { copyOf(it).changes().count }.filterValues { it > 0 }

    /** Every module back as it is in [bundle]; the number of files put back. */
    suspend fun reset(bundle: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): Int {
        val s = current(bundle)
        val changed = withContext(Dispatchers.IO) { changes() }.keys.toList()
        val bar = ApkProgress(changed.map { 1.0 })
        return changed.withIndex().sumOf { (i, m) ->
            check(m in s.modules)
            copyOf(m).reset(apkOf(m)) { words, f -> onProgress("${m.place} · $words", bar.at(i, (f ?: 0f).toDouble())) }
        }
    }

    private fun current(bundle: File): State {
        val s = state() ?: throw IllegalStateException("There is no workspace to build from.")
        check(!s.staleFor(bundle)) { "This bundle has changed since its workspace was made. Delete the workspace and start again." }
        return s
    }

    /** What a build made: the APKs as they went in, for [adopt]. */
    class Built(val modules: Int, internal val apks: Map<Module, File>, private val work: File) : AutoCloseable {
        override fun close() { work.deleteRecursively() }
    }

    /**
     * [bundle] with every module's changes in it, at [out], each APK signed by [sign] (input, output,
     * minimum version). All of them are signed even when one was changed: Android installs a bundle
     * only when one key signed every piece. Close what comes back when done with it.
     */
    suspend fun build(
        bundle: File,
        out: File,
        sign: (File, File, Int) -> Unit,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): Built = withContext(Dispatchers.IO) {
        val s = current(bundle)
        val work = File(meta, "build")
        work.deleteRecursively()
        work.mkdirs()
        try {
            val changed = changes().keys
            val base = s.modules.first { it.kind == AppBundle.Kind.BASE }
            // The main app first: what it says of itself is what the others have to say.
            val order = listOf(base) + (s.modules - base)
            val bar = ApkProgress(order.map { apkOf(it).length().toDouble() * if (it in changed) 4 else 1 } + (bundle.length().toDouble() / 2))
            var says: Says? = null
            val apks = LinkedHashMap<Module, File>()
            for ((i, m) in order.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress(m.place, bar.at(i, 0.0))
                var apk = apkOf(m)
                if (m in changed) {
                    val made = File(work, "made.apk")
                    copyOf(m).build(apk, made) { words, f -> onProgress("${m.place} · $words", bar.at(i, (f ?: 0f) * 0.8)) }
                    apk = made
                }
                val manifest = WorkingCopy.manifestOf(apk)
                val mine = Says.of(manifest)
                val main = says ?: mine.also { says = it }
                if (mine.app != main.app) {
                    val agreed = File(work, "agreed.apk")
                    WorkingCopy.withManifest(apk, main.into(manifest), agreed)
                    apk = agreed
                }
                val signed = File(work, "${order.indexOf(m)}.apk")
                sign(apk, signed, mine.minSdk ?: main.minSdk ?: ApkSign.MIN_SDK)
                apks[m] = signed
            }
            onProgress("packing", bar.at(order.size, 0.0))
            pack(bundle, out, s.modules.associate { it.entry to apks.getValue(it) })
            Built(changed.size, apks, work)
        } catch (e: Throwable) {
            work.deleteRecursively()
            out.delete()
            throw e
        }
    }

    /** The build took the bundle's place: the workspace is of [bundle] now, with nothing changed in it. */
    fun adopt(built: Built, bundle: File) {
        val s = state() ?: return
        for ((m, apk) in built.apks) {
            val kept = apkOf(m)
            Files.copy(apk.toPath(), kept.toPath(), StandardCopyOption.REPLACE_EXISTING)
            copyOf(m).run { settle(); follow(kept) }
        }
        write(s.copy(source = bundle.path, size = bundle.length(), mtime = bundle.lastModified()))
    }

    /**
     * What an APK's manifest says that every piece of an app must agree on. Android refuses to
     * install them together otherwise, so a version or package edited in the main manifest is
     * written into the rest.
     */
    private class Says(val app: Pair<String?, Int?>, val minSdk: Int?) {
        fun into(manifest: ByteArray): ByteArray {
            val m = AndroidManifestBlock.load(manifest.inputStream())
            app.first?.let { m.packageName = it }
            app.second?.let { m.setVersionCode(it) }
            m.refresh()
            return ByteArrayOutputStream().also { m.writeBytes(it) }.toByteArray()
        }

        companion object {
            fun of(manifest: ByteArray): Says = AndroidManifestBlock.load(manifest.inputStream()).let { Says(it.packageName to it.versionCode, it.minSdkVersion) }
        }
    }

    companion object {
        private const val RECORD = "bundle"
        private const val APKS = "apks"
        const val PIECES = "pieces"

        /**
         * The folder for each of [pieces]: `base`, `split_` and a module's name, and `pieces/` for
         * what is only for one processor, screen or language. Never two the same, whatever the case,
         * and never a name that leads anywhere but into the workspace. Pure.
         */
        fun places(pieces: List<AppBundle.Piece>): Map<AppBundle.Piece, String> {
            val taken = HashSet<String>()
            return pieces.associateWith { p ->
                val name = when (p.kind) {
                    AppBundle.Kind.BASE -> "base"
                    AppBundle.Kind.MODULE -> "split_" + clean(p.split ?: p.fileName.substringBeforeLast('.'))
                    else -> PIECES + "/" + clean(listOfNotNull(p.module, p.value ?: p.split ?: p.fileName.substringBeforeLast('.')).joinToString("_"))
                }
                generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name}_$it" }.first { taken.add(it.lowercase()) }
            }
        }

        private fun clean(s: String): String = s.map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("").ifEmpty { "piece" }

        /**
         * [bundle] at [out] with [apks] in place of its own by name. Everything else stays as it is
         * (its icon, its game data, a store's own description), apart from what would now be untrue:
         * bundletool's table of its builds, with the builds this workspace isn't of, and a signature
         * over the whole file.
         */
        internal fun pack(bundle: File, out: File, apks: Map<String, File>) {
            out.parentFile?.mkdirs()
            ZipFile(bundle).use { zip ->
                val table = zip.getEntry(BundleIndex.NAME) != null
                ZipOutputStream(out.outputStream().buffered()).use { zos ->
                    val done = HashSet<String>()
                    for (e in zip.entries()) {
                        if (e.isDirectory || !done.add(e.name) || WorkingCopy.isSignature(e.name)) continue
                        val apk = apks[e.name]
                        if (table && (e.name == BundleIndex.NAME || (apk == null && e.name.endsWith(".apk", true)))) continue
                        val entry = ZipEntry(e.name)
                        // An APK is compressed already; stored, Android's installer can read it in place.
                        if (apk != null || e.method == ZipEntry.STORED) {
                            entry.method = ZipEntry.STORED
                            entry.size = apk?.length() ?: e.size
                            entry.compressedSize = entry.size
                            entry.crc = if (apk != null) crcOf(apk) else e.crc
                        }
                        zos.putNextEntry(entry)
                        (apk?.inputStream() ?: zip.getInputStream(e)).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                    check(apks.keys.all { it in done }) { "This bundle has changed since its workspace was made." }
                }
            }
        }

        private fun crcOf(f: File): Long {
            val sum = CRC32()
            val buf = ByteArray(64 * 1024)
            f.inputStream().use { i -> while (true) { val n = i.read(buf); if (n < 0) break; sum.update(buf, 0, n) } }
            return sum.value
        }
    }
}
