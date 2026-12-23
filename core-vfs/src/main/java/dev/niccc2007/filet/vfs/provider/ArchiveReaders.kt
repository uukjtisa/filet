package dev.niccc2007.filet.vfs.provider

import dev.niccc2007.filet.vfs.RangedBlocks
import dev.niccc2007.filet.vfs.RangedChannel
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.LinkedHashMap
import java.util.zip.ZipFile

/**
 * Reading the inside of an archive, one small interface per container shape.
 *
 * The provider above this does addressing, directory synthesis and VFS types. This does the
 * formats, and the split is what keeps `ArchiveProvider` from turning into a `when` over ten
 * libraries.
 *
 * **The cost model is not the same for every format, and pretending it is would be the bug.**
 * A zip and a 7z carry an index, so listing one is a seek and a small read whatever it
 * weighs. A tar has no index at all: the only way to know what is in it is to read it from
 * the front, and through gzip or xz that means decompressing the whole thing. So tar listings
 * are cached, and reading a member out of one is deliberately a second pass rather than an
 * attempt to hold the archive open.
 */
internal data class Member(
    /** Always with forward separators and no leading one, whatever the format stored. */
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: Long,
    /**
     * Its bytes are encrypted: listed by name like any other, read only with the archive's
     * password. Never set on a folder; a folder holds no bytes to encrypt.
     */
    val encrypted: Boolean = false,
)

internal interface ArchiveReader {
    /** Every member, flattened. Directories may be implicit and are synthesised above. */
    fun members(): List<Member>

    /** @return a stream over one member, or null when the archive has no such member. */
    fun open(name: String): InputStream?

    /**
     * Every file member front to back, each handed to [visit] with a stream over its bytes, which
     * [visit] reads and does not close; it returns false to stop. A member that cannot be opened
     * comes with the failure instead of a stream. When the archive itself breaks between members,
     * [visit] is called once more with an empty name and the failure, and the walk ends.
     *
     * The default opens each member in turn. A reader that can only stream (tar, 7z) overrides
     * it, since opening member 900 there means reading the 899 before it again.
     */
    fun walk(visit: (Member, InputStream?, Throwable?) -> Boolean) {
        for (m in members()) {
            if (m.isDir) continue
            val opened = runCatching { open(m.name) }
            val stream = opened.getOrNull()
            val go = try {
                visit(m, stream, opened.exceptionOrNull())
            } finally {
                runCatching { stream?.close() }
            }
            if (!go) return
        }
    }

    /**
     * Every file front to back in one pass, whatever the format: its name, and its bytes or why it
     * has none. [visit] answers false to stop. A break between files comes as an empty name.
     *
     * [walk] for a format that streams anyway. RAR has its own, since there every file opened by
     * itself reads the archive again from its start.
     */
    fun sweep(visit: (String, InputStream?, Throwable?) -> Boolean) = walk { m, s, e -> visit(m.name, s, e) }
}

/** A member's bytes inside a stream the walk still owns: closing this leaves it open. */
private class Unclosed(private val inner: InputStream) : InputStream() {
    override fun read(): Int = inner.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
    override fun close() {}
}

/** The marker [ArchiveReader.walk] hands over when the archive breaks between members. */
internal val BROKE_BETWEEN = Member("", isDir = false, size = -1L, mtime = 0L)

/** Normalise a stored path: `./a\b/` and `/a/b` both become `a/b`. */
internal fun normaliseMember(raw: String): String =
    raw.replace('\\', '/').removePrefix("./").trim('/')

// ── zip ─────────────────────────────────────────────────────────────────────

/**
 * `java.util.zip`, which the whole APK subsystem already leans on.
 *
 * Kept rather than moved to commons-compress: it reads the central directory, it is what
 * `ApkTools` and `ArchiveFacts` already use, and swapping the reader under the APK work to
 * gain nothing measurable is how a working feature breaks.
 */
/**
 * @param password reads the members through zip4j with it; the encrypted ones need it, and the
 *   provider only passes one for those. Null reads through the JDK, as every other zip is.
 * @param flags marks the encrypted members, which costs a second read of the table. A listing
 *   that only wants names (the index's) does without.
 */
