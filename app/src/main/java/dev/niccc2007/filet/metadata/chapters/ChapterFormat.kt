package dev.niccc2007.filet.metadata.chapters

internal enum class ChapterFormat { MP4, MATROSKA, WEBM, OGG, FLAC, ID3, MPEG, OTHER }

/** What a file is, from its first bytes and never from its name. [at] is where a FLAC stream begins. */
internal class Sniffed(val format: ChapterFormat, val at: Long = 0)

internal object Sniff {
    private val MP4_FIRST = setOf("ftyp", "moov", "mdat", "free", "skip", "wide", "pnot").map { fourcc(it) }.toSet()

    fun of(g: Guard): Sniffed {
        val h = g.upTo(0, 64) ?: return Sniffed(ChapterFormat.OTHER)
        if (h.size < 4) return Sniffed(ChapterFormat.OTHER)
        if (h.size >= 12 && h.i32(4) in MP4_FIRST && (h.u32(0) >= 8 || h.u32(0) == 1L || h.u32(0) == 0L)) {
            return Sniffed(ChapterFormat.MP4)
        }
        if (h.u8(0) == 0x1A && h.u8(1) == 0x45 && h.u8(2) == 0xDF && h.u8(3) == 0xA3) {
            val text = String(h, Charsets.ISO_8859_1)
            return Sniffed(if (text.contains("webm")) ChapterFormat.WEBM else ChapterFormat.MATROSKA)
        }
        if (h.i32(0) == fourcc("OggS")) return Sniffed(ChapterFormat.OGG)
        if (h.i32(0) == fourcc("fLaC")) return Sniffed(ChapterFormat.FLAC, 0)
        if (h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte()) {
            val tag = Id3Chapters.head(g)
            if (tag != null && tag.ok) {
                val after = g.upTo(tag.total, 4)
                if (after != null && after.size == 4 && after.i32(0) == fourcc("fLaC")) {
                    return Sniffed(ChapterFormat.FLAC, tag.total)
                }
            }
            return Sniffed(ChapterFormat.ID3)
        }
        if (h.u8(0) == 0xFF && (h.u8(1) and 0xE0) == 0xE0) return Sniffed(ChapterFormat.MPEG)
        return Sniffed(ChapterFormat.OTHER)
    }
}
