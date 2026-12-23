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
import com.reandroid.apk.ApkModule
import com.reandroid.apk.ApkModuleXmlDecoder
import com.reandroid.apk.ApkModuleXmlEncoder
import com.reandroid.arsc.chunk.TableBlock
import dev.niccc2007.filet.apk.WorkspaceLayout.Changes
import dev.niccc2007.filet.apk.WorkspaceLayout.Rec
import dev.niccc2007.filet.log.FiletLog
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * One APK's workspace: the folder its parts are edited in, and the APK built back from it. Its
 * layout is apktool's ([WorkspaceLayout]): the manifest and the resources as text, one smali folder
 * per dex, everything else as it is in the APK.
 *
 * A build starts from the APK and swaps in only what changed, so anything left alone stays byte for
 * byte what it was: a dex whose folder wasn't touched, the compiled resources when no resource was,
 * a library. What changed is told against `.filet/files`, the index of every file as it was made.
 *
 * The resources are turned to text and back by ARSCLib, with no aapt. An APK whose resources it
 * can't read is laid out raw instead (the manifest and res as the compiled files they are), and still
 * builds: those files are then packed as they stand.
 *
 * Bug identified here: a decompile wrote each class to a file of its own name. Shrunk apps have
 * classes `a` and `A` side by side, and shared storage does not tell the two apart, so one was
 * written over the other and the rebuilt app was missing classes.
 *
 * Holds `java.io.File` throughout because smali, baksmali and ARSCLib take nothing else (rule R3).
 */
class WorkingCopy(val dir: File) {

    /** What the workspace holds. Times are when Filet last did it, 0 for never. */
    data class State(
        val source: String,
        val size: Long,
        val mtime: Long,
        val decompiledAt: Long,
        val smaliFiles: Int,
        val bytes: Long,
        /** 2 for the layout in [WorkspaceLayout]; 1 for the first one, with everything under original/. */
        val layout: Int = LAYOUT,
        /** The resources are text. False when they couldn't be read, and are laid out raw. */
        val decoded: Boolean = true,
        val builtAt: Long = 0,
        /** Where the last build was saved, as a plain path. */
        val builtTo: String = "",
    ) {
        val decompiled: Boolean get() = decompiledAt > 0

        /** The APK was replaced since, so its parts and this workspace's no longer belong together. */
        fun staleFor(apk: File): Boolean = apk.length() != size || apk.lastModified() != mtime
    }

    private val meta get() = File(dir, META)

    // figure out what mess we left last time
    fun state(): State? = runCatching {
        val p = Properties().apply { File(meta, "state").inputStream().use { load(it) } }
        fun n(k: String) = p.getProperty(k)?.toLongOrNull() ?: 0L
        val source = p.getProperty("source") ?: return null
        State(
            source, n("size"), n("mtime"), n("decompiledAt"), n("smaliFiles").toInt(), n("bytes"),
            layout = (p.getProperty("layout")?.toIntOrNull() ?: 1),
            decoded = p.getProperty("decoded") != "false",
            builtAt = n("builtAt"),
            builtTo = p.getProperty("builtTo").orEmpty(),
        )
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
        p.setProperty("layout", s.layout.toString())
        p.setProperty("decoded", s.decoded.toString())
        p.setProperty("builtAt", s.builtAt.toString())
        p.setProperty("builtTo", s.builtTo)
        File(into, "state").outputStream().use { p.store(it, null) }
    }

    fun delete(): Boolean = dir.deleteRecursively()

    /**
     * The workspace kept for [apk] after a build took the original's place. The workspace is keyed
     * by the path, so it is still this APK's; only the record of the file it came from moves on,
     * or the next look reads the new file as a different APK and calls the workspace stale.
     */
    fun follow(apk: File) {
        val s = state() ?: return
        write(s.copy(source = apk.path, size = apk.length(), mtime = apk.lastModified()))
    }

    /** A build was saved at [to]: what the dashboard's Install and Open built reach. */
    fun built(to: File, now: Long = System.currentTimeMillis()) {
        val s = state() ?: return
        write(s.copy(builtAt = now, builtTo = to.path))
    }

    // ── decompile ───────────────────────────────────────────────────────────────────────────

    /**
     * Every dex as smali, the manifest and resources as text, everything else as it is. Built beside
     * the workspace and swapped in once whole, so one that is cancelled or fails leaves the
     * workspace there was.
     */
    suspend fun decompile(
        apk: File,
        now: () -> Long = System::currentTimeMillis,
        /** A manifest edited before, compiled, laid out in place of the APK's own and counted as a change. */
        manifest: ByteArray? = null,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): State = withContext(Dispatchers.IO) {
        val part = File(dir.parentFile, dir.name + ".part")
        part.deleteRecursively()
        try {
            val report = ApkReporter(onProgress)
            val bar = ApkProgress.decompile(dexSizes(apk))
            report.report("resources", bar.at(0, 0.0))
            val (decoded, index) = layOutWith(apk, part, manifest)
            report.report("resources", bar.at(0, 1.0))
            val (files, bytes) = disassembleAll(apk, part, index) { step, i, share -> report.report(step, bar.at(i + 1, share)) }
            writeIndex(index, part)
            val s = State(apk.path, apk.length(), apk.lastModified(), now(), files, bytes, LAYOUT, decoded)
            write(s, File(part, META))
            dir.deleteRecursively()
            Files.move(part.toPath(), dir.toPath())
            s
        } catch (e: Throwable) {
            part.deleteRecursively()
            throw e
        }
    }

