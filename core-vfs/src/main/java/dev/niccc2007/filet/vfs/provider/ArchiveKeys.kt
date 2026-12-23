package dev.niccc2007.filet.vfs.provider

import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import net.lingala.zip4j.ZipFile as Zip4jFile
import net.lingala.zip4j.exception.ZipException as Zip4jException
import net.lingala.zip4j.model.enums.EncryptionMethod as Zip4jEncryption

/**
 * Where the archive provider gets an encrypted archive's password.
 *
 * Asked for when a file in the archive is first opened, extracted, copied out or changed, never
 * to list it: a zip stores its names in the clear, so what is inside can be seen without the
 * password, and only the bytes need it. The app holds the answer until the archive is closed.
 * [NONE] has nothing to give, which refuses every encrypted read: a provider made without a
 * window to ask in (a script, a test) never waits on a question nobody can answer.
 */
interface ArchiveKeys {

    /**
     * [archive]'s password: the one held, or asked for when none is held or [wrong] says the held
     * one failed. Null when none was given (Cancel, or nothing on screen to ask in).
     *
     * The array is the caller's: it is blanked once the read or the change has started.
     *
     * @param archive the archive's own path, the key everything about it is held under.
     * @param reason what the password is for, as the end of a sentence: "to open a.m4a".
     */
    suspend fun passwordFor(archive: String, reason: String, wrong: Boolean): CharArray?

    /** The password held for [archive] did not open it: forget it. */
    fun reject(archive: String)

    /**
     * [archive] holds encrypted files: told each time its listing is read, before any password
     * is asked, so whatever is read out of it is kept privately from the first file on. A copy's
     * folder is chosen before the read that asks for the password, so "the password is held"
     * comes one file too late.
     */
    fun noticed(archive: String) {}

    companion object {
        val NONE: ArchiveKeys = object : ArchiveKeys {
            override suspend fun passwordFor(archive: String, reason: String, wrong: Boolean): CharArray? = null
            override fun reject(archive: String) {}
        }
    }
}

/** A password that did not open the archive. Thrown by a reader, so the provider can ask again. */
class WrongPassword(message: String = "That password did not open it.", cause: Throwable? = null) : IOException(message, cause)

/**
 * The zip side of encryption: which members are encrypted, how, and reading one with a password.
 *
 * Read through zip4j, whose header reader keeps each entry's encryption flag and AES record. The
 * JDK's reader cannot help: newer ones refuse an encrypted zip outright ("invalid CEN header
 * (encrypted entry)"), and Android's lists one and then fails on, or worse returns, the
 * encrypted bytes of each member.
 */
internal object ZipLocks {

    /** The names of [file]'s encrypted file members, empty when none are or the table is unreadable. */
    fun encryptedNames(file: File): Set<String> = runCatching {
        Zip4jFile(file).use { z ->
            z.fileHeaders.asSequence().filter { it.isEncrypted && !it.isDirectory }.map { normaliseMember(it.fileName) }.toHashSet()
        }
    }.getOrDefault(emptySet())

    /**
     * [file]'s members from zip4j, when it has encrypted ones: the listing for a zip the JDK
     * refused for that reason. Null when zip4j cannot read the table either, or nothing in it is
     * encrypted, so the caller's salvage has its turn.
     */
    fun listing(file: File): List<Member>? = runCatching {
        Zip4jFile(file).use { z ->
            val headers = z.fileHeaders
            if (headers.none { it.isEncrypted }) return@use null
            headers.map {
                Member(
                    normaliseMember(it.fileName),
                    it.isDirectory,
                    if (it.isDirectory) -1L else it.uncompressedSize,
                    runCatching { it.lastModifiedTimeEpoch }.getOrDefault(0L),
                    encrypted = it.isEncrypted && !it.isDirectory,
                )
            }
        }
    }.getOrNull()

