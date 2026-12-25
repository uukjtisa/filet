package dev.niccc2007.filet.playback.parts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.docs.SafeReplace
import dev.niccc2007.filet.docs.VfsSiblings
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.metadata.chapters.ChapterBytes
import dev.niccc2007.filet.metadata.chapters.ChapterPlan
import dev.niccc2007.filet.metadata.chapters.ChapterReader
import dev.niccc2007.filet.metadata.chapters.ChapterWriter
import dev.niccc2007.filet.playback.AudioCache
import dev.niccc2007.filet.stream.RangeReads
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.useWhole
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The chapters, favourite parts and last repeat of the film or song that is open: what its file has, what
 * was made here, and Save. One for both players, as [dev.niccc2007.filet.readers.marks.MarkPad] is one for
 * every reader. Everything made is kept at once, and goes into the file only when Save is pressed.
 */
@Stable
class PartPad internal constructor(private val vm: BrowserViewModel, val path: VPath, private val scope: CoroutineScope) {
    private val store = FiletApp.graphOf(vm.appContext).parts

    var book by mutableStateOf(PartBook())
        private set

    /** The chapters the file itself has. */
    var inFile by mutableStateOf<List<Chapter>>(emptyList())
        private set
    var ready by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set

    val chapters: List<ShownChapter> by derivedStateOf { book.shown(inFile) }
    val unsaved: Boolean get() = book.unsaved(inFile)

    /** Whether this kind of file can hold chapters at all. The rest keep them in Filet. */
    val canSave: Boolean = ChapterWriter.supports(path.name)

    internal suspend fun load() {
        book = withContext(Dispatchers.IO) { store.of(path) }
        ready = true
        // After the book: a slow drive keeps nobody from what was made here.
        inFile = withContext(Dispatchers.IO) {
            runCatching { withTimeoutOrNull(READ_MS) { vm.vfs.stat(path)?.let { reading(it) { b -> ChapterReader.read(b) } } } }
                .onFailure { FiletLog.w("chapters", "not read: ${it.javaClass.simpleName}") }.getOrNull()
        }.orEmpty()
    }

    /** [read] given the bytes of [node] where they lie. Nothing for an entry of an archive, which can't be read from its middle. */
    private fun <T> reading(node: VNode, read: (ChapterBytes) -> T): T? {
        if (node.size <= 0) return null
        vm.vfs.osPath(node.path)?.let { File(it) }?.takeIf { it.canRead() }?.let { f -> return RandomAccessFile(f, "r").use { read(FileBytes(it)) } }
        if (dev.niccc2007.filet.vfs.provider.ArchiveEdits.isMember(node.path)) return null
        return RangeReads(node.size) { at -> runBlocking { vm.vfs.openReadAt(node.path, at) } }.use { r -> read(DriveBytes(r, node.size)) }
    }

    private fun keep(next: PartBook) {
        if (next == book) return
        book = next
        store.put(path, next)
    }

    /** What Repeat a part begins with: the last one of this file, or the seconds from here. */
    fun part(at: Long, duration: Long): MediaPart? = book.last?.within(duration) ?: MediaPart.around(at, duration)

    fun last(p: MediaPart) = keep(book.copy(last = p.copy(name = "")))
    fun add(at: Long) {
        val n = book.own.count { it.name.startsWith(BOOKMARK) } + 1
        keep(book.added(at, "$BOOKMARK $n", inFile, "Start"))
    }

    fun rename(at: Long, name: String) = keep(book.renamed(at, name))
    fun remove(at: Long) = keep(book.without(at))

    /** [p] among the favourite parts or no longer, under the name of the chapter it begins in. */
    fun favourite(p: MediaPart) {
        val name = chapters.getOrNull(PartBook.chapterAt(chapters, p.from))?.name ?: "Part ${book.favourites.size + 1}"
        keep(book.favourited(p.copy(name = name)))
    }

