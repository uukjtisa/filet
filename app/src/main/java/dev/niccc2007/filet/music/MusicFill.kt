package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fills the tags a song lacks (album, year, track and disc number, album artist, cover) from the
 * recording MusicBrainz knows it as.
 *
 * Three steps, each pure and each tested: [lookupFor] says what to ask (the title and artist as
 * [TitleRepair] repairs them, so "Maroon 5 - Memories _054428" under the artist "Music" asks for
 * "Memories" by "Maroon 5"); [pick] chooses the one release in MusicBrainz's answer; [FillPlan.of]
 * keeps only what the file has no value for.
 *
 * Decision: a recording is taken only when its score is 90 or more, its title is the title asked
 * for by [MusicNames.key] and one of its credited acts is the artist asked for. The search answers
 * with its nearest recording whatever was asked, as the artist and album lookups do. Of that
 * recording's releases, an Official album with no secondary type (no Compilation, Live, Soundtrack,
 * DJ-mix) is the one wanted, the earliest by date, since a re-release's date is later than the
 * album's. A single or an EP is taken only where no such album exists, and is a weak match; so is
 * an album that is not Official.
 */
object MusicFill {

    enum class Confidence { STRONG, WEAK }

    /** What is asked of MusicBrainz: a title with no credit in it, and the artist as written. */
    data class Lookup(val title: String, val artist: String)

    /**
     * One release of one recording, as MusicBrainz lists it. [disc] is null where the release has one
     * medium, [track] and [year] where the answer has none.
     */
    data class Match(
        val album: String,
        val year: Int?,
        val track: Int?,
        val disc: Int?,
        val albumArtist: String?,
        /** The MusicBrainz release; empty for a match from another [Source]. */
        val releaseId: String,
        val confidence: Confidence,
        /** The recording's title and credit, as the source spells them. */
        val title: String? = null,
        val artist: String? = null,
        /** Where its cover is fetched from; null for the Cover Art Archive's, by [releaseId]. */
        val coverUrl: String? = null,
        val source: Source = Source.MUSICBRAINZ,
        val recordingId: String? = null,
        val releaseGroupId: String? = null,
        val artistId: String? = null,
        val lengthMs: Long? = null,
        val genre: String? = null,
    ) {
        /** The MusicBrainz ids this match writes ([dev.niccc2007.filet.metadata.BrainzIds]); none from another source. */
        val ids: Map<String, String>
            get() = if (source != Source.MUSICBRAINZ || recordingId == null) {
                emptyMap()
            } else {
                buildMap {
                    recordingId?.let { put(dev.niccc2007.filet.metadata.BrainzIds.TRACK, it) }
                    releaseId.takeIf { it.isNotEmpty() }?.let { put(dev.niccc2007.filet.metadata.BrainzIds.ALBUM, it) }
                    releaseGroupId?.let { put(dev.niccc2007.filet.metadata.BrainzIds.GROUP, it) }
                    artistId?.let { put(dev.niccc2007.filet.metadata.BrainzIds.ARTIST, it) }
                }
            }

        /** What the page names the cover by: the source's URL, or the MusicBrainz release. */
        val coverRef: String get() = coverUrl ?: releaseId
    }

    /**
     * What to ask for [song]: its title and artist after [TitleRepair], and the title without a
     * "(feat. X)", which a database lists under the lead act alone. Null when there is no title or
     * no artist to ask with. Names only, never a path or file name.
     */
    fun lookupFor(song: Song, known: (String) -> Boolean): Lookup? {
        val r = TitleRepair.repaired(song, known) ?: return null
        // "unknown artist" is not an artist
        if (TitleRepair.placeholder(r.artist)) return null
        val title = TitleRepair.pullCredit(r.title)?.rest?.takeIf { it.isNotBlank() } ?: r.title
        return Lookup(title.trim(), r.artist!!.trim())
    }

    /** [Lookup]s for many songs, once each: two files of one song are asked about once. */
    fun lookups(songs: List<Song>): Map<VPath, Lookup> {
        val known = TitleRepair.knownBy(songs)
        return songs.mapNotNull { s -> lookupFor(s, known)?.let { s.path to it } }.toMap()
    }

    // ── the answer ───────────────────────────────────────────────────────────────────────────

    /**
     * The release [json] (a recording search) says [title] by [artist] is on, or null. Every
     * qualifying recording's releases are weighed together, so a recording whose releases are all
     * compilations does not hide another that has the album.
     */
    fun pick(json: String, title: String, artist: String): Match? = ranked(json, title, artist).firstOrNull()

