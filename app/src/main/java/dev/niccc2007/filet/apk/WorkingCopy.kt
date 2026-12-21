package dev.niccc2007.filet.apk

import com.android.tools.smali.baksmali.Adaptors.ClassDefinition
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.baksmali.formatter.BaksmaliFormatter
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.VersionMap
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.android.tools.smali.util.ClassFileNameHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * One APK's working copy: the folder its parts are edited in, and the APK built back from it.
 *
 * ```
 * original/                   every entry that is not code, as it is in the APK
 * smali, smali_classes2 ...   one folder per dex, once it is decompiled
 * .filet/                     what this copy was made from, so an edit can be told from the original
 * ```
 *
 * It is made by a decompile, or by editing the manifest alone, in which case it holds only that.
 * A build starts from the APK and swaps in what changed, so anything left alone, a dex included,
 * stays byte for byte what it was.
 *
 * Bug identified here: a decompile wrote each class to a file of its own name. Shrunk apps have
 * classes `a` and `A` side by side, and shared storage does not tell the two apart, so one was
 * written over the other and the rebuilt app was missing classes. Resources had the same clash, and
 * an edit was told by "a file is there", so a clash was also packed under the wrong name.
 *
 * Holds `java.io.File` throughout because smali and baksmali take nothing else (rule R3).
 */
class WorkingCopy(val dir: File) {

    /** What the copy holds. Times are when Filet last did it, 0 for never. */
    data class State(
        val source: String,
        val size: Long,
        val mtime: Long,
        val decompiledAt: Long,
        val smaliFiles: Int,
        val bytes: Long,
        val manifestAt: Long,
    ) {
        val decompiled: Boolean get() = decompiledAt > 0
        val manifestEdited: Boolean get() = manifestAt > 0

        /** The APK was replaced since, so its parts and this copy's no longer belong together. */
        fun staleFor(apk: File): Boolean = apk.length() != size || apk.lastModified() != mtime
    }

    private val meta get() = File(dir, META)
    private val original get() = File(dir, ORIGINAL)
    private val manifest get() = File(original, MANIFEST)

    fun state(): State? = runCatching {
        val p = Properties().apply { File(meta, "state").inputStream().use { load(it) } }
        fun n(k: String) = p.getProperty(k)?.toLongOrNull() ?: 0L
        val source = p.getProperty("source") ?: return null
        State(source, n("size"), n("mtime"), n("decompiledAt"), n("smaliFiles").toInt(), n("bytes"), n("manifestAt"))
    }.getOrNull()

    private fun write(s: State, into: File = meta) {
        into.mkdirs()
        val p = Properties()
        p.setProperty("source", s.source)
        p.setProperty("size", s.size.toString())
        p.setProperty("mtime", s.mtime.toString())
        p.setProperty("decompiledAt", s.decompiledAt.toString())
        p.setProperty("smaliFiles", s.smaliFiles.toString())
        p.setProperty("bytes", s.bytes.toString())
        p.setProperty("manifestAt", s.manifestAt.toString())
        File(into, "state").outputStream().use { p.store(it, null) }
    }

    fun delete(): Boolean = dir.deleteRecursively()

    /**
     * The copy kept for [apk] after a rebuild took the original's place. The copy is keyed by the
     * path, so it is still this APK's; only the record of the file it came from moves on, or the
     * next look reads the new file as a different APK and calls the copy stale. Nothing in the
     * copy changes: what differs from the first APK is taken from here at the next build, which
     * the new file already holds.
     */
    fun follow(apk: File) {
        val s = state() ?: return
        write(s.copy(source = apk.path, size = apk.length(), mtime = apk.lastModified()))
    }

    // ── the manifest ────────────────────────────────────────────────────────────────────────

    /** The manifest as it stands: this copy's when it was edited here, otherwise the APK's. */
    fun readManifest(apk: File): ByteArray {
        val s = state()
        if (s != null && !s.staleFor(apk) && (s.manifestEdited || s.decompiled) && manifest.isFile) return manifest.readBytes()
        return manifestOf(apk)
    }

    /** The manifest inside [apk], whatever this copy holds. */
    fun manifestOf(apk: File): ByteArray = ZipFile(apk).use { zip ->
        val e = zip.getEntry(MANIFEST) ?: throw IllegalStateException("No AndroidManifest.xml in this APK.")
        zip.getInputStream(e).use { it.readBytes() }
    }

