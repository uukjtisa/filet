package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath

/**
 * One song as the media index reads its tags: what Albums, Artists and Clean up metadata work
 * from. Text fields are null where the index has nothing.
 */
data class Song(
    val path: VPath,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** The index's track field: the disc times 1000 plus the track number; 0 when untagged. */
    val track: Int = 0,
    /** 0 when untagged. */
    val year: Int = 0,
    val addedAtMs: Long = 0,
    val durationMs: Long = 0,
    /** The genre tag, which may name several ([MusicLibrary.genreNames]); null when none. */
    val genre: String? = null,
) {
    /** Which disc, from 1. A song with no disc number is on the first. */
    val disc: Int get() = (track / 1000).coerceAtLeast(1)

    /** The track number on its disc; 0 when untagged. */
    val number: Int get() = track % 1000

    /** The folder the file is in, as text: what tells two untagged compilations of one name apart. */
    val folder: String get() = path.parent?.toString().orEmpty()
}

/** An album: its songs in disc, then track order. */
data class Album(
    /** Album artist and album name, as [MusicNames.key]s; stable across spellings. */
    val key: String,
    val name: String,
    /** Its album artist as shown, or [VARIOUS] for a compilation. */
    val artist: String,
    /** The acts it is credited to, as keys; empty for a compilation. */
    val artistKeys: Set<String>,
    /** 0 when its songs carry no year. */
    val year: Int,
    val addedAtMs: Long,
    val songs: List<Song>,
    /** How many discs its songs are on. A heading per disc is drawn only from two. */
    val discs: Int,
) {
    val size: Int get() = songs.size
    val compilation: Boolean get() = artistKeys.isEmpty()
}

/** An act: every song credited to it, and the albums that are its own. */
data class Artist(
    val key: String,
    val name: String,
    val songs: List<Song>,
    /** Its own albums, newest first; compilations it appears on are not among them. */
    val albums: List<Album>,
    val addedAtMs: Long,
)

/** Albums, Artists and Genres, worked out once from the whole library. */
data class Library(val albums: List<Album>, val artists: List<Artist>, val genres: List<Artist> = emptyList()) {
    companion object {
        val EMPTY = Library(emptyList(), emptyList())
    }
}

/** How the albums are ordered: the ⇅ choice. */
enum class AlbumSort(val label: String) {
    NAME("Name"),
    ARTIST("Artist"),
    YEAR("Year"),
    ADDED("Recently added");

    companion object {
        val DEFAULT = NAME
        fun of(stored: String?): AlbumSort = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}

/** How the artists are ordered. */
enum class ArtistSort(val label: String) {
    NAME("Name"),
    SONGS("Most songs");

    companion object {
        val DEFAULT = NAME
        fun of(stored: String?): ArtistSort = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}

/** The shown name of a compilation's artist. */
const val VARIOUS = "Various Artists"

/**
 * Albums and Artists from the songs' own tags.
 *
 * ## An album
 *
 * Album artist and album name together, never the name alone: five albums called "Greatest Hits"
 * stay five. A compilation tagged "Various Artists" is one album whoever sings each song. A song
 * with no album tag is in no album, and an album of one song is not shown: a single filed under
 * its own name is a song, not an album, and a shelf of them hid the real ones.
 *
 * Decision: a song with no album-artist tag is filed under its lead act ([ArtistSplit.lead]: Drake
 * for "Drake feat. Rihanna"), except where songs of one album name in one folder are led by
 * different acts: that is a compilation whose album artist was never tagged, and it is one album
 * under [VARIOUS]. Comparing whole credits instead turned an artist's album with one guest into a
 * compilation. Keyed by artist alone it would break into
 * one-song albums, which are hidden, and the compilation would vanish from Albums entirely.
 *
 * ## An artist
 *
 * The album artist where it is set, otherwise the artist, split into acts by [ArtistSplit]. A
 * compilation's songs go under their own artists, never under "Various Artists".
 *
 * Names are compared by [MusicNames.key] and shown in the spelling most files use, so the page
 * groups "ARCTIC MONKEYS" with "Arctic Monkeys" before any clean-up.
 */
object MusicLibrary {

    fun of(songs: List<Song>): Library {
        val albums = albums(songs)
        return Library(albums, artists(songs, albums), genres(songs, albums))
    }