    fun rename(p: MediaPart, name: String) = keep(book.partNamed(p, name))
    fun remove(p: MediaPart) { if (book.isFavourite(p)) keep(book.favourited(p)) }

    /** The chapters into a copy, once it is said where. */
    fun saveAs(durationMs: Long) {
        scope.launch {
            val node = withContext(Dispatchers.IO) { runCatching { vm.vfs.stat(path) }.getOrNull() } ?: return@launch vm.toast("This file isn't there any more.")
            vm.chooseSaveAs(node, node.extension) { save(it, durationMs) }
        }
    }

    /** The chapters into the file, or into a copy of it at [to]. */
    fun save(to: VPath?, durationMs: Long) {
        if (saving) return
        saving = true
        scope.launch {
            val want = book.toSave(inFile)
            val job = vm.ledger.start("Saving chapters", (to ?: path).name, kind = JobKind.SAVE)
            runCatching {
                // Not cut off by leaving the player: stopped half way, the file would be left under another name.
                withContext(NonCancellable) { write(want, to, durationMs) }
            }.onSuccess {
                vm.ledger.finish(job)
                if (to == null) {
                    inFile = want
                    keep(book.saved())
                }
                vm.refreshPanes()
            }.onFailure {
                FiletLog.w("chapters", "not saved: ${it.javaClass.simpleName}")
                val why = if (it is Refused) it.message.orEmpty() else "Could not save: " + dev.niccc2007.filet.ops.FileOperations.readable(it)
                vm.ledger.fail(job, why)
                vm.toast(why)
            }
            saving = false
        }
    }

    private class Refused(why: String) : Exception(why)

    private suspend fun write(want: List<Chapter>, to: VPath?, durationMs: Long) = withContext(Dispatchers.IO) {
        val vfs = vm.vfs
        val node = vfs.stat(path) ?: throw Refused("This file isn't there any more.")
        val plan = reading(node) { ChapterWriter.plan(it, want, durationMs) } ?: throw Refused("This file can't be read from here.")
        if (plan is ChapterPlan.No) throw Refused(plan.why)
        val holds: (ChapterBytes) -> Unit = { b -> check(ChapterReader.read(b).size == want.size) { "The new copy did not hold the chapters, so the original was kept." } }
        val os = vfs.osPath(path)?.let { File(it) }
        // What was measured for a song is kept under its length and its last bytes, which this changes.
        val before = if (to == null) soundKey(os) else null
        if (to == null && plan is ChapterPlan.Append && os != null && os.canWrite()) {
            InPlace.append(os, plan, holds)
            return@withContext AudioCache.carryOver(vm.appContext, before, soundKey(os))
        }
        val target = to ?: path
        val folder = target.parent ?: throw Refused("There is no folder to save in.")
        val size = ChapterCopy.size(node.size, plan)
        val copy: (OutputStream) -> Boolean = { out -> runBlocking { vfs.openRead(path) }.use { ChapterCopy.write(it, plan, out) }; true }
        if (vfs.stat(target) != null) {
            // Read back for its length only: the chapters are read where a file can be read from its middle, below.
            SafeReplace.replaceStreamed(VfsSiblings(vfs, folder), target.name, copy) { back -> check(ChapterCopy.count(back) == size) { "The new copy came out short, so the original was kept." } }
            if (to == null) AudioCache.carryOver(vm.appContext, before, soundKey(os))
        } else {
            vfs.openWrite(target).useWhole { copy(it) }
            if (vfs.stat(target)?.size != size) { runCatching { vfs.delete(target) }; error("The copy came out short.") }
        }
    }

    private fun soundKey(file: File?): String? = file?.takeIf { it.canRead() }?.let { AudioCache.keyFor(vm.appContext, android.net.Uri.fromFile(it)) }

