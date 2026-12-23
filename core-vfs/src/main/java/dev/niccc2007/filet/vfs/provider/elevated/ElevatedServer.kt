package dev.niccc2007.filet.vfs.provider.elevated

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import dev.niccc2007.filet.vfs.elevated.CallerCheck
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import dev.niccc2007.filet.vfs.elevated.PickerMark
import dev.niccc2007.filet.vfs.elevated.ElevatedWire
import dev.niccc2007.filet.vfs.elevated.ElevatedWire.Op
import dev.niccc2007.filet.vfs.elevated.ProcNet
import dev.niccc2007.filet.vfs.elevated.PrivilegedFs
import dev.niccc2007.filet.vfs.elevated.PrivilegedFs.Refused.Kind
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.system.exitProcess

/**
 * Elevated access's service: a process of Filet's own code, run by `app_process` as the shell
 * user (started over adb) or as root (started under su), that reads and writes what Filet cannot
 * and runs the commands its powers need. See [ElevatedStart] for the line that starts it.
 *
 * It has no Android app around it: no Context, no main thread, only the framework classes
 * `app_process` loads. It listens on 127.0.0.1 at a port of the system's choosing and answers a
 * request only with the token it gave Filet and from Filet's uid ([CallerCheck], [ProcNet]); one
 * request per connection, each on its own thread. Port and token reach Filet in a broadcast to
 * Filet's package. It ends when told to stop, or when Filet is uninstalled.
 */
object ElevatedServer {

    /** When this service started, for "Started by Filet Desktop · 20:41". */
    @Volatile
    private var startedAt = 0L