    /**
     * [layOut] and its index, from [apk], or from a copy of it with [manifest] in place of its own.
     * The index is of [apk] as it is, so the other manifest counts as changed.
     */
    private suspend fun layOutWith(apk: File, into: File, manifest: ByteArray?): Pair<Boolean, HashMap<String, Rec>> {
        if (manifest == null) {
            val decoded = layOut(apk, into)
            return decoded to HashMap(indexOutside(apk, into, decoded))
        }
        val swapped = File(into.parentFile, into.name + ".manifest.apk")
        try {
            withManifest(apk, manifest, swapped)
            val decoded = layOut(swapped, into)
            val index = HashMap(indexOutside(apk, into, decoded))
            // Decoded, the manifest's text was read as it is here, so its record is made to differ.
            index[MANIFEST]?.let { index[MANIFEST] = it.copy(mtime = 0, crc = -1) }
            return decoded to index
        } finally {
            swapped.delete()
        }
    }

    /**
     * Everything that isn't code, laid out in [into]: decoded to text when ARSCLib can read the
     * resources, raw otherwise. True when decoded. Also writes `.filet/root`, the APK name of every
     * file that is neither code nor a resource, and where it is in the workspace.
     */
    private suspend fun layOut(apk: File, into: File): Boolean {
        into.mkdirs()
        val stage = File(into, "$META/decode")
        val decoded = try {
            Arsc.alone {
                ApkModule.loadApkFile(apk).use { m ->
                    val d = ApkModuleXmlDecoder(m)
                    // The code is disassembled by Filet, one dex at a time, with the names kept apart.
                    d.setDexDecoder { _, _ -> }
                    d.decode(stage)
                }
            }
            arrange(stage, into)
            true
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Throwable, for a resource table too large for the memory this phone gives an app.
            FiletLog.w("apk", "resources of ${apk.name} kept raw", e)
            into.listFiles().orEmpty().filter { it.name != META }.forEach { it.deleteRecursively() }
            false
        } finally {
            stage.deleteRecursively()
        }
        if (!decoded) extractRaw(apk, into)
        currentCoroutineContext().ensureActive()
        return decoded
    }