    /**
     * How [file]'s members are encrypted, as the method a new member is written with, or null
     * when none is. Taken from the first encrypted member: a zip written by one tool uses one
     * method throughout, and a new file sealed the same way opens with the same password.
     *
     * @throws IOException when the zip uses a method Filet cannot write (PKWARE strong encryption).
     */
    fun methodOf(file: File): EncryptionMethod? {
        val h = Zip4jFile(file).use { z -> z.fileHeaders.firstOrNull { it.isEncrypted && !it.isDirectory } } ?: return null
        return methodOf(h)
    }

    /** How the encrypted member [h] is encrypted. @throws IOException for PKWARE strong encryption. */
    fun methodOf(h: FileHeader): EncryptionMethod = when (h.encryptionMethod) {
        Zip4jEncryption.AES ->
            if (h.aesExtraDataRecord?.aesKeyStrength == AesKeyStrength.KEY_STRENGTH_128) EncryptionMethod.AES_128 else EncryptionMethod.AES_256
        Zip4jEncryption.ZIP_STANDARD -> EncryptionMethod.ZIP_CRYPTO
        else -> throw IOException(STRONG)
    }

    // ── writing an encrypted zip ──
    //
    // An encrypted zip is written whole by zip4j. commons-compress, which writes every other zip
    // here, can neither encrypt nor copy an encrypted member as it is: its raw copy refuses one
    // ("Unsupported feature encryption"), and the headers it writes never carry the encryption
    // flag. So each kept member is read with the password and sealed again as it was: the same
    // method, the same compression, the same time; and a member that was not encrypted stays so.

    /**
     * [h], read out of [from] with its password, written into [out] as [name], encrypted and
     * compressed as it was. [copy] moves the bytes, so the caller can count them and stop.
     */
    fun putKept(from: Zip4jFile, h: FileHeader, name: String, out: ZipOutputStream, copy: (InputStream, OutputStream) -> Unit) {
        if (h.isDirectory) return putDir(name, out, runCatching { h.lastModifiedTimeEpoch }.getOrNull())
        val p = ZipParameters()
        p.fileNameInZip = name
        runCatching { h.lastModifiedTimeEpoch }.getOrNull()?.let { p.lastModifiedFileTime = it }
        // An AES member's header says "AES" where the method goes; the real one is in its AES record.
        val real = if (h.encryptionMethod == Zip4jEncryption.AES) h.aesExtraDataRecord?.compressionMethod else h.compressionMethod
        p.compressionMethod = if (real == CompressionMethod.STORE) CompressionMethod.STORE else CompressionMethod.DEFLATE
        p.entrySize = h.uncompressedSize
        if (h.isEncrypted) ZipWriter.encrypt(p, methodOf(h)) else p.isEncryptFiles = false
        out.putNextEntry(p)
        from.getInputStream(h).use { copy(it, out) }
        out.closeEntry()
    }

    /** A new file, [body], written into [out] as [name]: sealed with [method] when there is one. */
    fun putFresh(name: String, body: File, method: EncryptionMethod?, out: ZipOutputStream, copy: (InputStream, OutputStream) -> Unit) {
        val p = ZipParameters()
        p.fileNameInZip = name
        p.lastModifiedFileTime = System.currentTimeMillis()
        // Stored when it is compressed already, as Compress and a plain zip's edit do: deflating
        // a video only costs time. See ArchiveWriter.alreadyCompressed.
        p.compressionMethod = if (ArchiveWriter.alreadyCompressed(name)) CompressionMethod.STORE else CompressionMethod.DEFLATE
        p.entrySize = body.length()
        if (method != null) ZipWriter.encrypt(p, method) else p.isEncryptFiles = false
        out.putNextEntry(p)
        body.inputStream().use { copy(it, out) }
        out.closeEntry()
    }

    /** A folder entry. Never encrypted: zip4j writes a folder stored and plain whatever it is given. */
    fun putDir(name: String, out: ZipOutputStream, mtime: Long? = null) {
        val p = ZipParameters()
        p.fileNameInZip = name.trimEnd('/') + "/"
        p.lastModifiedFileTime = mtime ?: System.currentTimeMillis()
        out.putNextEntry(p)
        out.closeEntry()
    }