internal class ZipReader(
    private val file: File,
    private val password: CharArray? = null,
    private val flags: Boolean = true,
) : ArchiveReader {

    override fun members(): List<Member> {
        val listed = try {
            ZipFile(file).use { zip ->
                zip.entries().asSequence().map {
                    Member(normaliseMember(it.name), it.isDirectory, if (it.isDirectory) -1L else it.size, it.time)
                }.toList()
            }
        } catch (e: IOException) {
            if (!file.isFile) throw e
            // Refused for its encryption, not for damage: a newer JDK will not list a zip with an
            // encrypted member at all ("invalid CEN header (encrypted entry)"), though its table
            // is whole. Bug identified here: that zip went to the salvage below, whose read
            // through each member fails on encrypted bytes, and it was called damaged.
            ZipLocks.listing(file)?.let {
                ArchiveDamage.record(file, ArchiveDamage())
                return it
            }
            return MemberCache.get(file) { salvage(e) }
        }
        ArchiveDamage.record(file, ArchiveDamage())
        if (!flags) return listed
        // Android's JDK lists an encrypted zip and fails on, or returns the encrypted bytes of,
        // each member, so which members are encrypted is read from the table once more.
        val locked = ZipLocks.encryptedNames(file)
        if (locked.isEmpty()) return listed
        return listed.map { if (!it.isDir && it.name in locked) it.copy(encrypted = true) else it }
    }

    /**
     * The files read from their own headers, front to back, when the table of contents at the
     * end is missing or broken: what Info-ZIP's `zip -FF` does to rebuild one. A cut-short zip
     * loses its table first, since it is the last thing written, while every file before the
     * cut is intact. Also what reads a zip with other data written in front of it, which the
     * table's offsets no longer match.
     */
    private fun salvage(cause: IOException): List<Member> {
        val start = ArchiveStart.of(file, ArchiveKind.ZIP, "zip")
            ?: throw ArchiveUnreadable("${file.name} is not a zip Filet can read: no file was found in it.", cause)
        val out = ArrayList<Member>()
        val cut = ArrayList<String>()
        var stopped: String? = null
        streamed(start).use { zip ->
            while (true) {
                val entry = try { zip.nextEntry } catch (e: IOException) { stopped = e.message ?: "damaged"; null } ?: break
                val name = normaliseMember(entry.name)
                var size = if (entry.isDirectory) -1L else entry.size
                if (!entry.isDirectory) {
                    // Read through, which is the only way to find where the next file starts
                    // when sizes are written after the data, and the way a broken one shows.
                    try {
                        size = drain(zip)
                    } catch (e: IOException) {
                        cut += name
                        out += Member(name, false, entry.size.coerceAtLeast(-1L), entry.time)
                        stopped = e.message ?: "damaged"
                        break
                    }
                }
                out += Member(name, entry.isDirectory, size, entry.time)
            }
        }
        if (out.isEmpty()) {
            throw ArchiveUnreadable("${file.name} is too damaged to read: ${stopped ?: cause.message ?: "no file was found in it"}.", cause)
        }
        ArchiveDamage.record(file, ArchiveDamage(junk = start, rebuilt = true, stopped = stopped, cutShort = cut))
        return out
    }

    private fun streamed(start: Long) =
        org.apache.commons.compress.archivers.zip.ZipArchiveInputStream(
            BufferedInputStream(inputFrom(file, start), 64 * 1024),
            "UTF-8",
            true,
            // A stored file whose size is written after its data is legal and common from
            // phones and streaming writers; without this the reader refuses it.
            true,
        )

    private fun drain(input: InputStream): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) return total
            total += n
        }
    }

    override fun open(name: String): InputStream? {
        password?.let { return ZipLocks.open(file, name, it) }
        val zip = try {
            ZipFile(file)
        } catch (e: IOException) {
            if (!file.isFile) throw e
            return openSalvaged(name)
        }
        val entry = zip.getEntry(name) ?: zip.getEntry("$name/")
        if (entry == null || entry.isDirectory) {
            zip.close()
            return null
        }
        // The stream owns the ZipFile: closing the stream closes the archive, or every
        // preview leaks a handle until the collector happens to care.
        val src = zip.getInputStream(entry)
        return object : InputStream() {
            override fun read() = src.read()
            override fun read(b: ByteArray, off: Int, len: Int) = src.read(b, off, len)
            override fun available() = src.available()
            override fun close() { src.close(); zip.close() }
        }
    }

    /** One member of a zip whose table is broken: read through the headers to it. */
    private fun openSalvaged(name: String): InputStream? {
        val start = ArchiveStart.of(file, ArchiveKind.ZIP, "zip") ?: return null
        val zip = streamed(start)
        try {
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && normaliseMember(entry.name) == name) return zip
            }
        } catch (e: IOException) {
            zip.close()
            throw ArchiveUnreadable(DamageAware.cutShortMessage(name.substringAfterLast('/')), e)
        }
        zip.close()
        return null
    }
}