    /**
     * Every release [json] (a recording search) offers for [title] by [artist], best first, one per
     * release: what the metadata writer's "Not this one" lists. The first is [pick]'s.
     */
    fun ranked(json: String, title: String, artist: String): List<Match> {
        val recordings = JSONObject(json).optJSONArray("recordings") ?: return emptyList()
        val titleKey = MusicNames.key(title)
        val wanted = artistKeys(artist)
        if (titleKey.isEmpty() || wanted.isEmpty()) return emptyList()
        val all = ArrayList<Pair<Rank, Match>>()
        for (rec in objects(recordings)) {
            if (rec.optInt("score", 0) < MIN_SCORE) continue
            if (MusicNames.key(rec.optString("title")) != titleKey) continue
            if (credited(rec.optJSONArray("artist-credit")).none { it in wanted }) continue
            all += releasesOf(rec)
        }
        return all.sortedBy { it.first }.map { it.second }.distinctBy { it.releaseId }
    }

    /**
     * The best release of the one recording [json] (a lookup by its id) is on, or null. No title or
     * artist to check: the id is the recording's own, read out of the file.
     */
    fun fromRecording(json: String): Match? = runCatching { releasesOf(JSONObject(json)).minByOrNull { it.first }?.second }.getOrNull()

    /** Each release of [rec] as a ranked [Match], with the recording's own title, credit and ids. */
    private fun releasesOf(rec: JSONObject): List<Pair<Rank, Match>> {
        val credit = rec.optJSONArray("artist-credit")
        val title = rec.optString("title").takeIf { it.isNotBlank() }
        val artist = joined(credit)
        val artistId = objects(credit).firstNotNullOfOrNull { it.optJSONObject("artist")?.optString("id")?.takeIf(String::isNotBlank) }
        val length = rec.optLong("length", 0L).takeIf { it > 0 }
        val recordingId = rec.optString("id").takeIf { it.isNotBlank() }
        return objects(rec.optJSONArray("releases")).withIndex().mapNotNull { (index, release) ->
            val (rank, m) = candidate(release, index) ?: return@mapNotNull null
            rank to m.copy(title = title, artist = artist, artistId = artistId, lengthMs = length, recordingId = recordingId)
        }
    }

    /** Lower sorts first: the tier of release type, then Official, then date (blank last), then place. */
    private data class Rank(val tier: Int, val official: Int, val date: String, val index: Int) : Comparable<Rank> {
        override fun compareTo(other: Rank): Int =
            compareValuesBy(this, other, Rank::tier, Rank::official, Rank::date, Rank::index)
    }

    private fun candidate(release: JSONObject, index: Int): Pair<Rank, Match>? {
        val id = release.optString("id").takeIf { it.isNotBlank() } ?: return null
        val album = release.optString("title").takeIf { it.isNotBlank() } ?: return null
        val group = release.optJSONObject("release-group") ?: return null
        if ((group.optJSONArray("secondary-types")?.length() ?: 0) > 0) return null
        val tier = when (group.optString("primary-type")) {
            "Album" -> 0
            "Single", "EP" -> 1
            else -> return null
        }
        val official = release.optString("status") == "Official"
        val date = release.optString("date")
        val medium = release.optJSONArray("media")?.optJSONObject(0)
        val offset = medium?.optInt("track-offset", -1) ?: -1
        // "track" in a search's answer, "tracks" in a lookup's.
        val number = (medium?.optJSONArray("track") ?: medium?.optJSONArray("tracks"))?.optJSONObject(0)?.optString("number").orEmpty()
        val track = number.trim().toIntOrNull()?.takeIf { it > 0 } ?: (offset + 1).takeIf { offset >= 0 }
        val onMedium = medium?.optInt("track-count", 0) ?: 0
        val mediaCount = release.optJSONArray("media")?.length() ?: 0
        val several = mediaCount > 1 || (onMedium > 0 && release.optInt("track-count", 0) > onMedium)
        val disc = medium?.optInt("position", 0)?.takeIf { several && it > 0 }
        val rank = Rank(tier, if (official) 0 else 1, date.ifBlank { "9999" }, index)
        val strong = tier == 0 && official
        val match = Match(
            album = album,
            year = date.take(4).toIntOrNull()?.takeIf { it > 0 },
            track = track,
            disc = disc,
            albumArtist = joined(release.optJSONArray("artist-credit")),
            releaseId = id,
            confidence = if (strong) Confidence.STRONG else Confidence.WEAK,
            releaseGroupId = group.optString("id").takeIf { it.isNotBlank() },
        )
        return rank to match
    }

