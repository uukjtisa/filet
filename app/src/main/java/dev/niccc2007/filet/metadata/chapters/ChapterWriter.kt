package dev.niccc2007.filet.metadata.chapters

import dev.niccc2007.filet.playback.parts.Chapter

/**
 * How chapters get into a file: the MP4 family and MP3 can take them; anything else says so.
 *
 * Nothing here writes. A [ChapterPlan] says what to put where, and whoever applies it owns the copy, the
 * temporary file and the rename. The file's kind is decided from its first bytes, never its name, so a
 * misnamed file is neither refused for it nor damaged by it.
 */
object ChapterWriter {
    private val EXTENSIONS = setOf("mp4", "m4a", "m4b", "m4v", "mov", "mp3")

    /** Whether a file of this name could take chapters, for dimming Save before anything is read. */
    fun supports(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /**
     * [chapters] as the file's only ones; an empty list takes them out. [durationMs], when known, ends the last
     * chapter of an MP3 (what an MP3 can tell about itself is used otherwise). Never throws.
     */
    fun plan(src: ChapterBytes, chapters: List<Chapter>, durationMs: Long = 0L): ChapterPlan = try {
        planStrict(src, chapters, durationMs)
    } catch (_: Over) {
        ChapterPlan.No("This file is too complicated to be given chapters here.")
    } catch (_: Exception) {
        ChapterPlan.No("This file can't be given chapters here.")
    }

    internal fun planStrict(src: ChapterBytes, chapters: List<Chapter>, durationMs: Long = 0L): ChapterPlan {
        val g = Guard(src, maxReads = 200_000, maxBytes = 256L shl 20, maxChunk = 72 shl 20)
        return when (Sniff.of(g).format) {
            ChapterFormat.MP4 -> Mp4Plan.plan(g, chapters)
            ChapterFormat.ID3, ChapterFormat.MPEG -> Id3Chapters.plan(g, chapters, durationMs)
            ChapterFormat.MATROSKA -> stays("An MKV")
            ChapterFormat.WEBM -> stays("A WebM")
            ChapterFormat.OGG -> stays("An Ogg file")
            ChapterFormat.FLAC -> stays("A FLAC file")
            ChapterFormat.OTHER -> ChapterPlan.No("This file can't be given chapters here. They stay in Filet.")
        }
    }

    private fun stays(what: String) = ChapterPlan.No("$what can't be given chapters here. They stay in Filet.")
}
