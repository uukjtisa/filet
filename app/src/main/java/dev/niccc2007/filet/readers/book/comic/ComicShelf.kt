package dev.niccc2007.filet.readers.book.comic

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The pages of a comic taken out of its archive as they are needed, and kept for a while.
 *
 * A RAR or a 7z is usually solid: page 90 can only be unpacked after the 89 before it. Opening the
 * archive for each page would do that again and again, so one thread goes through it front to back,
 * keeps every page it passes, and rests a few pages past the last one asked for. A page is waited for
 * only while it hasn't been passed, and the archive is begun again only for one that was passed and
 * has since been let go.
 *
 * @param folder its own, deleted with everything in it by [close].
 * @param room the most the pages kept may take. The ones furthest from the reader go first.
 * @param sweep hands over every file in the archive in turn: see `ArchiveProvider.sweep`.
 */
class ComicShelf(
    private val folder: File,
    private val pages: ComicPages,
    private val room: Long,
    private val ahead: Int = AHEAD,
    private val sweep: ((String, InputStream?, Throwable?) -> Boolean) -> Unit,
) : Closeable {

    private val lock = Object()
    private val ranks = HashMap<String, Int>().also { m -> pages.files.forEachIndexed { i, f -> m.putIfAbsent(f.name, i) } }
    private val spot = IntArray(pages.files.size).also { s -> pages.order.forEachIndexed { at, i -> s[i] = at } }
    private val kept = HashMap<Int, Long>()
    private val lost = HashSet<Int>()
    private val asked = ArrayList<Int>()
    private var last = 0
    private var closed = false
    private var worker: Thread? = null
    private var trouble: Throwable? = null

    private val _slow = MutableStateFlow(false)

    /** A page is taking long enough to say so. */
    val slow: StateFlow<Boolean> = _slow.asStateFlow()

    /** The bytes of page [i], waited for. One the archive lost is empty: that page is blank and the rest are not. */
    fun page(i: Int): InputStream = synchronized(lock) {
        asked += i
        last = i
        lock.notifyAll()
        val since = System.nanoTime()
        try {
            while (true) {
                if (closed) throw IOException("closed")
                if (i in kept) return FileInputStream(fileOf(i))
                if (i in lost) return ByteArrayInputStream(ByteArray(0))
                trouble?.let { throw IOException(it.message, it) }
                if (worker == null) worker = Thread(::work, "comic-pages").also { it.start() }
                // tell them something so they don't think it froze
                lock.wait(SAY_MS)
                if ((System.nanoTime() - since) / 1_000_000 >= SAY_MS) _slow.value = true
            }
            @Suppress("UNREACHABLE_CODE")
            error("")
        } finally {
            asked.remove(i)
            if (asked.isEmpty()) _slow.value = false
        }
    }

    private fun fileOf(i: Int) = File(folder, "$i")

    private fun missing(): List<Int> = asked.filter { it !in kept && it !in lost }

    // rar files can go to hell
    private fun work() {
        try {
            folder.mkdirs()
            while (true) {
                // nothing to do. wait for someone to turn a page
                synchronized(lock) { while (!closed && missing().isEmpty()) lock.wait() }
                if (closed) return
                val seen = HashSet<Int>()
                if (pass(seen)) synchronized(lock) {
                    // It has been through all of it: what is wanted and wasn't there is nowhere. One that was there,
                    // was let go of, and is asked for just as it ends is taken out again, or it stayed blank for good.
                    lost += missing().filter { it !in seen }
                    lock.notifyAll()
                }
            }
        } catch (e: Throwable) {
            synchronized(lock) { if (!closed) trouble = e; lock.notifyAll() }
        } finally {
            // you closed it. throw it all out
            folder.deleteRecursively()
        }
    }

    /** Once through the archive, noting the pages [seen]. False when it was left early, to begin again or to stop. */
    private fun pass(seen: MutableSet<Int>): Boolean {
        var whole = true
        var broke: Throwable? = null
        var any = false
        sweep { name, bytes, failed ->
            if (name.isEmpty()) {
                broke = failed
                return@sweep false
            }
            val i = ranks[name] ?: return@sweep true
            if (!wait(i)) {
                whole = false
                return@sweep false
            }
            any = true
            seen += i
            if (synchronized(lock) { i in kept }) return@sweep true
            keep(i, bytes)
            true
        }
        // An archive that can't be read at all is trouble; one that breaks off keeps what came before.
        broke?.let { if (!any) throw it }
        return whole
    }

    /** Rests until page [i] is near enough to what is wanted. False when it has to begin again, or stop. */
    private fun wait(i: Int): Boolean = synchronized(lock) {
        // page 90 needs the 89 before it. who designed this
        while (true) {
            if (closed) return false
            val want = missing()
            if (want.any { it < i }) return false
            if (i <= (want.maxOrNull() ?: last) + ahead) return true
            lock.wait()
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }

    private fun keep(i: Int, bytes: InputStream?) {
        val most = pages.files[i].size
        val part = File(folder, "part")
        var size = 0L
        // Broken half way, a picture is shown as far as it goes.
        try {
            if (bytes != null) part.outputStream().use { out ->
                val b = ByteArray(64 * 1024)
                while (size < most) {
                    val n = bytes.read(b, 0, minOf(b.size.toLong(), most - size).toInt())
                    if (n < 0) break
                    out.write(b, 0, n)
                    size += n
                }
            }
        } catch (e: IOException) {
            if (size == 0L && e.message?.contains("ncrypt") == true) throw e
        }
        synchronized(lock) {
            if (size > 0 && part.renameTo(fileOf(i))) {
                kept[i] = size
                for (gone in toDrop(kept, spot, last, asked.toSet() + i, room)) {
                    kept.remove(gone)
                    // One being read stays readable until it is closed.
                    fileOf(gone).delete()
                }
            } else lost += i
            lock.notifyAll()
        }
    }

    /** Lets the archive go and deletes every page taken out of it. */
    override fun close() {
        val running = synchronized(lock) {
            closed = true
            lock.notifyAll()
            worker
        }
        // The worker deletes the folder as it leaves, so nothing is written into it afterwards.
        if (running == null) folder.deleteRecursively() else running.interrupt()
    }

    companion object {
        /** How many pages past the last one asked for are taken out at once. */
        const val AHEAD = 8

        /** How long a page may take before the wait is shown. */
        const val SAY_MS = 500L

        /**
         * Which of the pages [kept] (their sizes) to let go of so the rest fit in [room]: the ones
         * furthest from page [at] in reading order, and never one of [held].
         *
         * @param spot each page's place in reading order.
         */
        fun toDrop(kept: Map<Int, Long>, spot: IntArray, at: Int, held: Set<Int>, room: Long): List<Int> {
            var total = kept.values.sum()
            if (total <= room) return emptyList()
            val out = ArrayList<Int>()
            for (i in kept.keys.filter { it !in held }.sortedByDescending { abs(spot[it] - spot[at]) }) {
                if (total <= room) break
                out += i
                total -= kept.getValue(i)
            }
            return out
        }
    }
}