// ── a zip on another device ─────────────────────────────────────────────────

/**
 * A zip on another device, read where it lies: its table of contents and the members opened come
 * over, and nothing else of it does. Step 2 of `REMOTE-FILES.md`; the bytes are [RangedBlocks].
 *
 * Decision: commons-compress here, where [ZipReader] uses `java.util.zip`. That one opens a file
 * and nothing else, and the point of this reader is that there is no file; commons-compress takes
 * a seekable channel. The local reader stays as it is, for the reason written on it.
 *
 * Bug avoided here: by default commons-compress also reads every member's own header while it
 * opens, which on a share is one jump per member - a zip of ten thousand photos would come over
 * nearly whole just to be listed. `setIgnoreLocalFileHeader` keeps the opening read to the table
 * of contents, and a member's header is read only when that member is opened.
 *
 * The listing is kept against the stand-in file, which names one version of the remote zip (see
 * [RangedMounts]), so walking three folders down reads the table of contents once.
 */
internal class RangedZipReader(private val host: File, private val blocks: RangedBlocks) : ArchiveReader {

    private fun zip(): org.apache.commons.compress.archivers.zip.ZipFile =
        org.apache.commons.compress.archivers.zip.ZipFile.builder()
            .setSeekableByteChannel(RangedChannel(blocks))
            .setIgnoreLocalFileHeader(true)
            .get()

    override fun members(): List<Member> = MemberCache.get(host) {
        zip().use { zip ->
            zip.entries.asSequence().map {
                // Marked, so it carries the lock and gets no thumbnail; [open] says why it cannot be read.
                val sealed = !it.isDirectory && it.generalPurposeBit.usesEncryption()
                Member(normaliseMember(it.name), it.isDirectory, if (it.isDirectory) -1L else it.size, it.time, encrypted = sealed)
            }.toList()
        }
    }

    override fun open(name: String): InputStream? {
        val zip = zip()
        val entry = zip.getEntry(name) ?: zip.getEntry("$name/")
        if (entry == null || entry.isDirectory) {
            zip.close()
            return null
        }
        // Encrypted, or packed with a method this reader does not have. Said here, in words,
        // rather than as the library's exception naming a compression method by number.
        if (!zip.canReadEntryData(entry)) {
            zip.close()
            throw IOException(
                "${name.substringAfterLast('/')} is encrypted or packed in a way Filet cannot read " +
                    "from another device. Copy the zip to this phone to open it.",
            )
        }
        // The stream owns the archive, as in ZipReader: closing one closes the other.
        val src = zip.getInputStream(entry)
        return object : InputStream() {
            override fun read() = src.read()
            override fun read(b: ByteArray, off: Int, len: Int) = src.read(b, off, len)
            override fun available() = src.available()
            override fun close() { src.close(); zip.close() }
        }
    }
}

// ── tar, with or without a compressor in front of it ────────────────────────

/**
 * A tar stream. No index, so listing reads the whole archive.
 *
 * The member list is cached by path, size and modification time - the same key the thumbnail
 * cache uses - so walking three levels into a 200 MB `.tar.gz` decompresses it once rather
 * than once per directory.
 */
internal class TarReader(private val file: File, private val format: ArchiveFormat) : ArchiveReader {

