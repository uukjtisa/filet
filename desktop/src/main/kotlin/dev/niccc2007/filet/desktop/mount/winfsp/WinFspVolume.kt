package dev.niccc2007.filet.desktop.mount.winfsp

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * [drive] as a drive letter: WinFsp's calls turned into [PhoneDrive]'s, and nothing decided here.
 *
 * A network drive to Windows and not a local disk, on purpose. Windows makes a recycle bin, search
 * index files and thumbnail caches on a local disk, and all of it would land on the phone.
 *
 * The struct offsets are `FSP_FSCTL_VOLUME_PARAMS`, `_FILE_INFO`, `_VOLUME_INFO` and `_DIR_INFO` from
 * `fsctl.h`, whose sizes WinFsp pins with static asserts (504, 72, 88 and 104 bytes).
 */
internal class WinFspVolume(
    private val lib: WinFsp,
    val drive: PhoneDrive,
    /** `\Filet\Honor X7d`; see [DriveNames.prefix]. */
    val prefix: String,
    @Volatile var label: String,
) {
    private val handles = ConcurrentHashMap<Long, PhoneDrive.Handle>()
    private val ids = AtomicLong()
    private var fs: Pointer? = null

    /** Held for as long as the volume lives: Windows calls into them, and the JVM must not collect them. */
    private val calls = ArrayList<Callback>()
    private val table = Memory(64L * Native.POINTER_SIZE).apply { clear() }

    /** Everyone may do everything, as on any drive with no permissions of its own. */
    private val security: ByteArray = run {
        val out = PointerByReference()
        val size = IntByReference()
        check(Sddl.INSTANCE.ConvertStringSecurityDescriptorToSecurityDescriptorW(WString("O:BAG:BAD:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;FA;;;WD)"), 1, out, size))
        out.value.getByteArray(0, size.value).also { Kernel32.INSTANCE.LocalFree(out.value) }
    }

    /** Null when the drive is up on [letter], or the status that stopped it. */
    fun start(letter: Char): Int? {
        fill()
        val params = Memory(PARAMS).apply { clear() }
        params.setShort(0, PARAMS.toShort())
        params.setShort(2, 512)
        params.setShort(4, 8)
        params.setShort(6, 255)
        params.setLong(8, fileTime(System.currentTimeMillis()))
        params.setInt(16, prefix.lowercase().hashCode())
        // A write waits while its phone is away (StreamUpload), so Windows must not give up on it first.
        params.setInt(24, IRP_MS)
        params.setInt(28, 1000)
        params.setInt(32, INFO_MS)
        params.setInt(36, CASE_PRESERVED or UNICODE or CONTEXT_PER_HANDLE)
        params.setWideString(40, prefix)
        params.setWideString(424, "Filet")
        val out = PointerByReference()
        lib.FspFileSystemCreate(WString("WinFsp.Net"), params, table, out).let { if (it != Nt.OK) return it }
        val p = out.value
        // WinFsp would let one slow call hold up every open and rename. PhoneDrive has locks of its own.
        lib.FspFileSystemSetOperationGuardF(p, null, null)
        val failed = lib.FspFileSystemSetMountPoint(p, WString("$letter:")).takeIf { it != Nt.OK }
            ?: lib.FspFileSystemStartDispatcher(p, THREADS).takeIf { it != Nt.OK }
        if (failed != null) { lib.FspFileSystemDelete(p); return failed }
        fs = p
        return null
    }

    fun stop() {
        val p = fs ?: return
        fs = null
        drive.shut()
        lib.FspFileSystemStopDispatcher(p)
        lib.FspFileSystemDelete(p)
        handles.clear()
    }

    // ── the calls ──

    private fun handle(id: Long): PhoneDrive.Handle = handles[id] ?: throw DriveRefusal(Nt.INVALID_REQUEST)

    /** Run one call. Whatever goes wrong becomes an answer: nothing may throw into Windows. */
    private inline fun answer(block: () -> Unit): Int = try { block(); Nt.OK } catch (t: Throwable) { Nt.of(t) }

    private fun keep(h: PhoneDrive.Handle, context: Pointer, info: Pointer) {
        val id = ids.incrementAndGet()
        handles[id] = h
        context.setLong(0, id)
        put(info, h)
    }

    private fun fill() {
        on(0, WinFsp.Volume { _, info ->
            answer {
                val s = drive.space()
                // A share that never says how big it is: a size that stops no copy, since Windows must have one.
                info.setLong(0, s?.totalBytes ?: UNKNOWN)
                info.setLong(8, s?.availableBytes ?: UNKNOWN)
                val l = label.take(31)
                info.setShort(16, (l.length * 2).toShort())
                info.write(18, l.toCharArray(), 0, l.length)
            }
        })
        on(2, WinFsp.SecurityByName { _, name, attributes, sd, size ->
            val status = answer {
                val path = name.getWideString(0)
                val item = drive.info(path) ?: throw DriveRefusal(drive.missing(path))
                attributes?.setInt(0, attributesOf(item))
            }
            if (status != Nt.OK) status else secure(sd, size)
        })
        on(3, WinFsp.Create { _, name, options, _, _, _, _, context, info ->
            answer { keep(drive.create(name.getWideString(0), folder = options and FOLDER != 0), context, info) }
        })
        on(4, WinFsp.Open { _, name, _, access, context, info ->
            answer { keep(drive.open(name.getWideString(0), writes = access and WRITES != 0), context, info) }
        })
        on(5, WinFsp.Overwrite { _, context, _, _, _, info -> answer { handle(context).let { drive.overwrite(it); put(info, it) } } })
        on(6, WinFsp.Cleanup { _, context, _, flags -> answer { drive.cleanup(handle(context), delete = flags and 1 != 0) } })
        on(7, WinFsp.Close { _, context -> answer { handles.remove(context)?.let { drive.close(it) } } })
        on(8, WinFsp.Read { _, context, buffer, offset, length, done ->
            answer {
                done.setInt(0, 0)
                val b = drive.read(handle(context), offset, length)
                if (b.isEmpty()) throw DriveRefusal(Nt.END_OF_FILE)
                buffer.write(0, b, 0, b.size)
                done.setInt(0, b.size)
            }
        })
        on(9, WinFsp.Write { _, context, buffer, offset, length, toEnd, constrained, done, info ->
            answer {
                done.setInt(0, 0)
                val h = handle(context)
                done.setInt(0, drive.write(h, offset, buffer.getByteArray(0, length), end = toEnd.toInt() != 0, constrained = constrained.toInt() != 0))
                put(info, h)
            }
        })
        on(10, WinFsp.Info { _, context, info -> answer { if (context != 0L) handle(context).let { drive.flush(it); put(info, it) } } })
        on(11, WinFsp.Info { _, context, info -> answer { put(info, handle(context)) } })
        on(12, WinFsp.Basic { _, context, _, _, _, written, _, info ->
            answer { handle(context).let { h -> if (written > 0) drive.touch(h, millis(written)); put(info, h) } }
        })
        on(13, WinFsp.Size { _, context, size, allocation, info ->
            answer { handle(context).let { drive.resize(it, size, allocationOnly = allocation.toInt() != 0); put(info, it) } }
        })
        on(14, WinFsp.CanDelete { _, context, _ -> answer { drive.canDelete(handle(context)) } })
        on(15, WinFsp.Rename { _, context, _, to, replace -> answer { drive.rename(handle(context), to.getWideString(0), replace.toInt() != 0) } })
        on(16, WinFsp.Security { _, _, sd, size -> secure(sd, size) })
        on(18, WinFsp.ReadDirectory { _, context, _, marker, buffer, length, done -> answer { listing(handle(context), marker?.getWideString(0), buffer, length, done) } })
    }

    private fun on(index: Int, call: Callback) {
        calls += call
        // Windows' threads stay known to the JVM between calls: meeting one anew costs more than the call.
        Native.setCallbackThreadInitializer(call, CallbackThreadInitializer(true, false, "filet-drive"))
        table.setPointer(index.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(call))
    }

    private fun secure(sd: Pointer?, size: Pointer?): Int {
        if (size == null) return Nt.OK
        val room = size.getLong(0)
        size.setLong(0, security.size.toLong())
        if (room < security.size) return Nt.OVERFLOW
        sd?.write(0, security, 0, security.size)
        return Nt.OK
    }

    /** One call's worth of names from after [marker]. The kernel comes back with the last it was given until there are none. */
    private fun listing(h: PhoneDrive.Handle, marker: String?, buffer: Pointer, length: Int, done: Pointer) {
        done.setInt(0, 0)
        val items = drive.list(h, again = marker == null)
        val self = drive.info(h)
        val here = h.file.rel
        // `.` and `..` sort before every name, so they come first and a marker of either is found the same way.
        val dots = if (self.name.isEmpty()) emptyList() else listOf(self.copy(name = "."), self.copy(name = ".."))
        val all = dots + items
        val start = if (marker == null) 0 else all.indexOfFirst { it.name == marker }.let { found ->
            if (found >= 0) found + 1 else dots.size + items.indexOfFirst { PhoneDrive.ORDER.compare(it, Item(marker, false, 0, 0)) > 0 }.let { if (it < 0) items.size else it }
        }
        val entry = Memory(ENTRY + 2L * 256)
        for (i in start until all.size) {
            val item = all[i]
            val name = item.name.toCharArray()
            if (name.size > 255) continue
            entry.clear()
            entry.setShort(0, (ENTRY + name.size * 2).toShort())
            val rel = when {
                i >= dots.size -> DriveTree.join(here, item.name)
                i == 0 -> here
                else -> DriveTree.parentOf(here)
            }
            put(entry.share(8), item, DriveTree.index(rel))
            entry.write(ENTRY, name, 0, name.size)
            if (lib.FspFileSystemAddDirInfo(entry, buffer, length, done).toInt() == 0) return
        }
        lib.FspFileSystemAddDirInfo(null, buffer, length, done)
    }

    private fun attributesOf(item: Item): Int = if (item.isDir) 0x10 else 0x20

    /** Write [item] as an `FSP_FSCTL_FILE_INFO`. */
    private fun put(p: Pointer, h: PhoneDrive.Handle) = put(p, drive.info(h), DriveTree.index(h.file.rel))

    private fun put(p: Pointer, item: Item, index: Long) {
        val time = fileTime(if (item.mtime > 0) item.mtime else START)
        p.setInt(0, attributesOf(item))
        p.setInt(4, 0)
        p.setLong(8, (item.size + 4095) / 4096 * 4096)
        p.setLong(16, item.size)
        for (at in longArrayOf(24, 32, 40, 48)) p.setLong(at, time)
        // Bug identified here: every file said index 0, so a program that compares two files by volume and
        // index (Java's Files.move, backup tools) took any two for one and skipped a move onto a taken name
        // without an error, leaving the old file.
        p.setLong(56, index)
        p.setInt(64, 0)
        p.setInt(68, 0)
    }

    /** The one call `jna-platform` doesn't bind. */
    private interface Sddl : StdCallLibrary {
        fun ConvertStringSecurityDescriptorToSecurityDescriptorW(text: WString, revision: Int, out: PointerByReference, size: IntByReference): Boolean

        companion object { val INSTANCE: Sddl = Native.load("advapi32", Sddl::class.java) }
    }

    companion object {
        private const val PARAMS = 504L
        private const val ENTRY = 104L
        private const val THREADS = 16
        private const val IRP_MS = 600_000
        private const val INFO_MS = 1_000
        private const val UNKNOWN = 1L shl 40
        private val START = System.currentTimeMillis()

        private const val CASE_PRESERVED = 1 shl 1
        private const val UNICODE = 1 shl 2
        private const val CONTEXT_PER_HANDLE = 1 shl 16

        /** `FILE_DIRECTORY_FILE`. */
        private const val FOLDER = 1
        /** `FILE_WRITE_DATA | FILE_APPEND_DATA`. */
        private const val WRITES = 2 or 4

        // windows starts counting in 1601. sixteen oh one
        private const val EPOCH = 11_644_473_600_000L
        fun fileTime(millis: Long): Long = (millis + EPOCH) * 10_000
        fun millis(fileTime: Long): Long = fileTime / 10_000 - EPOCH
    }
}