    @JvmStatic
    fun main(args: Array<String>) {
        val pkg = args.getOrNull(0) ?: exitProcess(64)
        val source = args.getOrNull(1) ?: ElevatedStart.Source.USB.word
        // Its own session, so the adb shell that started it can close (and Wireless debugging go
        // off) without taking it along.
        runCatching { android.system.Os.setsid() }
        startedAt = System.currentTimeMillis()
        // The start line waits for this before its shell ends (ElevatedStart.command).
        println("${ElevatedStart.STARTED} starting")
        val selfUid = android.os.Process.myUid()
        val filetUid = uidOf(pkg)
        if (filetUid == null) {
            println("filet-elevated: $pkg is not installed")
            exitProcess(2)
        }
        replaceOlder()
        // port zero means surprise me
        val server = runCatching { ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) }.getOrElse {
            println("filet-elevated: could not listen: ${it.message}")
            exitProcess(3)
        }
        val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        selfGrants(pkg)
        println("${ElevatedStart.RUNNING} as uid $selfUid for $pkg (uid $filetUid), started by $source")
        announce(pkg, source, server.localPort, token)
        watchInstall(pkg, source)
        // please don't break this. please
        while (true) {
            val socket = runCatching { server.accept() }.getOrNull() ?: continue
            Thread({ serve(socket, filetUid, selfUid, source, server.localPort, token) }, "filet-elevated-call").apply { isDaemon = true }.start()
        }
    }

    /** A service already running from an earlier start is ended, so one answers at a time. */
    private fun replaceOlder() {
        val me = android.os.Process.myPid()
        for (pid in run(listOf("pidof", "filet_elevated")).out.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }) {
            if (pid != me) runCatching { android.os.Process.killProcess(pid) }
        }
    }

    private fun uidOf(pkg: String): Int? {
        val listing = run(listOf("cmd", "package", "list", "packages", "-U", pkg)).out
            .ifBlank { run(listOf("pm", "list", "packages", "-U", pkg)).out }
        return ElevatedStart.uidFrom(listing, pkg)
    }

    /**
     * What Filet keeps after this: the right to switch Wireless debugging off (and on again after
     * a restart) and exact app sizes. Both are Filet's own afterwards, held without the service.
     */
    private fun selfGrants(pkg: String) {
        run(listOf("pm", "grant", pkg, "android.permission.WRITE_SECURE_SETTINGS"))
        run(listOf("appops", "set", pkg, "GET_USAGE_STATS", "allow"))
    }

    /**
     * Tells Filet it runs and where: its port and the token, to Filet's package alone (stopped or
     * not: flag 32 is FLAG_INCLUDE_STOPPED_PACKAGES), so Filet need not be open when Filet Desktop
     * starts it.
     */
    private fun announce(pkg: String, source: String, port: Int, token: String) {
        run(listOf("am", "broadcast", "-a", "$pkg.action.ELEVATED_UP", "-p", pkg, "-f", "32",
            "--es", "source", source, "--ei", "port", port.toString(), "--es", "token", token))
    }

    /**
     * Ends with Filet: uninstalled, or updated. An update deletes the APK this runs from, and a
     * class not yet loaded from it would fail, so on an update it first starts a fresh service
     * from the new APK, with the same source: an update never costs elevated access, even one
     * started from a PC that has since been unplugged.
     */
    private fun watchInstall(pkg: String, source: String) {
        val apk = System.getProperty("java.class.path").orEmpty()
        Thread({
            while (true) {
                Thread.sleep(60_000)
                if (uidOf(pkg) == null) {
                    putPickerBack()
                    println("${ElevatedStart.STOPPED}: $pkg was uninstalled")
                    exitProcess(0)
                }
                val now = ElevatedStart.apkFrom(run(listOf("pm", "path", pkg)).out)
                if (now != null && apk.isNotEmpty() && now != apk) {
                    val from = ElevatedStart.Source.entries.firstOrNull { it.word == source } ?: ElevatedStart.Source.USB
                    runCatching { run(listOf("sh", "-c", ElevatedStart.command(now, pkg, from))) }
                    exitProcess(0)
                }
            }
        }, "filet-elevated-watch").apply { isDaemon = true }.start()
    }

    /** Filet was standing in for Android's file picker and is gone: the phone's own goes back on. */
    private fun putPickerBack() {
        val note = File(PickerMark.FILE)
        val back = runCatching { PickerMark.putBack(note.readText()) }.getOrDefault(emptyList())
        for (command in back) runCatching { run(command) }
        if (back.isNotEmpty()) note.delete()
    }

    private fun serve(socket: Socket, filetUid: Int, selfUid: Int, source: String, port: Int, token: String) {
        socket.use { serveOn(socket, filetUid, selfUid, source, port, token) }
    }

    /** The uid that opened [socket], or null when /proc/net doesn't say. */
    private fun peerUid(socket: Socket, port: Int): Int? {
        val client = socket.port
        for (table in listOf("/proc/net/tcp6", "/proc/net/tcp")) {
            val text = runCatching { File(table).readText() }.getOrNull() ?: continue
            ProcNet.uidOf(text, client, port)?.let { return it }
        }
        return null
    }

    private fun serveOn(socket: Socket, filetUid: Int, selfUid: Int, source: String, port: Int, token: String) {
        val input = DataInputStream(BufferedInputStream(socket.inputStream))
        val out = DataOutputStream(BufferedOutputStream(socket.outputStream))
        try {
            if (input.readInt() != ElevatedWire.MAGIC) return
            val version = input.readInt()
            if (version != ElevatedWire.VERSION) return
            val nonce = ByteArray(ElevatedWire.NONCE).also { input.readFully(it) }
            val given = ByteArray(ElevatedWire.PROOF).also { input.readFully(it) }
            val op = Op.entries.getOrNull(input.readUnsignedByte()) ?: return
            // Both: proof of the token only Filet was given, and the uid that opened the
            // connection. A caller that fails either gets no answer at all, not even a refusal.
            val peer = peerUid(socket, port) ?: filetUid
            if (!ElevatedWire.sameProof(given, ElevatedWire.proof(token, ElevatedWire.Side.FILET, nonce))) return
            if (!CallerCheck.allows(peer, filetUid, selfUid, op)) return
            out.write(ElevatedWire.proof(token, ElevatedWire.Side.SERVICE, nonce))
            when (op) {
                Op.PING -> ok(out) {
                    writeInt(ElevatedWire.VERSION); writeInt(selfUid); writeInt(android.os.Process.myPid()); writeUTF(source); writeLong(startedAt)
                }
                Op.STOP -> {
                    ok(out) {}
                    println(ElevatedStart.STOPPED)
                    exitProcess(0)
                }
                Op.LIST -> {
                    val dir = File(input.readUTF())
                    val kids = dir.listFiles()
                    when {
                        kids != null -> ok(out) {
                            writeInt(kids.size)
                            for (k in kids) ElevatedWire.writeEntry(this, entry(k))
                        }
                        !dir.exists() -> fail(out, Kind.NOT_FOUND, dir.path)
                        !dir.isDirectory -> ok(out) { writeInt(-1) }
                        else -> fail(out, Kind.DENIED, dir.path)
                    }
                }
                Op.STAT -> {
                    val f = File(input.readUTF())
                    ok(out) {
                        writeBoolean(f.exists())
                        if (f.exists()) ElevatedWire.writeEntry(this, entry(f))
                    }
                }
                Op.READ -> {
                    val f = File(input.readUTF())
                    val offset = input.readLong()
                    if (!f.exists()) return fail(out, Kind.NOT_FOUND, f.path)
                    if (f.isDirectory) return fail(out, Kind.IO, "is a folder")
                    RandomAccessFile(f, "r").use { raf ->
                        if (offset > 0) raf.seek(offset)
                        ok(out) {}
                        val buf = ByteArray(ElevatedWire.CHUNK)
                        while (true) {
                            val n = raf.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                }
                Op.WRITE -> {
                    val f = File(input.readUTF())
                    val append = input.readBoolean()
                    if (f.isDirectory) return fail(out, Kind.IO, "is a folder")
                    f.parentFile?.let { if (!it.exists()) it.mkdirs() }
                    val stream = runCatching { FileOutputStream(f, append) }.getOrElse { return fail(out, Kind.DENIED, f.path) }
                    stream.use {
                        ok(out) {}
                        ElevatedWire.receiveChunks(input, it)
                        it.fd.sync()
                    }
                    ok(out) {}
                }
                Op.MKDIRS -> {
                    val f = File(input.readUTF())
                    if (f.isDirectory || f.mkdirs()) ok(out) {} else fail(out, if (f.exists()) Kind.EXISTS else Kind.DENIED, f.path)
                }
                Op.DELETE -> {
                    val f = File(input.readUTF())
                    val recursive = input.readBoolean()
                    when {
                        !f.exists() -> fail(out, Kind.NOT_FOUND, f.path)
                        f.isDirectory && !recursive && !f.list().isNullOrEmpty() -> fail(out, Kind.NOT_EMPTY, f.path)
                        (if (f.isDirectory) f.deleteRecursively() else f.delete()) -> ok(out) {}
                        else -> fail(out, Kind.DENIED, f.path)
                    }
                }
                Op.RENAME -> {
                    val from = File(input.readUTF())
                    val to = File(input.readUTF())
                    when {
                        !from.exists() -> fail(out, Kind.NOT_FOUND, from.path)
                        to.exists() && to.absolutePath != from.absolutePath -> fail(out, Kind.EXISTS, to.path)
                        else -> {
                            to.parentFile?.let { if (!it.exists()) it.mkdirs() }
                            if (from.renameTo(to)) ok(out) {} else fail(out, Kind.DENIED, from.path)
                        }
                    }
                }
                Op.ADB_WIFI -> {
                    val sub = input.readUTF()
                    val args = List(input.readInt()) { input.readUTF() }
                    val said = runCatching { AdbWifi.run(sub, args) }
                        .getOrElse { "error: " + (it.message ?: it.javaClass.simpleName) }
                    ok(out) { writeUTF(said) }
                }
                Op.ROLLBACK -> {
                    val sub = input.readUTF()
                    val args = List(input.readInt()) { input.readUTF() }
                    val said = runCatching { Rollbacks.run(sub, args, root = selfUid == 0) }
                        .getOrElse { "error: " + (it.message ?: it.javaClass.simpleName) }
                    ok(out) { writeUTF(said) }
                }
                Op.DEFAULT -> {
                    val args = List(input.readInt()) { input.readUTF() }
                    val said = runCatching { Defaults.set(args) }
                        .getOrElse { "error: " + (it.message ?: it.javaClass.simpleName) }
                    ok(out) { writeUTF(said) }
                }
                Op.EXEC -> {
                    val argv = List(input.readInt()) { input.readUTF() }
                    val result = run(argv, stdin = input)
                    ok(out) {
                        writeInt(result.exit)
                        writeBytes(this, result.outBytes)
                        writeBytes(this, result.errBytes)
                    }
                }
            }
        } catch (e: Throwable) {
            runCatching { fail(out, Kind.IO, e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun entry(f: File) = PrivilegedFs.Entry(f.name, f.isDirectory, if (f.isDirectory) -1L else f.length(), f.lastModified())

    private inline fun ok(out: DataOutputStream, body: DataOutputStream.() -> Unit) {
        out.writeByte(ElevatedWire.OK)
        out.body()
        out.flush()
    }

    private fun fail(out: DataOutputStream, kind: Kind, message: String) {
        out.writeByte(ElevatedWire.ERR)
        out.writeByte(kind.ordinal)
        out.writeUTF(message.take(2000))
        out.flush()
    }

    private fun writeBytes(out: DataOutputStream, b: ByteArray) {
        out.writeInt(b.size)
        out.write(b)
    }

    private class Ran(val exit: Int, val outBytes: ByteArray, val errBytes: ByteArray) {
        val out get() = String(outBytes)
    }

    /** Run [argv]; [stdin], when given, is chunks to feed it. Output is kept up to a megabyte each. */
    private fun run(argv: List<String>, stdin: DataInputStream? = null): Ran = runCatching {
        val p = ProcessBuilder(argv).start()
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val readers = listOf(p.inputStream to outBuf, p.errorStream to errBuf).map { (from, to) ->
            Thread { drain(from, to) }.apply { start() }
        }
        p.outputStream.use { sink -> if (stdin != null) ElevatedWire.receiveChunks(stdin, sink) }
        val exit = p.waitFor()
        readers.forEach { it.join(5_000) }
        Ran(exit, outBuf.toByteArray(), errBuf.toByteArray())
    }.getOrElse { Ran(-1, ByteArray(0), (it.message ?: "failed").toByteArray()) }

    private fun drain(from: InputStream, to: ByteArrayOutputStream) {
        val buf = ByteArray(8192)
        while (true) {
            val n = runCatching { from.read(buf) }.getOrDefault(-1)
            if (n < 0) break
            if (to.size() < 1 shl 20) to.write(buf, 0, n)
        }
    }
}