    /**
     * Every member up to the end, or up to where the archive breaks.
     *
     * Bug identified here: the first read error threw the whole listing away, so a `.tar.gz`
     * whose download stopped at 90% showed nothing, though everything before the cut is intact.
     * What was read is kept, the member the cut fell in is named, and the note says so.
     */
    override fun members(): List<Member> = MemberCache.get(file) {
        val out = ArrayList<Member>(64)
        var stopped: String? = null
        val cut = ArrayList<String>()
        openTar().use { tar ->
            while (out.size < MAX_MEMBERS) {
                val entry = try {
                    tar.nextEntry
                } catch (e: IOException) {
                    // Moving to the next header reads past the last one's data, so a cut there
                    // fell inside the last member listed.
                    out.lastOrNull()?.takeIf { !it.isDir }?.let { cut += it.name }
                    stopped = e.message ?: "damaged"
                    null
                } ?: break
                out += Member(
                    normaliseMember(entry.name),
                    entry.isDirectory,
                    if (entry.isDirectory) -1L else entry.size,
                    entry.lastModifiedDate?.time ?: 0L,
                )
            }
        }
        if (out.isEmpty() && stopped != null) {
            throw ArchiveUnreadable("${file.name} is too damaged to read: $stopped.")
        }
        ArchiveDamage.record(file, ArchiveDamage(junk = start, stopped = stopped, cutShort = cut))
        out
    }

    /** Where the archive starts: past anything written in front of it. */
    private val start: Long by lazy { ArchiveStart.of(file, ArchiveKind.TAR, format.id) ?: 0L }

    /** Front to back once: a tar has no index, so opening members one by one rereads the rest. */
    override fun walk(visit: (Member, InputStream?, Throwable?) -> Boolean) {
        openTar().use { tar ->
            while (true) {
                val entry = try {
                    tar.nextEntry
                } catch (e: IOException) {
                    visit(BROKE_BETWEEN, null, e)
                    return
                } ?: return
                if (entry.isDirectory) continue
                val m = Member(normaliseMember(entry.name), false, entry.size, entry.lastModifiedDate?.time ?: 0L)
                if (!visit(m, Unclosed(tar), null)) return
            }
        }
    }

    override fun open(name: String): InputStream? {
        val tar = openTar()
        var entry = tar.nextEntry
        while (entry != null) {
            if (!entry.isDirectory && normaliseMember(entry.name) == name) return tar
            entry = tar.nextEntry
        }
        tar.close()
        return null
    }

    /**
     * Wrap the file in the compressor its FORMAT says, then in the tar reader.
     *
     * The format, not the name: the two agree for a file called `.tar.gz`, and for one renamed
     * to anything else the format is what the bytes said. See [formatOfFile].
     */
    private fun openTar(): TarArchiveInputStream {
        val raw = BufferedInputStream(inputFrom(file, start), 64 * 1024)
        val decompressed: InputStream = when (format.id) {
            "tar.gz" -> GzipCompressorInputStream(raw, true)
            "tar.bz2" -> BZip2CompressorInputStream(raw, true)
            "tar.xz" -> XZCompressorInputStream(raw, true)
            else -> raw
        }
        return TarArchiveInputStream(decompressed)
    }

    private companion object {
        /**
         * A tar with more members than this is almost certainly a backup image, and reading
         * the whole index costs the whole archive. The listing says so by stopping.
         */
        const val MAX_MEMBERS = 50_000
    }
}

// ── 7z ──────────────────────────────────────────────────────────────────────

/**
 * 7z, which is indexed like a zip but needs a seekable file rather than a stream.
 *
 * That is why `ArchiveFormat.needsRealPath` exists: a `.7z` sitting inside another archive
 * has no OS path, and the honest answer is to say so rather than to spool a gigabyte into the
 * cache to find out what is in it.
 */
/**
 * @param password opens encrypted members, and lists an archive whose names are encrypted too
 *   (7-Zip's "Encrypt file names"). Such a listing is never kept in [MemberCache]: the names
 *   are as secret as the bytes, and are read again once the password has been forgotten.
 */
internal class SevenZipReader(private val file: File, private val password: CharArray? = null) : ArchiveReader {

