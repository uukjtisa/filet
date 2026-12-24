package dev.niccc2007.filet.desktop.index

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.webdav.Hive
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * The list of this PC's files that other devices keep a copy of, as a log on the disk: a line for each
 * file that came, changed or went, each with the next number. "What changed after N" is then only
 * reading on from N, and a copy broken off half way goes on where it stopped.
 *
 * The names stay on the disk. In memory each file is 21 bytes, found by a hash of its path, so that
 * a quarter of a million cost ten megabytes in a process that was made small on purpose.
 *
 * Nothing written is ever changed. A line that was cut off by a crash is dropped when it is read
 * again. When more lines are out of date than not, the log is written anew with the numbers it had.
 * Removals are kept through that, since a copy that was away has to hear of them. When there are too
 * many, they are dropped and the list becomes another one ([epoch]), which every copy then takes anew.
 */
internal class HiveList(private val dir: File, private val now: () -> Long = System::currentTimeMillis) : AutoCloseable {
    private val file = File(dir, NAME)
    private val lock = Object()

    var epoch = ""
        private set
    private var last = 0L
    private var told = 0L

    private var lines = 0

    /** How many of them are removals. */
    private var goners = 0
    private var out: RandomAccessFile? = null
    private var end = 0L
    private val pending = java.io.ByteArrayOutputStream()

    /** Every 256th line's number and place, to start reading near a number. */
    private val markNo = ArrayList<Long>()
    private val markAt = ArrayList<Long>()

    private var files = Paths()
    private var turn: Byte = 0

    /** What went a moment ago, by its size and date: a file that comes with the same was moved or renamed, and isn't new. */
    private val lately = HashMap<Int, Int>()
    private var latelyAt = 0L

    init { synchronized(lock) { open() } }

    val size: Int get() = synchronized(lock) { files.size }
    val bytes: Long get() = file.length()

    // ── writing ──

    /** A file as it is now. [first]: this is the first reading of its folder, so its own dates say how new it is. */
    fun put(path: String, size: Long, mtime: Long, created: Long, first: Boolean): Boolean = synchronized(lock) {
        val key = hash(path)
        val at = files.find(key)
        val stamp = if (size == FOLDER) A_FOLDER else stamp(size, mtime)
        if (at >= 0) {
            files.turn[at] = turn
            // A folder's own date changes with every file in it, and is news to nobody.
            if (files.stamp[at] == stamp) return false
        }
        // Changed is not new: it keeps the day it was first seen.
        val moved = if (at < 0 && !first && now() - latelyAt < MOVE_MS) lately.remove(stamp) else null
        val added = if (at >= 0) files.added[at] * 1_000L else if (moved != null) moved * 1_000L else if (first) maxOf(mtime, created).coerceAtMost(now()) else now()
        val no = line(ROW, path, size, mtime, added)
        files.set(key, stamp, (added / 1_000).toInt(), no.toInt(), turn)
        true
    }

    fun gone(path: String): Boolean = synchronized(lock) {
        val at = files.find(hash(path))
        if (at < 0) return false
        if (now() - latelyAt >= MOVE_MS || lately.size >= MOST_LATELY) lately.clear()
        latelyAt = now()
        lately[files.stamp[at]] = files.added[at]
        files.remove(hash(path))
        line(GONE, path, 0, 0, 0)
        true
    }

    /** Whether the folder at [path] is known, which then counts as named in this reading. */
    fun keepFolder(path: String): Boolean = synchronized(lock) {
        val at = files.find(hash(path))
        if (at < 0 || files.stamp[at] != A_FOLDER) return false
        files.turn[at] = turn
        true
    }

    fun isFolder(path: String): Boolean = synchronized(lock) { files.find(hash(path)).let { it >= 0 && files.stamp[it] == A_FOLDER } }

    fun has(path: String): Boolean = synchronized(lock) { files.find(hash(path)) >= 0 }

    /** Begins a whole reading: what [put] doesn't name until [finish] is no longer there. */
    fun begin() = synchronized(lock) { turn = if (turn == Byte.MAX_VALUE) 1 else (turn + 1).toByte() }