    /** The artist credit as MusicBrainz writes it: each name followed by its join phrase. */
    fun joined(credit: JSONArray?): String? {
        if (credit == null) return null
        val out = StringBuilder()
        for (c in objects(credit)) {
            val name = c.optString("name").ifBlank { c.optJSONObject("artist")?.optString("name").orEmpty() }
            out.append(name).append(c.optString("joinphrase"))
        }
        return out.toString().trim().takeIf { it.isNotEmpty() }
    }

    /** The keys of every act a credit names, by the credited name and by the act's own. */
    private fun credited(credit: JSONArray?): Set<String> {
        val keys = HashSet<String>()
        for (c in objects(credit)) {
            keys += MusicNames.key(c.optString("name"))
            c.optJSONObject("artist")?.let { keys += MusicNames.key(it.optString("name")) }
        }
        keys -= ""
        return keys
    }

    /** The keys any one of which makes a recording this artist's: the whole credit and each act in it. */
    private fun artistKeys(artist: String): Set<String> {
        val keys = HashSet<String>()
        keys += MusicNames.key(artist)
        keys += MusicNames.key(ArtistSplit.lead(artist))
        val names = ArtistSplit.names(artist) { true }
        for (name in names) keys += MusicNames.key(name)
        keys -= ""
        return keys
    }

    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    // ── kept on the phone ────────────────────────────────────────────────────────────────────

    /** [m] as one line of JSON, for [LookupCache]. */
    fun encode(m: Match): String = JSONObject().apply {
        put("album", m.album)
        m.year?.let { put("year", it) }
        m.track?.let { put("track", it) }
        m.disc?.let { put("disc", it) }
        m.albumArtist?.let { put("albumArtist", it) }
        put("release", m.releaseId)
        put("strong", m.confidence == Confidence.STRONG)
        m.title?.let { put("title", it) }
        m.artist?.let { put("artist", it) }
        m.coverUrl?.let { put("cover", it) }
        put("source", m.source.name)
        m.recordingId?.let { put("recording", it) }
        m.releaseGroupId?.let { put("group", it) }
        m.artistId?.let { put("artistId", it) }
        m.lengthMs?.let { put("length", it) }
        m.genre?.let { put("genre", it) }
    }.toString()

    /** A [Match] [encode] wrote, or null for anything else. */
    fun decode(text: String): Match? = runCatching {
        val o = JSONObject(text)
        fun str(k: String) = if (o.has(k)) o.getString(k) else null
        fun int(k: String) = if (o.has(k)) o.getInt(k) else null
        Match(
            album = o.getString("album"),
            year = int("year"), track = int("track"), disc = int("disc"),
            albumArtist = str("albumArtist"),
            releaseId = o.optString("release"),
            confidence = if (o.optBoolean("strong")) Confidence.STRONG else Confidence.WEAK,
            title = str("title"), artist = str("artist"), coverUrl = str("cover"),
            source = runCatching { Source.valueOf(o.optString("source")) }.getOrDefault(Source.MUSICBRAINZ),
            recordingId = str("recording"), releaseGroupId = str("group"), artistId = str("artistId"),
            lengthMs = if (o.has("length")) o.getLong("length") else null,
            genre = str("genre"),
        )
    }.getOrNull()

    /** The picture type of [bytes] by its own first bytes, or null when it is neither JPEG nor PNG. */
    fun mimeOf(bytes: ByteArray): String? = when {
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> "image/png"
        else -> null
    }

    // ── Clean up's Missing details and Relabel ───────────────────────────────────────────────

    /**
     * What a lookup found for one file: the match, and what the file says now that the index does
     * not hold ([tags], read from the file). [fromTitle]: the lookup asked with the act named in
     * the title rather than the artist tag (an uploader's name). [version]: the file is a slowed or
     * sped-up copy of the song matched ([Relabel.version]).
     */
    data class Found(
        val match: Match,
        val hasCover: Boolean,
        val tags: FileTags = FileTags(),
        val fromTitle: Boolean = false,
        val version: Boolean = false,
    )

    /** What a file says that the media index does not: its cover's kind, genre and ids. */
    data class FileTags(
        val coverThumb: Boolean = false,
        val genre: String? = null,
        val ids: Map<String, String> = emptyMap(),
        /** Every key and value as the metadata writer read them (with Relabel on); empty when not read. */
        val read: List<Pair<String, String>> = emptyList(),
    )

    /** A Missing details line's id. */
    fun fillId(path: VPath) = "fill:$path"

    /**
     * The songs worth asking about: no album, and a title and artist to ask with (after
     * [TitleRepair]). Asked once each per run; [asked] are the ones already asked.
     */
    fun candidates(songs: List<Song>, asked: Set<VPath> = emptySet()): List<Pair<Song, Lookup>> {
        val known = TitleRepair.knownBy(songs)
        return songs.distinctBy { it.path }
            .filter { it.path !in asked && MusicNames.missing(it.album) }
            .mapNotNull { s -> lookupFor(s, known)?.let { s to it } }
    }