    /**
     * The genres of [songs], each shaped as an [Artist], so Artists' card, line and page serve a
     * genre unchanged (one head and one row, pipe music-pages): its songs, and the albums it has
     * songs on. A tag that names several ("Rock; Pop", "Rock/Pop") puts the song in each; a song
     * with no genre is in none. A key is [GENRE_KEY] and the name's [MusicNames.key], so a genre
     * never shares a key, or a cached cover, with an act of the same name. The name shown is the
     * most-used spelling ([MusicNames.shown]).
     */
    fun genres(songs: List<Song>, albums: List<Album>): List<Artist> {
        val songsOf = LinkedHashMap<String, MutableList<Song>>()
        val spellings = HashMap<String, MutableList<String>>()
        for (s in songs) {
            for (name in genreNames(s.genre)) {
                val key = GENRE_KEY + MusicNames.key(name)
                val list = songsOf.getOrPut(key) { ArrayList() }
                if (list.none { it.path == s.path }) list += s
                spellings.getOrPut(key) { ArrayList() } += name
            }
        }
        return songsOf.map { (key, list) ->
            val paths = list.mapTo(HashSet()) { it.path }
            Artist(
                key = key,
                name = MusicNames.shown(spellings[key].orEmpty()),
                songs = list,
                albums = albums.filter { a -> a.songs.any { it.path in paths } }.sortedWith(NEWEST_FIRST),
                addedAtMs = list.maxOf { it.addedAtMs },
            )
        }.sortedBy { MusicNames.sortKey(it.name) }
    }

    /**
     * The genres one tag names: split at ";", "/", "|", "," and ID3 v2.4's null, an ID3 v1 number
     * ("(17)", "17") dropped, and a placeholder ("<unknown>") is none.
     *
     * Decision: "/" splits, so Apple's "Hip-Hop/Rap" lists under Hip-Hop and under Rap. Taggers
     * write "Rock/Pop" for two genres far more often than a genre has a slash in its name, and a
     * song under two genres is still found under both.
     */
    fun genreNames(tag: String?): List<String> {
        if (tag.isNullOrBlank()) return emptyList()
        return tag.split(';', '/', '|', ',', '\u0000')
            .map { it.trim().replace(ID3V1_NUMBER, "").trim() }
            .filter { it.isNotEmpty() && !it.all(Char::isDigit) && !MusicNames.missing(it) && MusicNames.key(it).isNotEmpty() }
            .distinctBy { MusicNames.key(it) }
    }

    /** What a genre's key starts with. */
    const val GENRE_KEY = "genre:"

    // numbers for genres. the 90s were wild
    private val ID3V1_NUMBER = Regex("""^\(\d+\)\s*""")

    /** The albums of [songs] with two songs or more, by name. */
    fun albums(songs: List<Song>): List<Album> {
        val groups = LinkedHashMap<String, MutableList<Song>>()
        val compilations = HashSet<String>()
        // No album artist: decide per folder and album name whether it is one artist's album or
        // an untagged compilation.
        val untagged = songs.filter { !MusicNames.missing(it.album) && albumArtistKey(it) == null }
            .groupBy { it.folder + SEP + MusicNames.key(it.album!!) }
        for ((place, group) in untagged) {
            // By lead act: one guest on one song does not make an artist's album a compilation.
            val acts = group.mapNotNull(::leadKey).toSet()
            if (acts.size > 1) {
                val key = VARIOUS_KEY + SEP + place
                compilations += key
                groups.getOrPut(key) { ArrayList() } += group
            } else {
                val key = acts.firstOrNull().orEmpty() + SEP + MusicNames.key(group.first().album!!)
                groups.getOrPut(key) { ArrayList() } += group
            }
        }
        for (s in songs) {
            if (MusicNames.missing(s.album)) continue
            val aa = albumArtistKey(s) ?: continue
            val key = aa + SEP + MusicNames.key(s.album!!)
            if (aa == VARIOUS_KEY) compilations += key
            groups.getOrPut(key) { ArrayList() } += s
        }
        return groups.mapNotNull { (key, list) ->
            val distinct = list.distinctBy { it.path }
            if (distinct.size < 2) return@mapNotNull null
            val various = key in compilations
            val shownArtist = if (various) VARIOUS else MusicNames.shown(distinct.mapNotNull { creditOf(it)?.let(ArtistSplit::lead) })
            Album(
                key = key,
                name = MusicNames.shown(distinct.mapNotNull { it.album }),
                artist = shownArtist,
                artistKeys = if (various) emptySet() else setOf(key.substringBefore(SEP)),
                year = yearOf(distinct),
                addedAtMs = distinct.maxOf { it.addedAtMs },
                songs = distinct.sortedWith(TRACK_ORDER),
                discs = distinct.map { it.disc }.distinct().size,
            )
        }.sortedBy { MusicNames.sortKey(it.name) }
    }