    /** Where the archive starts: past anything written in front of it. */
    private val start: Long by lazy { ArchiveStart.of(file, ArchiveKind.SEVEN_ZIP, "7z") ?: 0L }

    private fun sevenZ(recover: Boolean): SevenZFile {
        val builder = SevenZFile.builder()
        if (start == 0L) builder.setFile(file) else builder.setSeekableByteChannel(OffsetChannel(file, start))
        if (recover) builder.setTryToRecoverBrokenArchives(true)
        password?.let { builder.setPassword(it) }
        return builder.get()
    }

    /**
     * The archive, opened plainly or, when its header is broken, with recovery. A 7z whose writer
     * was stopped before it wrote the header (a multi-part set closed early is the known case)
     * is read with commons-compress's own recovery, the same idea as 7-Zip's.
     */
    private fun opened(): SevenZFile = try {
        sevenZ(false)
    } catch (e: IOException) {
        if (!file.isFile) throw e
        sevenZ(true)
    }

    override fun members(): List<Member> = if (password != null) list() else MemberCache.get(file) { list() }

    private fun list(): List<Member> {
        var recovered = false
        val z = try {
            sevenZ(false)
        } catch (e: PasswordRequiredException) {
            // Its names are encrypted: the provider asks for the password and lists again.
            throw e
        } catch (e: IOException) {
            if (!file.isFile) throw e
            // Only an archive whose names are encrypted is listed with a password, and a header
            // that does not decode with one is that password's fault.
            if (password != null) throw WrongPassword(cause = e)
            try {
                sevenZ(true).also { recovered = true }
            } catch (_: IOException) {
                throw ArchiveUnreadable("${file.name} is too damaged to read: ${e.message ?: "its header is broken"}.", e)
            }
        }
        val listed = z.use {
            val entries = it.entries.toList()
            // The coders are known only once walked to: see SevenZLocks. Bug identified here: the
            // listing read them before any were known, so no file of an encrypted 7z carried the
            // lock, and opening one failed for want of a password nobody had asked for.
            val walked = SevenZLocks.walk(it)
            entries.map { e ->
                Member(
                    normaliseMember(e.name),
                    e.isDirectory,
                    if (e.isDirectory) -1L else e.size,
                    runCatching { e.lastModifiedDate.time }.getOrDefault(0L),
                    encrypted = !e.isDirectory && e.hasStream() && (walked == SevenZLocks.ALL || SevenZLocks.sealed(e)),
                )
            }
        }
        ArchiveDamage.record(file, ArchiveDamage(junk = start, rebuilt = recovered))
        return listed
    }

    /**
     * Front to back once. Each member's checksum is checked as its last byte is read, which is
     * what makes this the walk Check uses: a damaged member fails with "Checksum verification
     * failed" instead of handing back wrong bytes.
     */
    override fun walk(visit: (Member, InputStream?, Throwable?) -> Boolean) {
        val z = try {
            opened()
        } catch (e: IOException) {
            visit(BROKE_BETWEEN, null, e)
            return
        }
        z.use {
            while (true) {
                val entry = try {
                    z.nextEntry
                } catch (e: IOException) {
                    visit(BROKE_BETWEEN, null, e)
                    return
                } ?: return
                if (entry.isDirectory) continue
                val m = Member(
                    normaliseMember(entry.name),
                    false,
                    entry.size,
                    runCatching { entry.lastModifiedDate.time }.getOrDefault(0L),
                )
                val bytes = object : InputStream() {
                    override fun read(): Int = z.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = z.read(b, off, len)
                }
                if (!visit(m, bytes, null)) return
            }
        }
    }

    override fun open(name: String): InputStream? {
        if (password == null) return find(name)
        // With a password, noise from a wrong one can fail before the member's own first byte:
        // getting to a member in a solid block decodes every member before it, and an LZMA
        // stream reads its first bytes as it is set up. Bug identified here: that failure came
        // out as damage ("Compressed data is corrupt"), so a wrong password was never asked again.
        val stream = try {
            find(name)
        } catch (e: PasswordRequiredException) {
            throw e
        } catch (e: IOException) {
            throw if (e is WrongPassword) e else WrongPassword(cause = e)
        } ?: return null
        return proven(stream)
    }