    /**
     * Relabel's lookups for every song: each song's questions, in the order to ask them, and
     * whether the song is a version. A title that names its act ("Chase Atlantic - Consume") under
     * an artist tag that is not that act is asked with the title's act first, since a downloader
     * puts the uploader in the tag; the tag's artist is asked second. A version is asked as its
     * base title ("Consume (Slowed Down)" as "Consume"). Letters are asked plain ([Relabel.plain]).
     */
    fun relabelLookups(songs: List<Song>, asked: Set<VPath> = emptySet()): List<Ask> {
        val all = songs.distinctBy { it.path }
        val known = TitleRepair.knownBy(all)
        return all.filter { it.path !in asked }.mapNotNull { s -> ask(s, known) }
    }

    /** One song's questions: [lookups] in order, each with whether it came from the title's act. */
    data class Ask(val song: Song, val lookups: List<Pair<Lookup, Boolean>>, val version: Boolean)

    internal fun ask(song: Song, known: (String) -> Boolean): Ask? {
        val title = song.title?.takeIf { it.isNotBlank() }?.let(Relabel::plain) ?: return null
        val artist = song.artist?.let(Relabel::plain)
        val cleaned = TitleRepair.clean(title).text.ifBlank { title }
        val out = ArrayList<Pair<Lookup, Boolean>>()
        var version = false
        fun add(t: String, a: String, fromTitle: Boolean) {
            val v = Relabel.version(t)
            if (v != null) version = true
            val base = (v?.base ?: t).let { TitleRepair.pullCredit(it)?.rest?.takeIf(String::isNotBlank) ?: it }.trim()
            val l = Lookup(base, a.trim())
            if (base.isNotEmpty() && l.artist.isNotEmpty() && out.none { it.first == l }) out += l to fromTitle
        }
        // Read out of the title: the act is the title's whatever the tag says (an uploader, a
        // placeholder or nothing), so a match from this question may replace the artist.
        Relabel.titleSplit(cleaned, artist)?.let { (act, rest) -> add(rest, act, fromTitle = true) }
        lookupFor(song.copy(title = cleaned, artist = artist), known)?.let { add(it.title, it.artist, fromTitle = false) }
        return if (out.isEmpty()) null else Ask(song, out, version)
    }

    /**
     * [plan] with Missing details in it: a line for every file in [found] whose [FillPlan] is not
     * empty (as though every line were on, so the list does not move as lines are switched), and,
     * for the lines not in [off], the fields merged into the file's one edit and the cover listed.
     * [mode] is how much a match may change ([FillPlan.Mode]).
     *
     * Decision: with [FillPlan.Mode.FILL], a field the clean-up already changes keeps the
     * clean-up's value: its own fixes come from the file's words, and a lookup is a guess about them.
     * With Relabel on, a title or artist the clean-up changes is compared as it will be, and
     * MusicBrainz's spelling of the same name wins, since that is what Relabel is for; an overwrite
     * wins outright. A version keeps the clean-up's title, whose version words are its own.
     */
    fun into(
        plan: CleanUp.Plan,
        songs: List<Song>,
        found: Map<VPath, Found>,
        off: Set<String>,
        mode: FillPlan.Mode = FillPlan.Mode.FILL,
    ): CleanUp.Plan {
        if (found.isEmpty()) return plan
        val byPath = songs.associateBy { it.path }
        val lines = ArrayList<CleanUp.Item>()
        val edits = LinkedHashMap<VPath, CleanUp.Edit>()
        for (e in plan.edits) edits[e.path] = e
        val covers = LinkedHashMap(plan.covers)
        for ((path, f) in found) {
            val song = byPath[path] ?: continue
            val have = edits[path]
            val now = FillTags.of(song, f.hasCover, f.tags).let { t ->
                if (mode == FillPlan.Mode.FILL || have == null) t
                else t.copy(title = have.fields[TagField.TITLE]?.new ?: t.title, artist = have.fields[TagField.ARTIST]?.new ?: t.artist)
            }
            val fill = FillPlan.of(now, f.match, mode, version = f.version, fromTitle = f.fromTitle)
            if (fill.isEmpty) continue
            // Nothing that reads differently after (a year the index lacked but the file has): no line.
            val changes = shown(fill, FillTags.of(song, f.hasCover, f.tags), f.tags.read, path)
            if (changes.isEmpty()) continue
            val id = fillId(path)
            val strong = f.match.confidence == Confidence.STRONG
            val source = f.match.source.label
            lines += CleanUp.Item(
                id, CleanUp.Kind.MISSING_DETAILS, listOf(song.title ?: path.name), describe(fill), 1,
                artist = song.artist,
                changes = changes,
                why = when {
                    f.version -> "from $source: the original's artist, album and cover"
                    strong -> "from $source"
                    else -> "from $source, a near match: a single, an EP or not an album"
                },
                strong = strong,
            )
            if (id in off) continue
            fill.toEdit(path, song)?.let { add ->
                edits[path] = if (have == null) {
                    add
                } else {
                    val merged = LinkedHashMap(have.fields)
                    for ((k, v) in add.fields) {
                        val wins = mode != FillPlan.Mode.FILL && (k == TagField.TITLE || k == TagField.ARTIST)
                        // my change, your change. mine wins
                        if (wins) merged[k] = CleanUp.Change(have.fields[k]?.old ?: v.old, v.new) else merged.putIfAbsent(k, v)
                    }
                    have.copy(fields = merged, ids = have.ids + add.ids)
                }
            }
            if (fill.coverUrl != null) covers[path] = f.match.coverRef
        }
        return plan.copy(
            items = plan.items + lines.sortedBy { MusicNames.sortKey(it.from.first()) },
            edits = edits.values.toList(),
            covers = covers,
        )
    }

