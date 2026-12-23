package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.desktop.mount.Space
import dev.niccc2007.filet.vfs.WriteResume
import dev.niccc2007.filet.webdav.DavResume
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * A share as a disk: what each thing a program does to a file on the drive becomes.
 *
 * Knows nothing of Windows beyond the [Nt] answers, so all of it is tested against a real share with
 * no driver installed. [WinFspVolume] is the thin part that Windows calls.
 *
 * **A new file streams.** Its bytes go to the phone as they are written ([StreamUpload]), never to
 * this PC's disk, and the write that completes a file of a size known beforehand waits for the phone
 * to say it has it. That makes a failure one the copying program hears of; Windows tells nobody about
 * a failure on close.
 *
 * **An edit works on a copy here** ([LocalCopy]) and is sent whole on close or flush. If it can't be
 * sent the copy is kept in [unsent] and [onUnsent] says so, since the program has gone by then.
 *
 * Locks: an [OpenFile]'s own is held while its bytes travel, which can be minutes. [open]'s guards
 * only the list and the counts, and is never held while anything travels, or one slow file would
 * stop every other from opening.
 */
internal class PhoneDrive(
    private val client: DavClient,
    private val scratch: File,
    private val unsent: File = File(scratch, "unsent"),
    private val onUnsent: (name: String, kept: File) -> Unit = { _, _ -> },
    private val waitMs: Long = StreamUpload.PATIENCE_MS,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val tree = DriveTree(::ask, now)

    /** One file open by any number of programs. */
    internal class OpenFile(@Volatile var rel: String, @Volatile var item: Item, val dir: Boolean) {
        var handles = 0
        var writers = 0
        var upload: StreamUpload? = null
        var local: LocalCopy? = null
        @Volatile var reader: RangeReader? = null
        /** Made through the drive and not on the share yet. */
        @Volatile var fresh = false
        /** A file of this name is on the share from before. */
        var existed = false
        @Volatile var deleted = false
    }

    class Handle internal constructor(internal val file: OpenFile, internal val writes: Boolean) {
        internal var listing: List<Item>? = null
        internal var counted = true
    }

    private val open = ConcurrentHashMap<String, OpenFile>()

    /** Files programs have open on the drive. Folders are left out: an Explorer window is one. */
    val busy: Int get() = open.values.count { !it.dir && it.handles > 0 }

    // ── the connection ──

    /** The drive is going away: nothing waits for its phone from here on. */
    @Volatile private var leaving = false
    private val patienceMs: Long get() = if (leaving) 0 else waitMs

    /** When the share last failed to answer, or 0. While it is fresh nobody waits on it again. */
    @Volatile private var downAt = 0L
    private val down: Boolean get() = downAt != 0L && now() - downAt < DOWN_MS

    /** When bytes last moved. A copy of many files is still one copy between two of them. */
    @Volatile private var movedAt = Long.MIN_VALUE / 2

    /**
     * Ask the share something short.
     *
     * In the middle of a copy this waits as long as an upload would: a phone that drops off the Wi-Fi
     * between two files must not end the copy any more than one that does it inside a file. Otherwise
     * a share that doesn't answer is believed gone for [DOWN_MS], so Explorer says so at once instead
     * of hanging once per name.
     */
    private fun <T> talk(block: () -> T): T {
        if (leaving) throw IOException("The drive is going away")
        val began = now()
        val copying = began - movedAt < COPY_MS
        if (down && !copying) throw IOException("Not answering")
        var tries = 0
        while (true) {
            try {
                return block().also { downAt = 0L }
            } catch (e: Refused) {
                downAt = 0L
                throw e
            } catch (e: IOException) {
                tries++
                if (leaving || if (copying) now() - began >= patienceMs else tries >= TRIES) { downAt = now(); throw e }
                // try again a bit later each time. three seconds tops
                Thread.sleep(minOf(300L * tries, 3_000L))
            }
        }
    }

    /**
     * What the share says is in [rel], and what is being copied into it through this drive: a file on
     * its way has another name there until it is whole, and Windows must not be told it is gone.
     */
    private fun ask(rel: String): List<Item> {
        val there = talk { client.list(rel) }.filterNot { DavResume.isPart(it.name) }
        val coming = open.values.filter { it.fresh && !it.deleted && DriveTree.parentOf(it.rel).equals(rel, ignoreCase = true) }.map { it.item }
        if (coming.isEmpty()) return there
        return coming + there.filter { t -> coming.none { it.name.equals(t.name, ignoreCase = true) } }
    }

    /** The drive was told to look again: its phone moved, or came back. */
    fun look() { downAt = 0L; tree.clear() }

    @Volatile private var space: Space? = null
    @Volatile private var spaceAt = Long.MIN_VALUE / 2

    /** The phone's space. The last answer stands while it is away; null when it never said. */
    fun space(): Space? {
        if (!down && now() - spaceAt >= SPACE_MS) {
            spaceAt = now()
            runCatching { client.space() }.onSuccess { space = it }
        }
        return space
    }

    @Volatile private var writable: Boolean? = null
    @Volatile private var writableAt = 0L

    /** Said before a program starts writing, so a read-only share refuses the file and not its bytes. */
    private fun needWritable() {
        if (writable == null || now() - writableAt >= WRITABLE_MS) {
            writable = talk { client.writable() }
            writableAt = now()
        }
        if (writable == false) throw DriveRefusal(Nt.WRITE_PROTECTED)
    }

    // ── names ──

    private fun openAt(rel: String): OpenFile? = open[rel.lowercase()]?.takeIf { !it.deleted }

    /** What is at [path], with what is open through the drive taken as it is now. */
    fun info(path: String): Item? {
        val (rel, item) = tree.find(DriveNames.parts(path)) ?: return null
        return openAt(rel)?.item ?: item
    }

    fun info(h: Handle): Item = h.file.item

    /** The folder a new name goes into, and the name. */
    private fun place(path: String): Pair<String, String> {
        val parts = DriveNames.parts(path)
        val name = parts.lastOrNull() ?: throw DriveRefusal(Nt.NAME_INVALID)
        val (folder, item) = tree.find(parts.dropLast(1)) ?: throw DriveRefusal(Nt.PATH_NOT_FOUND)
        if (!item.isDir) throw DriveRefusal(Nt.NOT_A_FOLDER)
        return folder to name
    }

    /** `STATUS_OBJECT_NAME_NOT_FOUND`, or the other one when its folder isn't there either. */
    fun missing(path: String): Int {
        val parts = DriveNames.parts(path)
        return if (parts.size < 2 || tree.find(parts.dropLast(1))?.second?.isDir == true) Nt.NOT_FOUND else Nt.PATH_NOT_FOUND
    }

    // ── opening and closing ──

    fun create(path: String, folder: Boolean): Handle {
        val (parent, name) = place(path)
        if (tree.find(DriveNames.parts(path)) != null) throw DriveRefusal(Nt.EXISTS)
        needWritable()
        val rel = DriveTree.join(parent, name)
        val item = Item(name, folder, 0, System.currentTimeMillis())
        if (folder) {
            talk { client.makeFolder(rel) }
            tree.put(parent, item)
            return open(path, writes = false)
        }
        // Not made on the share yet: it is when it is written or closed, so a copy of many small
        // files is one request each.
        val f = OpenFile(rel, item, dir = false).apply { fresh = true; handles = 1; writers = 1 }
        synchronized(open) {
            if (openAt(rel) != null) throw DriveRefusal(Nt.EXISTS)
            open[rel.lowercase()] = f
        }
        tree.put(parent, item)
        return Handle(f, writes = true)
    }

    fun open(path: String, writes: Boolean): Handle {
        val (rel, item) = tree.find(DriveNames.parts(path)) ?: throw DriveRefusal(missing(path))
        val changes = writes && !item.isDir
        if (changes) needWritable()
        synchronized(open) {
            val f = openAt(rel) ?: OpenFile(rel, item, item.isDir).also { open[rel.lowercase()] = it }
            f.handles++
            if (changes) f.writers++
            return Handle(f, changes)
        }
    }

    /** The file is being written over from the start. The one on the share stays until the new one is whole. */
    fun overwrite(h: Handle) {
        val f = h.file
        needWritable()
        synchronized(f) {
            if (!f.fresh) f.existed = true
            f.upload?.abort(); f.upload = null
            f.local?.close(); f.local = null
            f.reader?.close(); f.reader = null
            f.fresh = true
            sized(f, 0)
        }
    }

    private fun sized(f: OpenFile, size: Long) {
        f.item = f.item.copy(size = size, mtime = System.currentTimeMillis())
        tree.put(DriveTree.parentOf(f.rel), f.item)
    }

    /**
     * A handle is closed. [delete] when the file goes with it.
     *
     * The last writer leaving is what makes a file complete. Nothing said here reaches the program,
     * so an edit that can't be sent is kept on this PC.
     */
    fun cleanup(h: Handle, delete: Boolean) {
        val f = h.file
        val last = synchronized(open) {
            if (!h.counted) return
            h.counted = false
            f.handles--
            if (h.writes) f.writers--
            h.writes && f.writers <= 0
        }
        if (delete) remove(f) else if (last) settle(f)
    }

    fun close(h: Handle) {
        cleanup(h, delete = false)
        val f = h.file
        // Windows can still write a mapped file's last pages between the two.
        if (f.writers <= 0 && f.local?.dirty == true) settle(f)
        val gone = synchronized(open) { (f.handles <= 0).also { if (it) open.remove(f.rel.lowercase(), f) } }
        if (gone) synchronized(f) {
            f.reader?.close(); f.reader = null
            f.local?.close(); f.local = null
        }
    }

    /** Send what isn't on the share. Never throws; see [cleanup]. */
    private fun settle(f: OpenFile) {
        try {
            commit(f)
        } catch (e: Exception) {
            val copy = synchronized(f) { f.local.also { f.local = null } }
            if (copy != null && copy.dirty) {
                val name = DriveNames.toWindows(DriveTree.nameOf(f.rel))
                runCatching {
                    unsent.mkdirs()
                    val kept = generateSequence(1) { it + 1 }.map { File(unsent, if (it == 1) name else "$it $name") }.first { !it.exists() }
                    val from = copy.keep()
                    if (!from.renameTo(kept)) { from.copyTo(kept); from.delete() }
                    onUnsent(name, kept)
                }
            }
            f.upload?.abort()
            f.upload = null
            f.fresh = false
            tree.forget(DriveTree.parentOf(f.rel))
        }
    }

    private fun commit(f: OpenFile): Unit = synchronized(f) {
        val copy = f.local
        val up = f.upload
        when {
            f.deleted -> Unit
            copy != null -> if (copy.dirty || f.fresh) {
                val sending = StreamUpload(Io(f), f.rel, patienceMs)
                try {
                    sending.expect(copy.size)
                    var at = 0L
                    while (at < copy.size) {
                        val b = copy.read(at, PIECE)
                        sending.write(at, b)
                        at += b.size
                        movedAt = now()
                    }
                    sending.finish()
                } catch (e: IOException) {
                    sending.abort()
                    throw e
                }
                copy.dirty = false
                whole(f, copy.size)
            }
            up != null && up.gaps -> { edit(f); commit(f) }
            up != null -> {
                up.finish()
                f.upload = null
                whole(f, up.next)
            }
            f.fresh -> {
                // Made and never written: an empty file, or one of zeros if a size was set.
                val sending = StreamUpload(Io(f), f.rel, patienceMs)
                sending.expect(f.item.size)
                sending.finish()
                whole(f, sending.next)
            }
        }
    }

    private fun whole(f: OpenFile, size: Long) {
        f.fresh = false
        f.existed = true
        f.reader?.close(); f.reader = null
        sized(f, size)
        movedAt = now()
        spaceAt = Long.MIN_VALUE / 2
    }

    private inner class Io(private val f: OpenFile) : UploadIo {
        private val folder get() = DriveTree.parentOf(f.rel)
        override fun put(rel: String, key: String, from: Long, total: Long?): UploadIo.Out {
            val p = client.put(rel, key, from, total)
            return object : UploadIo.Out {
                override fun write(b: ByteArray, off: Int, len: Int) = p.write(b, off, len)
                override fun finish() = p.finish()
                override fun refusal() = p.refusal()
                override fun cut() = p.cut()
            }
        }
        override fun partSize(rel: String, key: String) = client.partSize(folder, key)
        override fun commitPart(rel: String, key: String) {
            if (f.existed) runCatching { client.delete(rel) }
            client.move(client.part(folder, key), rel, overwrite = true)
        }
        override fun dropPart(rel: String, key: String) = client.delete(client.part(folder, key))
        override fun sizeOf(rel: String) = client.stat(rel)?.size
    }

    // ── bytes ──

    fun read(h: Handle, offset: Long, length: Int): ByteArray {
        val f = h.file
        if (f.dir) throw DriveRefusal(Nt.INVALID_REQUEST)
        // Someone else's file on its way in has nothing to read yet. Waiting on it would hold up whatever
        // looked (a preview, a virus scanner), and taking it off the stream would cost the copy its speed.
        if (f.fresh && !h.writes) throw DriveRefusal(Nt.IN_USE)
        val reader = synchronized(f) {
            // A program reading back what it is still writing needs every byte here.
            if (f.local == null && f.fresh) edit(f)
            f.local?.let { return it.read(offset, length) }
            f.reader ?: RangeReader({ from, until -> client.read(f.rel, from, until) }, f.item.size, patienceMs).also { f.reader = it }
        }
        return reader.read(offset, length).also { movedAt = now() }
    }

    /** [end]: wherever the file ends now. [constrained]: never past it, which is a mapped file's pages. Returns what was taken. */
    fun write(h: Handle, offset: Long, data: ByteArray, end: Boolean, constrained: Boolean): Int = synchronized(h.file) {
        if (leaving) throw IOException("The drive is going away")
        val f = h.file
        if (f.dir) throw DriveRefusal(Nt.INVALID_REQUEST)
        val size = f.item.size
        val at = if (end) size else offset
        var b = data
        if (constrained) {
            if (at >= size) return 0
            if (at + b.size > size) b = b.copyOf((size - at).toInt())
        }
        if (f.local == null && f.fresh) {
            // A size set before the first byte is the file's; zero is only where every new file starts.
            val up = f.upload ?: StreamUpload(Io(f), f.rel, patienceMs).also { if (size > 0) it.expect(size); f.upload = it }
            if (up.write(at, b)) {
                movedAt = now()
                if (at + b.size > f.item.size) sized(f, at + b.size)
                if (up.finished) { f.upload = null; whole(f, up.next) }
                return b.size
            }
        }
        edit(f)
        f.local!!.write(at, b)
        sized(f, f.local!!.size)
        b.size
    }

    fun resize(h: Handle, size: Long, allocationOnly: Boolean): Unit = synchronized(h.file) {
        val f = h.file
        val has = f.item.size
        // Room set aside beforehand says nothing about the file, unless it is less than the file has.
        if (size == has || (allocationOnly && size > has)) return
        val up = f.upload
        if (f.local == null && f.fresh && (up == null || up.expect(size))) {
            sized(f, size)
            if (up?.finished == true) { f.upload = null; whole(f, size) }
            return
        }
        edit(f)
        f.local!!.size = size
        sized(f, size)
    }

    /** Work on the file here from now on, with everything it holds so far. */
    private fun edit(f: OpenFile) {
        if (f.local != null) return
        val size = f.item.size
        if (scratch.apply { mkdirs() }.usableSpace < size + SPARE) throw DriveRefusal(Nt.DISK_FULL)
        val copy = LocalCopy(scratch)
        try {
            val up = f.upload
            if (up != null) {
                val part = client.part(DriveTree.parentOf(f.rel), up.key)
                up.takeBack({ until -> client.read(part, 0, until) }) { at, b, n -> copy.write(at, b, n) }
                if (copy.size < size) copy.size = size
            } else if (f.fresh) {
                if (size > 0) copy.size = size
            } else {
                RangeReader({ from, until -> client.read(f.rel, from, until) }, size, patienceMs).use { r ->
                    var at = 0L
                    while (at < size) { val b = r.read(at, PIECE); copy.write(at, b); at += b.size }
                }
                copy.dirty = false
            }
        } catch (e: Throwable) {
            copy.close()
            throw e
        }
        f.upload = null
        f.local = copy
        f.reader?.close(); f.reader = null
    }

    /** A program asks for its edits to be safe now. An upload on its way is as safe as it can be. */
    fun flush(h: Handle) { if (h.file.local?.dirty == true) commit(h.file) }

    fun touch(h: Handle, mtime: Long) {
        if (mtime <= 0) return
        val f = h.file
        f.item = f.item.copy(mtime = mtime)
        tree.put(DriveTree.parentOf(f.rel), f.item)
    }

    // ── folders, names, deleting ──

    /** What the folder holds, in name order, as it was when its reading began ([again] starts anew). */
    fun list(h: Handle, again: Boolean): List<Item> {
        if (!h.file.dir) throw DriveRefusal(Nt.NOT_A_FOLDER)
        h.listing?.takeIf { !again }?.let { return it }
        val rel = h.file.rel
        return tree.children(rel)
            .map { i -> openAt(DriveTree.join(rel, i.name))?.item ?: i }
            .map { it.copy(name = DriveNames.toWindows(it.name)) }
            .sortedWith(ORDER).also { h.listing = it }
    }

    fun canDelete(h: Handle) {
        val f = h.file
        if (f.rel.isEmpty()) throw DriveRefusal(Nt.ACCESS_DENIED)
        needWritable()
        if (f.dir) {
            tree.forget(f.rel)
            if (tree.children(f.rel).isNotEmpty()) throw DriveRefusal(Nt.NOT_EMPTY)
        }
    }

    private fun remove(f: OpenFile) {
        synchronized(f) {
            if (f.deleted) return
            f.deleted = true
            f.upload?.abort(); f.upload = null
            f.local?.close(); f.local = null
            f.reader?.close(); f.reader = null
        }
        synchronized(open) { open.remove(f.rel.lowercase(), f) }
        val parent = DriveTree.parentOf(f.rel)
        tree.remove(parent, DriveTree.nameOf(f.rel))
        if (!f.fresh || f.existed) {
            runCatching { talk { client.delete(f.rel) } }.onFailure { tree.forget(parent) }
            spaceAt = Long.MIN_VALUE / 2
        }
    }

    fun rename(h: Handle, to: String, replace: Boolean) {
        val f = h.file
        val (folder, name) = place(to)
        val rel = DriveTree.join(folder, name)
        if (rel == f.rel) return
        needWritable()
        val there = tree.find(DriveNames.parts(to))?.takeUnless { it.first.equals(f.rel, ignoreCase = true) }
        if (there != null) {
            if (!replace) throw DriveRefusal(Nt.EXISTS)
            if (there.second.isDir || (openAt(there.first)?.handles ?: 0) > 0) throw DriveRefusal(Nt.ACCESS_DENIED)
        }
        // A file still on its way is finished under its old name first.
        if (!f.dir) commit(f)
        if (there != null) {
            talk { client.delete(there.first) }
            tree.remove(folder, there.second.name)
        }
        val was = f.rel
        if (was.equals(rel, ignoreCase = true)) {
            // Only the case changes. A phone's storage takes the two for one name and finds it in the way.
            val aside = DriveTree.join(folder, ".filet-renaming-" + WriteResume.newKey().take(8))
            talk { client.move(was, aside) }
            try { talk { client.move(aside, rel) } } catch (e: IOException) { runCatching { talk { client.move(aside, was) } }; throw e }
        } else {
            // The share decides too: the folder's listing here can be older than the phone's, and a
            // name taken there but not known here is replaced only when Windows asked to replace.
            try {
                talk { client.move(was, rel, overwrite = replace) }
            } catch (e: Refused) {
                if (e.status == 412) throw DriveRefusal(Nt.EXISTS)
                throw e
            }
        }
        val item = f.item.copy(name = name)
        tree.remove(DriveTree.parentOf(was), DriveTree.nameOf(was))
        tree.put(folder, item)
        val stale = ArrayList<RangeReader>()
        synchronized(open) {
            f.item = item
            for (o in open.values.toList()) {
                val moved = when {
                    o === f -> rel
                    f.dir && o.rel.startsWith("$was/", ignoreCase = true) -> rel + o.rel.substring(was.length)
                    else -> continue
                }
                open.remove(o.rel.lowercase(), o)
                o.rel = moved
                o.reader?.let { stale += it }
                o.reader = null
                open[moved.lowercase()] = o
            }
        }
        stale.forEach { it.close() }
    }

    /** Let go of reads nobody is asking for; called every few seconds. */
    fun rest() { for (f in open.values) f.reader?.rest(REST_MS) }

    /** The drive is going: an edit is sent if the phone takes it at once, and a half-sent file is dropped. */
    fun shut() {
        leaving = true
        val all = open.values.toList()
        for (f in all) { f.upload?.stop(); f.reader?.stop() }
        for (f in all) {
            if (f.local?.dirty == true) settle(f) else f.upload?.abort()
            f.reader?.close()
            f.local?.close()
        }
        open.clear()
    }

    companion object {
        private const val TRIES = 3
        private const val DOWN_MS = 5_000L
        private const val COPY_MS = 60_000L
        private const val SPACE_MS = 10_000L
        private const val WRITABLE_MS = 60_000L
        private const val REST_MS = 10_000L
        private const val PIECE = 1 shl 20
        private const val SPARE = 64L shl 20
        /** The order a listing is read on in, so it can be picked up after any name. */
        val ORDER: Comparator<Item> = compareBy<Item> { it.name.lowercase() }.thenBy { it.name }
    }
}