    /** The artists of [songs]; [albums] are attached to the acts they are credited to. */
    fun artists(songs: List<Song>, albums: List<Album>): List<Artist> {
        val known = ArtistSplit.knownKeys(songs.flatMap { listOf(it.artist, it.albumArtist) })
        val isKnown = { name: String -> MusicNames.key(name) in known }
        val songsOf = LinkedHashMap<String, MutableList<Song>>()
        val spellings = HashMap<String, MutableList<String>>()
        for (s in songs) {
            val credit = creditOf(s) ?: continue
            for (name in ArtistSplit.names(credit, isKnown)) {
                val key = MusicNames.key(name)
                if (key.isEmpty() || key in VARIOUS_KEYS) continue
                val list = songsOf.getOrPut(key) { ArrayList() }
                if (list.none { it.path == s.path }) list += s
                spellings.getOrPut(key) { ArrayList() } += name
            }
        }
        // An album credited to "A & B" that splits belongs to both A and B.
        val albumsOf = HashMap<String, MutableList<Album>>()
        for (a in albums) {
            if (a.compilation) continue
            for (name in ArtistSplit.names(a.artist, isKnown)) albumsOf.getOrPut(MusicNames.key(name)) { ArrayList() } += a
        }
        return songsOf.map { (key, list) ->
            Artist(
                key = key,
                name = MusicNames.shown(spellings[key].orEmpty()),
                songs = list,
                albums = albumsOf[key].orEmpty().distinctBy { it.key }.sortedWith(NEWEST_FIRST),
                addedAtMs = list.maxOf { it.addedAtMs },
            )
        }.sortedBy { MusicNames.sortKey(it.name) }
    }

    // a to z or by year. both wrong
    fun sorted(albums: List<Album>, by: AlbumSort): List<Album> = when (by) {
        AlbumSort.NAME -> albums.sortedBy { MusicNames.sortKey(it.name) }
        AlbumSort.ARTIST -> albums.sortedWith(compareBy<Album> { MusicNames.sortKey(it.artist) }.then(NEWEST_FIRST))
        // Newest first; an album with no year at the end, not at the start.
        AlbumSort.YEAR -> albums.sortedWith(compareByDescending<Album> { it.year }.thenBy { MusicNames.sortKey(it.name) })
        AlbumSort.ADDED -> albums.sortedByDescending { it.addedAtMs }
    }

    fun sorted(artists: List<Artist>, by: ArtistSort): List<Artist> = when (by) {
        ArtistSort.NAME -> artists.sortedBy { MusicNames.sortKey(it.name) }
        ArtistSort.SONGS -> artists.sortedWith(compareByDescending<Artist> { it.songs.size }.thenBy { MusicNames.sortKey(it.name) })
    }

    /**
     * An artist's songs as their page lists them: album by album, newest album first, each in disc
     * and track order, then the songs on no album of theirs under [OTHER_SONGS].
     */
    fun artistSections(artist: Artist): List<Pair<String, List<Song>>> {
        val placed = HashSet<VPath>()
        val out = ArrayList<Pair<String, List<Song>>>()
        for (album in artist.albums) {
            val mine = album.songs.filter { s -> artist.songs.any { it.path == s.path } }
            if (mine.isEmpty()) continue
            out += album.name to mine
            mine.mapTo(placed) { it.path }
        }
        val rest = artist.songs.filter { it.path !in placed }.sortedBy { MusicNames.sortKey(it.title ?: it.path.name) }
        if (rest.isNotEmpty()) out += OTHER_SONGS to rest
        return out
    }

    const val OTHER_SONGS = "Other songs"

    /** Who a song is filed under: its album artist unless that is a compilation's, else its artist. */
    fun creditOf(s: Song): String? {
        val aa = s.albumArtist?.takeUnless { MusicNames.missing(it) }
        if (aa != null && MusicNames.key(aa) !in VARIOUS_KEYS) return aa.trim()
        return s.artist?.takeUnless { MusicNames.missing(it) }?.trim()
    }

    private fun albumArtistKey(s: Song): String? {
        val aa = s.albumArtist?.takeUnless { MusicNames.missing(it) } ?: return null
        val key = MusicNames.key(aa)
        return if (key in VARIOUS_KEYS) VARIOUS_KEY else key.takeIf { it.isNotEmpty() }
    }

    /** The key of the act [s] is led by ("Drake" for "Drake feat. Rihanna"); null with no artist tag. */
    private fun leadKey(s: Song): String? =
        s.artist?.takeUnless { MusicNames.missing(it) }?.let { MusicNames.key(ArtistSplit.lead(it)) }?.takeIf { it.isNotEmpty() }

    /** The year most of its songs carry, the later one among equals; 0 when none does. */
    private fun yearOf(songs: List<Song>): Int =
        songs.map { it.year }.filter { it > 0 }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
            .firstOrNull()?.key ?: 0

    private val TRACK_ORDER = compareBy<Song>({ it.disc }, { if (it.number == 0) Int.MAX_VALUE else it.number }, { MusicNames.sortKey(it.title ?: it.path.name) }, { it.path.toString() })
    private val NEWEST_FIRST = compareByDescending<Album> { it.year }.thenByDescending { it.addedAtMs }

    /** "Various Artists" and the short forms taggers write for it. */
    val VARIOUS_KEYS = setOf("variousartists", "variousartist", "various", "va")
    private const val VARIOUS_KEY = "variousartists"
    // a separator so weird nobody has it in a title
    private const val SEP = "\u0000"
}
