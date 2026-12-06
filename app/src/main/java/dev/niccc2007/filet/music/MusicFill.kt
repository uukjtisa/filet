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
        val releaseId: String,
        val confidence: Confidence,
    )

    /**
     * What to ask for [song]: its title and artist after [TitleRepair], and the title without a
     * "(feat. X)", which a database lists under the lead act alone. Null when there is no title or
     * no artist to ask with. Names only, never a path or file name.
     */
    fun lookupFor(song: Song, known: (String) -> Boolean): Lookup? {
        val r = TitleRepair.repaired(song, known) ?: return null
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
    fun pick(json: String, title: String, artist: String): Match? {
        val recordings = JSONObject(json).optJSONArray("recordings") ?: return null
        val titleKey = MusicNames.key(title)
        val wanted = artistKeys(artist)
        if (titleKey.isEmpty() || wanted.isEmpty()) return null
        var best: Pair<Rank, Match>? = null
        for (rec in objects(recordings)) {
            if (rec.optInt("score", 0) < MIN_SCORE) continue
            if (MusicNames.key(rec.optString("title")) != titleKey) continue
            if (credited(rec.optJSONArray("artist-credit")).none { it in wanted }) continue
            for ((index, release) in objects(rec.optJSONArray("releases")).withIndex()) {
                val (rank, match) = candidate(release, index) ?: continue
                if (best == null || rank < best.first) best = rank to match
            }
        }
        return best?.second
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
        val number = medium?.optJSONArray("track")?.optJSONObject(0)?.optString("number").orEmpty()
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

    /** The picture type of [bytes] by its own first bytes, or null when it is neither JPEG nor PNG. */
    fun mimeOf(bytes: ByteArray): String? = when {
        bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> "image/png"
        else -> null
    }

    // ── Clean up's Missing details ───────────────────────────────────────────────────────────

    /** What a lookup found for one file: the match, and whether the file already has a cover. */
    data class Found(val match: Match, val hasCover: Boolean)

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
     * [plan] with Missing details in it: a line for every file in [found] whose [FillPlan] is not
     * empty (as though every line were on, so the list does not move as lines are switched), and,
     * for the lines not in [off], the fields merged into the file's one edit and the cover listed.
     *
     * Decision: a field the clean-up already changes keeps the clean-up's value. Its own fixes come
     * from the file's words; a lookup is a guess about them, and one file is written once.
     */
    fun into(plan: CleanUp.Plan, songs: List<Song>, found: Map<VPath, Found>, off: Set<String>): CleanUp.Plan {
        if (found.isEmpty()) return plan
        val byPath = songs.associateBy { it.path }
        val lines = ArrayList<CleanUp.Item>()
        val edits = LinkedHashMap<VPath, CleanUp.Edit>()
        for (e in plan.edits) edits[e.path] = e
        val covers = LinkedHashMap(plan.covers)
        for ((path, f) in found) {
            val song = byPath[path] ?: continue
            val fill = FillPlan.of(FillTags.of(song, f.hasCover), f.match)
            if (fill.isEmpty) continue
            val id = fillId(path)
            val strong = f.match.confidence == Confidence.STRONG
            lines += CleanUp.Item(
                id, CleanUp.Kind.MISSING_DETAILS, listOf(song.title ?: path.name), describe(fill), 1,
                why = if (strong) "from MusicBrainz" else "from MusicBrainz, a near match: a single, an EP or not an official album",
                strong = strong,
            )
            if (id in off) continue
            fill.toEdit(path)?.let { add ->
                val have = edits[path]
                edits[path] = if (have == null) {
                    add
                } else {
                    have.copy(fields = LinkedHashMap(have.fields).apply { for ((k, v) in add.fields) putIfAbsent(k, v) })
                }
            }
            if (fill.coverUrl != null) covers[path] = f.match.releaseId
        }
        return plan.copy(
            items = plan.items + lines.sortedBy { MusicNames.sortKey(it.from.first()) },
            edits = edits.values.toList(),
            covers = covers,
        )
    }

    /** A Missing details line's words: "Hollywood's Bleeding · 2019 · track 5 · album artist Post Malone · cover". */
    fun describe(fill: FillPlan): String = listOfNotNull(
        fill.album,
        fill.year?.toString(),
        when {
            fill.track != null && fill.disc != null -> "track ${fill.track} of disc ${fill.disc}"
            fill.track != null -> "track ${fill.track}"
            fill.disc != null -> "disc ${fill.disc}"
            else -> null
        },
        fill.albumArtist?.let { "album artist $it" },
        fill.coverUrl?.let { "cover" },
    ).joinToString(" · ")

    private const val MIN_SCORE = 90
}

/**
 * The tags a file has now, for [FillPlan.of]. [year], [track] and [disc] are 0 where untagged.
 */
data class FillTags(
    val album: String?,
    val year: Int,
    val track: Int,
    val disc: Int,
    val albumArtist: String?,
    val hasCover: Boolean,
) {
    companion object {
        /** [song] as the index reads it; [hasCover] from the file, which the index does not hold. */
        fun of(song: Song, hasCover: Boolean) = FillTags(
            album = song.album, year = song.year, track = song.number, disc = song.track / 1000,
            albumArtist = song.albumArtist, hasCover = hasCover,
        )
    }
}

/**
 * Only the fields of a [MusicFill.Match] that the file has no value for. A value that is set is
 * never in a plan: a blank text, a year, track or disc of 0, "<unknown>" and no cover are empty.
 *
 * Decision: when the file's album is set and is not the matched album by [MusicNames.key], the plan
 * is empty. A year, track number and cover belong to one release, so taking them from another
 * release than the one the file says it is on would fill a file with a mixture.
 */
data class FillPlan(
    val album: String? = null,
    val year: Int? = null,
    val track: Int? = null,
    val disc: Int? = null,
    val albumArtist: String? = null,
    /** Where the cover is fetched from; null when the file has one or the release has none to ask for. */
    val coverUrl: String? = null,
) {
    val isEmpty: Boolean
        get() = album == null && year == null && track == null && disc == null && albumArtist == null && coverUrl == null

    /** The tag changes as [CleanUp.Edit] states them. The cover is written separately. */
    fun toEdit(path: VPath): CleanUp.Edit? {
        val fields = LinkedHashMap<TagField, CleanUp.Change>()
        album?.let { fields[TagField.ALBUM] = CleanUp.Change(null, it) }
        albumArtist?.let { fields[TagField.ALBUM_ARTIST] = CleanUp.Change(null, it) }
        year?.let { fields[TagField.YEAR] = CleanUp.Change(null, it.toString()) }
        track?.let { fields[TagField.TRACK] = CleanUp.Change(null, it.toString()) }
        disc?.let { fields[TagField.DISC] = CleanUp.Change(null, it.toString()) }
        return if (fields.isEmpty()) null else CleanUp.Edit(path, fields)
    }

    companion object {
        fun of(current: FillTags, match: MusicFill.Match): FillPlan {
            val have = current.album?.takeUnless(MusicNames::missing)
            if (have != null && MusicNames.key(have) != MusicNames.key(match.album)) return FillPlan()
            val artist = current.albumArtist?.takeUnless(MusicNames::missing)
            return FillPlan(
                album = match.album.takeIf { have == null },
                year = match.year?.takeIf { current.year <= 0 && it > 0 },
                track = match.track?.takeIf { current.track <= 0 && it > 0 },
                disc = match.disc?.takeIf { current.disc <= 0 && it > 0 },
                albumArtist = match.albumArtist?.takeIf { artist == null && it.isNotBlank() },
                coverUrl = MusicBrainz.coverUrl(match.releaseId).takeUnless { current.hasCover },
            )
        }
    }
}