    /**
     * A lookup line's changes as the metadata writer shows them: each key the line writes, under
     * the name the writer gives it in this file's format ([CleanUpRun.labelOf]), with the file's
     * value before (null for none) and the value it gets. The value before is the file's own tag
     * where the lookup read the file ([FileTags.read], with Relabel on), else the library's index.
     * A key whose value stays the same is left out: it is not a change, and the plan's write of it
     * (the index had no year where the file's Date has one) changes nothing in the file.
     */
    fun shown(fill: FillPlan, was: FillTags, read: List<Pair<String, String>>, path: VPath): List<CleanUp.Shown> {
        val out = ArrayList<CleanUp.Shown>()
        fun add(field: TagField, new: String?, index: String?) {
            if (new == null) return
            val key = CleanUpRun.labelOf(field, path)
            val inFile = read.firstOrNull { it.first.equals(key, ignoreCase = true) }?.second?.trim()?.takeIf { it.isNotEmpty() }
            val old = inFile ?: index?.takeIf { it.isNotBlank() && !MusicNames.missing(it) }
            if (old?.trim() != new.trim()) out += CleanUp.Shown(key, old, new)
        }
        fun number(n: Int) = n.takeIf { it > 0 }?.toString()
        add(TagField.TITLE, fill.title, was.title)
        add(TagField.ARTIST, fill.artist, was.artist)
        add(TagField.ALBUM, fill.album, was.album)
        add(TagField.ALBUM_ARTIST, fill.albumArtist, was.albumArtist)
        add(TagField.YEAR, fill.year?.toString(), number(was.year))
        add(TagField.TRACK, fill.track?.toString(), number(was.track))
        add(TagField.DISC, fill.disc?.toString(), number(was.disc))
        add(TagField.GENRE, fill.genre, was.genre)
        if (fill.coverUrl != null) {
            val before = when {
                !was.hasCover -> null
                was.coverThumb -> "a video thumbnail"
                else -> "the file's own picture"
            }
            out += CleanUp.Shown("Cover", before, "the release's cover")
        }
        if (fill.ids.isNotEmpty()) {
            fun names(ids: Collection<String>) = ids.joinToString(", ") { it.removePrefix("MusicBrainz ").removeSuffix(" Id").lowercase() }
            val same = was.ids.filter { (k, v) -> fill.ids[k] == v }.keys
            val new = fill.ids.keys - same
            if (new.isNotEmpty()) out += CleanUp.Shown("MusicBrainz ids", was.ids.keys.takeIf { it.isNotEmpty() }?.let(::names), names(new))
        }
        return out
    }

    /** A Missing details line's words: "Hollywood's Bleeding · 2019 · track 5 · album artist Post Malone · cover". */
    fun describe(fill: FillPlan): String = listOfNotNull(
        fill.title?.let { "title $it" },
        fill.artist?.let { "artist $it" },
        fill.album,
        fill.year?.toString(),
        when {
            fill.track != null && fill.disc != null -> "track ${fill.track} of disc ${fill.disc}"
            fill.track != null -> "track ${fill.track}"
            fill.disc != null -> "disc ${fill.disc}"
            else -> null
        },
        fill.albumArtist?.let { "album artist $it" },
        fill.genre,
        fill.coverUrl?.let { if (fill.coverReplaces) "new cover" else "cover" },
    ).joinToString(" · ")

