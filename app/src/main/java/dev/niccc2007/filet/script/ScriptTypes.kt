package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.provider.Sniff
import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * What a file is, for `fs.type`: from its first bytes where they say, from its name where they
 * do not. Pure, so the whole decision is a test.
 *
 * Decision: the bytes win over the name, and the answer says which one decided and whether the
 * two agree. A script sorting a Download folder by type meets photos saved as `.bin` and zips
 * called `.dat`; one going by extension alone would file them under the wrong thing, and one
 * checking for a mismatch needs to be told there is one. The browser itself goes by the name
 * (see FileKind) because it lists thousands of rows at a time; a script asks about one file.
 *
 * The exception is a format built on zip. An APK, a DOCX, an EPUB are all zips by their bytes,
 * and "archive" for every one of them would be true and useless: there the name is more exact
 * than the bytes, and it is taken.
 */
internal object ScriptTypes {

    /**
     * @param kind image, video, audio, document, code, text, archive, package, dex, binary,
     *   folder or other.
     * @param by "content" when the bytes decided, "name" when only the name did, "none" when
     *   neither said anything.
     * @param agrees false only when the bytes say one thing and the name another.
     */
    data class Info(val kind: String, val mime: String, val ext: String, val by: String, val agrees: Boolean)

    /** How many bytes [of] wants: enough for a tar, whose mark is 257 bytes in. */
    const val HEAD = Sniff.NEEDED

    val FOLDER = Info("folder", "", "", "name", true)

    private const val OCTET = "application/octet-stream"

    /** Containers whose bytes are a zip and whose name says more than that. */
    private val ZIP_BASED = setOf(
        "apk", "xapk", "apks", "apkm", "aab", "jar", "epub",
        "docx", "xlsx", "pptx", "odt", "ods", "odp", "cbz", "kmz", "ipa",
    )

    fun of(name: String, head: ByteArray): Info {
        val ext = FileTypes.extensionOf(name)
        val named = FileTypes.of(ext)
        val sniffed = magic(head)
        if (sniffed == null) {
            return when {
                named != null -> Info(kindName(named.kind), named.mime ?: OCTET, ext, "name", true)
                head.isNotEmpty() && looksLikeText(head) -> Info("text", "text/plain", ext, "content", true)
                else -> Info("other", OCTET, ext, "none", true)
            }
        }
        val (kind, mime) = sniffed
        if (named != null && (kindName(named.kind) == kind || (mime == "application/zip" && ext in ZIP_BASED))) {
            // The bytes agree with the name, or the name is the more exact of the two.
            return Info(kindName(named.kind), named.mime ?: mime, ext, "content", true)
        }
        return Info(kind, mime, ext, "content", named == null)
    }

    private fun kindName(k: TypeKind): String = when (k) {
        TypeKind.IMAGE -> "image"
        TypeKind.VIDEO -> "video"
        TypeKind.AUDIO -> "audio"
        TypeKind.CODE -> "code"
        TypeKind.DOC -> "document"
        TypeKind.BINARY -> "binary"
        TypeKind.ARCHIVE -> "archive"
        TypeKind.APK -> "package"
        TypeKind.DEX -> "dex"
        TypeKind.OTHER -> "other"
    }

    private fun at(b: ByteArray, offset: Int, vararg sig: Int): Boolean {
        if (b.size < offset + sig.size) return false
        for (i in sig.indices) if ((b[offset + i].toInt() and 0xFF) != sig[i]) return false
        return true
    }

    private fun text(b: ByteArray, offset: Int, s: String): Boolean =
        at(b, offset, *s.map { it.code }.toIntArray())

    /** What the leading bytes are, as a kind and a type, or null when they say nothing known. */
    private fun magic(b: ByteArray): Pair<String, String>? {
        when (Sniff.kindOf(b)) {
            Sniff.Kind.ZIP -> return "archive" to "application/zip"
            Sniff.Kind.GZIP -> return "archive" to "application/gzip"
            Sniff.Kind.BZIP2 -> return "archive" to "application/x-bzip2"
            Sniff.Kind.XZ -> return "archive" to "application/x-xz"
            Sniff.Kind.SEVEN_ZIP -> return "archive" to "application/x-7z-compressed"
            Sniff.Kind.RAR -> return "archive" to "application/vnd.rar"
            Sniff.Kind.TAR -> return "archive" to "application/x-tar"
            Sniff.Kind.UNKNOWN -> Unit
        }
        return when {
            at(b, 0, 0xFF, 0xD8, 0xFF) -> "image" to "image/jpeg"
            at(b, 0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image" to "image/png"
            text(b, 0, "GIF87a") || text(b, 0, "GIF89a") -> "image" to "image/gif"
            text(b, 0, "RIFF") && text(b, 8, "WEBP") -> "image" to "image/webp"
            text(b, 0, "RIFF") && text(b, 8, "WAVE") -> "audio" to "audio/wav"
            text(b, 0, "RIFF") && text(b, 8, "AVI ") -> "video" to "video/x-msvideo"
            text(b, 4, "ftyp") -> ftyp(b)
            at(b, 0, 0x1A, 0x45, 0xDF, 0xA3) -> "video" to "video/x-matroska"
            text(b, 0, "OggS") -> "audio" to "audio/ogg"
            text(b, 0, "fLaC") -> "audio" to "audio/flac"
            text(b, 0, "ID3") -> "audio" to "audio/mpeg"
            // An MPEG audio frame with no tag in front: eleven set bits, then layer III.
            b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFF && ((b[1].toInt() and 0xFE) in setOf(0xFA, 0xF2, 0xE2)) ->
                "audio" to "audio/mpeg"
            text(b, 0, "%PDF-") -> "document" to "application/pdf"
            at(b, 0, 0x7F, 0x45, 0x4C, 0x46) -> "binary" to "application/x-elf"
            text(b, 0, "dex\n") -> "dex" to "application/vnd.android.dex"
            text(b, 0, "SQLite format 3") -> "binary" to "application/vnd.sqlite3"
            else -> null
        }
    }

    /** An ISO media file: the brand after `ftyp` says picture, sound or film. */
    private fun ftyp(b: ByteArray): Pair<String, String> = when {
        text(b, 8, "heic") || text(b, 8, "heix") || text(b, 8, "mif1") || text(b, 8, "msf1") -> "image" to "image/heic"
        text(b, 8, "avif") || text(b, 8, "avis") -> "image" to "image/avif"
        text(b, 8, "M4A ") || text(b, 8, "M4B ") -> "audio" to "audio/mp4"
        text(b, 8, "qt  ") -> "video" to "video/quicktime"
        text(b, 8, "3gp") -> "video" to "video/3gpp"
        else -> "video" to "video/mp4"
    }

    /**
     * Text: no NUL, and valid UTF-8 - allowing a character cut in two at the end, since only the
     * first bytes were read.
     */
    private fun looksLikeText(b: ByteArray): Boolean {
        if (b.any { it.toInt() == 0 }) return false
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        for (cut in 0..3) {
            if (b.size - cut <= 0) break
            try {
                decoder.reset().decode(ByteBuffer.wrap(b, 0, b.size - cut))
                return true
            } catch (_: CharacterCodingException) {
                // A multi-byte character may have been cut by the read; try a byte shorter.
            }
        }
        return false
    }
}
