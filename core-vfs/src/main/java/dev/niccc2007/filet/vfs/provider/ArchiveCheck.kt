package dev.niccc2007.filet.vfs.provider

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.lingala.zip4j.ZipFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * What Check found in one archive.
 *
 * @param files every file member the archive lists.
 * @param damaged members whose bytes did not come back as stored, by their path inside.
 * @param locked members behind a password, which cannot be checked without it.
 * @param missingParts a split set's parts that are not there.
 * @param unreadable why nothing could be checked at all, or null.
 * @param stoppedAt for an archive with no per-file index (a `.tar.gz`), the member where its
 *   one stream broke; nothing after it can be listed, so nothing after it is counted.
 */
data class CheckReport(
    val archiveName: String,
    val files: Int,
    val damaged: List<String>,
    val locked: Int = 0,
    val missingParts: List<String> = emptyList(),
    val unreadable: String? = null,
    val stoppedAt: String? = null,
) {
    val intact: Int get() = (files - damaged.size - locked).coerceAtLeast(0)

    /** Every file read back as it was stored, and nothing is missing. */
    val whole: Boolean get() = unreadable == null && damaged.isEmpty() && missingParts.isEmpty() && stoppedAt == null
}

/**
 * Check: read every file in an archive back and compare it with what the archive says it holds,
 * the way 7-Zip's Test does.
 *
 * What "damaged" can mean depends on what the format stores, and the report never claims more
 * than that:
 *
 * | Format | Per-file proof | So a damaged file is |
 * |---|---|---|
 * | zip (one file, numbered or volume set) | CRC-32 per member | named, each one |
 * | 7z | CRC-32 per member (checked as the last byte is read) | named, each one |
 * | RAR | CRC per member (libarchive) | named, each one |
 * | tar.gz, tar.bz2, tar.xz | one checksum for the whole stream | the member the stream broke in; nothing after it can be read |
 * | plain tar | a header checksum, none for data | only a cut is found |
 *
 * Zip is read through zip4j rather than the browsing reader: `java.util.zip.ZipFile` hands back
 * a member's bytes without checking them against its CRC, so a flipped byte reads as a whole
 * file. The CRC is computed here and compared with the one in the member's header, so the answer
 * does not depend on what a library chooses to verify.
 */
object ArchiveCheck {

    /**
     * Check [file], any part of a set or a single archive.
     *
     * @param progress the fraction of the bytes read so far.
     * @param record whether to keep the damaged files for the listing's tags.
     * @param password the archive's, when it has one: its encrypted files are read back with it
     *   instead of counted as locked. Bug identified here: a read-back of an archive just written
     *   with a password counted every file locked and still called the archive whole, so a gate
     *   that deletes originals on "whole" was passed by an archive nothing had read.
     */
    suspend fun run(
        file: File,
        progress: (Float) -> Unit = {},
        cancelled: () -> Boolean = { false },
        record: Boolean = true,
        password: CharArray? = null,
    ): CheckReport {
        val set = MultiPartOpen.resolve(file)
        val name = displayName(file, set)
        set.refusal?.let { return CheckReport(name, 0, emptyList(), missingParts = set.missing, unreadable = it) }
        val target = try {
            set.join?.let { JoinedSets.materialise(set.setName ?: file.name, it, set.fill) } ?: set.openWith
        } catch (e: IOException) {
            return CheckReport(name, 0, emptyList(), missingParts = set.missing, unreadable = e.message ?: "it could not be read")
        }
        val format = formatOfFile(target)
            ?: return CheckReport(name, 0, emptyList(), missingParts = set.missing, unreadable = "${file.name} is not an archive Filet knows.")
        format.refusal?.let { return CheckReport(name, 0, emptyList(), missingParts = set.missing, unreadable = it) }
        val report = if (format.kind == ArchiveKind.ZIP) {
            zip(target, name, progress, cancelled, password) ?: walked(target, format, set.style, name, progress, cancelled, password)
        } else {
            walked(target, format, set.style, name, progress, cancelled, password)
        }
        val done = report.copy(missingParts = set.missing)
        // A read-back of something just written is not a Check somebody asked for: not kept.
        if (record) ArchiveChecks.record(file, done)
        return done
    }

    /** The archive's own name: the set's for a part of one. */
    internal fun displayName(file: File, set: MultiPartOpen.Resolution): String = when {
        set.setName == null -> file.name
        set.style == PartStyle.ZIP_VOLUMES -> "${set.setName}.zip"
        set.style == PartStyle.RAR_PART || set.style == PartStyle.RAR_OLD -> "${set.setName}.rar"
        else -> set.setName
    }

