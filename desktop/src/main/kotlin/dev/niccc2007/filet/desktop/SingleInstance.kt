package dev.niccc2007.filet.desktop

import kotlinx.coroutines.channels.Channel
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import java.security.SecureRandom

/**
 * One FDNT per user (hub 7cb6296a4d9fdd62).
 *
 * Bug identified here: nothing stopped a second start, so opening the tool from its shortcut while it
 * sat in the tray started a whole second copy - a second server on the same port, a second set of
 * mDNS announcements, and two owners for the same phone drives. Two copies were found running side by
 * side on the development PC.
 *
 * The first copy holds a lock on `instance.lock` in the settings folder for as long as it lives (the
 * system drops it when the process dies, however it dies) and opens a door: a socket on the loopback
 * address whose port and a random token it writes to `instance.door`. A later start that can't take
 * the lock knocks with [Ask.SHOW] and exits: the running copy comes forward and says so. A start with
 * the computer knocks with nothing and exits quietly. `install-here.ps1` knocks with [Ask.QUIT] to close
 * it the way Turn off does. A start that finds the lock held never runs, even when nobody answers.
 */
class SingleInstance private constructor(
    private val file: FileChannel,
    private val lock: FileLock,
    private val door: ServerSocket,
    private val token: String,
) {
    enum class Ask { SHOW, QUIT }

    /** What later starts asked of this copy, in order. */
    val asks = Channel<Ask>(Channel.UNLIMITED)

    private fun open() {
        Thread({
            while (!door.isClosed) {
                val s = runCatching { door.accept() }.getOrNull() ?: break
                runCatching {
                    s.use {
                        it.soTimeout = 2_000
                        val ask = Door.ask(it.getInputStream().bufferedReader().readLine(), token)
                        it.getOutputStream().apply { write(if (ask != null) "ok\n".toByteArray() else "no\n".toByteArray()); flush() }
                        if (ask != null) asks.trySend(ask)
                    }
                }
            }
        }, "filet-instance").apply { isDaemon = true; start() }
    }

    fun close() {
        runCatching { door.close() }
        runCatching { lock.release() }
        runCatching { file.close() }
    }

    /** The door's words, written and read as pure functions so both ends are tested. */
    object Door {
        fun write(port: Int, token: String) = "$port $token"

        /** The port and token in a door file, or null for a file that isn't one. */
        fun read(text: String?): Pair<Int, String>? {
            val parts = text?.trim()?.split(' ') ?: return null
            if (parts.size != 2) return null
            val port = parts[0].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return port to parts[1].ifEmpty { return null }
        }

        fun knock(ask: Ask, token: String) = "${ask.name} $token"

        /** What a knock asks, or null for a wrong token or a line that isn't a knock. */
        fun ask(line: String?, token: String): Ask? {
            val parts = line?.trim()?.split(' ') ?: return null
            if (parts.size != 2 || parts[1] != token) return null
            return Ask.entries.firstOrNull { it.name == parts[0] }
        }
    }

    private interface Foreground : com.sun.jna.win32.StdCallLibrary {
        fun AllowSetForegroundWindow(pid: Int): Boolean

        companion object {
            val lib: Foreground? by lazy {
                if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) null
                else runCatching { com.sun.jna.Native.load("user32", Foreground::class.java) }.getOrNull()
            }
        }
    }

    companion object {
        private const val ASFW_ANY = -1

        /** Lets another process of this tool put its window in front, which Windows allows only from the app in front. */
        fun allowFront() { runCatching { Foreground.lib?.AllowSetForegroundWindow(ASFW_ANY) } }

        const val LOCK = "instance.lock"
        const val DOOR = "instance.door"

        /**
         * This copy's claim, or null when another copy holds it: that one was asked [ask] first (null asks
         * nothing). Up to 3 s go to a copy that holds the lock and hasn't opened its door yet.
         */
        fun claim(dir: File, ask: Ask?): SingleInstance? {
            dir.mkdirs()
            val file = FileChannel.open(File(dir, LOCK).toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            // Another process holding it gives null; this process holding it (a test) throws.
            val lock = runCatching { file.tryLock() }.getOrNull()
            if (lock == null) {
                file.close()
                if (ask != null) {
                    // Windows lets only the app in front put a window in front. This start is in front (it
                    // was just launched), so it hands that right on before asking the other to come forward.
                    if (ask == Ask.SHOW) allowFront()
                    knock(dir, ask)
                }
                return null
            }
            val door = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
            val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            File(dir, DOOR).writeText(Door.write(door.localPort, token))
            return SingleInstance(file, lock, door, token).also { it.open() }
        }

        /** Ask the copy that holds [dir]'s lock; true when it answered. */
        fun knock(dir: File, ask: Ask, waitMs: Long = 3_000): Boolean {
            val until = System.currentTimeMillis() + waitMs
            do {
                val door = Door.read(runCatching { File(dir, DOOR).readText() }.getOrNull())
                if (door != null) {
                    val answered = runCatching {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), door.first), 1_000)
                            // two seconds. the other window better answer
                            s.soTimeout = 2_000
                            s.getOutputStream().apply { write((Door.knock(ask, door.second) + "\n").toByteArray()); flush() }
                            s.getInputStream().bufferedReader().readLine() == "ok"
                        }
                    }.getOrDefault(false)
                    if (answered) return true
                }
                Thread.sleep(200)
            } while (System.currentTimeMillis() < until)
            return false
        }
    }
}