    /**
     * Ends it. What lies under one of the folders [read] and wasn't named is gone, once [gone] agrees: a
     * reading taken in pages can miss a file that is still there. What none of the [shared] folders holds
     * any more goes too. A shared folder that couldn't be read, on a drive that is away, keeps its files:
     * dropped, they would all be new again on the day it comes back. A folder goes once nothing listed is in it.
     */
    fun finish(read: List<String>, shared: List<String>, gone: (String) -> Boolean) = drop(
        { path, at -> shared.none { under(it, path) } || files.turn[at] != turn && read.any { under(it, path) } },
    ) { path -> shared.none { under(it, path) } || isFolder(path) || gone(path) }

    /** The folders at [paths] went, with all they held. */
    fun goneUnder(paths: Collection<String>) { if (paths.isNotEmpty()) drop({ p, _ -> paths.any { under(it, p) } }) { true } }

    /** Drops what [maybe], asked with the list held, and [sure], asked without: that one may look at the disk for each. */
    private fun drop(maybe: (String, Int) -> Boolean, sure: (String) -> Boolean) {
        val some = ArrayList<String>()
        synchronized(lock) {
            flush()
            scan(0) { r -> if (r.kind == ROW) { val at = files.find(hash(r.path)); if (at >= 0 && files.no[at] == r.no.toInt() && maybe(r.path, at)) some += r.path }; true }
        }
        // A few at a time: others are waiting for their answers.
        some.filter(sure).chunked(500).forEach { few -> synchronized(lock) { few.forEach(::gone) } }
        commit()
    }

    /** What was written until now is there for everybody, and who waits for something new hears of it. */
    fun commit() = synchronized(lock) {
        flush()
        if (told == last) return@synchronized
        told = last
        if (goners > maxOf(files.size, MOST_GONE)) rewrite(forget = true)
        else if (lines - files.size - goners > files.size + 2_000) rewrite(forget = false)
        lock.notifyAll()
    }

    /** Deleted with everything in it. What comes after is another list. */
    fun clear() = synchronized(lock) {
        out?.close()
        out = null
        file.delete()
        open()
        lock.notifyAll()
    }

    // ── what the others ask ──

    fun since(root: VPath, epoch: String?, since: Long, limit: Int): Hive.Page = synchronized(lock) {
        val from = if (epoch != this.epoch || since > told) 0 else since
        val base = root.path
        val rows = ArrayList<Hive.Row>()
        val gone = ArrayList<String>()
        var cursor = from
        var more = false
        var read = 0
        scan(from) { r ->
            if (r.no > told) return@scan false
            // Many lines may belong to other shares: an answer is given after a while all the same.
            if (rows.size + gone.size >= limit || read++ >= MOST_READ) { more = true; return@scan false }
            cursor = r.no
            if (under(base, r.path)) {
                val at = files.find(hash(r.path))
                // Only a line that still holds: the later one about the same file comes further on.
                if (r.kind == ROW) { if (at >= 0 && files.no[at] == r.no.toInt()) rows += Hive.Row(r.path, r.size, r.mtime, r.added) }
                else if (at < 0 && from > 0) gone += r.path
            }
            true
        }
        if (!more) cursor = told
        Hive.Page(this.epoch, cursor, full = from == 0L, more = more, rows = rows, gone = gone, complete = false)
    }

