package dev.niccc2007.filet.vfs.elevated

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The few words Filet and its elevated service say to each other over TCP on 127.0.0.1, one
 * request per connection. Both ends are in this file so they cannot drift.
 *
 * TCP and not a Unix socket: SELinux checks a Unix socket's `connectto` from the app's domain to
 * the shell's, which Android's policy does not allow, while a loopback TCP connection carries no
 * such check. Any app may open a loopback port, so each side proves itself on every connection,
 * and neither ever sends the secret: the service gives Filet a token (its broadcast to Filet's
 * package, which only the shell user or root can send), and each request carries a fresh nonce
 * and [proof] of the token over it. The service answers with its own proof before anything else,
 * so a stranger listening on a port the service left behind learns nothing and is believed in
 * nothing. The connecting uid is checked as well, from /proc/net ([ProcNet]).
 *
 * A request is [MAGIC], [VERSION], the nonce, Filet's proof, an [Op] and its arguments. The
 * answer is the service's proof, then [OK] or [ERR] (a [PrivilegedFs.Refused.Kind] and a
 * message). Bytes of a file or a command's input go as chunks: a length, the bytes, and a zero
 * length to end.
 */
object ElevatedWire {
    // spells FILE. i was proud for a minute
    const val MAGIC = 0x46494C45 // "FILE"
    const val VERSION = 1
    const val OK = 0
    const val ERR = 1

    /** Where Filet reaches the service: its port on 127.0.0.1 and the token it was given. */
    data class Endpoint(val port: Int, val token: String)

    /** A request's nonce, and the length of a [proof]. */
    const val NONCE = 16
    const val PROOF = 32

    /** Who is proving: Filet asking, or the service answering. Never the same bytes both ways. */
    enum class Side(val tag: Byte) { FILET(0x46), SERVICE(0x53) }

    /** HMAC-SHA256 of the side and the nonce, keyed by the token. */
    fun proof(token: String, side: Side, nonce: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        mac.update(side.tag)
        return mac.doFinal(nonce)
    }

    /** Compared in time that doesn't depend on where they differ. */
    fun sameProof(a: ByteArray, b: ByteArray): Boolean = java.security.MessageDigest.isEqual(a, b)

    // New ops go last: the ordinal is what travels.
    /** New operations go at the end: a running service and Filet agree on each one's number. */
    enum class Op { PING, LIST, STAT, READ, WRITE, MKDIRS, DELETE, RENAME, EXEC, STOP, ADB_WIFI, ROLLBACK, DEFAULT }

    const val CHUNK = 64 * 1024

    /** [Op.ADB_WIFI]'s sub-commands, for both ends. */
    object AdbWifiOp {
        const val SUPPORTED = "supported"
        const val TRUST = "trust"
        const val PAIR = "pair"
        const val PAIR_STOP = "pair-stop"
    }

    /**
     * [Op.ROLLBACK]'s sub-commands. LIST answers one line per available rollback,
     * "<id> <package> <from version code> <to version code>"; COMMIT takes an id and answers "ok"
     * or "error: <why>".
     */
    object RollbackOp {
        const val LIST = "list"
        const val COMMIT = "commit"
    }

    /** Copy [from] to [to] as chunks, ending with a zero length. */
    fun sendChunks(from: InputStream, to: DataOutputStream) {
        val buf = ByteArray(CHUNK)
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            if (n == 0) continue
            to.writeInt(n)
            to.write(buf, 0, n)
        }
        to.writeInt(0)
        to.flush()
    }

    /** Read chunks from [from] into [to] until the zero length. */
    fun receiveChunks(from: DataInputStream, to: OutputStream) {
        val buf = ByteArray(CHUNK)
        while (true) {
            val n = from.readInt()
            if (n == 0) break
            require(n in 1..CHUNK) { "bad chunk $n" }
            from.readFully(buf, 0, n)
            to.write(buf, 0, n)
        }
    }

    fun writeEntry(out: DataOutputStream, e: PrivilegedFs.Entry) {
        out.writeUTF(e.name)
        out.writeBoolean(e.isDir)
        out.writeLong(e.size)
        out.writeLong(e.mtime)
    }

    fun readEntry(input: DataInputStream) =
        PrivilegedFs.Entry(input.readUTF(), input.readBoolean(), input.readLong(), input.readLong())
}

/**
 * The uid behind a loopback TCP connection, from /proc/net/tcp and tcp6: the line whose local port
 * is the client's and whose remote port is the service's is the client's own socket, and its uid
 * column is the caller. Pure, for the test; the service reads the files.
 */
object ProcNet {
    fun uidOf(table: String, clientPort: Int, serverPort: Int): Int? {
        for (line in table.lineSequence()) {
            val f = line.trim().split(Regex("\\s+"))
            if (f.size < 8 || !f[0].endsWith(":")) continue
            val local = f[1].substringAfterLast(':').toIntOrNull(16) ?: continue
            val remote = f[2].substringAfterLast(':').toIntOrNull(16) ?: continue
            if (local == clientPort && remote == serverPort) return f[7].toIntOrNull()
        }
        return null
    }
}

/**
 * Who may ask the service what. Filet's own uid asks anything; the starters' uids (shell, root, or
 * the service's own) may only ask whether it runs and tell it to stop, which is how a new start
 * replaces an old one. Everyone else is refused: the service serves Filet only.
 */
object CallerCheck {
    const val ROOT_UID = 0
    // uid 2000. the shell. be careful
    const val SHELL_UID = 2000

    fun allows(peerUid: Int, filetUid: Int, selfUid: Int, op: ElevatedWire.Op): Boolean = when {
        filetUid >= 0 && peerUid == filetUid -> true
        peerUid == selfUid || peerUid == ROOT_UID || peerUid == SHELL_UID ->
            op == ElevatedWire.Op.PING || op == ElevatedWire.Op.STOP
        else -> false
    }
}