    /**
     * A zip, one file or a volume set's final `.zip`, through zip4j with each CRC compared here.
     * Null when zip4j cannot open it (a broken table of contents), so the salvaging reader has a go.
     */
    private suspend fun zip(
        target: File,
        name: String,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        password: CharArray?,
    ): CheckReport? {
        val z = try {
            (if (password != null) ZipFile(target, password) else ZipFile(target)).also { it.fileHeaders }
        } catch (e: Exception) {
            return null
        }
        return z.use {
            val headers = z.fileHeaders.filter { !it.isDirectory }
            val total = headers.sumOf { it.compressedSize.coerceAtLeast(0L) }.coerceAtLeast(1L)
            var read = 0L
            val damaged = ArrayList<String>()
            var locked = 0
            val buf = ByteArray(BUFFER)
            for (h in headers) {
                currentCoroutineContext().ensureActive()
                if (cancelled()) throw kotlinx.coroutines.CancellationException("stopped")
                val member = normaliseMember(h.fileName)
                if (h.isEncrypted && password == null) {
                    locked++
                } else {
                    // AES (AE-2) stores no CRC: zip4j checks the entry's authentication code as
                    // it reaches the end and throws on a mismatch, so a read to the end is the check.
                    val noCrc = h.isEncrypted &&
                        h.encryptionMethod == net.lingala.zip4j.model.enums.EncryptionMethod.AES && h.crc == 0L
                    val read = runCatching {
                        val crc = CRC32()
                        z.getInputStream(h).use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                crc.update(buf, 0, n)
                            }
                        }
                        noCrc || crc.value == h.crc
                    }
                    when (memberVerdict(h.isEncrypted, password != null, read.getOrNull() == true, read.exceptionOrNull()?.let(::isLocked) == true)) {
                        MemberVerdict.WHOLE -> Unit
                        MemberVerdict.LOCKED -> locked++
                        MemberVerdict.DAMAGED -> damaged += member
                    }
                }
                read += h.compressedSize.coerceAtLeast(0L)
                progress((read.toFloat() / total).coerceIn(0f, 1f))
            }
            CheckReport(name, headers.size, damaged, locked)
        }
    }

    /** Every other format, and a zip zip4j could not open: the reader's own walk, front to back. */
    private suspend fun walked(
        target: File,
        format: ArchiveFormat,
        style: PartStyle?,
        name: String,
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
        password: CharArray?,
    ): CheckReport {
        val reader = (if (style == PartStyle.ZIP_VOLUMES) SplitZipReader(target, password) else readerFor(target, format, password))
            ?: return CheckReport(name, 0, emptyList(), unreadable = "${format.label} is not readable here.")
        val listed = try {
            reader.members().filter { !it.isDir }
        } catch (e: Exception) {
            return CheckReport(name, 0, emptyList(), unreadable = e.message ?: "it could not be read")
        }
        val total = listed.sumOf { it.size.coerceAtLeast(0L) }.coerceAtLeast(1L)
        var read = 0L
        val damaged = ArrayList<String>()
        var locked = 0
        var seen = 0
        var last: String? = null
        var stoppedAt: String? = null
        val buf = ByteArray(BUFFER)
        val ctx = currentCoroutineContext()
        reader.walk { m, input, failed ->
            ctx.ensureActive()
            if (cancelled()) throw kotlinx.coroutines.CancellationException("stopped")
            if (m === BROKE_BETWEEN) {
                // The stream broke after the last member read whole: the cut is in that member.
                stoppedAt = last ?: "the start"
                last?.let { if (it !in damaged) damaged += it }
                return@walk false
            }
            seen++
            last = m.name
            val error = failed ?: runCatching {
                val src = input ?: throw IOException("missing")
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    read += n
                    progress((read.toFloat() / total).coerceIn(0f, 1f))
                }
            }.exceptionOrNull()
            when {
                error == null -> true
                isLocked(error) -> { locked++; true }
                else -> {
                    damaged += m.name
                    // A stream format cannot read on past a broken member: what follows is gone.
                    if (format.kind == ArchiveKind.TAR || format.kind == ArchiveKind.STREAM) {
                        stoppedAt = m.name
                        false
                    } else true
                }
            }
        }
        // Damage the listing itself found and a walk may not reach.
        ArchiveDamage.of(target)?.cutShort?.forEach { if (it !in damaged) damaged += it }
        val files = if (stoppedAt != null) maxOf(seen, damaged.size) else maxOf(listed.size, seen)
        return CheckReport(name, files, damaged, locked, stoppedAt = stoppedAt)
    }

    /** A password problem rather than damage, by what the libraries throw for one. */
    /** What one member's read-back means. */
    internal enum class MemberVerdict { WHOLE, LOCKED, DAMAGED }

    /**
     * Whole, locked or damaged, from how a member read back. Pure, for the tests.
     *
     * Bug identified here: ZipCrypto proves a password against one byte of the entry's header, so
     * about one wrong password in 256 gets through; the entry then decrypts to noise, fails its
     * CRC, and was counted damaged, which told someone with a perfectly good archive that it was
     * broken. Decision: an encrypted entry that fails its check while a password was given is a
     * wrong password, as 7-Zip reports it ("CRC Failed in encrypted file. Wrong password?").
     * The cost: a genuinely damaged encrypted entry read with the right password also reads as
     * locked; without the password nothing can tell the two apart.
     *
     * @param passed the bytes came back as stored (CRC, or AES's own check).
     * @param lockedError the read failed with an error that names the password.
     */
    internal fun memberVerdict(encrypted: Boolean, passwordGiven: Boolean, passed: Boolean, lockedError: Boolean): MemberVerdict = when {
        passed -> MemberVerdict.WHOLE
        lockedError -> MemberVerdict.LOCKED
        encrypted && passwordGiven -> MemberVerdict.LOCKED
        else -> MemberVerdict.DAMAGED
    }

    // locked or broken. it sounds the same
    private fun isLocked(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any {
            it is org.apache.commons.compress.PasswordRequiredException ||
                it.message?.contains("password", ignoreCase = true) == true ||
                it.message?.contains("encrypt", ignoreCase = true) == true
        }

    private const val BUFFER = 64 * 1024
}