    private class FileBytes(private val f: RandomAccessFile) : ChapterBytes {
        override val size: Long = f.length()
        override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
            if (at < 0 || at >= size || length <= 0) return 0
            f.seek(at)
            return f.read(into, offset, length).coerceAtLeast(0)
        }
    }

    /** A drive's file by the block: containers are read a few bytes here and there, and each ask is a round trip. */
    private class DriveBytes(private val reads: RangeReads, override val size: Long) : ChapterBytes {
        private val kept = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = this.size > 24
        }

        override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int {
            if (at < 0 || at >= size || length <= 0) return 0
            val base = at - at % BLOCK
            val block = kept.getOrPut(base) {
                val b = ByteArray(minOf(BLOCK, size - base).toInt())
                val n = reads.read(base, b, b.size)
                if (n == b.size) b else b.copyOf(n.coerceAtLeast(0))
            }
            val from = (at - base).toInt()
            val n = minOf(length, block.size - from)
            if (n <= 0) return 0
            block.copyInto(into, offset, from, from + n)
            return n
        }
    }

    private companion object {
        const val BOOKMARK = "Bookmark"
        const val READ_MS = 12_000L
        const val BLOCK = 64L * 1024
    }
}

/** A copy of a file with a [ChapterPlan] carried out on the way, for where the file can't be changed in its place. */
internal object ChapterCopy {
    fun size(was: Long, plan: ChapterPlan): Long = when (plan) {
        is ChapterPlan.Append -> was + plan.tail.size
        is ChapterPlan.Front -> was - plan.skip + plan.head.size
        is ChapterPlan.No -> was
    }

    fun write(from: InputStream, plan: ChapterPlan, out: OutputStream) {
        val buf = ByteArray(128 * 1024)
        var at = 0L
        if (plan is ChapterPlan.Front) {
            out.write(plan.head)
            while (at < plan.skip) {
                val n = from.read(buf, 0, minOf(buf.size.toLong(), plan.skip - at).toInt())
                if (n < 0) throw java.io.EOFException()
                at += n
            }
        }
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            if (plan is ChapterPlan.Append) for (i in plan.patch.indices) (plan.patchAt + i - at).let { if (it in 0 until n) buf[it.toInt()] = plan.patch[i] }
            out.write(buf, 0, n)
            at += n
        }
        if (plan is ChapterPlan.Append) out.write(plan.tail)
    }

    fun count(back: InputStream): Long {
        val buf = ByteArray(128 * 1024)
        var n = 0L
        while (true) n += back.read(buf).also { if (it < 0) return n }
    }
}

/** An [ChapterPlan.Append] made to the file where it lies: a film is not copied to be given a few names. */
internal object InPlace {
    /**
     * The new index after everything, on the disk, and only then the four bytes that put the old one out of
     * use. Stopped before those, the file plays as it did; anything that goes wrong is cut off again.
     */
    fun append(file: File, plan: ChapterPlan.Append, holds: (ChapterBytes) -> Unit) {
        RandomAccessFile(file, "rw").use { f ->
            val was = f.length()
            val old = ByteArray(plan.patch.size)
            f.seek(plan.patchAt)
            f.readFully(old)
            try {
                f.seek(was)
                f.write(plan.tail)
                f.fd.sync()
                f.seek(plan.patchAt)
                f.write(plan.patch)
                f.fd.sync()
                holds(object : ChapterBytes {
                    override val size = f.length()
                    override fun read(at: Long, into: ByteArray, offset: Int, length: Int): Int { if (at !in 0 until size || length <= 0) return 0; f.seek(at); return f.read(into, offset, length).coerceAtLeast(0) }
                })
            } catch (t: Throwable) {
                // The old index first, so that at no moment the file has none.
                runCatching { f.seek(plan.patchAt); f.write(old); f.fd.sync(); f.setLength(was) }
                throw t
            }
        }
    }
}

@Composable
fun rememberPartPad(vm: BrowserViewModel, path: VPath): PartPad {
    val scope = rememberCoroutineScope()
    val pad = remember(path) { PartPad(vm, path, scope) }
    LaunchedEffect(pad) { pad.load() }
    return pad
}