    /** Keeps [bytes] as the edited manifest. Makes a copy holding only that when there is none. */
    fun writeManifest(apk: File, bytes: ByteArray, now: Long = System.currentTimeMillis()) {
        val was = state()
        val kept = was?.takeIf { !it.staleFor(apk) }
        if (kept == null) {
            check(was?.decompiled != true) { STALE }
            dir.deleteRecursively()
        }
        original.mkdirs()
        val part = File(original, ".$MANIFEST.part")
        part.writeBytes(bytes)
        Files.move(part.toPath(), manifest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        write((kept ?: State(apk.path, apk.length(), apk.lastModified(), 0, 0, 0, 0)).copy(manifestAt = now))
    }

    /** Puts the APK's own manifest back. A copy that held nothing else goes. */
    fun undoManifest(apk: File) {
        val s = state() ?: return
        if (!s.decompiled) {
            delete()
            return
        }
        check(!s.staleFor(apk)) { STALE }
        ZipFile(apk).use { zip ->
            zip.getInputStream(zip.getEntry(MANIFEST)).use { i -> manifest.outputStream().use { i.copyTo(it) } }
        }
        write(s.copy(manifestAt = 0))
    }

    // ── decompile ───────────────────────────────────────────────────────────────────────────

    /**
     * Every dex as smali and everything else as it is. An edited manifest is carried over; edits to
     * the code are not, which is what decompiling again means. Built beside the copy and swapped in
     * once whole, so one that is cancelled or fails leaves the copy there was.
     */
    /** @param carry the copy whose manifest edits are kept: this one, or the one it replaces elsewhere. */
    suspend fun decompile(
        apk: File,
        now: () -> Long = System::currentTimeMillis,
        carry: WorkingCopy = this,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): State = withContext(Dispatchers.IO) {
        val was = carry.state()?.takeIf { it.manifestEdited && !it.staleFor(apk) && carry.manifest.isFile }
        val edited = was?.let { carry.manifest.readBytes() }
        val part = File(dir.parentFile, dir.name + ".part")
        part.deleteRecursively()
        try {
            val (files, bytes) = unpack(apk, part, onProgress)
            if (edited != null) File(part, "$ORIGINAL/$MANIFEST").writeBytes(edited)
            val s = State(apk.path, apk.length(), apk.lastModified(), now(), files, bytes, was?.manifestAt ?: 0)
            write(s, File(part, META))
            dir.deleteRecursively()
            Files.move(part.toPath(), dir.toPath())
            s
        } catch (e: Throwable) {
            part.deleteRecursively()
            throw e
        }
    }

    /** The number of smali files written and their bytes. */
    private suspend fun unpack(apk: File, into: File, onProgress: (String, Float?) -> Unit): Pair<Int, Long> {
        val root = File(into, ORIGINAL).apply { mkdirs() }
        val metaDir = File(into, META).apply { mkdirs() }
        var files = 0
        var bytes = 0L
        ZipFile(apk).use { zip ->
            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val dexes = entries.filter { isDex(it.name) }.distinctBy { it.name }
            val copyBytes = entries.filter { !isDex(it.name) }.sumOf { it.size.coerceAtLeast(0) }
            val bar = ApkProgress.decompile(dexes.map { it.size })
            val report = ApkReporter(onProgress)

            // What was unpacked, with its checksum: a file that no longer matches was edited, one
            // that is gone was deleted. An entry that can't be a file here (a name that differs
            // from another's only in case, or leads out of the folder) isn't listed, and a build
            // takes it from the APK as it is.
            val taken = HashSet<String>()
            var copied = 0L
            File(metaDir, "original").bufferedWriter().use { index ->
                for (e in entries) {
                    currentCoroutineContext().ensureActive()
                    if (isDex(e.name)) continue
                    val out = File(root, e.name)
                    if ('\n' !in e.name && inside(root, out) && taken.add(e.name.lowercase())) {
                        out.parentFile?.mkdirs()
                        val sink = runCatching { out.outputStream() }.getOrNull()
                        if (sink != null) {
                            sink.use { o -> zip.getInputStream(e).use { it.copyTo(o) } }
                            index.write("${e.crc} ${e.name}\n")
                        }
                    }
                    copied += e.size.coerceAtLeast(0)
                    report.report("resources", bar.at(0, if (copyBytes > 0) copied.toDouble() / copyBytes else 1.0))
                }
            }

            File(metaDir, "smali").bufferedWriter().use { index ->
                for ((i, e) in dexes.withIndex()) {
                    val step = "${e.name} · ${i + 1} of ${dexes.size}"
                    report.report(step, bar.at(i + 1, 0.0))
                    // One dex in memory at a time: loading them all is what makes a large app fail.
                    val raw = zip.getInputStream(e).use { it.readBytes() }
                    val out = File(into, smaliDirFor(e.name)).apply { mkdirs() }
                    files += disassemble(raw, out) { report.report(step, bar.at(i + 1, it)) }
                    val look = lookOf(out)
                    bytes += look.bytes
                    index.write("${out.name} ${dexVersion(raw)} ${look.mark}\n")
                }
            }
        }
        return files to bytes
    }

    private suspend fun disassemble(raw: ByteArray, out: File, onShare: (Double) -> Unit): Int {
        val classes = DexBackedDexFile(Opcodes.forApi(READ_API), raw).classes.toList()
        // Names clear of each other whatever the case, and of names Windows won't take, as
        // baksmali itself writes them. The assembler reads the class from inside the file.
        val names = ClassFileNameHandler(out, ".smali", false, true)
        val options = BaksmaliOptions().apply {
            apiLevel = READ_API
            parameterRegisters = true
            localsDirective = true
            sequentialLabels = true
            debugInfo = true
        }
        val next = AtomicInteger()
        val done = AtomicInteger()
        coroutineScope {
            repeat(DISASSEMBLERS) {
                launch {
                    while (true) {
                        ensureActive()
                        val c = classes.getOrNull(next.getAndIncrement()) ?: break
                        val target = synchronized(names) { names.getUniqueFilenameForClass(c.type) }
                        target.parentFile?.mkdirs()
                        target.bufferedWriter().use { w ->
                            BaksmaliFormatter().getWriter(w).use { ClassDefinition(options, c).writeTo(it) }
                        }
                        val n = done.incrementAndGet()
                        if (n % 64 == 0) synchronized(done) { onShare(n.toDouble() / classes.size) }
                    }
                }
            }
        }
        return classes.size
    }

    // ── build ───────────────────────────────────────────────────────────────────────────────

    /** What a build did: how many dexes were assembled again and how many other entries changed. */
    data class Built(val dexes: Int, val changed: Int)

    /**
     * [apk] with this copy's changes in it, unsigned, at [out]. A dex is assembled again only when
     * its folder changed; a file added to `original/` goes in, and one deleted from it stays out.
     */
    suspend fun build(apk: File, out: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): Built =
        withContext(Dispatchers.IO) {
            val s = state() ?: throw IllegalStateException("There is no working copy to build from.")
            check(!s.staleFor(apk)) { STALE }
            val was = smaliIndex()
            val dirs = dir.listFiles { f -> f.isDirectory && SMALI_DIR.matches(f.name) }.orEmpty().sortedBy { it.name }
            val changed = dirs.filter { d -> was[d.name]?.mark != lookOf(d).mark }
            val bar = ApkProgress.rebuild(changed.map { d -> d.walk().count { it.name.endsWith(".smali") } })
            val report = ApkReporter(onProgress)
            val work = File(dir, "$META/build").apply { deleteRecursively(); mkdirs() }
            try {
                val dex = LinkedHashMap<String, File>()
                for ((i, d) in changed.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    report.report("${d.name} · ${i + 1} of ${changed.size}", bar.at(i, 0.0))
                    val target = File(work, dexNameFor(d.name))
                    // The format the dex had. Bug identified here: every dex was written in the
                    // format of API 26 or the app's own minimum, whichever was higher, which an app
                    // made for older phones could not load there.
                    val version = was[d.name]?.version ?: was.values.maxOfOrNull { it.version } ?: OLDEST_DEX
                    assemble(d, target, apiFor(version))
                    dex[target.name] = target
                }
                // A folder that was deleted takes its dex with it.
                val gone = was.keys.filter { n -> dirs.none { it.name == n } }.map(::dexNameFor).toSet()
                val edits = repack(apk, out, dex, gone) { report.report("packing", bar.at(changed.size, it)) }
                Built(changed.size, edits)
            } finally {
                work.deleteRecursively()
            }
        }

    private suspend fun repack(apk: File, out: File, dex: Map<String, File>, gone: Set<String>, onShare: (Double) -> Unit): Int {
        val index = originalIndex()
        var edits = 0
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zos ->
            ZipFile(apk).use { zip ->
                val done = HashSet<String>()
                var seen = 0
                val storedLibs = zip.entries().asSequence().any { it.name.endsWith(".so") && it.method == ZipEntry.STORED }
                for (e in zip.entries()) {
                    currentCoroutineContext().ensureActive()
                    onShare(seen++.toDouble() / zip.size().coerceAtLeast(1))
                    // The old signature can't stand once anything changes, and left in it makes an
                    // APK that fails to verify rather than one that is unsigned.
                    if (e.isDirectory || isSignature(e.name) || e.name in gone || !done.add(e.name)) continue
                    val stored = e.method == ZipEntry.STORED
                    val built = dex[e.name]
                    if (built != null) {
                        put(zos, e.name, built, stored)
                        continue
                    }
                    val crc = index[e.name]
                    val here = if (e.name == MANIFEST) manifest else File(original, e.name)
                    if (crc != null || e.name == MANIFEST) {
                        // Deleted from the copy. An APK can't be without its manifest, so a
                        // deleted one is the APK's own again.
                        if (!here.isFile && e.name != MANIFEST) {
                            edits++
                            continue
                        }
                        if (here.isFile && (here.length() != e.size || crcOf(here) != (crc ?: e.crc))) {
                            edits++
                            put(zos, e.name, here, stored)
                            continue
                        }
                    }
                    val entry = ZipEntry(e.name)
                    if (stored) {
                        entry.method = ZipEntry.STORED
                        entry.size = e.size
                        entry.compressedSize = e.size
                        entry.crc = e.crc
                    }
                    zos.putNextEntry(entry)
                    zip.getInputStream(e).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                for ((name, f) in dex) if (done.add(name)) put(zos, name, f, stored = false)
                if (index.isNotEmpty()) {
                    val known = index.keys.mapTo(HashSet()) { it.lowercase() }
                    original.walk().filter { it.isFile }.forEach { f ->
                        val name = f.relativeTo(original).path.replace(File.separatorChar, '/')
                        if (name.lowercase() in known || f.name.startsWith('.') || isSignature(name) || !done.add(name)) return@forEach
                        edits++
                        put(zos, name, f, stored = name.endsWith(".so") && storedLibs)
                    }
                }
            }
        }
        return edits
    }

    private fun put(zos: ZipOutputStream, name: String, f: File, stored: Boolean) {
        val e = ZipEntry(name)
        // A stored entry carries its size and checksum ahead of it. Bug identified here: an edited
        // one was written with the original's, so any edit to resources.arsc failed to pack.
        if (stored) {
            e.method = ZipEntry.STORED
            e.size = f.length()
            e.compressedSize = f.length()
            e.crc = crcOf(f)
        }
        zos.putNextEntry(e)
        f.inputStream().use { it.copyTo(zos) }
        zos.closeEntry()
    }

    private fun originalIndex(): Map<String, Long> = runCatching {
        File(meta, "original").readLines().mapNotNull { l ->
            val at = l.indexOf(' ')
            val crc = if (at > 0) l.substring(0, at).toLongOrNull() else null
            if (crc == null) null else l.substring(at + 1) to crc
        }.toMap()
    }.getOrDefault(emptyMap())

    /** A dex's format version, and how its folder looked when it was written. */
    private class Dexed(val version: Int, val mark: Long)

    private fun smaliIndex(): Map<String, Dexed> = runCatching {
        File(meta, "smali").readLines().mapNotNull { l ->
            val p = l.split(' ')
            if (p.size != 3) null else p[0] to Dexed(p[1].toIntOrNull() ?: OLDEST_DEX, p[2].toLongOrNull() ?: 0L)
        }.toMap()
    }.getOrDefault(emptyMap())

    private class Look(val bytes: Long, val mark: Long)

    /** A folder's files by name, size and time, as one number that changes when any of them does. */
    private fun lookOf(d: File): Look {
        var mark = 0L
        var bytes = 0L
        d.walk().filter { it.isFile }.forEach { f ->
            val size = f.length()
            bytes += size
            var h = f.relativeTo(d).path.replace(File.separatorChar, '/').hashCode().toLong() * 1_000_003 + size
            h = h * 1_000_003 + f.lastModified()
            mark += (h * h) xor (h ushr 17)
        }
        return Look(bytes, mark)
    }

    companion object {
        const val META = ".filet"
        const val ORIGINAL = "original"
        const val MANIFEST = "AndroidManifest.xml"
        const val STALE = "This APK has changed since its working copy was made. Delete the working copy and start again."

        /** Reading is forgiving: a high level only means every opcode has a name. */
        private const val READ_API = 35

        /** The format every Android reads. */
        private const val OLDEST_DEX = 35
        private const val WORKERS = 4

        /**
         * Classes written out at once by a decompile: every core, up to 8. Measured on the phone with
         * Argus's 17,869 classes, 8 took the in-memory part from 13.8 s to 11.4 s against 4. A
         * rebuild keeps [WORKERS], since each assembler holds its parse in memory.
         */
        private val DISASSEMBLERS = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        private val SMALI_DIR = Regex("smali(_.+)?")

        fun isDex(name: String): Boolean = name.endsWith(".dex") && !name.contains('/')

        fun isSignature(name: String): Boolean = name.startsWith("META-INF/") && name.count { it == '/' } == 1 &&
            (name == "META-INF/MANIFEST.MF" || listOf(".SF", ".RSA", ".DSA", ".EC").any { name.endsWith(it, ignoreCase = true) })

        fun isSmaliDir(name: String): Boolean = SMALI_DIR.matches(name)

        /** Code folders in dex order: smali, smali_classes2, smali_classes3 ... smali_classes14. */
        fun sortedSmali(names: List<String>): List<String> =
            names.sortedWith(compareBy({ if (it == "smali") 0 else 1 }, { it.filter(Char::isDigit).toIntOrNull() ?: 0 }, { it }))

        fun smaliDirFor(dexName: String): String =
            if (dexName == "classes.dex") "smali" else "smali_" + dexName.removeSuffix(".dex")

        fun dexNameFor(dirName: String): String =
            if (dirName == "smali") "classes.dex" else dirName.removePrefix("smali_") + ".dex"

        /** The format version in a dex's first bytes ("dex\n035\0"). */
        fun dexVersion(raw: ByteArray): Int =
            if (raw.size < 8) OLDEST_DEX else String(raw, 4, 3, Charsets.US_ASCII).toIntOrNull() ?: OLDEST_DEX

        /** The API level that makes the assembler write format [version]. */
        fun apiFor(version: Int): Int = VersionMap.mapDexVersionToApi(version).takeIf { it > 0 } ?: READ_API

        private fun inside(root: File, f: File): Boolean = runCatching {
            f.canonicalPath.startsWith(root.canonicalPath + File.separator)
        }.getOrDefault(false)

        private fun crcOf(f: File): Long {
            val crc = CRC32()
            f.inputStream().use { i ->
                val b = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(b)
                    if (n < 0) break
                    crc.update(b, 0, n)
                }
            }
            return crc.value
        }

        /**
         * [dir] assembled to [out]. The assembler prints what is wrong with a file to the error
         * stream and answers only yes or no, so that is listened to while it runs.
         *
         * Bug identified here: the answer alone was passed on, so a typo in one file came back as
         * "failed to assemble smali", with no file and no line.
         */
        private fun assemble(dir: File, out: File, api: Int) {
            val heard = ByteArrayOutputStream()
            val ok = synchronized(Smali::class.java) {
                val was = System.err
                System.setErr(PrintStream(Both(was, heard), true))
                try {
                    Smali.assemble(
                        SmaliOptions().apply {
                            apiLevel = api
                            outputDexFile = out.absolutePath
                            jobs = Runtime.getRuntime().availableProcessors().coerceIn(1, WORKERS)
                        },
                        listOf(dir.absolutePath),
                    )
                } finally {
                    System.setErr(was)
                }
            }
            if (!ok) {
                val words = SmaliErrors.words(heard.toString(), dir.canonicalPath)
                throw IllegalStateException(words ?: "The code in ${dir.name} could not be assembled.")
            }
        }
    }

    /** What is written goes to [a] as before, and is kept in [b]. */
    private class Both(private val a: OutputStream, private val b: OutputStream) : OutputStream() {
        override fun write(i: Int) {
            a.write(i)
            synchronized(b) { b.write(i) }
        }

        override fun write(x: ByteArray, off: Int, len: Int) {
            a.write(x, off, len)
            synchronized(b) { b.write(x, off, len) }
        }

        override fun flush() = a.flush()
    }
}

/** What the assembler says is wrong, as one line a person can act on. Pure. */
object SmaliErrors {
    private val LINE = Regex("""^(.*\.smali)\[(\d+),(-?\d+)] (.*)$""")

    /** "com/app/Main.smali, line 12: what", and how many more; null when [printed] names no file. */
    fun words(printed: String, root: String): String? {
        val all = printed.lineSequence().mapNotNull { LINE.find(it.trim()) }.toList()
        val first = all.firstOrNull() ?: return null
        val (file, line, _, what) = first.destructured
        val rel = file.replace('\\', '/').removePrefix(root.replace('\\', '/')).trimStart('/')
        return "$rel, line $line: $what" + if (all.size > 1) " (and ${all.size - 1} more)" else ""
    }
}
