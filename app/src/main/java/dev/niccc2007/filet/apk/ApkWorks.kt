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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** What can be done with an APK's insides, in the order it is done. */
enum class ApkStep { DECOMPILE, MANIFEST, REBUILD, SIGN }

/** What has been made from one APK, and what is being made now. */
data class ApkWork(
    val copy: WorkingCopy.State? = null,
    /** The APK was replaced since the working copy was made. */
    val stale: Boolean = false,
    /** The APK built from the working copy, while it is there. */
    val rebuilt: VNode? = null,
    /** The signed copy of this APK, while it is there. */
    val signed: VNode? = null,
    val running: Run? = null,
    val failed: Map<ApkStep, String> = emptyMap(),
) {
    /** @param fraction how far through, or null before the first report. */
    data class Run(val step: ApkStep, val words: String = "", val fraction: Float? = null, val stopping: Boolean = false)
}

/**
 * Editing an APK and building it again: the one owner of its steps.
 *
 * Everything the screen shows is read off the disk by [look] (the working copy, the APK built from
 * it, the signed copy), so it is the same after Filet is closed and opened. One step runs at a time
 * for the whole app, because assembling one large dex can already take most of the memory there is.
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

    /** The folder the working copy is in. */
    fun folder(node: VNode): VPath = graph.files.vpath(graph.files.apkWorkDir(node.path))

    /** Why none of this can be done to [node], or null when it can. */
    fun blocked(node: VNode): String? = when {
        BundleRoute.isBundle(node.name) -> "A bundle holds several APKs. Extract it, then open the base APK."
        graph.vfs.osPath(node.path) == null -> "Only APKs on this phone's storage, not inside an archive or on a remote"
        else -> null
    }

    private fun fileOf(node: VNode): File =
        File(graph.vfs.osPath(node.path) ?: throw IllegalStateException("Only APKs on this phone's storage can be worked on."))

    private fun made(node: VNode, tail: String): VPath? = node.path.parent?.child(ApkWorkWords.stem(node.name) + tail)

    /** The folders working copies are kept in, as plain paths: one for each place the setting allows. */
    fun roots(): List<String> = graph.files.apkWorkRoots().map { it.absolutePath.replace(File.separatorChar, '/') }

    /**
     * The APK whose working copy is the folder at [root], read off the disk and looked at, or
     * null when the folder holds no working copy. [Found.apk] is null when that APK is gone.
     */
    suspend fun copyAt(root: String): Found? = withContext(Dispatchers.IO) {
        val dir = File(root)
        val state = WorkingCopy(dir).state() ?: return@withContext null
        val apk = runCatching { graph.vfs.stat(graph.files.vpath(File(state.source))) }.getOrNull()
        val dexes = dir.listFiles { f -> f.isDirectory && WorkingCopy.isSmaliDir(f.name) }.orEmpty().map { it.name }
        Found(ApkWorkWords.stem(File(state.source).name), apk, WorkingCopy.sortedSmali(dexes))
    }.also { f -> f?.apk?.let { look(it) } }

    /** A working copy's folder, as [copyAt] found it: its APK's name, the APK, its code folders in order. */
    class Found(val name: String, val apk: VNode?, val smali: List<String>)

    /** Reads what is there for [node] off the disk. */
    suspend fun look(node: VNode) {
        if (blocked(node) != null) return
        val found = withContext(Dispatchers.IO) {
            val copy = copyOf(node).state()
            suspend fun there(tail: String) = made(node, tail)?.let { runCatching { graph.vfs.stat(it) }.getOrNull() }
            ApkWork(copy, copy?.staleFor(fileOf(node)) == true, there(ApkWorkWords.BUILT), there(ApkWorkWords.SIGNED))
        }
        set(node) { found.copy(running = it.running, failed = it.failed) }
    }

    // ── the steps ───────────────────────────────────────────────────────────────────────────

    /**
     * A copy made where the setting says, and a copy made somewhere else before moves there as it
     * is decompiled again, keeping its manifest edits. The old one is deleted after, apart from the
     * step: in shared storage that is as slow as writing it was.
     */
    fun decompile(node: VNode): Unit = run(node, ApkStep.DECOMPILE, "Decompiling", { decompile(node) }) { id, report ->
        val was = copyOf(node)
        val home = WorkingCopy(graph.files.apkWorkHome(node.path))
        home.decompile(fileOf(node), carry = was, onProgress = report)
        if (was.dir != home.dir) scope.launch(Dispatchers.IO) { runCatching { was.delete() } }
        graph.ledger.landed(id, folder(node).toString(), listOf(folder(node).toString() to true))
        "Decompiled ${node.name}"
    }

    fun rebuild(node: VNode): Unit = run(node, ApkStep.REBUILD, "Rebuilding", { rebuild(node) }) { id, report ->
        val copy = copyOf(node)
        val apk = fileOf(node)
        val unsigned = File(copy.dir, WorkingCopy.META + "/unsigned.apk")
        try {
            copy.build(apk, unsigned, report)
            report("signing", (1 - ApkProgress.SIGN_SHARE).toFloat())
            sign(node, unsigned, copy.readManifest(apk), ApkWorkWords.BUILT, id)
        } finally {
            unsigned.delete()
        }
    }

    /**
     * The rebuilt APK put in [node]'s place: the original into the bin first, so Replace never loses
     * it, then the rebuild renamed to its name. A place with no bin refuses rather than deleting
     * the original. [done] gets the APK as it now is, for the screen that showed the old one.
     */
    fun replaceOriginal(node: VNode, done: (VNode) -> Unit): Unit =
        run(node, ApkStep.REBUILD, "Replacing", { replaceOriginal(node, done) }) { _, report ->
            val built = made(node, ApkWorkWords.BUILT) ?: throw IllegalStateException("There is no rebuilt APK beside this one.")
            graph.vfs.stat(built)
            report("putting the original in the bin", null)
            graph.bins.takeAside(node)
                ?: throw IllegalStateException("The original couldn't go to the bin, so nothing was replaced.")
            val now = graph.vfs.rename(built, node.name)
            copyOf(now).follow(fileOf(now))
            withContext(Dispatchers.Main) { done(now) }
            "Replaced ${node.name} with the rebuild"
        }

    fun sign(node: VNode): Unit = run(node, ApkStep.SIGN, "Signing", { sign(node) }) { id, _ ->
        val apk = fileOf(node)
        sign(node, apk, copyOf(node).manifestOf(apk), ApkWorkWords.SIGNED, id)
    }

    /** [input] signed as a new file beside [node], and what to say about it. */
    private fun sign(node: VNode, input: File, manifest: ByteArray, tail: String, id: Long): String {
        val out = made(node, tail) ?: throw IllegalStateException("There is no folder to put the result in.")
        val file = File(graph.vfs.osPath(out) ?: throw IllegalStateException("The result can't be saved beside this APK."))
        if (file.parentFile?.canWrite() != true) {
            throw IllegalStateException("Filet can't save in this folder. Copy the APK somewhere else and open it there.")
        }
        // The minimum version as the APK now says it, which an edit may have just changed.
        val minSdk = runCatching { AndroidManifestBlock.load(manifest.inputStream()).minSdkVersion }.getOrNull() ?: ApkSign.MIN_SDK
        ApkSign.sign(graph.signingKeys.filets(), input, file, minSdk)
        graph.ledger.landed(id, node.path.parent.toString(), listOf(out.toString() to false))
        return "Saved ${out.name}"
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

    // ── the working copy ────────────────────────────────────────────────────────────────────

    fun deleteCopy(node: VNode) = change(node) { copyOf(node).delete() }

    fun undoManifest(node: VNode) = change(node) { copyOf(node).undoManifest(fileOf(node)) }

    private fun change(node: VNode, what: () -> Unit) {
        if (job?.isActive == true) return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching(what) }.onFailure { ended(true, it.message ?: "That could not be done.") }
            set(node) { it.copy(failed = emptyMap()) }
            look(node)
        }
    }

    /** A file a step made is being deleted: off the screen now, and back if it turns out to be there. */
    fun dropped(node: VNode, step: ApkStep) =
        set(node) { if (step == ApkStep.SIGN) it.copy(signed = null) else it.copy(rebuilt = null) }

    suspend fun readManifest(node: VNode): AndroidManifestBlock = withContext(Dispatchers.IO) {
        AndroidManifestBlock.load(copyOf(node).readManifest(fileOf(node)).inputStream())
    }

    suspend fun writeManifest(node: VNode, manifest: AndroidManifestBlock) {
        withContext(Dispatchers.IO) {
            manifest.refresh()
            val bytes = ByteArrayOutputStream().also { manifest.writeBytes(it) }.toByteArray()
            copyOf(node).writeManifest(fileOf(node), bytes)
        }
        look(node)
    }
}