    /** ARSCLib's layout in [stage] moved into apktool's in [into], its records kept under .filet/arsc. */
    private fun arrange(stage: File, into: File) {
        val arsc = File(into, "$META/$ARSC").apply { mkdirs() }
        File(stage, MANIFEST).takeIf { it.isFile }?.let { move(it, File(into, MANIFEST)) }
        val packages = File(stage, "resources").listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 0 }
        packages.firstOrNull()?.let { first ->
            File(first, RES).takeIf { it.isDirectory }?.let { move(it, File(into, RES)) }
            first.listFiles().orEmpty().forEach { move(it, File(arsc, "resources/${first.name}/${it.name}")) }
        }
        packages.drop(1).forEach { move(it, File(into, "${WorkspaceLayout.PACKAGES}/${it.name}")) }
        val root = File(stage, "root")
        File(into, "$META/root").bufferedWriter().use { w ->
            root.walk().filter { it.isFile }.forEach { f ->
                val name = f.relativeTo(root).path.replace(File.separatorChar, '/')
                val at = WorkspaceLayout.placeRoot(name)
                move(f, File(into, at))
                w.write("$name\t$at\n")
            }
        }
        // The old signature is never put back: a build signs again.
        stage.listFiles { f -> f.isFile }.orEmpty().forEach { move(it, File(arsc, it.name)) }
    }

    /** Every entry but the code at its own path, as it is in the APK: the layout when resources can't be read. */
    private fun extractRaw(apk: File, into: File) {
        val taken = HashSet<String>()
        ZipFile(apk).use { zip ->
            File(into, "$META/root").apply { parentFile?.mkdirs() }.bufferedWriter().use { w ->
                for (e in zip.entries()) {
                    if (e.isDirectory || isDex(e.name)) continue
                    val at = if (e.name == MANIFEST || e.name == ARSC_FILE || e.name.startsWith("$RES/")) e.name else WorkspaceLayout.placeRoot(e.name)
                    val out = File(into, at)
                    // A name that differs from another's only in case, or leads out of the folder,
                    // isn't written; a build takes it from the APK as it is.
                    if ('\n' in e.name || '\t' in e.name || !inside(into, out) || !taken.add(at.lowercase())) continue
                    out.parentFile?.mkdirs()
                    zip.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
                    w.write("${e.name}\t$at\n")
                }
            }
        }
    }

    /**
     * The index of everything but the code: files copied out of the APK take its checksum, and the
     * decoded resources are read once.
     */
    private fun indexOutside(apk: File, root: File, decoded: Boolean): Map<String, Rec> {
        val out = HashMap<String, Rec>()
        val rootMap = readRoot(root)
        ZipFile(apk).use { zip ->
            for ((name, at) in rootMap) {
                val f = File(root, at)
                val e = zip.getEntry(name) ?: continue
                if (f.isFile) out[at] = Rec(f.length(), f.lastModified(), e.crc)
            }
        }
        if (decoded) out += indexTree(root) { WorkspaceLayout.isResource(it) }
        return out
    }

    /** The files under [root] whose path [take] accepts, each read for its checksum. */
    private fun indexTree(root: File, take: (String) -> Boolean): Map<String, Rec> {
        val out = HashMap<String, Rec>()
        root.walk().onEnter { it == root || it.name != META || it.parentFile != root }.filter { it.isFile }.forEach { f ->
            val path = f.relativeTo(root).path.replace(File.separatorChar, '/')
            if (take(path)) out[path] = Rec(f.length(), f.lastModified(), crcOf(f))
        }
        return out
    }

    /** Every dex disassembled into [into]; the number of smali files and their bytes. */
    private suspend fun disassembleAll(
        apk: File,
        into: File,
        index: MutableMap<String, Rec>,
        onShare: (String, Int, Double) -> Unit,
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        ZipFile(apk).use { zip ->
            val dexes = zip.entries().asSequence().filter { !it.isDirectory && isDex(it.name) }.distinctBy { it.name }.toList()
            File(into, "$META/smali").bufferedWriter().use { w ->
                for ((i, e) in dexes.withIndex()) {
                    val step = "${e.name} · ${i + 1} of ${dexes.size}"
                    onShare(step, i, 0.0)
                    // One dex in memory at a time: loading them all is what makes a large app fail.
                    val raw = zip.getInputStream(e).use { it.readBytes() }
                    val name = smaliDirFor(e.name)
                    val recs = disassemble(raw, File(into, name).apply { mkdirs() }) { onShare(step, i, it) }
                    recs.forEach { (rel, rec) -> index["$name/$rel"] = rec; bytes += rec.size }
                    files += recs.size
                    w.write("$name ${dexVersion(raw)}\n")
                }
            }
        }
        return files to bytes
    }

    private fun dexSizes(apk: File): List<Long> = ZipFile(apk).use { z ->
        z.entries().asSequence().filter { !it.isDirectory && isDex(it.name) }.distinctBy { it.name }.map { it.size }.toList()
    }

    /** Each class written as a file in [out], with its record taken as it is written: no second read. */
    private suspend fun disassemble(raw: ByteArray, folder: File, onShare: (Double) -> Unit): Map<String, Rec> {
        val classes = DexBackedDexFile(Opcodes.forApi(READ_API), raw).classes.toList()
        // Canonical, because the files come back under the canonical path: a folder named another
        // way (a link such as /sdcard, a Windows short name) made every record "../../…" and every
        // smali file read as added.
        val out = folder.canonicalFile
        // Names clear of each other whatever the case, and of names Windows won't take, as
        // baksmali itself writes them. The assembler reads the class from inside the file.
        val names = ClassFileNameHandler(out, ".smali", false, true)
        // Every name given before any worker starts, in the dex's own order. Given as each worker
        // reached a class, two classes whose names differ only in case swapped "A.smali" and
        // "a.1.smali" between one run and the next, so a reset or an upgrade compared a class with
        // another one.
        val targets = classes.map { names.getUniqueFilenameForClass(it.type) }
        val options = BaksmaliOptions().apply {
            apiLevel = READ_API
            parameterRegisters = true
            localsDirective = true
            sequentialLabels = true
            debugInfo = true
        }
        val recs = ConcurrentHashMap<String, Rec>()
        val next = AtomicInteger()
        val done = AtomicInteger()
        coroutineScope {
            repeat(DISASSEMBLERS) {
                launch {
                    while (true) {
                        ensureActive()
                        val i = next.getAndIncrement()
                        val c = classes.getOrNull(i) ?: break
                        val target = targets[i]
                        target.parentFile?.mkdirs()
                        val sum = CheckedOutputStream(target.outputStream(), CRC32())
                        sum.bufferedWriter().use { w ->
                            BaksmaliFormatter().getWriter(w).use { ClassDefinition(options, c).writeTo(it) }
                        }
                        val rel = target.relativeTo(out).path.replace(File.separatorChar, '/')
                        recs[rel] = Rec(target.length(), target.lastModified(), sum.checksum.value)
                        val n = done.incrementAndGet()
                        if (n % 64 == 0) synchronized(done) { onShare(n.toDouble() / classes.size) }
                    }
                }
            }
        }
        return recs
    }

    // ── what changed ────────────────────────────────────────────────────────────────────────

    /** What differs from the workspace as it was made. Walks the whole folder, so call it off the main thread. */
    fun changes(): Changes {
        val was = readIndex()
        if (was.isEmpty()) return Changes.NONE
        val now = HashMap<String, Pair<Long, Long>>()
        dir.walk().onEnter { it == dir || it.name != META || it.parentFile != dir }.filter { it.isFile }.forEach { f ->
            val path = f.relativeTo(dir).path.replace(File.separatorChar, '/')
            if (!path.startsWith("$META/") && !f.name.endsWith(".part")) now[path] = f.length() to f.lastModified()
        }
        return WorkspaceLayout.diff(was, now) { crcOf(File(dir, it)) }
    }

    /**
     * The workspace as it is taken for how it was made: after its build replaced the APK, what it
     * holds is what the APK holds, so nothing in it is a change any more, and Reset puts back the
     * new APK's parts.
     */
    fun settle() {
        val ch = changes()
        if (ch.count == 0) return
        val index = HashMap(readIndex())
        val root = HashMap(readRoot(dir))
        val smali = HashMap(readSmali())
        val newest = smali.values.maxOrNull() ?: OLDEST_DEX
        val decoded = state()?.decoded == true
        for (path in ch.deleted) {
            index -= path
            root.values.removeAll { it == path }
        }
        for (path in ch.changed + ch.added) {
            val f = File(dir, path)
            index[path] = Rec(f.length(), f.lastModified(), crcOf(f))
            when {
                WorkspaceLayout.isCode(path) -> smali.putIfAbsent(path.substringBefore('/'), newest)
                decoded && WorkspaceLayout.isResource(path) -> Unit
                path in ch.added -> root[WorkspaceLayout.apkNameOf(path)] = path
            }
        }
        // A code folder deleted whole took its dex out of the APK.
        smali.keys.removeAll { name -> !File(dir, name).isDirectory }
        writeIndex(index, dir)
        File(meta, "root").bufferedWriter().use { w -> root.forEach { (k, v) -> w.write("$k\t$v\n") } }
        File(meta, "smali").bufferedWriter().use { w -> smali.forEach { (k, v) -> w.write("$k $v\n") } }
    }

    /**
     * The manifest of [apk], which replaced the one this workspace was made from with only its
     * manifest changed, taken in where this workspace's own wasn't edited. An edited one is kept, as
     * the user's. Either way the workspace follows [apk].
     */
    fun takeManifest(apk: File) {
        val s = state() ?: return
        if (MANIFEST !in changes().all) {
            val f = File(dir, MANIFEST)
            if (s.decoded) {
                val stage = File(meta, "manifest").apply { deleteRecursively(); mkdirs() }
                try {
                    decodeText(apk, stage, resources = false)
                    move(File(stage, MANIFEST), f)
                } finally {
                    stage.deleteRecursively()
                }
            } else {
                f.writeBytes(manifestOf(apk))
            }
            val index = HashMap(readIndex())
            index[MANIFEST] = Rec(f.length(), f.lastModified(), crcOf(f))
            writeIndex(index, dir)
        }
        follow(apk)
    }

    // ── reset ───────────────────────────────────────────────────────────────────────────────

    /**
     * What was changed, put back as it is in the APK, and what was added, taken away. Only those
     * parts are made again: a code folder is disassembled again only when a file in it changed,
     * the resources only when one of them did. The number of files put back.
     */
    suspend fun reset(apk: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): Int = withContext(Dispatchers.IO) {
        val s = state() ?: throw IllegalStateException("There is no workspace to reset.")
        check(!s.staleFor(apk)) { STALE }
        val ch = changes()
        if (ch.count == 0) return@withContext 0
        val index = HashMap(readIndex())
        val report = ApkReporter(onProgress)
        val rootMap = readRoot(dir)
        val byPlace = rootMap.entries.associate { (k, v) -> v to k }
        ZipFile(apk).use { zip ->
            // The code: each folder with a change in it, from its dex again.
            val folders = ch.all.filter(WorkspaceLayout::isCode).map { it.substringBefore('/') }.toSortedSet()
            for ((i, name) in folders.withIndex()) {
                currentCoroutineContext().ensureActive()
                report.report("$name · ${i + 1} of ${folders.size}", i.toFloat() / (folders.size + 1))
                val folder = File(dir, name)
                folder.deleteRecursively()
                index.keys.removeAll { it.startsWith("$name/") }
                val e = zip.getEntry(dexNameFor(name)) ?: continue
                val raw = zip.getInputStream(e).use { it.readBytes() }
                disassemble(raw, folder.apply { mkdirs() }) {}.forEach { (rel, rec) -> index["$name/$rel"] = rec }
            }
            // The resources, decoded again as one, since one file in them can name another.
            if (s.decoded && ch.all.any(WorkspaceLayout::isResource)) {
                report.report("resources", folders.size.toFloat() / (folders.size + 1))
                redoResources(apk)
                index.keys.removeAll(WorkspaceLayout::isResource)
                index += indexTree(dir) { WorkspaceLayout.isResource(it) }
            }
            // Everything else, one file at a time.
            for (path in ch.all) {
                if (WorkspaceLayout.isCode(path) || (s.decoded && WorkspaceLayout.isResource(path))) continue
                val f = File(dir, path)
                val name = byPlace[path]
                val e = name?.let { zip.getEntry(it) }
                if (e == null) {
                    f.delete()
                    continue
                }
                f.parentFile?.mkdirs()
                zip.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } }
                index[path] = Rec(f.length(), f.lastModified(), e.crc)
            }
        }
        writeIndex(index, dir)
        ch.count
    }

    /**
     * [apk]'s manifest, and its [resources], as text in [stage]. A piece of a bundle can have no
     * resources at all (one processor's libraries), and the library asks for a table even to write
     * the manifest out, so such an APK is given an empty one that is never kept.
     */
    private fun decodeText(apk: File, stage: File, resources: Boolean) = Arsc.alone {
        ApkModule.loadApkFile(apk).use { m ->
            val had = m.hasTableBlock()
            if (!had) m.setTableBlock(TableBlock().apply { newPackage(0x7f, m.packageName ?: "app") })
            val d = ApkModuleXmlDecoder(m)
            d.decodeAndroidManifest(stage)
            if (resources && had) d.decodeResourceTable(stage)
        }
    }

    /** The manifest and resources decoded again from [apk], in place of the ones here. */
    private fun redoResources(apk: File) {
        val stage = File(dir, "$META/redo").apply { deleteRecursively(); mkdirs() }
        try {
            decodeText(apk, stage, resources = true)
            File(dir, MANIFEST).delete()
            File(dir, RES).deleteRecursively()
            File(dir, WorkspaceLayout.PACKAGES).deleteRecursively()
            File(stage, MANIFEST).takeIf { it.isFile }?.let { move(it, File(dir, MANIFEST)) }
            val packages = File(stage, "resources").listFiles { f -> f.isDirectory }.orEmpty()
                .sortedBy { it.name.filter(Char::isDigit).toIntOrNull() ?: 0 }
            packages.firstOrNull()?.let { first -> File(first, RES).takeIf { it.isDirectory }?.let { move(it, File(dir, RES)) } }
            packages.drop(1).forEach { move(it, File(dir, "${WorkspaceLayout.PACKAGES}/${it.name}")) }
        } finally {
            stage.deleteRecursively()
        }
    }

    // ── the first layout ────────────────────────────────────────────────────────────────────

    /**
     * A workspace made in the first layout (everything under original/, the resources compiled)
     * moved to this one: the code folders are kept as they are, edits and all; the rest is laid out
     * again from the APK, and a file edited under original/ that is still a plain file here is
     * carried over. Done at the first step that needs the new layout.
     */
    suspend fun upgrade(apk: File, onProgress: (String, Float?) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val s = state() ?: return@withContext
        if (s.layout >= LAYOUT) return@withContext
        check(!s.staleFor(apk)) { STALE }
        onProgress("moving the workspace to the new layout", null)
        val part = File(dir.parentFile, dir.name + ".part")
        part.deleteRecursively()
        try {
            val (decoded, index) = layOutWith(apk, part, oldManifest(apk))
            val old = oldSmaliMarks()
            val folders = dir.listFiles { f -> f.isDirectory && isSmaliDir(f.name) }.orEmpty().sortedBy { it.name }
            ZipFile(apk).use { zip ->
                File(part, "$META/smali").bufferedWriter().use { w ->
                    for (folder in folders) {
                        currentCoroutineContext().ensureActive()
                        val dex = zip.getEntry(dexNameFor(folder.name))
                        val raw = dex?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
                        w.write("${folder.name} ${raw?.let(::dexVersion) ?: old[folder.name]?.first ?: OLDEST_DEX}\n")
                        if (raw == null) continue
                        // A folder edited before keeps its edits; its index is what the dex holds,
                        // written aside to be read, so the edits still count as changes.
                        val edited = old[folder.name]?.second != oldLookOf(folder)
                        if (edited) {
                            val aside = File(part, "$META/aside").apply { deleteRecursively(); mkdirs() }
                            disassemble(raw, aside) {}.forEach { (rel, rec) ->
                                // A file the same as the dex's takes its own time, so it isn't
                                // read for its checksum at every look.
                                val f = File(folder, rel)
                                val same = f.isFile && f.length() == rec.size && crcOf(f) == rec.crc
                                index["${folder.name}/$rel"] = if (same) Rec(f.length(), f.lastModified(), rec.crc) else rec.copy(mtime = 0)
                            }
                            aside.deleteRecursively()
                        } else {
                            index += indexTree(folder) { true }.mapKeys { "${folder.name}/${it.key}" }
                        }
                    }
                }
            }
            carryOriginals(part, decoded)
            writeIndex(index, part)
            // The heavy part is done; the code folders move in last, by renaming.
            for (folder in folders) Files.move(folder.toPath(), File(part, folder.name).toPath())
            write(s.copy(layout = LAYOUT, decoded = decoded), File(part, META))
            dir.deleteRecursively()
            Files.move(part.toPath(), dir.toPath())
        } catch (e: Throwable) {
            // Code folders already moved go back before the rest is dropped.
            part.listFiles { f -> f.isDirectory && isSmaliDir(f.name) }.orEmpty().forEach { f ->
                val back = File(dir, f.name)
                if (!back.exists()) runCatching { Files.move(f.toPath(), back.toPath()) }
            }
            part.deleteRecursively()
            throw e
        }
    }

    private fun carryOriginals(part: File, decoded: Boolean) {
        val original = File(dir, OLD_ORIGINAL)
        if (!original.isDirectory) return
        val crcs = runCatching {
            File(meta, "original").readLines().mapNotNull { l ->
                val at = l.indexOf(' ')
                val crc = if (at > 0) l.substring(0, at).toLongOrNull() else null
                if (crc == null) null else l.substring(at + 1) to crc
            }.toMap()
        }.getOrDefault(emptyMap())
        val rootMap = readRoot(part)
        original.walk().filter { it.isFile }.forEach { f ->
            val name = f.relativeTo(original).path.replace(File.separatorChar, '/')
            // The manifest was laid out already, edited or not (layOutWith).
            if (name == MANIFEST || f.name.startsWith('.') || crcs[name] == crcOf(f)) return@forEach
            val at = rootMap[name]
                ?: name.takeIf { decoded && it.startsWith("$RES/") && !it.endsWith(".xml") && File(part, it).isFile }
                ?: if (name !in crcs && !WorkspaceLayout.isResource(name) && name != ARSC_FILE) WorkspaceLayout.placeRoot(name) else null
            if (at == null) {
                FiletLog.i("apk", "not carried to the new layout: $name")
                return@forEach
            }
            val to = File(part, at)
            to.parentFile?.mkdirs()
            f.copyTo(to, overwrite = true)
        }
    }

    /**
     * The manifest edited in the first layout, compiled, or null when it wasn't edited or the APK
     * has changed since. That layout kept one in original/, with or without the code.
     */
    fun oldManifest(apk: File): ByteArray? = runCatching {
        val s = state() ?: return null
        if (s.layout >= LAYOUT || s.staleFor(apk)) return null
        val p = Properties().apply { File(meta, "state").inputStream().use { load(it) } }
        if ((p.getProperty("manifestAt")?.toLongOrNull() ?: 0L) <= 0L) return null
        File(dir, "$OLD_ORIGINAL/$MANIFEST").takeIf { it.isFile }?.readBytes()
    }.getOrNull()

    // compat with my own bad decisions
    private fun oldSmaliMarks(): Map<String, Pair<Int, Long>> = runCatching {
        File(meta, "smali").readLines().mapNotNull { l ->
            val p = l.split(' ')
            if (p.size != 3) null else p[0] to ((p[1].toIntOrNull() ?: OLDEST_DEX) to (p[2].toLongOrNull() ?: 0L))
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The first layout's mark of a folder: its files by name, size and time, as one number. */
    private fun oldLookOf(d: File): Long {
        var mark = 0L
        d.walk().filter { it.isFile }.forEach { f ->
            var h = f.relativeTo(d).path.replace(File.separatorChar, '/').hashCode().toLong() * 1_000_003 + f.length()
            h = h * 1_000_003 + f.lastModified()
            mark += (h * h) xor (h ushr 17)
        }
        return mark
    }

    // ── build ───────────────────────────────────────────────────────────────────────────────

    /** What a build did: how many dexes were assembled again and how many other files changed. */
    data class Built(val dexes: Int, val changed: Int)

    /**
     * [apk] with this workspace's changes in it, unsigned, at [out]. A dex is assembled again only
     * when a file in its folder changed, the resources are encoded again only when one of them did,
     * and any other file goes in as it stands when it changed or was added. A file deleted from the
     * workspace stays out, and a code folder deleted takes its dex with it.
     */
    suspend fun build(apk: File, out: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): Built =
        withContext(Dispatchers.IO) {
            val s = state() ?: throw IllegalStateException("There is no workspace to build from.")
            check(!s.staleFor(apk)) { STALE }
            check(s.layout >= LAYOUT) { "This workspace is in the old layout. Open it once to move it to the new one." }
            val ch = changes()
            val versions = readSmali()
            val dirs = dir.listFiles { f -> f.isDirectory && isSmaliDir(f.name) }.orEmpty().sortedBy { it.name }
            val touched = ch.all.filter(WorkspaceLayout::isCode).map { it.substringBefore('/') }.toSet()
            val changed = dirs.filter { it.name in touched || it.name !in versions }
            val resources = s.decoded && ch.all.any(WorkspaceLayout::isResource)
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
                    val version = versions[d.name] ?: versions.values.maxOrNull() ?: OLDEST_DEX
                    assemble(d, target, apiFor(version))
                    dex[target.name] = target
                }
                val encoded = if (resources) {
                    report.report("resources", bar.at(changed.size, 0.0))
                    encodeResources(File(work, "resources.apk"))
                } else {
                    null
                }
                val gone = versions.keys.filter { n -> dirs.none { it.name == n } }.map(::dexNameFor).toSet()
                val edits = repack(apk, out, dex, gone, encoded, ch, s.decoded) { report.report("packing", bar.at(changed.size, it)) }
                Built(changed.size, edits)
            } finally {
                work.deleteRecursively()
            }
        }

    /**
     * The manifest and resources encoded back into an APK of their own, from a copy of them laid out
     * the way ARSCLib reads (`.filet/stage`). The workspace itself is never moved about for it: a
     * build that stops half way leaves it as it was. Files are linked into the copy where the
     * storage allows, so a large res/ is not copied.
     */
    private fun encodeResources(to: File): File {
        val stage = File(dir, "$META/stage").apply { deleteRecursively(); mkdirs() }
        try {
            val arsc = File(meta, ARSC)
            File(dir, MANIFEST).takeIf { it.isFile }?.let { place(it, File(stage, MANIFEST)) }
            arsc.listFiles { f -> f.isFile }.orEmpty().forEach { place(it, File(stage, it.name)) }
            val packages = File(arsc, "resources").listFiles { f -> f.isDirectory }.orEmpty()
            packages.firstOrNull()?.let { first ->
                val into = File(stage, "resources/${first.name}")
                first.walk().filter { it.isFile }.forEach { place(it, File(into, it.relativeTo(first).path)) }
                File(dir, RES).takeIf { it.isDirectory }?.let { res ->
                    res.walk().filter { it.isFile }.forEach { place(it, File(into, "$RES/" + it.relativeTo(res).path)) }
                }
            }
            File(dir, WorkspaceLayout.PACKAGES).takeIf { it.isDirectory }?.let { more ->
                more.walk().filter { it.isFile }.forEach { place(it, File(stage, "resources/" + it.relativeTo(more).path)) }
            }
            Arsc.alone {
                val encoder = ApkModuleXmlEncoder()
                encoder.setDexEncoder { _, _ -> emptyList() }
                encoder.scanDirectory(stage)
                encoder.apkModule.use { it.writeApk(to) }
            }
            return to
        } finally {
            stage.deleteRecursively()
        }
    }

    private suspend fun repack(
        apk: File,
        out: File,
        dex: Map<String, File>,
        gone: Set<String>,
        encoded: File?,
        ch: Changes,
        decoded: Boolean,
        onShare: (Double) -> Unit,
    ): Int {
        val rootMap = readRoot(dir)
        val encodedNames = encoded?.let { f -> ZipFile(f).use { z -> z.entries().asSequence().map { it.name }.toHashSet() } }.orEmpty()
        val changed = ch.changed.toHashSet()
        val deleted = ch.deleted.toHashSet()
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
                    if (e.isDirectory || isSignature(e.name) || e.name in gone || e.name in done) continue
                    val built = dex[e.name]
                    if (built != null) {
                        done += e.name
                        put(zos, e.name, built, e.method == ZipEntry.STORED)
                        continue
                    }
                    val at = rootMap[e.name]
                    if (at != null) {
                        done += e.name
                        when (at) {
                            in deleted -> edits++
                            in changed -> {
                                edits++
                                put(zos, e.name, File(dir, at), e.method == ZipEntry.STORED)
                            }
                            else -> copy(zos, zip, e)
                        }
                        continue
                    }
                    // A resource: left for the encoded ones when there are, as it was otherwise.
                    // Only what is a resource: anything else not in the root map (a file the
                    // decode couldn't write, two names that differ only in case) goes in as it is.
                    if (encoded != null && (e.name in encodedNames || e.name == MANIFEST || e.name == ARSC_FILE || e.name.startsWith("$RES/"))) continue
                    done += e.name
                    copy(zos, zip, e)
                }
                if (encoded != null) {
                    ZipFile(encoded).use { r ->
                        for (e in r.entries()) if (!e.isDirectory && done.add(e.name)) copy(zos, r, e)
                    }
                    edits += ch.all.count(WorkspaceLayout::isResource)
                }
                for ((name, f) in dex) if (done.add(name)) put(zos, name, f, stored = false)
                for (path in ch.added) {
                    if (WorkspaceLayout.isCode(path) || (decoded && WorkspaceLayout.isResource(path))) continue
                    val name = WorkspaceLayout.apkNameOf(path)
                    if (isSignature(name) || File(path).name.startsWith('.') || !done.add(name)) continue
                    edits++
                    put(zos, name, File(dir, path), stored = name.endsWith(".so") && storedLibs)
                }
            }
        }
        return edits
    }

    private fun copy(zos: ZipOutputStream, zip: ZipFile, e: ZipEntry) {
        val entry = ZipEntry(e.name)
        if (e.method == ZipEntry.STORED) {
            entry.method = ZipEntry.STORED
            entry.size = e.size
            entry.compressedSize = e.size
            entry.crc = e.crc
        }
        zos.putNextEntry(entry)
        zip.getInputStream(e).use { it.copyTo(zos) }
        zos.closeEntry()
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

    // ── the records ─────────────────────────────────────────────────────────────────────────

    private fun readIndex(): Map<String, Rec> = runCatching {
        File(meta, "files").readLines().mapNotNull(WorkspaceLayout::parse).toMap()
    }.getOrDefault(emptyMap())

    private fun writeIndex(index: Map<String, Rec>, root: File) {
        val f = File(root, "$META/files")
        f.parentFile?.mkdirs()
        val part = File(f.parentFile, "files.part")
        part.bufferedWriter().use { w -> index.entries.sortedBy { it.key }.forEach { (p, r) -> w.write(WorkspaceLayout.line(p, r) + "\n") } }
        Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** The APK name of each file that is neither code nor a resource, to where it is in the workspace. */
    private fun readRoot(root: File): Map<String, String> = runCatching {
        File(root, "$META/root").readLines().mapNotNull { l ->
            val at = l.indexOf('\t')
            if (at <= 0) null else l.substring(0, at) to l.substring(at + 1)
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Each code folder's dex format version. */
    private fun readSmali(): Map<String, Int> = runCatching {
        File(meta, "smali").readLines().mapNotNull { l ->
            val p = l.split(' ')
            if (p.size < 2) null else p[0] to (p[1].toIntOrNull() ?: OLDEST_DEX)
        }.toMap()
    }.getOrDefault(emptyMap())

    companion object {
        const val META = WorkspaceLayout.META
        const val MANIFEST = WorkspaceLayout.MANIFEST
        const val RES = WorkspaceLayout.RES
        const val ARSC_FILE = "resources.arsc"
        // you touched it, didn't you
        const val STALE = "This APK has changed since its workspace was made. Delete the workspace and start again."

        /** The layout this version writes ([State.layout]). */
        const val LAYOUT = 2

        /** Where ARSCLib's records of the resources are kept, inside .filet. */
        private const val ARSC = "arsc"

        /** The first layout's folder for everything that wasn't code. */
        private const val OLD_ORIGINAL = "original"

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

        /** The manifest inside [apk], compiled, as Android reads it. */
        fun manifestOf(apk: File): ByteArray = ZipFile(apk).use { zip ->
            val e = zip.getEntry(MANIFEST) ?: throw IllegalStateException("No AndroidManifest.xml in this APK.")
            zip.getInputStream(e).use { it.readBytes() }
        }

        /**
         * [apk] with [manifest] in place of its own, unsigned, at [out]: an edit to the manifest
         * alone, which needs no workspace. Everything else goes in as it was; the old signature
         * doesn't, as it can't stand once anything changes.
         */
        fun withManifest(apk: File, manifest: ByteArray, out: File) {
            out.parentFile?.mkdirs()
            ZipOutputStream(out.outputStream().buffered()).use { zos ->
                ZipFile(apk).use { zip ->
                    val done = HashSet<String>()
                    for (e in zip.entries()) {
                        if (e.isDirectory || isSignature(e.name) || !done.add(e.name)) continue
                        if (e.name == MANIFEST) {
                            zos.putNextEntry(ZipEntry(MANIFEST))
                            zos.write(manifest)
                            zos.closeEntry()
                            continue
                        }
                        val entry = ZipEntry(e.name)
                        if (e.method == ZipEntry.STORED) {
                            entry.method = ZipEntry.STORED
                            entry.size = e.size
                            entry.compressedSize = e.size
                            entry.crc = e.crc
                        }
                        zos.putNextEntry(entry)
                        zip.getInputStream(e).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
        }

        private fun inside(root: File, f: File): Boolean = runCatching {
            f.canonicalPath.startsWith(root.canonicalPath + File.separator)
        }.getOrDefault(false)

        /** [from] moved to [to], copied when a rename can't reach. */
        private fun move(from: File, to: File) {
            to.parentFile?.mkdirs()
            if (from.renameTo(to)) return
            if (from.isDirectory) {
                from.copyRecursively(to, overwrite = true)
                from.deleteRecursively()
            } else {
                from.copyTo(to, overwrite = true)
                from.delete()
            }
        }

        /** [from] made to appear at [to] for reading: a hard link where the storage takes one, a copy otherwise. */
        private fun place(from: File, to: File) {
            to.parentFile?.mkdirs()
            runCatching { Files.createLink(to.toPath(), from.toPath()) }.onFailure { from.copyTo(to, overwrite = true) }
        }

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
                val words = SmaliErrors.words(heard.toString(), dir.canonicalPath, File(".").canonicalPath)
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

    /**
     * "com/app/Main.smali, line 12: what", and how many more; null when [printed] names no file.
     *
     * Bug identified here: the assembler names a file from the folder the app runs in ([from]), and only
     * across two drives of a PC in full. On a phone the whole way to the workspace was shown, and in no
     * test on a PC whose project and temporary folder lie on different drives.
     */
    fun words(printed: String, root: String, from: String): String? {
        val all = printed.lineSequence().mapNotNull { LINE.find(it.trim()) }.toList()
        val first = all.firstOrNull() ?: return null
        val (file, line, _, what) = first.destructured
        val rel = whole(file, from).removePrefix(whole(root, from)).trimStart('/')
        return "$rel, line $line: $what" + if (all.size > 1) " (and ${all.size - 1} more)" else ""
    }

    /** [path] in full, with every "." and ".." in it followed. */
    private fun whole(path: String, from: String): String {
        val p = path.replace('\\', '/')
        val full = if (p.startsWith("/") || DRIVE.containsMatchIn(p)) p else from.replace('\\', '/') + "/" + p
        val parts = ArrayList<String>()
        for (part in full.split('/')) when (part) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull()
            else -> parts += part
        }
        return (if (full.startsWith("/")) "/" else "") + parts.joinToString("/")
    }

    private val DRIVE = Regex("^[A-Za-z]:")
}