    fun await(epoch: String?, since: Long, ms: Long) = synchronized(lock) {
        val until = System.nanoTime() + ms * 1_000_000
        while (epoch == this.epoch && since >= told) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) return@synchronized
            lock.wait(left)
        }
    }

    /** Names under [root] holding every one of [words]. For when nobody can be asked who knows them all. */
    fun find(root: String, words: List<String>, limit: Int): List<Hive.Row> = synchronized(lock) {
        val out = ArrayList<Hive.Row>()
        scan(0) { r ->
            if (r.kind == ROW && under(root, r.path) && words.all { r.path.substringAfterLast('/').contains(it, ignoreCase = true) }) {
                val at = files.find(hash(r.path))
                if (at >= 0 && files.no[at] == r.no.toInt()) out += Hive.Row(r.path, r.size, r.mtime, r.added)
            }
            out.size < limit
        }
        out
    }

    // ── the file ──

    private class Line(val no: Long, val kind: Int, val size: Long, val mtime: Long, val added: Long, val path: String)

    private fun open() {
        dir.mkdirs()
        files = Paths()
        markNo.clear(); markAt.clear()
        lines = 0; goners = 0; last = 0; epoch = ""
        val good = if (file.isFile) runCatching { load() }.getOrDefault(0L) else 0L
        if (good == 0L) {
            files = Paths(); markNo.clear(); markAt.clear(); lines = 0; goners = 0; last = 0
            epoch = UUID.randomUUID().toString().take(8)
            file.writeBytes(head(epoch))
        }
        val f = RandomAccessFile(file, "rw")
        if (good > 0) f.setLength(good)
        end = f.length()
        f.seek(end)
        out = f
        told = last
    }

    private fun head(epoch: String): ByteArray = ByteBuffer.allocate(HEAD).putInt(MAGIC).put(epoch.toByteArray().copyOf(8)).array()

    /** Reads it all once; the length up to its last whole line, 0 for a file that isn't one. */
    private fun load(): Long {
        val b = ByteArray(HEAD)
        DataInputStream(FileInputStream(file)).use { it.readFully(b) }
        val h = ByteBuffer.wrap(b)
        if (h.int != MAGIC) return 0
        epoch = String(ByteArray(8).also(h::get)).trimEnd('\u0000')
        var at = HEAD.toLong()
        lines(HEAD.toLong(), Long.MAX_VALUE) { r, length ->
            mark(r.no, at)
            at += length
            last = r.no
            val key = hash(r.path)
            if (r.kind == ROW) files.set(key, if (r.size == FOLDER) A_FOLDER else stamp(r.size, r.mtime), (r.added / 1_000).toInt(), r.no.toInt(), 0) else { files.remove(key); goners++ }
            true
        }
        return at
    }

    private fun mark(no: Long, at: Long) { if (lines++ % 256 == 0) { markNo += no; markAt += at } }

    private fun line(kind: Int, path: String, size: Long, mtime: Long, added: Long): Long {
        val no = ++last
        if (kind == GONE) goners++
        mark(no, end + pending.size())
        pending.write(bytesOf(Line(no, kind, size, mtime, added, path)))
        if (pending.size() > 1 shl 18) flush()
        return no
    }

    private fun bytesOf(l: Line): ByteArray {
        val p = l.path.toByteArray()
        return ByteBuffer.allocate(FIXED + p.size).putInt(p.size).putLong(l.no).put(l.kind.toByte()).putLong(l.size).putLong(l.mtime).putLong(l.added).put(p).put(TAIL).array()
    }

    private fun flush() {
        if (pending.size() == 0) return
        val b = pending.toByteArray()
        pending.reset()
        out?.let { it.seek(end); it.write(b) }
        end += b.size
    }

    /** Every line after number [after], oldest first, until [each] says no. Only what is flushed. */
    private fun scan(after: Long, each: (Line) -> Boolean) {
        var i = markNo.binarySearch(after)
        if (i < 0) i = -i - 2
        val at = if (i < 0) HEAD.toLong() else markAt[i]
        lines(at, end) { l, _ -> if (l.no <= after) true else each(l) }
    }

    private inline fun lines(at: Long, until: Long, each: (Line, Int) -> Boolean) {
        FileInputStream(file).use { raw ->
            raw.channel.position(at)
            val s = DataInputStream(BufferedInputStream(raw, 1 shl 16))
            var here = at
            while (here < until) {
                val l = try {
                    val n = s.readInt()
                    if (n !in 1..MOST_PATH) return
                    val no = s.readLong(); val kind = s.readByte().toInt(); val size = s.readLong(); val mtime = s.readLong(); val added = s.readLong()
                    val p = ByteArray(n).also(s::readFully)
                    if (s.readByte() != TAIL) return
                    Line(no, kind, size, mtime, added, String(p))
                } catch (e: EOFException) { return }
                val length = FIXED + l.path.toByteArray().size
                here += length
                if (!each(l, length)) return
            }
        }
    }

    /**
     * Only the lines that still hold, under their own numbers, and the removals unless they are to be [forget]ten.
     * What is in memory stays as it is: a reading may be under way, and has marked what it saw there.
     */
    private fun rewrite(forget: Boolean) {
        val new = File(dir, "$NAME.new")
        // Without the removals a copy could keep what is gone, so it has to be another list to it.
        val name = if (forget) UUID.randomUUID().toString().take(8) else epoch
        val no = ArrayList<Long>()
        val at = ArrayList<Long>()
        var n = 0
        var g = 0
        var here = HEAD.toLong()
        new.outputStream().buffered(1 shl 16).use { o ->
            o.write(head(name))
            scan(0) { l ->
                val i = files.find(hash(l.path))
                if (if (l.kind == ROW) i >= 0 && files.no[i] == l.no.toInt() else i < 0 && !forget) {
                    val b = bytesOf(l)
                    if (n++ % 256 == 0) { no += l.no; at += here }
                    if (l.kind == GONE) g++
                    here += b.size
                    o.write(b)
                }
                true
            }
        }
        out?.close()
        out = null
        val done = runCatching { Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        out = RandomAccessFile(file, "rw")
        // Held by something else just now: the old one is still whole, and this is tried again.
        if (!done) { new.delete(); return }
        epoch = name
        markNo.clear(); markNo += no
        markAt.clear(); markAt += at
        lines = n; goners = g; end = here
    }

    override fun close() { synchronized(lock) { flush(); out?.close(); out = null; lock.notifyAll() } }

    /** The files by their paths' hashes: a table of plain arrays, half empty, searched from the hash on. */
    private class Paths(room: Int = 1 shl 12) {
        var key = LongArray(room); var stamp = IntArray(room); var added = IntArray(room); var no = IntArray(room); var turn = ByteArray(room)
        var size = 0
        private var used = 0

        fun find(k: Long): Int {
            var i = (k and (key.size - 1).toLong()).toInt()
            while (key[i] != 0L) { if (key[i] == k && no[i] != 0) return i; i = (i + 1) and (key.size - 1) }
            return -1
        }

        fun set(k: Long, s: Int, a: Int, n: Int, t: Byte) {
            var i = find(k)
            if (i < 0) {
                if ((used + 1) * 2 > key.size) grow()
                i = (k and (key.size - 1).toLong()).toInt()
                while (key[i] != 0L) i = (i + 1) and (key.size - 1)
                used++; size++
            }
            key[i] = k; stamp[i] = s; added[i] = a; no[i] = n; turn[i] = t
        }

        /** Its place stays taken, or a search would stop short at it. */
        fun remove(k: Long): Boolean { val i = find(k); if (i < 0) return false; no[i] = 0; size--; return true }

        private fun grow() {
            val o = Paths(if (size * 4 > key.size) key.size * 2 else key.size)
            for (i in key.indices) if (key[i] != 0L && no[i] != 0) o.set(key[i], stamp[i], added[i], no[i], turn[i])
            key = o.key; stamp = o.stamp; added = o.added; no = o.no; turn = o.turn; used = o.used
        }
    }

    companion object {
        const val NAME = "hive.list"

        /** The size a folder is written with, here and on the wire. */
        const val FOLDER = -1L
        private const val A_FOLDER = Int.MIN_VALUE
        private const val ROW = 1
        private const val GONE = 2
        private const val MAGIC = 0x46484C31
        private const val HEAD = 12
        private const val FIXED = 38
        private const val TAIL: Byte = 0x7E
        private const val MOST_PATH = 32_768 * 3
        private const val MOST_READ = 60_000
        private const val MOST_GONE = 20_000
        private const val MOVE_MS = 60_000L
        private const val MOST_LATELY = 50_000

        /** Whether [path] lies in the folder [root], both as a share writes them. A PC's letters count alike. */
        fun under(root: String, path: String): Boolean {
            val r = root.trimEnd('/')
            return path.length > r.length + 1 && path[r.length] == '/' && path.startsWith(r, ignoreCase = r.length > 2 && r[2] == ':')
        }

        private fun stamp(size: Long, mtime: Long): Int = (size * 31 + mtime / 1_000).let { (it xor (it ushr 32)).toInt() }

        /** 64 bits of the path, never 0. Two of a million files sharing one is a chance in tens of millions. */
        private fun hash(path: String): Long {
            var h = -3750763034362895579L
            val any = path.length > 2 && path[2] == ':'
            for (c in path) h = (h xor (if (any) c.lowercaseChar() else c).code.toLong()) * 1099511628211L
            h = h xor (h ushr 32)
            return if (h == 0L) 1 else h
        }
    }
}
