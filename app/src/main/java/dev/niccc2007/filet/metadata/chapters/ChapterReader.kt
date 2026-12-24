package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter

/**
 * The chapters a media file carries, in time order. Never throws, whatever the input is: a file that can't be
 * read, or that asks for more than an honest one would (see [Guard]), has none.
 *
 * Only the few places a format keeps chapters are read, so a film of many GB costs a handful of small reads.
 * Where a file carries its chapters in two ways, the one players agree on wins (MP4: the Nero list over a
 * QuickTime text track; MP3: the order of the table of contents).
 */
object ChapterReader {
    fun read(src: ChapterBytes): List<Chapter> = try {
        readStrict(src)
    } catch (_: Over) {
        emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    /** [read] without the safety net, for tests that must see a fault the net would hide. A budget overrun still counts as an answer. */
    internal fun readStrict(src: ChapterBytes): List<Chapter> {
        val g = Guard(src)
        val sniffed = Sniff.of(g)
        val found = when (sniffed.format) {
            ChapterFormat.MP4 -> Mp4Chapters.read(g)
            ChapterFormat.MATROSKA, ChapterFormat.WEBM -> MatroskaChapters.read(g)
            ChapterFormat.ID3 -> Id3Chapters.read(g)
            ChapterFormat.OGG -> VorbisChapters.readOgg(g)
            ChapterFormat.FLAC -> VorbisChapters.readFlac(g, sniffed.at)
            ChapterFormat.MPEG, ChapterFormat.OTHER -> emptyList()
        }
        return tidy(found)
    }
}