    /**
     * The metadata writer's Look up: what [match] puts in the writer's [fields] (label to value),
     * under the labels the file's format uses ([keys]), for the fields that change.
     *
     * The writer fills a release the person asked for and sees before Save, so every name, the
     * album and its numbers take the match's ([FillPlan.Mode.OVERWRITE]); a genre fills only an
     * empty one. A version keeps its title and is given no track number. A year goes under "Year"
     * where the format has it (an MP3's ID3v2.3) and "Date" elsewhere. The cover is the writer's.
     */
    fun forWriter(
        fields: List<Pair<String, String>>,
        keys: List<String>,
        match: Match,
        version: Boolean,
        fromTitle: Boolean,
    ): Map<String, String> {
        fun get(label: String) = fields.firstOrNull { it.first.equals(label, ignoreCase = true) }?.second?.trim().orEmpty()
        fun num(label: String) = get(label).substringBefore('/').trim().toIntOrNull() ?: 0
        fun keyFor(label: String?) = label?.let { l -> keys.firstOrNull { it.equals(l, ignoreCase = true) } }
        val yearKey = keyFor("Year") ?: keyFor("Date")
        val now = FillTags(
            album = get("Album").ifBlank { null },
            year = yearKey?.let(::get).orEmpty().take(4).toIntOrNull() ?: 0,
            track = num("Track"),
            disc = num("Disc"),
            albumArtist = get("Album artist").ifBlank { null },
            hasCover = true,
            title = get("Title").ifBlank { null },
            artist = get("Artist").ifBlank { null },
            genre = get("Genre").ifBlank { null },
        )
        val plan = FillPlan.of(now, match, FillPlan.Mode.OVERWRITE, version = version, fromTitle = fromTitle)
        val out = LinkedHashMap<String, String>()
        fun put(key: String?, value: String?) {
            if (key != null && value != null) out[key] = value
        }
        put(keyFor("Title"), plan.title)
        put(keyFor("Artist"), plan.artist)
        put(keyFor("Album"), plan.album)
        put(keyFor("Album artist"), plan.albumArtist)
        put(yearKey, plan.year?.toString())
        put(keyFor("Track"), plan.track?.toString())
        put(keyFor("Disc"), plan.disc?.toString())
        put(keyFor("Genre"), plan.genre)
        return out
    }

    /**
     * Whether the metadata writer offers Look up online for a file named [extension] whose writer
     * holds [keys] (null when nothing writes it): an audio file, in a format that holds a song's
     * title and artist. MP3, FLAC, Ogg and Opus, and M4A and M4B, whatever else their format holds;
     * not an MP4 or MOV video in the same container, and not a WAV, which has no writer to save to.
     */
    fun writerLooksUp(extension: String, keys: List<String>?): Boolean {
        if (keys == null) return false
        val kind = dev.niccc2007.filet.vfs.types.FileTypes.kindOf(extension.lowercase().removePrefix("."))
        // Speex (.spx) has no kind of its own; it is still an Ogg audio file with a writer.
        if (kind != null && kind != dev.niccc2007.filet.vfs.types.TypeKind.AUDIO) return false
        return keys.any { it.equals("Title", ignoreCase = true) } && keys.any { it.equals("Artist", ignoreCase = true) }
    }

    private const val MIN_SCORE = 90
}

/**
 * The tags a file has now, for [FillPlan.of]. [year], [track] and [disc] are 0 where untagged.
 * [title] and [artist] are the file's as the clean-up leaves them; [coverThumb], [genre] and [ids]
 * come from the file itself, which the media index does not read.
 */
data class FillTags(
    val album: String?,
    val year: Int,
    val track: Int,
    val disc: Int,
    val albumArtist: String?,
    val hasCover: Boolean,
    val title: String? = null,
    val artist: String? = null,
    val coverThumb: Boolean = false,
    val genre: String? = null,
    val ids: Map<String, String> = emptyMap(),
) {
    companion object {
        /** [song] as the index reads it; [hasCover] from the file, which the index does not hold. */
        fun of(song: Song, hasCover: Boolean, file: MusicFill.FileTags = MusicFill.FileTags()) = FillTags(
            album = song.album, year = song.year, track = song.number, disc = song.track / 1000,
            albumArtist = song.albumArtist, hasCover = hasCover,
            title = song.title, artist = song.artist,
            coverThumb = file.coverThumb, genre = file.genre, ids = file.ids,
        )
    }
}