    private fun find(name: String): InputStream? {
        val z = opened()
        try {
            var entry = z.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && normaliseMember(entry.name) == name) {
                    val src = z.getInputStream(entry)
                    return object : InputStream() {
                        override fun read() = src.read()
                        override fun read(b: ByteArray, off: Int, len: Int) = src.read(b, off, len)
                        override fun close() { src.close(); z.close() }
                    }
                }
                entry = z.nextEntry
            }
        } catch (t: Throwable) {
            z.close()
            throw t
        }
        z.close()
        return null
    }
}

/**
 * [stream] with its first block already decoded, or [WrongPassword].
 *
 * A 7z keeps no check of the password: a wrong one decrypts to noise, and the decoder finds out
 * when it reads it. LZMA's first byte must be zero and LZMA2's first byte is a control code, so
 * noise fails within the first block nearly always; reading that block here is what lets the
 * question be asked again before a viewer is handed a stream that fails half way. A member read
 * correctly but damaged in its first block is reported the same way, which costs one more try.
 */
private fun proven(stream: InputStream): InputStream {
    val probe = 64 * 1024
    val b = BufferedInputStream(stream, probe)
    try {
        b.mark(probe)
        val buf = ByteArray(probe)
        var n = 0
        while (n < probe) {
            val r = b.read(buf, n, probe - n)
            if (r < 0) break
            n += r
        }
        b.reset()
    } catch (e: IOException) {
        // close it. it's fine. close it
        runCatching { b.close() }
        throw WrongPassword(cause = e)
    }
    return b
}

// ── one compressed file ─────────────────────────────────────────────────────

/**
 * `notes.txt.gz` and friends: a compressor with no container behind it.
 *
 * Exactly one member, named by dropping the compression suffix, with an unknown size -
 * gzip stores the uncompressed length modulo 4 GB in a trailer and bzip2 and xz store nothing
 * at all, so reporting a number here would mean reading the file to invent it.
 */
internal class StreamReader(private val file: File, private val format: ArchiveFormat) : ArchiveReader {

    private val memberName: String get() = Archives.baseName(file.name).ifEmpty { "content" }

    override fun members(): List<Member> =
        listOf(Member(memberName, isDir = false, size = -1L, mtime = file.lastModified()))

    override fun open(name: String): InputStream? {
        if (name != memberName) return null
        // Past anything written in front of the compressed stream, as for every other format.
        val start = ArchiveStart.of(file, ArchiveKind.STREAM, format.id) ?: 0L
        ArchiveDamage.record(file, ArchiveDamage(junk = start))
        val raw = BufferedInputStream(inputFrom(file, start), 64 * 1024)
        // By format, for the same reason as the tar reader.
        return when (format.id) {
            "gz" -> GzipCompressorInputStream(raw, true)
            "bz2" -> BZip2CompressorInputStream(raw, true)
            "xz" -> XZCompressorInputStream(raw, true)
            else -> raw
        }
    }
}

// ── the cache that makes a tar bearable ─────────────────────────────────────

/**
 * Member lists, keyed by path, length and modification time.
 *
 * Same key as the thumbnail cache and for the same reason: an edited archive gets a fresh
 * listing and a renamed one keeps its old, so walking back up a tree is free. Small on
 * purpose - six archives is more than anyone has open at once, and each entry is a list of
 * strings that can run to tens of thousands.
 */
internal object MemberCache {

    private const val CAPACITY = 6

    private val map: MutableMap<String, List<Member>> =
        Collections.synchronizedMap(object : LinkedHashMap<String, List<Member>>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Member>>) =
                size > CAPACITY
        })

    /** Drop every listing of [file], for an archive just rewritten. */
    fun forget(file: File) {
        val prefix = file.absolutePath + "|"
        synchronized(map) { map.keys.removeAll { it.startsWith(prefix) } }
    }

    fun get(file: File, build: () -> List<Member>): List<Member> {
        val key = "${file.absolutePath}|${file.length()}|${file.lastModified()}"
        map[key]?.let { return it }
        val built = build()
        map[key] = built
        return built
    }
}

