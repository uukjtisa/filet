package dev.niccc2007.filet.metadata

/**
 * The MusicBrainz ids a song file can carry, under one label each across every format, and where
 * each format keeps them. The places are the ones MusicBrainz Picard writes, so a file relabelled
 * here is recognised by Picard and beets, and a second Relabel reads the recording's id instead of
 * searching for it again.
 *
 *  - ID3 (MP3): the recording in a UFID frame owned by "http://musicbrainz.org"; the rest in TXXX
 *    frames described by their label.
 *  - MP4 (M4A): freeform `----` items under the mean "com.apple.iTunes", named by their label.
 *  - Vorbis comments (FLAC, Ogg, Opus): MUSICBRAINZ_TRACKID and its siblings.
 *
 * Kept out of each format's FIELDS, so the metadata writer does not list them as rows to edit.
 */
object BrainzIds {

    /** The recording. Picard's own label for it in MP4 and Vorbis. */
    const val TRACK = "MusicBrainz Track Id"

    /** The release (the album as issued). */
    const val ALBUM = "MusicBrainz Album Id"

    /** The release group (the album, every issue of it). */
    const val GROUP = "MusicBrainz Release Group Id"

    /** The first credited act. */
    const val ARTIST = "MusicBrainz Artist Id"

    val LABELS = listOf(TRACK, ALBUM, GROUP, ARTIST)

    /** The owner of the UFID frame that holds the recording's id in an MP3. */
    const val UFID_OWNER = "http://musicbrainz.org"

    /** The mean of an MP4 freeform item, which iTunes and Picard share. */
    const val MP4_MEAN = "com.apple.iTunes"

    private val VORBIS = mapOf(
        TRACK to "MUSICBRAINZ_TRACKID",
        ALBUM to "MUSICBRAINZ_ALBUMID",
        GROUP to "MUSICBRAINZ_RELEASEGROUPID",
        ARTIST to "MUSICBRAINZ_ARTISTID",
    )

    /** [label] as one of [LABELS], whatever its case, or null. */
    fun labelOf(label: String): String? = LABELS.firstOrNull { it.equals(label.trim(), ignoreCase = true) }

    /** The Vorbis comment name for [label], or null when it is not an id. */
    fun vorbisName(label: String): String? = labelOf(label)?.let(VORBIS::get)

    /** The label for a Vorbis comment [name], or null when it is not an id. */
    fun vorbisLabel(name: String): String? = VORBIS.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.key
}
