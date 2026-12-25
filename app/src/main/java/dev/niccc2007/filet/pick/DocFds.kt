package dev.niccc2007.filet.pick

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.ops.FileOperations
import dev.niccc2007.filet.ops.uniqueChild
import dev.niccc2007.filet.stream.VfsFd
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * A file as the descriptor another app reads or writes, wherever the file really is.
 *
 * Reading: the file itself when it is on this phone, otherwise a descriptor that reads the drive
 * at whatever position it is asked for ([VfsFd]), so a video on a network drive can be skipped
 * through and nothing is copied first. A Locker file's bytes stay sealed on disk, and its reader
 * is cut when the Locker locks, as every reader of it is.
 *
 * Writing anything but a file on this phone goes to a copy first and is sent when the app closes
 * it. An app that stops halfway leaves the file on the drive as it was, and an app that writes
 * out of order, as a zip or a document editor does, works on a drive that only takes a stream.
 */
internal class DocFds(private val context: Context, private val graph: FiletGraph) {

    fun open(path: VPath, mode: String, saved: (VPath) -> Unit): ParcelFileDescriptor {
        val bits = ParcelFileDescriptor.parseMode(mode)
        val writes = 'w' in mode
        val here = if (LockerPaths.isPrivate(path)) null else graph.vfs.osPath(path)?.let(::File)
        return when {
            !writes && here != null -> ParcelFileDescriptor.open(here, bits)
            !writes -> VfsFd.open(context, graph.vfs, path) ?: throw FileNotFoundException("${path.name} can't be opened")
            here != null -> ParcelFileDescriptor.open(here, bits, Handler(closing.looper)) {
                graph.wrote(listOf(path))
                saved(path)
            }
            else -> writing(path, mode, bits, saved)
        }
    }

    private fun writing(path: VPath, mode: String, bits: Int, saved: (VPath) -> Unit): ParcelFileDescriptor {
        val locker = LockerPaths.idOf(path)?.let { graph.lockers.of(it) }
        // A Locker's plain copy goes only where the Locker itself keeps one, which a lock wipes.
        val held = if (locker != null) graph.lockers.holdFor(listOf(path)) ?: throw FileNotFoundException(LOCKED) else null
        val dir = (locker?.scratch ?: File(context.filesDir, FOLDER)).apply { mkdirs() }
        val copy = File.createTempFile("save", ".part", dir)
        try {
            // "w" alone starts the file again, as it does on a plain file; anything else adds to
            // or edits what is there, so that has to be in the copy first.
            if (bits and ParcelFileDescriptor.MODE_TRUNCATE == 0 && mode != "w") {
                runBlocking {
                    withContext(Dispatchers.IO) { graph.vfs.openRead(path).use { i -> copy.outputStream().use { i.copyTo(it) } } }
                }
            }
            return ParcelFileDescriptor.open(copy, bits, Handler(closing.looper)) { e ->
                graph.scope.launch(Dispatchers.IO) {
                    try {
                        // A descriptor handed on to native code no longer says when it is closed.
                        if (e is ParcelFileDescriptor.FileDescriptorDetachedException) settled(copy)
                        // detached is fine. dead is not
                        if (e == null || e is ParcelFileDescriptor.FileDescriptorDetachedException) send(copy, path, sealed = locker != null)
                        else FiletLog.w("picker", "the app writing ${path.name} stopped halfway; nothing sent")
                        saved(path)
                    } finally {
                        copy.delete()
                        held?.close()
                    }
                }
            }
        } catch (t: Throwable) {
            copy.delete()
            held?.close()
            throw if (t is FileNotFoundException) t else FileNotFoundException(FileOperations.readable(t))
        }
    }

    /** Waits until [copy] has stopped growing. */
    private suspend fun settled(copy: File) {
        var before = -1L to -1L
        while (true) {
            delay(SETTLE_MS)
            val now = copy.length() to copy.lastModified()
            if (now == before) return
            before = now
        }
    }

    /**
     * Sends the finished copy to where it belongs, as a line in Activity. The app that saved it
     * has already been told it worked, so a drive that will not take it is tried again, and then
     * the file is put in Download rather than lost - never a Locker's, which only says it failed.
     */
    private suspend fun send(copy: File, path: VPath, sealed: Boolean) {
        val id = graph.ledger.start(
            "Saving ${path.name}",
            path.parent?.name.orEmpty(),
            source = "File picker",
            cancel = currentCoroutineContext()[kotlinx.coroutines.Job],
            opened = path.parent?.toString().orEmpty(),
            kind = JobKind.SAVE,
        )
        var why: Throwable? = null
        // try, wait, try, wait, sulk
        for (wait in WAITS_MS) {
            delay(wait)
            why = runCatching {
                graph.vfs.openWriteSized(path, copy.length()).useWhole { out -> copy.inputStream().use { it.copyTo(out) } }
            }.exceptionOrNull()
            if (why == null) break
            if (why is kotlinx.coroutines.CancellationException) throw why
        }
        if (why == null) {
            graph.wrote(listOf(path))
            graph.ledger.finish(id, "Saved")
            return
        }
        FiletLog.e("picker", "could not save ${path.name}", why)
        val kept = if (sealed) null else runCatching { keep(copy, path.name) }.getOrNull()
        graph.ledger.fail(id, FileOperations.readable(why) + if (kept != null) ". Kept in Download as $kept" else "")
    }

    private suspend fun keep(copy: File, name: String): String = withContext(Dispatchers.IO) {
        val dir = VPath.of("local", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path)
        val to = graph.vfs.uniqueChild(dir, name)
        graph.vfs.openWrite(to).useWhole { out -> copy.inputStream().use { it.copyTo(out) } }
        graph.wrote(listOf(to))
        to.name
    }

    companion object {
        const val LOCKED = "The Locker is locked"
        private const val FOLDER = "picker-saves"
        private const val SETTLE_MS = 1_500L
        private val WAITS_MS = longArrayOf(0L, 2_000L, 8_000L)
        private val closing by lazy { HandlerThread("picker-saves").apply { start() } }

        /** Copies left by a process that ended mid-save. Their apps are gone too. */
        fun sweep(context: Context) {
            File(context.filesDir, FOLDER).listFiles()?.forEach { it.delete() }
        }
    }
}
