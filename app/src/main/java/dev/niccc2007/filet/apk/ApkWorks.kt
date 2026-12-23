package dev.niccc2007.filet.apk

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What can be done with an APK's insides. */
enum class ApkStep { DECOMPILE, RESET, MANIFEST, REBUILD, SIGN, MERGE }

/** Where a build, or an APK with its manifest edited, is saved. */
sealed interface ApkSave {
    /** A new APK named [name] in [folder]. A file of that name there is replaced. */
    data class New(val folder: VPath, val name: String) : ApkSave

    /** In the APK's own place. The original goes to the bin first, and its workspace follows the new one. */
    data object Replace : ApkSave
}

/** What has been made from one APK, and what is being made now. */
data class ApkWork(
    val copy: WorkingCopy.State? = null,
    /** The APK was replaced since the workspace was made. */
    val stale: Boolean = false,
    /** Files changed, added or deleted in the workspace, or null where that isn't known. */
    val changes: Int? = null,
    /** The last build, while it is where it was saved. */
    val built: VNode? = null,
    /** The signed copy of this APK, while it is there. */
    val signed: VNode? = null,
    /** The one APK a bundle was merged into, while it is there. */
    val merged: VNode? = null,
    /** The last merge's steps, kept after it ends so what was done, or where it stopped, stays read. */
    val mergeSteps: List<AppSteps.Step> = emptyList(),
    val running: Run? = null,
    val failed: Map<ApkStep, String> = emptyMap(),
) {
    /** A workspace that holds the code: one a build and Reset work on. */
    val workspace: Boolean get() = copy?.decompiled == true

    /** @param fraction how far through, or null before the first report. */
    data class Run(val step: ApkStep, val words: String = "", val fraction: Float? = null, val stopping: Boolean = false, val row: Long? = null)
}

/**
 * Editing an APK and building it again: the one owner of its steps.
 *
 * Everything the screen shows is read off the disk by [look] (the workspace, its last build, the
 * signed copy), so it is the same after Filet is closed and opened. One step runs at a time for the
 * whole app, because assembling one large dex can already take most of the memory there is.
 */
