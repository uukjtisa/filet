package dev.niccc2007.filet.desktop.core

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import dev.niccc2007.filet.desktop.mount.Platform
import java.io.File

/**
 * How much memory the whole tool uses: this process, the window's, and whatever either started. In
 * kilobytes, and what the system's own task list shows for them: memory nobody else shares.
 *
 * Read once a second at most, so it has to cost nothing: the list of processes is made again only
 * every [LIST_MS], and each figure is one call.
 */
internal class MemoryUse(private val now: () -> Long = System::currentTimeMillis) {
    private var pids: List<Long> = emptyList()
    private var listedAt = 0L

    /** 0 where this system gives no figure. */
    fun read(): Int {
        if (now() - listedAt !in 0 until LIST_MS || pids.isEmpty()) {
            val me = ProcessHandle.current()
            pids = runCatching { me.descendants().map { it.pid() }.toList() }.getOrDefault(emptyList()) + me.pid()
            listedAt = now()
        }
        return runCatching {
            when (Platform.current) {
                Platform.WINDOWS -> pids.sumOf(::windows)
                Platform.LINUX -> pids.sumOf(::linux)
                Platform.MAC -> mac()
                Platform.OTHER -> 0L
            }
        }.getOrDefault(0L).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    /** The window came or went: the next read makes its list again. */
    fun changed() { listedAt = 0 }

    private fun windows(pid: Long): Long {
        val k = Kernel.lib ?: return 0
        // Limited information is enough, and is given for the tool's own processes without asking.
        val h = k.OpenProcess(QUERY_LIMITED, false, pid.toInt()) ?: return 0
        try {
            Memory(EX2.toLong()).use { m ->
                m.clear()
                m.setInt(0, EX2)
                if (k.K32GetProcessMemoryInfo(h, m, EX2) && m.getLong(PRIVATE_WORKING) > 0) return m.getLong(PRIVATE_WORKING) / 1024
                // Windows before 10 22H2 has no private figure for it: the smaller of the two it has.
                m.setInt(0, EX)
                if (!k.K32GetProcessMemoryInfo(h, m, EX)) return 0
                return minOf(m.getLong(WORKING), m.getLong(PRIVATE)) / 1024
            }
        } finally {
            k.CloseHandle(h)
        }
    }

    private fun linux(pid: Long): Long {
        val f = File("/proc/$pid/status")
        return if (f.isFile) kilobytes(f.readText()) else 0
    }

    /** One `ps` for all of them. It starts a program, so no more often than the list is made. */
    private var macSaid = 0L
    private var macAt = 0L
    private fun mac(): Long {
        if (now() - macAt in 0 until LIST_MS) return macSaid
        macAt = now()
        val p = ProcessBuilder("ps", "-o", "rss=", "-p", pids.joinToString(",")).redirectErrorStream(true).start()
        macSaid = p.inputStream.bufferedReader().useLines { l -> l.sumOf { it.trim().toLongOrNull() ?: 0 } }
        return macSaid
    }

    @Suppress("FunctionName")
    private interface Kernel : StdCallLibrary {
        fun OpenProcess(access: Int, inherit: Boolean, pid: Int): Pointer?
        fun K32GetProcessMemoryInfo(process: Pointer, info: Pointer, size: Int): Boolean
        fun CloseHandle(handle: Pointer): Boolean

        companion object {
            val lib: Kernel? by lazy { runCatching { Native.load("kernel32", Kernel::class.java) }.getOrNull() }
        }
    }

    companion object {
        const val LIST_MS = 10_000L
        private const val QUERY_LIMITED = 0x1000

        // PROCESS_MEMORY_COUNTERS_EX2, and its shorter EX, on 64 bits.
        private const val EX2 = 96
        private const val EX = 80
        private const val WORKING = 16L
        private const val PRIVATE = 72L
        private const val PRIVATE_WORKING = 80L

        /** The memory only this process uses, from Linux's own page about it. Pure. */
        fun kilobytes(status: String): Long =
            status.lineSequence().firstOrNull { it.startsWith("RssAnon:") }?.filter(Char::isDigit)?.toLongOrNull()
                ?: status.lineSequence().firstOrNull { it.startsWith("VmRSS:") }?.filter(Char::isDigit)?.toLongOrNull() ?: 0
    }
}
