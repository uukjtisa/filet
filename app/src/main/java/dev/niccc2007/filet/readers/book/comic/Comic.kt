package dev.niccc2007.filet.readers.book.comic

import android.os.StatFs
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.data.FiletStore
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.ops.ArchiveKeyring
import dev.niccc2007.filet.readers.page.DocBytes
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VfsException
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * A comic, whatever archive its pictures are in, as the one kind the book engine reads.
 *
 * A comic is a folder of pictures in an archive, and the engine knows only the zip kind. That one is
 * read where it lies, like any book. A RAR, a 7z, a tar or a locked zip goes through Filet's own
 * archive readers, and the engine is given a zip that doesn't exist ([StoredZip]), whose pages are
 * taken out as it asks for them ([ComicShelf]). Which it is goes by its first bytes and not its name:
 * a `.cbr` is often a zip somebody renamed.
 */
class Comic(private val graph: FiletGraph, private val node: VNode) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var shelf: ComicShelf? = null
    private var closed = false

    private val _trouble = MutableStateFlow<String?>(null)
    private val _slow = MutableStateFlow(false)

    /** Why it can't be opened, in words for the screen, or null. */
    val trouble: StateFlow<String?> = _trouble.asStateFlow()

    /** A page is taking long enough to say so. */
    val slow: StateFlow<Boolean> = _slow.asStateFlow()

    /** Found at the first read, on the thread that reads: listing a solid archive takes a moment. */
    private val found: Result<DocBytes> by lazy { runCatching { open() }.onFailure { said("the comic could not be opened", it) } }
    val bytes: DocBytes = DocBytes.late { found.getOrThrow() }

    private fun open(): DocBytes {
        if (plainZip()) {
            return DocBytes(if (node.size > 0) node.size else -1L) { from -> runBlocking(Dispatchers.IO) { if (from > 0) graph.vfs.openReadAt(node.path, from) else graph.vfs.openRead(node.path) } }
        }
        val file = runBlocking(Dispatchers.IO) { graph.localCopy.of(node) }
            ?: throw IOException("It's too large to open from there. Copy it to this phone first.")
        val archive = ArchiveProvider.mount(file.path)
        // Held from before its password is asked for until this is closed, or it would be asked for again.
        ArchiveKeyring.occupy(this, setOfNotNull(ArchiveKeyring.archiveOf(archive)))
        val pages = ComicPages.of(runBlocking { graph.archiveProvider.filesIn(archive) })
        if (pages.files.isEmpty()) throw IOException("There are no pictures in it.")
        // After the listing, which is what tells whether what comes out of it has to stay private.
        val folder = FiletStore.comicPages(graph.app, node.path, archive)
        val free = runCatching { StatFs(graph.app.cacheDir.path).availableBytes }.getOrDefault(MOST_KEPT)
        val made = ComicShelf(folder, pages, room = minOf(MOST_KEPT, free / 4)) { visit ->
            runBlocking { graph.archiveProvider.sweep(archive, "to read ${node.name}", visit) }
        }
        synchronized(lock) {
            if (closed) {
                made.close()
                // you closed it while i was reading. rude
                throw IOException("closed")
            }
            shelf = made
        }
        scope.launch { made.slow.collect { _slow.value = it } }
        val zip = StoredZip(pages.names.mapIndexed { i, name -> StoredZip.File(name, pages.files[i].size) }) { i -> told { made.page(i) } }
        return DocBytes(zip.length, zip::openAt)
    }

    /** A page that can't be had because the archive can't be read is a reason to say, not a blank page. */
    private fun told(page: () -> InputStream): InputStream = try {
        page()
    } catch (e: IOException) {
        said("a page could not be taken out of the comic", e)
        throw e
    }

    private fun said(what: String, e: Throwable) {
        if (synchronized(lock) { closed }) return
        FiletLog.w("reader", what, e)
        _trouble.value = words(e)
    }

    /** A zip with nothing locked in it: the engine's own kind. */
    private fun plainZip(): Boolean {
        val head = ByteArray(8)
        val n = runBlocking(Dispatchers.IO) { graph.vfs.openRead(node.path).use { s -> var at = 0; while (at < 8) { val r = s.read(head, at, 8 - at); if (r < 0) break; at += r }; at } }
        return isPlainZip(head, n)
    }

    override fun close() {
        val open = synchronized(lock) { closed = true; shelf }
        open?.close()
        scope.cancel()
        ArchiveKeyring.release(this)
    }

    companion object {
        /** The most the pages taken out of one comic may take while it is read. */
        const val MOST_KEPT = 256L * 1024 * 1024

        /** Whether these first [n] bytes begin a zip whose first file isn't locked. Pure. */
        fun isPlainZip(head: ByteArray, n: Int): Boolean =
            n >= 8 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte() && head[6].toInt() and 1 == 0

        /** What went wrong, for whoever is trying to read it. Pure. */
        fun words(e: Throwable): String {
            val said = generateSequence(e) { it.cause }.mapNotNull { it.message }.toList()
            return when {
                said.any { it.contains("ncrypt") } -> "It's locked with a password, and Filet can't open a locked RAR."
                e is VfsException.Unsupported || e is IOException -> said.firstOrNull().orEmpty().ifEmpty { "The file looks damaged or incomplete." }
                else -> "The file looks damaged or incomplete."
            }
        }
    }
}