class ApkWorks(
    private val graph: FiletGraph,
    private val scope: CoroutineScope,
    /** A step ended, with what to say about it. */
    private val ended: (failed: Boolean, said: String) -> Unit,
    /** A file appeared beside the APK. */
    private val changed: () -> Unit,
) {
    private val _works = MutableStateFlow<Map<String, ApkWork>>(emptyMap())

    /** By the APK's path. An APK not looked at yet is not in it. */
    val works: StateFlow<Map<String, ApkWork>> = _works.asStateFlow()

    private val _busyWith = MutableStateFlow<VNode?>(null)

    /** The APK a step is running for, whichever screen is open. */
    val busyWith: StateFlow<VNode?> = _busyWith.asStateFlow()

    private var job: Job? = null

    private fun key(node: VNode) = node.path.toString()
    private fun set(node: VNode, change: (ApkWork) -> ApkWork) = _works.update { it + (key(node) to change(it[key(node)] ?: ApkWork())) }

    private fun copyOf(node: VNode) = WorkingCopy(graph.files.apkWorkDir(node.path))

    private fun bundleCopyOf(node: VNode) = BundleCopy(graph.files.apkWorkDir(node.path))

    private fun isBundle(node: VNode) = BundleRoute.isBundle(node.name)

    private val sign: (File, File, Int) -> Unit = { from, to, minSdk -> ApkSign.sign(graph.signingKeys.filets(), from, to, minSdk) }

    /** The folder the workspace is in. */
    fun folder(node: VNode): VPath = graph.files.vpath(graph.files.apkWorkDir(node.path))

    /** A workspace's folder, from its path on the disk. */
    fun rootPath(root: String): VPath = graph.files.vpath(File(root))

    /** Why none of this can be done to [node], or null when it can. */
    fun blocked(node: VNode): String? = when {
        graph.vfs.osPath(node.path) == null -> "Only APKs on this phone's storage, not inside an archive or on a remote"
        else -> null
    }

    private fun fileOf(node: VNode): File =
        File(graph.vfs.osPath(node.path) ?: throw IllegalStateException("Only APKs on this phone's storage can be worked on."))

    private fun made(node: VNode, tail: String): VPath? = node.path.parent?.child(ApkWorkWords.stem(node.name) + tail)

    /** Where a build goes unless another place is chosen: beside the APK, named after it. */
    fun defaultSave(node: VNode): ApkSave.New? = node.path.parent?.let { ApkSave.New(it, ApkWorkWords.stem(node.name) + ApkWorkWords.tail(node.name, ApkWorkWords.BUILT)) }

    /** Whether a save may take [node]'s own place: an .apkm is APKMirror's, which Filet reads and never writes. */
    fun canReplace(node: VNode): Boolean = !node.name.endsWith(".apkm", ignoreCase = true)

    /** The folders workspaces are kept in, as plain paths: one for each place the setting allows. */
    fun roots(): List<String> = graph.files.apkWorkRoots().map { it.absolutePath.replace(File.separatorChar, '/') }

    /**
     * The APK whose workspace is the folder at [root], read off the disk and looked at, or null
     * when the folder holds no workspace. [Found.apk] is null when that APK is gone.
     */
    suspend fun copyAt(root: String, inspect: Boolean = true): Found? = withContext(Dispatchers.IO) {
        val dir = File(root)
        val bundle = BundleCopy(dir).state()
        val state = bundle?.let { overview(BundleCopy(dir), it) } ?: WorkingCopy(dir).state()?.takeIf { it.decompiled }
            ?: return@withContext null.also { found.remove(root) }
        val apk = runCatching { graph.vfs.stat(graph.files.vpath(File(state.source))) }.getOrNull()
        val holders = bundle?.modules?.map { File(dir, it.place) } ?: listOf(dir)
        val dexes = holders.flatMap { h -> h.listFiles { f -> f.isDirectory && WorkingCopy.isSmaliDir(f.name) }.orEmpty().map { it.name } }
        // The name and version from the last look while it is the same APK, so the quick read
        // doesn't blank them; the look inside the APK is what takes the time.
        val was = found[root]?.takeIf { it.apk?.path == apk?.path && it.apk?.mtime == apk?.mtime }
        val info = if (inspect) apk?.let { runCatching { graph.apkTools.inspect(it.path) }.getOrNull() } else null
        Found(
            ApkWorkWords.stem(File(state.source).name), apk, WorkingCopy.sortedSmali(dexes),
            label = info?.label ?: was?.label, version = info?.versionName ?: was?.version,
        ).also { found[root] = it }
    }

    /**
     * What [copyAt] found at [root] last, at once: a workspace's head is drawn from it before the
     * disk is read again, so going back into one never waits.
     */
    fun lastFound(root: String): Found? = found[root]

    private val found = java.util.concurrent.ConcurrentHashMap<String, Found>()

    /**
     * What installing [node] would be, and the package it installs, for the pinned Install card:
     * the same reading and the same rule as the install dialogue's ([InstallCase]). Null where it
     * can't be read.
     */
    suspend fun installLook(node: VNode): Pair<InstallCase.Look, String>? = runCatching {
        graph.apkTools.installRead(node.path)?.let { InstallCase.of(it.apk, it.installed, it.phone) to it.packageName }
    }.getOrNull()

    /** The manifest of the workspace at [root], as the text file it is there: the main app's, in a bundle's. */
    suspend fun manifestIn(root: String): VNode? = listOf("", "base/").firstNotNullOfOrNull { at ->
        runCatching { graph.vfs.stat(graph.files.vpath(File(root, at + WorkingCopy.MANIFEST))) }.getOrNull()
    }

    /**
     * A bundle's workspace told the way one APK's is, for the screen and the dashboard, which ask
     * the same things of either.
     */
    private fun overview(copy: BundleCopy, s: BundleCopy.State): WorkingCopy.State {
        val each = s.modules.mapNotNull { copy.copyOf(it).state() }
        return WorkingCopy.State(
            s.source, s.size, s.mtime, s.decompiledAt, each.sumOf { it.smaliFiles }, each.sumOf { it.bytes },
            decoded = each.firstOrNull()?.decoded != false, builtAt = s.builtAt, builtTo = s.builtTo,
        )
    }

    /** A workspace's folder, as [copyAt] found it: its APK's name, the APK, its code folders in order. */
    class Found(val name: String, val apk: VNode?, val smali: List<String>, val label: String? = null, val version: String? = null)

    /** Reads what is there for [node] off the disk. */
    suspend fun look(node: VNode) {
        if (blocked(node) != null) return
        val found = withContext(Dispatchers.IO) {
            val wc = copyOf(node)
            val bundle = if (isBundle(node)) bundleCopyOf(node) else null
            // A copy holding only an edited manifest was the old way to edit one; it is no workspace.
            val copy = if (bundle != null) bundle.state()?.let { overview(bundle, it) } else wc.state()?.takeIf { it.decompiled }
            val stale = copy?.staleFor(fileOf(node)) == true
            suspend fun stat(p: VPath?) = p?.let { runCatching { graph.vfs.stat(it) }.getOrNull() }
            val built = copy?.builtTo?.takeIf { it.isNotEmpty() }?.let { stat(graph.files.vpath(File(it))) }
                ?: stat(made(node, ApkWorkWords.tail(node.name, ApkWorkWords.BUILT)))
            val changes = if (copy != null && copy.layout >= WorkingCopy.LAYOUT && !stale) runCatching { bundle?.changes()?.values?.sum() ?: wc.changes().count }.getOrNull() else null
            ApkWork(
                copy, stale, changes, built, stat(made(node, ApkWorkWords.tail(node.name, ApkWorkWords.SIGNED))),
                merged = if (bundle != null) stat(made(node, ApkWorkWords.MERGED)) else null,
            )
        }
        set(node) { found.copy(running = it.running, failed = it.failed, mergeSteps = it.mergeSteps) }
    }

    // ── the steps ───────────────────────────────────────────────────────────────────────────

    /**
     * A workspace made where the setting says. One made somewhere else before is deleted after,
     * apart from the step: in shared storage that is as slow as writing it was.
     */
    fun decompile(node: VNode): Unit = run(node, ApkStep.DECOMPILE, "Decompiling", { decompile(node) }) { id, report ->
        val was = copyOf(node)
        val home = WorkingCopy(graph.files.apkWorkHome(node.path))
        val apk = fileOf(node)
        if (isBundle(node)) {
            BundleCopy(home.dir).decompile(apk, readBundle(node).pieces, onProgress = report)
            // delete the old one, quietly
            if (was.dir != home.dir) scope.launch(Dispatchers.IO) { runCatching { was.delete() } }
            graph.ledger.landed(id, folder(node).toString(), listOf(folder(node).toString() to true))
            return@run "Decompiled ${node.name}"
        }
        // A manifest edited in the old way, kept in a copy of its own, is carried into the workspace.
        val edited = was.oldManifest(apk)
        home.decompile(apk, manifest = edited, onProgress = report)
        if (was.dir != home.dir) scope.launch(Dispatchers.IO) { runCatching { was.delete() } }
        graph.ledger.landed(id, folder(node).toString(), listOf(folder(node).toString() to true))
        "Decompiled ${node.name}"
    }

    /** What was changed in the workspace, back as it is in the APK; what was added, gone. */
    fun reset(node: VNode): Unit = run(node, ApkStep.RESET, "Resetting", { reset(node) }) { _, report ->
        val copy = copyOf(node)
        val apk = fileOf(node)
        val n = if (isBundle(node)) bundleCopyOf(node).reset(apk, report) else {
            copy.upgrade(apk, report)
            copy.reset(apk, report)
        }
        if (n == 0) "Nothing was changed in the workspace" else "Reset ${ApkWorkWords.files(n)} in the workspace"
    }

    /**
     * An APK built from the workspace and signed, saved where [save] says. [done] gets the APK as
     * it now is when it took the original's place, for the screen that showed the old one.
     */
    fun build(node: VNode, save: ApkSave, done: (VNode) -> Unit = {}): Unit =
        run(node, ApkStep.REBUILD, "Building", { build(node, save, done) }) { id, report ->
            if (isBundle(node)) return@run buildBundle(node, save, done, id, report)
            val copy = copyOf(node)
            val apk = fileOf(node)
            copy.upgrade(apk, report)
            val unsigned = File(copy.dir, WorkingCopy.META + "/unsigned.apk")
            try {
                copy.build(apk, unsigned, report)
                report("signing", (1 - ApkProgress.SIGN_SHARE).toFloat())
                val saved = save(node, unsigned, WorkingCopy.manifestOf(unsigned), save, id, report)
                if (save == ApkSave.Replace) {
                    // The workspace is what the APK now holds, so it has nothing changed against it.
                    copy.settle()
                    copy.follow(fileOf(saved))
                    withContext(Dispatchers.Main) { done(saved) }
                }
                copy.built(fileOf(saved))
                "Saved ${saved.name}"
            } finally {
                unsigned.delete()
            }
        }

    private suspend fun buildBundle(node: VNode, save: ApkSave, done: (VNode) -> Unit, id: Long, report: (String, Float?) -> Unit): String {
        val copy = bundleCopyOf(node)
        val sealed = File(copy.dir, WorkingCopy.META + "/built")
        try {
            copy.build(fileOf(node), sealed, sign, report).use { built ->
                val saved = place(node, save, id, report) { to -> sealed.copyTo(to, overwrite = true) }
                if (save == ApkSave.Replace) {
                    copy.adopt(built, fileOf(saved))
                    withContext(Dispatchers.Main) { done(saved) }
                }
                copy.built(fileOf(saved))
                return "Saved ${saved.name}"
            }
        } finally {
            sealed.delete()
        }
    }

    /** The bundle [node] signed again, with the main APK's manifest replaced by [manifest] when there is one. */
    private suspend fun resignBundle(node: VNode, manifest: ByteArray?, save: ApkSave, id: Long, report: (String, Float?) -> Unit): VNode {
        val dir = File(graph.app.cacheDir, "bundle-${System.nanoTime()}").apply { mkdirs() }
        try {
            val file = fileOf(node)
            // Its pieces on their way, and the bundle made from them, both there at once.
            check(dir.usableSpace > file.length() * 2) { "Not enough space on the phone: ${dev.niccc2007.filet.browser.humanSize(file.length() * 2)} needed." }
            val out = File(dir, "out")
            val copy = bundleCopyOf(node)
            val wasCurrent = copy.state()?.staleFor(file) == false
            BundleCopy.resign(file, readBundle(node).pieces, manifest, out, File(dir, "work"), sign, report).use { sealed ->
                val saved = place(node, save, id, report) { to -> out.copyTo(to, overwrite = true) }
                if (save == ApkSave.Replace && wasCurrent) {
                    runCatching { copy.takeManifests(sealed, fileOf(saved)) }.onFailure { FiletLog.w("apk", "workspace kept its manifest", it) }
                }
                return saved
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * [node] with [manifest] in place of its own manifest, signed and saved where [save] says: a
     * quick change that needs no workspace. A workspace there already keeps its own edits; when its
     * manifest wasn't edited and the APK is replaced, it takes the new one.
     */
    fun saveManifest(node: VNode, manifest: String, save: ApkSave, done: (VNode) -> Unit = {}, then: (() -> Unit)? = null): Unit =
        run(node, ApkStep.MANIFEST, "Saving", { saveManifest(node, manifest, save, done, then) }) { id, report ->
            if (isBundle(node)) {
                val saved = resignBundle(node, encodeManifest(manifestFile(node), manifest), save, id, report)
                withContext(Dispatchers.Main) {
                    then?.invoke()
                    if (save == ApkSave.Replace) done(saved)
                }
                return@run "Saved ${saved.name}"
            }
            val apk = fileOf(node)
            val bytes = encodeManifest(apk, manifest)
            val unsigned = File(graph.app.cacheDir, "manifest-${System.nanoTime()}.apk")
            val copy = copyOf(node)
            val wasCurrent = copy.state()?.let { it.decompiled && !it.staleFor(apk) } == true
            try {
                WorkingCopy.withManifest(apk, bytes, unsigned)
                val saved = save(node, unsigned, bytes, save, id, report)
                if (save == ApkSave.Replace) {
                    if (wasCurrent) runCatching { copy.takeManifest(fileOf(saved)) }.onFailure { FiletLog.w("apk", "workspace kept its manifest", it) }
                }
                withContext(Dispatchers.Main) {
                    then?.invoke()
                    if (save == ApkSave.Replace) done(saved)
                }
                "Saved ${saved.name}"
            } finally {
                unsigned.delete()
            }
        }

    fun sign(node: VNode): Unit = run(node, ApkStep.SIGN, "Signing", { sign(node) }) { id, report ->
        val apk = fileOf(node)
        val out = made(node, ApkWorkWords.tail(node.name, ApkWorkWords.SIGNED)) ?: throw IllegalStateException("There is no folder to put the result in.")
        if (isBundle(node)) return@run "Saved " + resignBundle(node, null, ApkSave.New(out.parent!!, out.name), id, report).name
        "Saved " + save(node, apk, WorkingCopy.manifestOf(apk), ApkSave.New(out.parent!!, out.name), id, report).name
    }

    // ── a bundle into one APK ───────────────────────────────────────────────────────────────

    private val _mergeAsk = MutableStateFlow<VNode?>(null)

    /** The bundle whose Merge question is up on its own screen ([MergeTool]). */
    val mergeAsk: StateFlow<VNode?> = _mergeAsk.asStateFlow()

    fun askMerge(node: VNode?) {
        _mergeAsk.value = node
    }

    /** What the bundle [node] holds, for this phone. Throws [BundleUnreadable] with why it can't be read. */
    suspend fun readBundle(node: VNode): AppBundle = withContext(Dispatchers.IO) {
        BundleReader.Zipped(fileOf(node)).use { BundleReader.read(it, node.name, BundleReader.phone(graph.app)) }
    }

    /** Why [node] can't be merged from where it is, or null when it can. */
    fun mergeBlocked(node: VNode): String? =
        if (graph.vfs.osPath(node.path) == null) "Copy this bundle to the phone first. Filet can't merge one inside an archive or on a remote." else null

    /**
     * [node]'s pieces joined into one signed APK beside it: what this phone needs, or [all] of them.
     * The bundle is only read. Each step is one that really runs, in the order it runs in.
     */
    fun merge(node: VNode, all: Boolean): Unit = run(node, ApkStep.MERGE, "Merging", { merge(node, all) }) { id, _ ->
        fun now() = android.os.SystemClock.elapsedRealtime()
        val mine = kotlinx.coroutines.currentCoroutineContext()[Job]
        set(node) { it.copy(mergeSteps = AppSteps.plan(MERGE_STEPS)) }
        fun step(name: String) {
            mine?.ensureActive()
            set(node) { it.copy(mergeSteps = AppSteps.on(it.mergeSteps, name, now())) }
            graph.ledger.progress(id, null, name)
        }
        var said = 0L
        fun moved(name: String, done: Long, total: Long) {
            mine?.ensureActive()
            // Ten times a second is as fast as a bar is read; every buffer would redraw it thousands of times.
            if (now() - said < 100 && done < total) return
            said = now()
            graph.ledger.progress(id, AppWorkWords.fraction(done, total), name, doneBytes = done, totalBytes = total)
        }
        val out = made(node, ApkWorkWords.MERGED) ?: throw IllegalStateException("There is no folder to put the result in.")
        val dir = File(graph.app.cacheDir, "merge-${System.nanoTime()}")
        try {
            step(BundleMerge.READ)
            dir.mkdirs()
            val pieces = BundleReader.Zipped(fileOf(node)).use { source ->
                val bundle = BundleReader.read(source, node.name, BundleReader.phone(graph.app))
                val chosen = if (all) bundle.pieces else bundle.used
                val total = chosen.sumOf { it.size }
                // Unpacked, then written out, then signed beside the bundle: twice the size here at once.
                check(dir.usableSpace > total * 2) { "Not enough space on the phone: ${dev.niccc2007.filet.browser.humanSize(total * 2)} needed." }
                var done = 0L
                val buffer = ByteArray(256 * 1024)
                chosen.mapIndexed { i, p ->
                    File(dir, "$i.apk").also { to ->
                        source.open(p.entry).use { input ->
                            to.outputStream().use { o ->
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    o.write(buffer, 0, n)
                                    done += n
                                    moved(BundleMerge.READ, done, total)
                                }
                            }
                        }
                    }
                }
            }
            val unsigned = File(dir, "merged.apk")
            BundleMerge.merge(pieces, unsigned, object : BundleMerge.Watch {
                override fun step(name: String) = step(name)
                override fun wrote(done: Long, total: Long) = moved(BundleMerge.WRITE, done, total)
            })
            pieces.forEach { it.delete() }
            step(MERGE_SIGN)
            val saved = save(node, unsigned, WorkingCopy.manifestOf(unsigned), ApkSave.New(out.parent!!, out.name), id) { _, _ -> }
            step(MERGE_CHECK)
            if (graph.apkTools.installRead(saved.path) == null) {
                // half an apk is no apk
                runCatching { graph.vfs.delete(saved.path) }
                throw IllegalStateException("Android couldn't read the merged APK, so it wasn't kept.")
            }
            set(node) { it.copy(mergeSteps = AppSteps.ended(it.mergeSteps, now())) }
            "Saved ${saved.name}"
        } catch (e: CancellationException) {
            set(node) { it.copy(mergeSteps = emptyList()) }
            throw e
        } catch (e: Throwable) {
            val why = if (e is OutOfMemoryError) "This app needs more memory to merge than this phone gives an app." else e.message ?: e.javaClass.simpleName
            set(node) { it.copy(mergeSteps = AppSteps.failed(it.mergeSteps, now(), why)) }
            throw if (e is OutOfMemoryError) IllegalStateException(why) else e
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * [input] signed and saved where [to] says; the APK as it is there. A replace signs into a
     * hidden file beside the original, puts the original in the bin, then gives the new one its
     * name, so the original is never lost: a place with no bin refuses rather than deleting it.
     */
    private suspend fun save(
        node: VNode,
        input: File,
        manifest: ByteArray,
        to: ApkSave,
        id: Long,
        report: (String, Float?) -> Unit,
    ): VNode {
        // The minimum version as the APK now says it, which an edit may have just changed.
        val minSdk = runCatching { Arsc.alone { AndroidManifestBlock.load(manifest.inputStream()).minSdkVersion } }.getOrNull() ?: ApkSign.MIN_SDK
        return place(node, to, id, report) { sign(input, it, minSdk) }
    }

    /** What [write] makes, saved where [to] says; see [save]. */
    private suspend fun place(node: VNode, to: ApkSave, id: Long, report: (String, Float?) -> Unit, write: (File) -> Unit): VNode =
        when (to) {
            is ApkSave.New -> {
                val out = to.folder.child(to.name)
                val file = File(graph.vfs.osPath(out) ?: throw IllegalStateException("Filet can only save an APK on this phone's storage."))
                if (file.parentFile?.canWrite() != true) throw IllegalStateException("Filet can't save in this folder. Choose another one.")
                write(file)
                graph.ledger.landed(id, to.folder.toString(), listOf(out.toString() to false))
                graph.vfs.stat(out) ?: throw IllegalStateException("The APK wasn't saved.")
            }
            ApkSave.Replace -> {
                val apk = fileOf(node)
                val part = File(apk.parentFile, ".${apk.name}.filet-part")
                try {
                    write(part)
                    report("putting the original in the bin", null)
                    graph.bins.takeAside(node) ?: throw IllegalStateException("The original couldn't go to the bin, so nothing was replaced.")
                    val now = graph.vfs.rename(graph.files.vpath(part), node.name)
                    graph.ledger.landed(id, node.path.parent.toString(), listOf(now.path.toString() to false))
                    now
                } finally {
                    part.delete()
                }
            }
        }

    private fun run(
        node: VNode,
        step: ApkStep,
        title: String,
        again: () -> Unit,
        work: suspend (id: Long, report: (String, Float?) -> Unit) -> String,
    ) {
        if (job?.isActive == true) return
        _busyWith.value = node
        set(node) { it.copy(running = ApkWork.Run(step), failed = it.failed - step) }
        job = scope.launch {
            val id = graph.ledger.start(
                title, node.name,
                cancel = coroutineContext[Job],
                kind = JobKind.APK,
                from = key(node),
                runAgain = again,
            )
            set(node) { it.copy(running = it.running?.copy(row = id)) }
            try {
                val said = withContext(Dispatchers.IO) {
                    work(id) { words, fraction ->
                        set(node) { it.copy(running = it.running?.copy(words = words, fraction = fraction)) }
                        graph.ledger.progress(id, fraction, words)
                    }
                }
                graph.ledger.finish(id, said)
                ended(false, said)
                changed()
            } catch (e: CancellationException) {
                graph.ledger.cancel(id)
                throw e
            } catch (e: Throwable) {
                // Throwable, for the one that is not an exception: a dex too large for the memory
                // this phone gives an app.
                val why = if (e is OutOfMemoryError) "This APK needs more memory than this phone gives an app." else e.message ?: e.javaClass.simpleName
                FiletLog.w("apk", "$title ${node.name} failed", e)
                graph.ledger.fail(id, why)
                set(node) { it.copy(failed = it.failed + (step to why)) }
                ended(true, ApkWorkWords.couldNot(step))
            } finally {
                withContext(NonCancellable) {
                    runCatching { look(node) }
                    set(node) { it.copy(running = null) }
                    _busyWith.value = null
                }
            }
        }
    }

    /** Stops the step that is running. Assembling a dex can't be broken into, so that one ends first. */
    fun cancel() {
        _busyWith.value?.let { n -> set(n) { it.copy(running = it.running?.copy(stopping = true)) } }
        job?.cancel()
    }

    // ── where it is saved ───────────────────────────────────────────────────────────────────

    /** A build, or [node] with [manifest] in place of its own, waiting on where it is saved ([ApkSavePrompt]). */
    class SaveAsk(val node: VNode, val label: String, val manifest: String? = null, val then: (() -> Unit)? = null) {
        val building: Boolean get() = manifest == null
    }

    private val _asking = MutableStateFlow<SaveAsk?>(null)
    val asking: StateFlow<SaveAsk?> = _asking.asStateFlow()

    fun askBuild(node: VNode, label: String) {
        _asking.value = SaveAsk(node, label)
    }

    fun askManifest(node: VNode, label: String, manifest: String, then: () -> Unit) {
        _asking.value = SaveAsk(node, label, manifest, then)
    }

    fun answered() {
        _asking.value = null
    }

    /** A file named [name] is in [folder] already. */
    suspend fun taken(folder: VPath, name: String): Boolean = runCatching { graph.vfs.stat(folder.child(name)) != null }.getOrDefault(false)

    // ── the workspace ───────────────────────────────────────────────────────────────────────

    fun deleteCopy(node: VNode) {
        if (job?.isActive == true) return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { copyOf(node).delete() } }.onFailure { ended(true, it.message ?: "That could not be done.") }
            set(node) { it.copy(failed = emptyMap()) }
            look(node)
        }
    }

    /** A file a step made is being deleted: off the screen now, and back if it turns out to be there. */
    fun dropped(node: VNode, step: ApkStep) = set(node) {
        when (step) {
            ApkStep.SIGN -> it.copy(signed = null)
            ApkStep.MERGE -> it.copy(merged = null, mergeSteps = emptyList())
            else -> it.copy(built = null)
        }
    }

    // ── the manifest editor ─────────────────────────────────────────────────────────────────

    /** The APK's manifest as text, and the label it reads as when the label is a `@string`. */
    class ManifestOpened(val text: String, val strings: Map<String, String>)

    /**
     * One APK's codec, kept while its manifest is being edited: the Code tab is checked against it
     * on every pause in typing, and loading the resource table each time would be the whole cost.
     * Keyed by path and time, so an APK replaced meanwhile is loaded again.
     */
    private var codec: Pair<String, dev.niccc2007.filet.apk.manifest.ManifestCodec>? = null

    private fun <T> manifestCodec(apk: File, use: (dev.niccc2007.filet.apk.manifest.ManifestCodec) -> T): T = synchronized(this) {
        val key = apk.path + "@" + apk.lastModified()
        val c = codec?.takeIf { it.first == key }?.second ?: dev.niccc2007.filet.apk.manifest.ManifestCodec(apk).also {
            codec?.second?.let { old -> runCatching { old.close() } }
            codec = key to it
        }
        use(c)
    }

    /**
     * [text] encoded by the open editor's codec when it is this APK's, else by one loaded for this
     * save alone: a save asked for as the editor closes must not leave the APK loaded after it.
     */
    private fun encodeManifest(apk: File, text: String): ByteArray {
        val key = apk.path + "@" + apk.lastModified()
        synchronized(this) { codec?.takeIf { it.first == key }?.second?.let { return it.encode(text) } }
        return dev.niccc2007.filet.apk.manifest.ManifestCodec(apk).use { it.encode(text) }
    }

    /**
     * The APK whose manifest is [node]'s: itself, or a bundle's main APK, copied out for as long as
     * its manifest is being edited ([closeManifest]).
     */
    private suspend fun manifestFile(node: VNode): File {
        if (!isBundle(node)) return fileOf(node)
        val bundle = fileOf(node)
        val name = "${bundle.path.hashCode().toUInt()}-${bundle.length()}-${bundle.lastModified()}.apk"
        val to = File(mainApks, name)
        if (to.isFile) return to
        val base = readBundle(node).base
        val part = File(mainApks, "$name.${System.nanoTime()}.part").apply { parentFile?.mkdirs() }
        try {
            BundleReader.Zipped(bundle).use { z -> z.open(base.entry).use { from -> part.outputStream().use { from.copyTo(it) } } }
            check(part.renameTo(to) || to.isFile) { "The main APK in this bundle couldn't be read." }
        } finally {
            part.delete()
        }
        return to
    }

    private val mainApks get() = File(graph.app.cacheDir, "main-apks")

    suspend fun openManifest(node: VNode): ManifestOpened = withContext(Dispatchers.IO) {
        manifestCodec(manifestFile(node)) { c ->
            val text = c.decode(graph.app.cacheDir)
            val label = runCatching { dev.niccc2007.filet.apk.manifest.Manifest.of(text).label }.getOrNull()
            ManifestOpened(text, listOfNotNull(label?.let { l -> c.string(l)?.let { l to it } }).toMap())
        }
    }

    /** Why [text] can't be saved into [node], or null when it can: the encoder's own words. */
    suspend fun checkManifest(node: VNode, text: String): String? = withContext(Dispatchers.IO) {
        runCatching { manifestCodec(manifestFile(node)) { it.encode(text) } }.exceptionOrNull()?.let { e ->
            (e as? dev.niccc2007.filet.apk.manifest.XmlError)?.message ?: generateSequence(e) { it.cause }.last().message ?: e.toString()
        }
    }

    /** The editor closed: its APK need not stay loaded. */
    fun closeManifest() = synchronized(this) {
        codec?.second?.let { runCatching { it.close() } }
        codec = null
        // Not under a save still reading it: that one leaves it for the next close.
        if (job?.isActive != true) mainApks.deleteRecursively()
    }

    companion object {
        const val MERGE_SIGN = "Sign with Filet's key"
        const val MERGE_CHECK = "Check the new APK"

        /** What a merge does, in order: the join's own steps, then the signature and a read of the result. */
        val MERGE_STEPS = BundleMerge.STEPS + listOf(MERGE_SIGN, MERGE_CHECK)
    }
}