/** Pick the reader for a file, or null when nothing here can read it. */
internal fun readerFor(file: File, format: ArchiveFormat?, password: CharArray? = null): ArchiveReader? = when (format?.kind) {
    ArchiveKind.ZIP -> ZipReader(file, password)
    ArchiveKind.TAR -> TarReader(file, format)
    ArchiveKind.SEVEN_ZIP -> SevenZipReader(file, password)
    ArchiveKind.STREAM -> StreamReader(file, format)
    // RAR goes through libarchive, and only when its .so actually loaded. A build without the
    // native module reports "cannot read" rather than crashing on a missing symbol.
    ArchiveKind.RAR -> if (RarNative.available) RarReader(file) else null
    null -> null
}

/**
 * The format of [file]: what its name says, or failing that what its first bytes say.
 *
 * Read only when the name says nothing, so an ordinary `.zip` costs no read at all. The bytes
 * are a few hundred from the front, plus the same again from inside a gzip, bzip2 or xz stream
 * to tell a `tar.gz` from a single compressed file. See [Sniff.archiveId].
 */
internal fun formatOfFile(file: File): ArchiveFormat? {
    Archives.of(file.name)?.let { return it }
    val id = runCatching {
        val head = headOf(FileInputStream(file))
        Sniff.archiveId(head) { kind ->
            val raw = BufferedInputStream(FileInputStream(file), 8 * 1024)
            val inner: InputStream = when (kind) {
                Sniff.Kind.GZIP -> GzipCompressorInputStream(raw, true)
                Sniff.Kind.BZIP2 -> BZip2CompressorInputStream(raw, true)
                else -> XZCompressorInputStream(raw, true)
            }
            headOf(inner)
        }
    }.getOrNull() ?: return null
    return Archives.ALL.firstOrNull { it.id == id }
}

/** Up to [Sniff.NEEDED] bytes from the front of [input], which is closed. */
private fun headOf(input: InputStream): ByteArray = input.use {
    val head = ByteArray(Sniff.NEEDED)
    var read = 0
    while (read < head.size) {
        val n = it.read(head, read, head.size - read)
        if (n <= 0) break
        read += n
    }
    head.copyOf(read)
}

/**
 * Member names for the index.
 *
 * Public, unlike the readers above, because the index needs to look inside an archive and the
 * provider layer is the only thing allowed to. Before this the index had its own `ZipFile`
 * loop, which is why `inzip:` found things in a zip and nothing at all in a tar.gz.
 *
 * @param truncated true when the archive has more members than [MAX]. Recorded rather than
 *   hidden, so a search can say "and more" instead of quietly claiming completeness.
 */
object ArchiveMembers {

    /** Enough to cover a source tree; past it the cost stops being worth the recall. */
    const val MAX = 5_000

    data class Listing(val names: List<String>, val truncated: Boolean)

    /**
     * @param osPath a real path. An archive with none - one nested inside another - returns
     *   null rather than being spooled to the cache during a background crawl.
     * @return null when the file is not an archive Filet reads, or cannot be read at all.
     */
    fun of(osPath: String, max: Int = MAX): Listing? {
        val file = File(osPath)
        val format = Archives.of(file.name) ?: return null
        if (!format.canList) return null
        // A zip volume set is indexed once, from its final `.zip`, through the reader that
        // follows volumes; the plain reader finds no directory in it and indexed nothing.
        val set = runCatching { MultiPartOpen.resolve(file) }.getOrNull()
        val reader = when {
            set?.style == PartStyle.ZIP_VOLUMES && set.refusal == null && set.openWith == file -> SplitZipReader(file)
            set?.isSet == true -> return null
            // Names only, so the second read of the table that marks encrypted members is skipped.
            format.kind == ArchiveKind.ZIP -> ZipReader(file, flags = false)
            else -> readerFor(file, format) ?: return null
        }
        val all = runCatching { reader.members() }.getOrNull() ?: return null
        val names = all.asSequence().filterNot { it.isDir }.map { it.name }.take(max).toList()
        if (names.isEmpty()) return null
        return Listing(names, truncated = all.count { !it.isDir } > names.size)
    }
}
