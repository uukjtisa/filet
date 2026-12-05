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
 * metadata when "Settle ties with MusicBrainz" is on.
 *
 * Only the names in question are sent: an artist's name, or an album's name and its artist. No
 * file names, paths, counts or anything about the phone. MusicBrainz asks for at most one request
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

        private suspend fun get(url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode !in 200..299) null else conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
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
