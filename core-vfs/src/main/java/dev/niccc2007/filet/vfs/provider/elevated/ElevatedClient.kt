package dev.niccc2007.filet.vfs.provider.elevated

import java.net.InetSocketAddress
import java.net.Socket
import dev.niccc2007.filet.vfs.elevated.ElevatedWire
import dev.niccc2007.filet.vfs.elevated.ElevatedWire.Op
import dev.niccc2007.filet.vfs.elevated.PrivilegedFs
import dev.niccc2007.filet.vfs.elevated.PrivilegedFs.Refused
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Filet's end of the connection to its elevated service ([ElevatedServer]): 127.0.0.1 at the port
 * the service announced, with the token it gave ([endpoint]). One connection per call, each
 * blocking: callers are on an IO thread. A call to a service that is not there throws [Refused]
 * with [Refused.Kind.GONE] and marks it not [running].
 */
class ElevatedClient(
    private val endpoint: () -> ElevatedWire.Endpoint?,
    /** Told when a service that answered before stops answering: Filet may start it again. */
    private val onGone: () -> Unit = {},
) : PrivilegedFs {

    @Volatile
    private var alive = false

    private val random = java.security.SecureRandom()

    override fun running(): Boolean = alive

    /** What [ping] learns: who the service runs as, who started it, and when. */
    data class Info(val version: Int, val uid: Int, val pid: Int, val source: String, val since: Long) {
        val root get() = uid == 0
    }

    class Ran(val exit: Int, val out: String, val err: String) {
        val ok get() = exit == 0
        /** What to tell someone when it failed: the command's own last line. */
        val why get() = (err.ifBlank { out }).trim().lines().lastOrNull { it.isNotBlank() } ?: "exit $exit"
    }

    /** Asks whether the service runs; updates [running]. Null when it does not. */
    fun ping(): Info? {
        val info = runCatching {
            call(Op.PING) { _, input -> Info(input.readInt(), input.readInt(), input.readInt(), input.readUTF(), input.readLong()) }
        }.getOrNull()
        alive = info != null
        return info
    }

    /** Ends the service. True when it answered. */
    fun stop(): Boolean {
        val done = runCatching { call(Op.STOP) { _, _ -> } }.isSuccess
        alive = false
        return done
    }

    override fun list(path: String): List<PrivilegedFs.Entry>? = call(Op.LIST, { writeUTF(path) }) { _, input ->
        val n = input.readInt()
        if (n < 0) null else List(n) { ElevatedWire.readEntry(input) }
    }

    override fun stat(path: String): PrivilegedFs.Entry? = call(Op.STAT, { writeUTF(path) }) { _, input ->
        if (input.readBoolean()) ElevatedWire.readEntry(input) else null
    }

    override fun openRead(path: String, offset: Long): InputStream {
        val (socket, input) = open(Op.READ) { writeUTF(path); writeLong(offset) }
        return object : FilterInputStream(input) {
            override fun close() {
                runCatching { super.close() }
                runCatching { socket.close() }
            }
        }
    }

    override fun openWrite(path: String, append: Boolean): OutputStream {
        val (socket, input) = open(Op.WRITE) { writeUTF(path); writeBoolean(append) }
        val out = DataOutputStream(BufferedOutputStream(socket.outputStream, ElevatedWire.CHUNK + 8))
        return object : OutputStream() {
            private val one = ByteArray(1)
            private var closed = false

            override fun write(b: Int) {
                one[0] = b.toByte()
                write(one, 0, 1)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                var left = len
                while (left > 0) {
                    val n = minOf(left, ElevatedWire.CHUNK)
                    out.writeInt(n)
                    out.write(b, at, n)
                    at += n
                    left -= n
                }
            }

            override fun flush() = out.flush()

            /** The file is whole only when the service says so, after it has synced it. */
            override fun close() {
                if (closed) return
                closed = true
                try {
                    out.writeInt(0)
                    out.flush()
                    answer(input)
                } finally {
                    runCatching { socket.close() }
                }
            }
        }
    }

    override fun mkdirs(path: String) = call(Op.MKDIRS, { writeUTF(path) }) { _, _ -> }

    override fun delete(path: String, recursive: Boolean) = call(Op.DELETE, { writeUTF(path); writeBoolean(recursive) }) { _, _ -> }

    override fun rename(from: String, to: String) = call(Op.RENAME, { writeUTF(from); writeUTF(to) }) { _, _ -> }

    /** Run [argv] as the service's user; [stdin] is fed to it whole. */
    /** Android's Wi-Fi adb, through the service ([AdbWifi]): "true"/"false", "ok", or "error: ...". */
    fun adbWifi(sub: String, vararg args: String): String = call(Op.ADB_WIFI, {
        writeUTF(sub)
        writeInt(args.size)
        args.forEach { writeUTF(it) }
    }) { _, input -> input.readUTF() }

    /** Android's rollbacks ([ElevatedWire.RollbackOp]); the answer as the service gave it. */
    fun rollback(sub: String, vararg args: String): String = call(Op.ROLLBACK, {
        writeUTF(sub)
        writeInt(args.size)
        args.forEach { writeUTF(it) }
    }) { _, input -> input.readUTF() }

    /** Make [chosen] the app that answers [action] for [user], as Android's "Always" does; "ok", or why not. */
    fun makeDefault(user: Int, action: String, type: String?, chosen: String, all: List<String>): String = call(Op.DEFAULT, {
        val args = listOf(user.toString(), action, type.orEmpty(), chosen) + all
        writeInt(args.size)
        args.forEach { writeUTF(it) }
    }) { _, input -> input.readUTF() }

    fun exec(argv: List<String>, stdin: InputStream? = null): Ran {
        val (socket, input) = open(Op.EXEC) {
            writeInt(argv.size)
            argv.forEach { writeUTF(it) }
            flush()
            if (stdin != null) ElevatedWire.sendChunks(stdin, this) else writeInt(0)
        }
        socket.use {
            val exit = input.readInt()
            val out = ByteArray(input.readInt()).also { input.readFully(it) }
            val err = ByteArray(input.readInt()).also { input.readFully(it) }
            return Ran(exit, String(out), String(err))
        }
    }

    /** `exec` through `sh -c`, for a line with pipes or redirects. */
    fun shell(line: String, stdin: InputStream? = null): Ran = exec(listOf("sh", "-c", line), stdin)

    // ── plumbing ──

    private fun <T> call(op: Op, args: DataOutputStream.() -> Unit = {}, read: (Socket, DataInputStream) -> T): T {
        val (socket, input) = open(op, args)
        socket.use {
            try {
                return read(it, input)
            } catch (e: java.io.IOException) {
                // A connection cut mid-answer on 127.0.0.1 is the service dying under the call.
                if (e !is Refused) lost()
                throw e
            }
        }
    }

    /**
     * The service stopped answering: say so once, the moment it is seen.
     *
     * Bug identified here: a connection that opened and then closed before the service's proof (a
     * service being killed as adbd restarts) marked it not running without telling Filet, so the
     * start again waited for the next 30-second look. Every way a call finds it gone ends here.
     */
    private fun lost() {
        val was = alive
        alive = false
        if (was) onGone()
    }

    /** Connect, send [op] and its [args], and read the first answer; the socket is the caller's. */
    private fun open(op: Op, args: DataOutputStream.() -> Unit): Pair<Socket, DataInputStream> {
        val at = endpoint() ?: run {
            alive = false
            throw Refused(Refused.Kind.GONE, "Elevated access is not running")
        }
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress("127.0.0.1", at.port), 2_000)
            socket.tcpNoDelay = true
        } catch (e: java.io.IOException) {
            runCatching { socket.close() }
            lost()
            throw Refused(Refused.Kind.GONE, "Elevated access is not running")
        }
        try {
            val out = DataOutputStream(BufferedOutputStream(socket.outputStream))
            out.writeInt(ElevatedWire.MAGIC)
            out.writeInt(ElevatedWire.VERSION)
            val nonce = ByteArray(ElevatedWire.NONCE).also { random.nextBytes(it) }
            out.write(nonce)
            out.write(ElevatedWire.proof(at.token, ElevatedWire.Side.FILET, nonce))
            out.writeByte(op.ordinal)
            out.args()
            out.flush()
            val input = DataInputStream(BufferedInputStream(socket.inputStream, ElevatedWire.CHUNK))
            // The service proves itself before anything it says is believed. No proof (a closed
            // connection, or the wrong bytes) is a port the service no longer holds.
            val theirs = ByteArray(ElevatedWire.PROOF)
            val proven = runCatching { input.readFully(theirs) }.isSuccess &&
                ElevatedWire.sameProof(theirs, ElevatedWire.proof(at.token, ElevatedWire.Side.SERVICE, nonce))
            if (!proven) {
                lost()
                throw Refused(Refused.Kind.GONE, "Elevated access is not running")
            }
            answer(input)
            alive = true
            return socket to input
        } catch (e: Throwable) {
            runCatching { socket.close() }
            if (e is java.io.IOException && e !is Refused) lost()
            throw e
        }
    }

    private fun answer(input: DataInputStream) {
        when (input.readUnsignedByte()) {
            ElevatedWire.OK -> Unit
            else -> {
                val kind = Refused.Kind.entries.getOrElse(input.readUnsignedByte()) { Refused.Kind.IO }
                throw Refused(kind, input.readUTF())
            }
        }
    }
}