    /**
     * Member [name] of [file] read with [password]: through the volumes too, for a split set's
     * final `.zip`. Null when there is no such file member.
     *
     * @throws WrongPassword when zip4j's check of the password fails, which it does before the
     *   first byte (the AES verifier, the ZipCrypto check byte).
     */
    fun open(file: File, name: String, password: CharArray): InputStream? {
        val z = Zip4jFile(file, password)
        val header = try {
            z.fileHeaders.firstOrNull { !it.isDirectory && normaliseMember(it.fileName) == name }
        } catch (e: Exception) {
            z.close()
            throw e
        } ?: run { z.close(); return null }
        val inner = try {
            z.getInputStream(header)
        } catch (e: Exception) {
            z.close()
            throw if (isWrong(e)) WrongPassword(cause = e) else e
        }
        // The ZipFile owns the file handles, so it outlives the stream and closes with it.
        return object : InputStream() {
            override fun read(): Int = guard { inner.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = guard { inner.read(b, off, len) }
            override fun available(): Int = inner.available()
            override fun close() {
                runCatching { inner.close() }
                runCatching { z.close() }
            }
        }
    }

    /**
     * A ZipCrypto check byte passes one wrong password in 256; the CRC at the end of the member
     * is what catches it, and it is said as the password's fault, not as damage.
     */
    private inline fun guard(read: () -> Int): Int = try {
        read()
    } catch (e: Zip4jException) {
        throw if (isWrong(e)) WrongPassword(cause = e) else e
    }

    /** Whether [t] says the password was wrong rather than the archive damaged. */
    fun isWrong(t: Throwable): Boolean {
        // dig down to the real reason
        var e: Throwable? = t
        while (e != null) {
            if (e is WrongPassword) return true
            if (e is Zip4jException && (e.type == Zip4jException.Type.WRONG_PASSWORD || e.type == Zip4jException.Type.CHECKSUM_MISMATCH)) return true
            e = e.cause
        }
        return false
    }

    const val STRONG =
        "This zip uses PKWARE's strong encryption, which Filet cannot read or write. 7-Zip and WinZip can open it."
}

/**
 * The 7z side: whether anything in one is encrypted.
 *
 * commons-compress fills in a member's coders only when its stream is built, so a listing alone
 * says nothing about encryption. Moving to each member builds its stream without decoding it,
 * which is enough to read the coders. An LZMA stream reads its first bytes as it is built, and an
 * encrypted folder refuses them without a password: that refusal answers it too.
 */
internal object SevenZLocks {

    /**
     * Walks [z] to the end and says how its members are encrypted: [ALL] when a folder refused
     * to be built without a password (then every member with content counts as encrypted),
     * [SOME] when some members' coders include AES (each one says which), [NONE] otherwise.
     */
    fun walk(z: SevenZFile): Int = try {
        var any = false
        while (true) {
            val e = z.nextEntry ?: break
            if (sealed(e)) any = true
        }
        if (any) SOME else NONE
    } catch (_: PasswordRequiredException) {
        ALL
    }

    /** Whether [e]'s coders, once walked to, include AES. */
    fun sealed(e: org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry): Boolean =
        e.hasStream() && e.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true

    /**
     * Whether anything in the 7z [file] is encrypted: its names, or the content of a member.
     * A 7z that cannot be read at all counts as encrypted, the safe direction for the one caller,
     * which refuses to rewrite it.
     */
    fun any(file: File): Boolean = try {
        SevenZFile.builder().setFile(file).get().use { walk(it) != NONE }
    } catch (_: IOException) {
        true
    }

    const val NONE = 0
    const val SOME = 1
    const val ALL = 2
}

/**
 * What writing into an encrypted zip needs: its password, and the method a new member is sealed
 * with so it opens with the same password as the rest. See [ZipLocks.methodOf].
 */
internal class ZipLock(val password: CharArray, val method: EncryptionMethod)
