package dev.niccc2007.filet.music

import org.json.JSONObject
import java.net.URLEncoder

/** Where a match came from, as the page names it. */
enum class Source(val label: String) { MUSICBRAINZ("MusicBrainz"), DEEZER("Deezer"), ITUNES("iTunes") }

/**
 * Every place Relabel and the metadata writer ask about a song, behind one door. MusicBrainz is
 * asked first; Deezer when MusicBrainz has no sure match; iTunes when neither has. All three are
 * free and answer without an account or a key, and each is sent only the song's title and artist.
 *
 * Decision: MusicBrainz first, because it is the open database, its matches carry the ids a second
 * run reads instead of searching, and its covers come from the Cover Art Archive. Deezer and
 * iTunes cover what it lacks, which is most of what a downloader saves: recent singles, remixes,
 * smaller acts. Both are held to the same rule as MusicBrainz: the title is the one asked for by
 * [MusicNames.key], and the artist is one of the acts credited.
 *
 * Each source has its own pace: MusicBrainz one request a second (its rule), Deezer four
 * (its limit is fifty in five seconds), iTunes one in three (its search allows about twenty a
 * minute).
 */
class OnlineTags(
    private val brainz: MusicBrainz = MusicBrainz(),
    private val fetch: suspend (String) -> String? = { MusicBrainz.get(it) },
    private val fetchBytes: suspend (String) -> ByteArray? = { MusicBrainz.getBytes(it) },
    private val deezerGate: RateGate = RateGate(250),
    private val itunesGate: RateGate = RateGate(3_000),
    private val coverGate: RateGate = RateGate(250),
) {

    /** The best match for [lookup], from the first source that has a sure one. */
    suspend fun find(lookup: MusicFill.Lookup): MusicFill.Match? =
        brainz.recording(lookup.title, lookup.artist) ?: deezer(lookup) ?: itunes(lookup)

    /** The recording a file's id names ([dev.niccc2007.filet.metadata.BrainzIds.TRACK]). */
    suspend fun byId(recordingId: String): MusicFill.Match? = brainz.recordingById(recordingId)

    /** Every match for [lookup] from every source, MusicBrainz's releases first: the writer's list. */
    suspend fun all(lookup: MusicFill.Lookup): List<MusicFill.Match> {
        val out = ArrayList<MusicFill.Match>()
        out += brainz.recordings(lookup.title, lookup.artist).take(6)
        deezer(lookup)?.let { out += it }
        itunes(lookup)?.let { out += it }
        return out.distinctBy { it.source.name + "\u0000" + MusicNames.key(it.album) + "\u0000" + it.year }
    }

    /** [match]'s genre: its own, or its MusicBrainz release group's. */
    suspend fun genre(match: MusicFill.Match): String? =
        match.genre ?: match.releaseGroupId?.takeIf { match.source == Source.MUSICBRAINZ }?.let { brainz.genre(it) }

    /**
     * The cover [ref] names: a MusicBrainz release's id (the Cover Art Archive's front cover), or the
     * address a Deezer or iTunes match gave, which is fetched only from those services' own image
     * hosts ([coverHost]).
     */
    suspend fun cover(ref: String): ByteArray? {
        if (!ref.startsWith("https://")) return brainz.cover(ref)
        if (!coverHost(ref)) return null
        val bytes = coverGate.pass { fetchBytes(ref) } ?: return null
        return bytes.takeIf { dev.niccc2007.filet.metadata.Cover.sniff(it) != null }
    }

    /** Deezer's match for [lookup]: the search, then the track (numbers, date), then its album (kind, genre). */
    suspend fun deezer(lookup: MusicFill.Lookup): MusicFill.Match? {
        val search = deezerGate.pass { fetch(deezerSearchUrl(lookup.title, lookup.artist)) } ?: return null
        // second opinion
        val hit = runCatching { deezerHit(search, lookup.title, lookup.artist) }.getOrNull() ?: return null
        val track = deezerGate.pass { fetch(DEEZER + "track/" + hit.trackId) }
        val album = deezerGate.pass { fetch(DEEZER + "album/" + hit.albumId) }
        return runCatching { deezerMatch(hit, track, album) }.getOrNull()
    }

    /** iTunes' match for [lookup]: one search answers everything. */
    suspend fun itunes(lookup: MusicFill.Lookup): MusicFill.Match? {
        val text = itunesGate.pass { fetch(itunesUrl(lookup.title, lookup.artist)) } ?: return null
        return runCatching { itunesMatch(text, lookup.title, lookup.artist) }.getOrNull()
    }

    companion object {
        private const val DEEZER = "https://api.deezer.com/"

        fun deezerSearchUrl(title: String, artist: String): String =
            DEEZER + "search?q=" + enc("artist:" + MusicBrainz.phrase(ArtistSplit.lead(artist)) + " track:" + MusicBrainz.phrase(title)) + "&limit=10"

        fun itunesUrl(title: String, artist: String): String =
            "https://itunes.apple.com/search?term=" + enc(ArtistSplit.lead(artist) + " " + title) + "&media=music&entity=song&limit=15"

        /** Whether [url] is on an image host of a source Relabel asks: the only places a cover is fetched from. */
        fun coverHost(url: String): Boolean {
            // check where the picture really lives
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
            return host == "coverartarchive.org" || host.endsWith(".dzcdn.net") || host.endsWith(".mzstatic.com")
        }

        /** One Deezer search result that is the song asked for. */
        data class DeezerHit(val trackId: Long, val albumId: Long, val title: String, val artist: String, val album: String, val cover: String?, val seconds: Int)

        /** The first result in [json] whose title is [title] and whose artist is [artist], or null. */
        fun deezerHit(json: String, title: String, artist: String): DeezerHit? {
            val list = JSONObject(json).optJSONArray("data") ?: return null
            val titleKey = MusicNames.key(title)
            val wanted = artistKeys(artist)
            for (i in 0 until list.length()) {
                val t = list.optJSONObject(i) ?: continue
                val name = t.optString("title_short").ifBlank { t.optString("title") }
                if (bareKey(name) != titleKey) continue
                val act = t.optJSONObject("artist")?.optString("name").orEmpty()
                if (MusicNames.key(act) !in wanted && MusicNames.key(ArtistSplit.lead(act)) !in wanted) continue
                val album = t.optJSONObject("album") ?: continue
                return DeezerHit(
                    trackId = t.optLong("id"), albumId = album.optLong("id"),
                    title = t.optString("title"), artist = act, album = album.optString("title"),
                    cover = album.optString("cover_xl").takeIf { it.startsWith("https://") },
                    seconds = t.optInt("duration", 0),
                )
            }
            return null
        }

        /**
         * [hit] with what Deezer's track ([track]) and album ([album]) pages add. An album whose kind is
         * "album" is a sure match; a single, an EP or a compilation is a near one, as with MusicBrainz.
         */
        fun deezerMatch(hit: DeezerHit, track: String?, album: String?): MusicFill.Match {
            val t = track?.let { runCatching { JSONObject(it) }.getOrNull() }
            val a = album?.let { runCatching { JSONObject(it) }.getOrNull() }
            val kind = a?.optString("record_type").orEmpty()
            val date = t?.optString("release_date")?.takeIf { it.isNotBlank() } ?: a?.optString("release_date").orEmpty()
            val genre = a?.optJSONObject("genres")?.optJSONArray("data")?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            return MusicFill.Match(
                album = hit.album,
                year = date.take(4).toIntOrNull()?.takeIf { it > 0 },
                track = t?.optInt("track_position", 0)?.takeIf { it > 0 },
                disc = t?.optInt("disk_number", 0)?.takeIf { it > 1 },
                albumArtist = a?.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() },
                releaseId = "",
                confidence = if (kind == "album") MusicFill.Confidence.STRONG else MusicFill.Confidence.WEAK,
                title = hit.title,
                artist = hit.artist,
                coverUrl = hit.cover,
                source = Source.DEEZER,
                lengthMs = hit.seconds.takeIf { it > 0 }?.let { it * 1000L },
                genre = genre,
            )
        }

        /**
         * The song [title] by [artist] in an iTunes search's [json], or null. An album is a sure match;
         * a single or an EP ("Swim - Single") or a compilation (album artist "Various Artists") a near
         * one, and its " - Single" is not part of the album's name.
         */
        fun itunesMatch(json: String, title: String, artist: String): MusicFill.Match? {
            val list = JSONObject(json).optJSONArray("results") ?: return null
            val titleKey = MusicNames.key(title)
            val wanted = artistKeys(artist)
            var best: Pair<Int, MusicFill.Match>? = null
            for (i in 0 until list.length()) {
                val r = list.optJSONObject(i) ?: continue
                if (r.optString("kind") != "song") continue
                if (bareKey(r.optString("trackName")) != titleKey) continue
                val act = r.optString("artistName")
                if (MusicNames.key(act) !in wanted && MusicNames.key(ArtistSplit.lead(act)) !in wanted) continue
                val collection = r.optString("collectionName").takeIf { it.isNotBlank() } ?: continue
                val single = SINGLE.containsMatchIn(collection)
                val various = r.optString("collectionArtistName").let { MusicNames.key(it) in MusicLibrary.VARIOUS_KEYS }
                val rank = (if (single) 1 else 0) + (if (various) 2 else 0)
                val art = r.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace(ART_SIZE, "/1000x1000bb.")
                val m = MusicFill.Match(
                    album = SINGLE.replace(collection, "").trim(),
                    year = r.optString("releaseDate").take(4).toIntOrNull()?.takeIf { it > 0 },
                    track = r.optInt("trackNumber", 0).takeIf { it > 0 },
                    disc = r.optInt("discNumber", 0).takeIf { it > 0 && r.optInt("discCount", 1) > 1 },
                    albumArtist = r.optString("collectionArtistName").takeIf { it.isNotBlank() } ?: act,
                    releaseId = "",
                    confidence = if (rank == 0) MusicFill.Confidence.STRONG else MusicFill.Confidence.WEAK,
                    title = r.optString("trackName"),
                    artist = act,
                    coverUrl = art,
                    source = Source.ITUNES,
                    lengthMs = r.optLong("trackTimeMillis", 0L).takeIf { it > 0 },
                    genre = r.optString("primaryGenreName").takeIf { it.isNotBlank() },
                )
                if (best == null || rank < best.first) best = rank to m
            }
            return best?.second
        }

        /** A title's key without its credit: "Consume (feat. Goon Des Garcons)" is "consume". */
        private fun bareKey(title: String): String =
            MusicNames.key(TitleRepair.pullCredit(title)?.rest?.takeIf { it.isNotBlank() } ?: title)

        private fun artistKeys(artist: String): Set<String> =
            (listOf(artist, ArtistSplit.lead(artist)) + ArtistSplit.names(artist) { true }).map(MusicNames::key).filter { it.isNotEmpty() }.toSet()

        private val SINGLE = Regex("""\s+-\s+(?:Single|EP)$""")
        private val ART_SIZE = Regex("""/\d+x\d+bb\.""")

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}