/**
 * What a [MusicFill.Match] changes in a file, by [Mode]. A value that is not set is a blank text,
 * a year, track or disc of 0, "<unknown>" or no cover.
 *
 *  - [Mode.FILL] (Missing details): only what the file has no value for.
 *  - [Mode.RESPELL] (Relabel): FILL, and a title, artist, album or album artist that is the same
 *    name by [MusicNames.key] takes the source's spelling ("ARCTIC MONKEYS" to "Arctic Monkeys").
 *    An artist read out of the title (an uploader's name in the tag) is replaced whatever it says;
 *    the title and the match agree on it. A thumbnail cover is replaced ([Relabel.thumbnail]).
 *  - [Mode.OVERWRITE]: title, artist, album, album artist, year, track and disc take the match's,
 *    and every cover is replaced. Album artist and disc go with the album, which they belong to.
 *
 * A version (a slowed or sped-up copy) takes only the original's artist, album, album artist and
 * cover: its title keeps its version words, and it is not on the album's track list.
 *
 * Decision: outside [Mode.OVERWRITE], when the file's album is set and is not the matched album by
 * [MusicNames.key], only the names are touched. A year, track number and cover belong to one
 * release, so taking them from another release than the one the file says it is on would fill a
 * file with a mixture.
 */
data class FillPlan(
    val album: String? = null,
    val year: Int? = null,
    val track: Int? = null,
    val disc: Int? = null,
    val albumArtist: String? = null,
    /** Where the cover is fetched from; null when the file keeps its own or the release has none. */
    val coverUrl: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val genre: String? = null,
    /** The file has a cover, and [coverUrl]'s replaces it. */
    val coverReplaces: Boolean = false,
    /** The MusicBrainz ids written with the other changes ([dev.niccc2007.filet.metadata.BrainzIds]). */
    val ids: Map<String, String> = emptyMap(),
) {
    enum class Mode { FILL, RESPELL, OVERWRITE }

    /** Ids alone are not a change worth a line: they go with a file's other changes. */
    val isEmpty: Boolean
        get() = album == null && year == null && track == null && disc == null && albumArtist == null && coverUrl == null &&
            title == null && artist == null && genre == null

    /** The tag changes as [CleanUp.Edit] states them, [song]'s values as the old ones. The cover is written separately. */
    fun toEdit(path: VPath, song: Song? = null): CleanUp.Edit? {
        val fields = LinkedHashMap<TagField, CleanUp.Change>()
        title?.let { fields[TagField.TITLE] = CleanUp.Change(song?.title, it) }
        artist?.let { fields[TagField.ARTIST] = CleanUp.Change(song?.artist, it) }
        album?.let { fields[TagField.ALBUM] = CleanUp.Change(null, it) }
        albumArtist?.let { fields[TagField.ALBUM_ARTIST] = CleanUp.Change(null, it) }
        year?.let { fields[TagField.YEAR] = CleanUp.Change(null, it.toString()) }
        track?.let { fields[TagField.TRACK] = CleanUp.Change(null, it.toString()) }
        disc?.let { fields[TagField.DISC] = CleanUp.Change(null, it.toString()) }
        genre?.let { fields[TagField.GENRE] = CleanUp.Change(null, it) }
        return if (fields.isEmpty()) null else CleanUp.Edit(path, fields, ids)
    }

    companion object {
        /** A title's key without its credit: "Consume (feat. Goon Des Garcons)" is "consume". */
        private fun bareKey(title: String?): String =
            MusicNames.key(title?.let { TitleRepair.pullCredit(it)?.rest?.takeIf(String::isNotBlank) ?: it }.orEmpty())

        fun of(
            current: FillTags,
            match: MusicFill.Match,
            mode: Mode = Mode.FILL,
            version: Boolean = false,
            fromTitle: Boolean = false,
        ): FillPlan {
            val have = current.album?.takeUnless(MusicNames::missing)
            val sameAlbum = have == null || MusicNames.key(have) == MusicNames.key(match.album)
            val coverAt = match.coverUrl ?: match.releaseId.takeIf { it.isNotEmpty() }?.let(MusicBrainz::coverUrl)
            // Overwrite replaces a cover once, not on every lookup after it. Bug identified here:
            // OVERWRITE offered the match's cover whenever the file had one, so after an Apply every
            // song the lookup knew came back as a "Cover" line, and the list never emptied. A file
            // already carrying this release (its MusicBrainz album id; for a Deezer or iTunes match,
            // which writes no id, its album, artist and year as the match reads them) keeps the
            // full-size cover it has. A thumbnail is still replaced.
            val alreadyThis = if (match.releaseId.isNotEmpty()) {
                current.ids[dev.niccc2007.filet.metadata.BrainzIds.ALBUM] == match.releaseId
            } else {
                current.album?.trim() == match.album.trim() &&
                    !match.artist.isNullOrBlank() && current.artist?.trim() == match.artist.trim() &&
                    (match.year == null || match.year == 0 || current.year == match.year)
            }
            val cover = when {
                coverAt == null -> null
                !current.hasCover -> coverAt.takeIf { sameAlbum || version || mode == Mode.OVERWRITE }
                mode == Mode.OVERWRITE -> coverAt.takeUnless { alreadyThis && !current.coverThumb }
                mode == Mode.RESPELL && current.coverThumb && (sameAlbum || version) -> coverAt
                else -> null
            }
            val replaces = cover != null && current.hasCover
            val artistNow = current.artist?.takeUnless { MusicNames.missing(it) || TitleRepair.placeholder(it) }
            val albumArtistNow = current.albumArtist?.takeUnless(MusicNames::missing)
            fun differs(now: String?, to: String?): Boolean = !to.isNullOrBlank() && to != now
            fun respelt(now: String?, to: String?): Boolean =
                now != null && differs(now, to) && MusicNames.key(now) == MusicNames.key(to!!)
            // The credit's lead act ("Chase Atlantic" of "Chase Atlantic feat. Goon des Garcons"):
            // what an artist that is not the act becomes, the way title repair writes an artist.
            val credit = match.artist?.takeIf { it.isNotBlank() }
            val lead = credit?.let { ArtistSplit.lead(it).ifBlank { it } }
            fun isAct(now: String?): Boolean =
                now != null && (MusicNames.key(now) == MusicNames.key(credit.orEmpty()) || MusicNames.key(now) == MusicNames.key(lead.orEmpty()))
            /** [now] in the source's spelling of the same name: the whole credit's, or its lead's. */
            fun spelling(now: String?): String? = credit.takeIf { respelt(now, it) } ?: lead.takeIf { respelt(now, it) }
            /** The act for an artist read out of the title, or kept for a version: the lead, unless [now] already is the act. */
            fun act(now: String?): String? = if (isAct(now)) spelling(now) else lead
            val genre = match.genre?.takeIf { it.isNotBlank() && current.genre.isNullOrBlank() && (sameAlbum || mode == Mode.OVERWRITE) }
            val newIds = match.ids.takeIf { it.isNotEmpty() && !version && current.ids[dev.niccc2007.filet.metadata.BrainzIds.TRACK] != match.recordingId }.orEmpty()

            if (version) {
                return FillPlan(
                    artist = act(artistNow),
                    album = match.album.takeIf { differs(have, it) },
                    albumArtist = (match.albumArtist ?: match.artist).takeIf { differs(albumArtistNow, it) },
                    coverUrl = cover,
                    coverReplaces = replaces,
                )
            }
            if (mode == Mode.OVERWRITE) {
                return FillPlan(
                    title = match.title.takeIf { differs(current.title, it) },
                    artist = match.artist.takeIf { differs(artistNow, it) },
                    album = match.album.takeIf { differs(have, it) },
                    year = match.year?.takeIf { it > 0 && it != current.year },
                    track = match.track?.takeIf { it > 0 && it != current.track },
                    disc = match.disc?.takeIf { it > 0 && it != current.disc },
                    albumArtist = match.albumArtist.takeIf { differs(albumArtistNow, it) },
                    genre = genre,
                    coverUrl = cover,
                    coverReplaces = replaces,
                    ids = newIds,
                )
            }
            val respell = mode == Mode.RESPELL
            // An artist read out of the title also takes the title's own song: "Chase Atlantic -
            // Consume" asked as Consume by Chase Atlantic becomes Consume.
            val song = current.title?.takeIf { fromTitle }?.let { t -> Relabel.titleSplit(TitleRepair.clean(t).text.ifBlank { t }, null)?.second }
            val title = match.title.takeIf {
                respell && (respelt(current.title, it) || (song != null && differs(current.title, it) && bareKey(song) == bareKey(it)))
            }
            val artist = if (!respell) null else if (fromTitle) act(artistNow) else spelling(artistNow)
            if (!sameAlbum) {
                if (!respell) return FillPlan()
                return FillPlan(title = title, artist = artist, ids = newIds.takeIf { title != null || artist != null }.orEmpty())
            }
            return FillPlan(
                album = match.album.takeIf { have == null || (respell && respelt(have, it)) },
                year = match.year?.takeIf { current.year <= 0 && it > 0 },
                track = match.track?.takeIf { current.track <= 0 && it > 0 },
                disc = match.disc?.takeIf { current.disc <= 0 && it > 0 },
                albumArtist = match.albumArtist?.takeIf {
                    it.isNotBlank() && (albumArtistNow == null || (respell && respelt(albumArtistNow, it)))
                },
                coverUrl = cover,
                title = title,
                artist = artist,
                genre = genre.takeIf { respell },
                coverReplaces = replaces,
                ids = newIds,
            )
        }
    }
}
