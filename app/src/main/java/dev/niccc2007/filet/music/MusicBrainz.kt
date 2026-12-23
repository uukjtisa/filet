package dev.niccc2007.filet.music

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Asks MusicBrainz how an artist or an album is spelled, to settle an even split in Clean up
 * metadata when "Settle ties with MusicBrainz" is on, and which release a song is on, to fill the
 * tags it lacks ([MusicFill]).
 *
 * Only the names in question are sent: an artist's name, or an album's name and its artist, or a
 * song's title and its artist; and, for a cover, the id of a release MusicBrainz itself returned.
 * No file names, paths, counts or anything about the phone. MusicBrainz asks for at most one request
 * a second from a client and a User-Agent that names it and a way to reach its maker
 * (musicbrainz.org/doc/MusicBrainz_API/Rate_Limiting); [RateGate] and [USER_AGENT] are those.
 *
 * Decision: MusicBrainz's spelling is taken only when it is the same name by [MusicNames.key] and
 * the match scores 90 or more. A search answers with its nearest act whatever was asked, and
 * "Chase Atlantic" must not be settled by "Atlantic Starr".
 */
class MusicBrainz(
    private val fetch: suspend (String) -> String? = ::get,
    private val gate: RateGate = RateGate(1_000),
    private val fetchBytes: suspend (String) -> ByteArray? = ::getBytes,
) {

    /** How MusicBrainz spells the artist whose name is [name], or null. */
    suspend fun artist(name: String): String? {
        val text = gate.pass { fetch(artistUrl(name)) } ?: return null
        return runCatching { bestArtist(text, MusicNames.key(name)) }.getOrNull()
    }

    /** How MusicBrainz spells the album [album] by [artist], or null. */
    suspend fun album(album: String, artist: String?): String? {
        val text = gate.pass { fetch(albumUrl(album, artist)) } ?: return null
        return runCatching { bestAlbum(text, MusicNames.key(album)) }.getOrNull()
    }

    /** The release MusicBrainz says [title] by [artist] is on, or null; see [MusicFill.pick]. */
    suspend fun recording(title: String, artist: String): MusicFill.Match? = recordings(title, artist).firstOrNull()

    /** Every release [title] by [artist] is on, best first ([MusicFill.ranked]). */
    suspend fun recordings(title: String, artist: String): List<MusicFill.Match> =
        search(recordingUrl(title, artist), title, artist).ifEmpty { search(titleUrl(title), title, artist) }

    /**
     * Bug identified here: an artist written as one word ("beegees", a channel's name) matched no
     * artist in the search itself, which is a phrase, so the answer was empty before any act could
     * be compared. The title alone is asked next, and the same check ([MusicFill.ranked], whose
     * name keys have no spaces, so "beegees" is "Bee Gees") keeps only the artist's recordings.
     */
    private suspend fun search(url: String, title: String, artist: String): List<MusicFill.Match> {
        val text = gate.pass { fetch(url) } ?: return emptyList()
        // musicbrainz gave us fifty answers. pick
        return runCatching { MusicFill.ranked(text, title, artist) }.getOrDefault(emptyList())
    }

    /** The recording whose id a file carries ([dev.niccc2007.filet.metadata.BrainzIds.TRACK]), on its best release. */
    suspend fun recordingById(id: String): MusicFill.Match? {
        if (!RELEASE_ID.matches(id)) return null
        val text = gate.pass { fetch(BASE + "recording/" + id + "?inc=releases+release-groups+artist-credits+media&fmt=json") } ?: return null
        return MusicFill.fromRecording(text)
    }

    /** The release group's most-voted genre, in title case, or null. */
    suspend fun genre(releaseGroupId: String): String? {
        if (!RELEASE_ID.matches(releaseGroupId)) return null
        val text = gate.pass { fetch(BASE + "release-group/" + releaseGroupId + "?inc=genres&fmt=json") } ?: return null
        return runCatching { topGenre(text) }.getOrNull()
    }

    /**
     * The front cover of release [releaseId], or null. Goes through the same [gate] and sends the
     * same [USER_AGENT]. An id that is not a MusicBrainz id is refused, since it is put in an address.
     */
    suspend fun cover(releaseId: String): ByteArray? {
        if (!RELEASE_ID.matches(releaseId)) return null
        val bytes = gate.pass { fetchBytes(coverUrl(releaseId)) } ?: return null
        return bytes.takeIf { MusicFill.mimeOf(it) != null }
    }

    companion object {
        private const val BASE = "https://musicbrainz.org/ws/2/"
        private const val MIN_SCORE = 90

        /** Filet's name and version, and where its maker is found. */
        val USER_AGENT: String
            get() = "Filet/${dev.niccc2007.filet.BuildConfig.VERSION_NAME} ( https://github.com/uukjtisa/filet )"

        fun artistUrl(name: String): String =
            BASE + "artist/?query=" + enc("artist:" + phrase(name)) + "&fmt=json&limit=5"

        fun albumUrl(album: String, artist: String?): String {
            var q = "releasegroup:" + phrase(album)
            if (!artist.isNullOrBlank() && MusicNames.key(artist) !in MusicLibrary.VARIOUS_KEYS) q += " AND artist:" + phrase(artist)
            return BASE + "release-group/?query=" + enc(q) + "&fmt=json&limit=5"
        }

        /**
         * The recording search for [title] by [artist]: the artist is the lead act, since a credit
         * of several is matched against each act by [MusicFill.pick].
         */
        fun recordingUrl(title: String, artist: String): String {
            val q = "recording:" + phrase(title) + " AND artist:" + phrase(ArtistSplit.lead(artist))
            return BASE + "recording/?query=" + enc(q) + "&fmt=json&limit=15"
        }

        /** The recording search for [title] by anyone, for [recordings]' second question. */
        fun titleUrl(title: String): String = BASE + "recording/?query=" + enc("recording:" + phrase(title)) + "&fmt=json&limit=50"

        /** The front cover of the release, scaled to 500 pixels, from the Cover Art Archive. */
        fun coverUrl(releaseId: String): String = "https://coverartarchive.org/release/$releaseId/front-500"

        /** The most-voted of the "genres" in [json], in title case ("indie rock" as "Indie Rock"), or null. */
        fun topGenre(json: String): String? {
            val list = JSONObject(json).optJSONArray("genres") ?: return null
            var best: Pair<Int, String>? = null
            for (i in 0 until list.length()) {
                val g = list.optJSONObject(i) ?: continue
                val name = g.optString("name").takeIf { it.isNotBlank() } ?: continue
                val count = g.optInt("count", 0)
                if (best == null || count > best.first) best = count to name
            }
            return best?.second?.let(::titleCase)
        }

        /** "indie rock" as "Indie Rock", "hip-hop" as "Hip-Hop"; a word with a capital already is kept. */
        fun titleCase(s: String): String = s.split(' ').joinToString(" ") { w ->
            if (w.any { it.isUpperCase() }) w else w.split('-').joinToString("-") { p -> p.replaceFirstChar { it.uppercaseChar() } }
        }

        private val RELEASE_ID = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")

        /** The name of the best-scoring artist in [json] that is [key], or null. */
        fun bestArtist(json: String, key: String): String? {
            val list = JSONObject(json).optJSONArray("artists") ?: return null
            for (i in 0 until list.length()) {
                val a = list.optJSONObject(i) ?: continue
                if (a.optInt("score", 0) < MIN_SCORE) continue
                val name = a.optString("name").takeIf { it.isNotBlank() } ?: continue
                if (MusicNames.key(name) == key) return name
            }
            return null
        }

        /** The title of the best-scoring release group in [json] that is [key], or null. */
        fun bestAlbum(json: String, key: String): String? {
            val list = JSONObject(json).optJSONArray("release-groups") ?: return null
            for (i in 0 until list.length()) {
                val g = list.optJSONObject(i) ?: continue
                if (g.optInt("score", 0) < MIN_SCORE) continue
                val title = g.optString("title").takeIf { it.isNotBlank() } ?: continue
                if (MusicNames.key(title) == key) return title
            }
            return null
        }

        /** [s] as one quoted phrase of a Lucene query: its quotes and backslashes escaped. */
        internal fun phrase(s: String): String = "\"" + s.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** [url]'s body as text, or null; with Filet's [USER_AGENT]. The one HTTP door for every tag source. */
        internal suspend fun get(url: String): String? = request(url, "application/json")?.toString(Charsets.UTF_8)

        /** [url]'s body as a picture's bytes (at most 8 MB), or null. */
        internal suspend fun getBytes(url: String): ByteArray? = request(url, "image/*", COVER_LIMIT)

        /** The body of [url], or null on any failure or a body over [limit] bytes. */
        private suspend fun request(url: String, accept: String, limit: Int = Int.MAX_VALUE): ByteArray? =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        // 15 seconds for a hobby server. be kind
                        connectTimeout = 15_000
                        readTimeout = 20_000
                        setRequestProperty("User-Agent", USER_AGENT)
                        setRequestProperty("Accept", accept)
                    }
                    try {
                        if (conn.responseCode !in 200..299) null else conn.inputStream.use { readCapped(it, limit) }
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull()
            }

        private fun readCapped(input: java.io.InputStream, limit: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > limit) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        private const val COVER_LIMIT = 8 * 1024 * 1024
    }
}

/**
 * At most one call per [intervalMs], however many callers: each waits for the one before it
 * and for the interval since that one started.
 */
class RateGate(private val intervalMs: Long, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    private var last = Long.MIN_VALUE / 2

    suspend fun <T> pass(call: suspend () -> T): T = lock.withLock {
        val wait = last + intervalMs - now()
        if (wait > 0) delay(wait)
        last = now()
        call()
    }
}
