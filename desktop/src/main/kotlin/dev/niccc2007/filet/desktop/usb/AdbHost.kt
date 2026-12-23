package dev.niccc2007.filet.desktop.usb

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Talks to an adb server on this PC with adb's own host protocol (a 4-hex length, then the
 * request; OKAY or FAIL back), the way Android Studio and scrcpy do.
 *
 * A server already running is used and never stopped: another tool on this PC may be using it.
 * Only when none answers is the adb bundled with Filet Desktop started, and that one is left
 * running for the next plug too, as adb's own client leaves it.
 */
class AdbHost(private val bundled: File?) {

    data class Device(val serial: String, val state: String, val model: String?, val product: String?)

    fun serverUp(): Boolean = runCatching { query("host:version") }.isSuccess

    /** A server to talk to: the one running, or the bundled one started. False when neither. */
    fun ensureServer(): Boolean {
        if (serverUp()) return true
        val adb = adbBinary() ?: return false
        return runCatching {
            val p = ProcessBuilder(adb.absolutePath, "start-server").redirectErrorStream(true).start()
            p.inputStream.readBytes()
            p.waitFor(15, TimeUnit.SECONDS)
            serverUp()
        }.getOrDefault(false)
    }

    private fun adbBinary(): File? = bundled?.takeIf { it.isFile }
        ?: System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
            .map { File(it, if (isWindows) "adb.exe" else "adb") }.firstOrNull { it.isFile }

    fun devices(): List<Device> = parseDevices(query("host:devices-l"))

    /**
     * adb's own push of the device list: the whole list now, then again at every change (plugged,
     * allowed, unplugged), on one connection held open, the way Android Studio's list stays live.
     * Returns when the server goes away, or when what [opened] was given is closed.
     */
    fun track(opened: (AutoCloseable) -> Unit = {}, onChange: (List<Device>) -> Unit) {
        open(0).use { s ->
            opened(s)
            val io = Io(s)
            io.send("host:track-devices-l")
            while (true) onChange(parseDevices(io.lengthPrefixed()))
        }
    }

    /** Run [command] on [serial] and return what it printed. */
    fun shell(serial: String, command: String, timeoutMs: Int = 20_000): String = open(timeoutMs).use { s ->
        val io = Io(s)
        io.send("host:transport:$serial")
        io.send("shell:$command")
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = s.getInputStream().read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        out.toString(Charsets.UTF_8)
    }

    private fun query(request: String): String = open(5_000).use { s ->
        val io = Io(s)
        io.send(request)
        io.lengthPrefixed()
    }

    private fun open(timeoutMs: Int) = Socket().apply {
        connect(InetSocketAddress("127.0.0.1", PORT), 1_500)
        soTimeout = timeoutMs
    }

    private class Io(private val s: Socket) {
        private val input = DataInputStream(s.getInputStream())

        fun send(request: String) {
            val bytes = request.toByteArray(Charsets.UTF_8)
            s.getOutputStream().write("%04x".format(bytes.size).toByteArray() + bytes)
            s.getOutputStream().flush()
            val status = ByteArray(4).also { input.readFully(it) }.toString(Charsets.US_ASCII)
            if (status != "OKAY") throw java.io.IOException(runCatching { lengthPrefixed() }.getOrDefault(status))
        }

        fun lengthPrefixed(): String {
            val len = ByteArray(4).also { input.readFully(it) }.toString(Charsets.US_ASCII).toInt(16)
            return ByteArray(len).also { input.readFully(it) }.toString(Charsets.UTF_8)
        }
    }

    companion object {
        // 5037. leave it alone, other tools live there
        const val PORT = 5037
        private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

        /** `host:devices-l`'s answer as devices: "SERIAL  state product:x model:y device:z transport_id:n". */
        fun parseDevices(text: String): List<Device> = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) return@mapNotNull null
            val tags = parts.drop(2).mapNotNull { p -> p.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            Device(parts[0], parts[1], tags["model"]?.replace('_', ' '), tags["product"])
        }.toList()

        /** The adb bundled with the installed app, under its resources folder. */
        fun bundledHere(): File? = System.getProperty("compose.application.resources.dir")
            ?.let { File(it, if (isWindows) "adb/adb.exe" else "adb/adb") }
    }
}