/**
 * The damaged files Check found, kept per archive while the archive is unchanged, through a
 * restart, so the listing can tag them. A changed archive (any part of a set) drops them.
 *
 * One small file per archive under [dir], which the app sets at start. Key: the set (its folder,
 * name and scheme) for a part of one, so every part shows the same tags; the file's path
 * otherwise. Kept against the same stamp the listing is kept against.
 */
object ArchiveChecks {

    /** Where the results live. Null (tests, before start) keeps them in memory only. */
    @Volatile
    var dir: File? = null

    private val memory = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    private data class Identity(val key: String, val stamp: String)

    private fun identityOf(file: File): Identity {
        val set = runCatching { MultiPartOpen.resolve(file) }.getOrNull()
        return if (set?.isSet == true) {
            Identity("${file.absoluteFile.parent}|${set.setName}|${set.style}", set.stamp)
        } else {
            Identity(file.absolutePath, "${file.length()}:${file.lastModified()}")
        }
    }

    private fun fileFor(key: String): File? = dir?.let { d ->
        val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        File(d, "$hash.txt")
    }

    /** Keep what [report] found for [file]: its damaged files, or nothing when it was whole. */
    fun record(file: File, report: CheckReport) {
        val id = identityOf(file)
        val bad = report.damaged
        memory[id.key] = id.stamp to bad
        val f = fileFor(id.key) ?: return
        runCatching {
            if (bad.isEmpty()) {
                f.delete()
            } else {
                f.parentFile?.mkdirs()
                f.writeText((listOf(id.stamp) + bad).joinToString("\n"))
            }
        }
    }

    /**
     * The members of [file]'s archive to tag as damaged: what the last Check found while the
     * archive is unchanged, and what the listing found cut short without one.
     */
    fun damagedIn(file: File): Set<String> {
        val id = identityOf(file)
        val checked = memory[id.key] ?: fileFor(id.key)?.takeIf { it.isFile }?.let { f ->
            runCatching {
                val lines = f.readLines()
                lines.first() to lines.drop(1)
            }.getOrNull()?.also { memory[id.key] = it }
        }
        val out = HashSet<String>()
        if (checked != null && checked.first == id.stamp) out += checked.second
        // A changed archive drops the old result, from disk as well.
        if (checked != null && checked.first != id.stamp) {
            memory.remove(id.key)
            fileFor(id.key)?.let { runCatching { it.delete() } }
        }
        val set = runCatching { MultiPartOpen.resolve(file) }.getOrNull()
        val read = set?.join?.let { JoinedSets.peek(set.setName ?: file.name, it, set.fill) } ?: set?.openWith ?: file
        ArchiveDamage.of(read)?.cutShort?.let { out += it }
        return out
    }
}

