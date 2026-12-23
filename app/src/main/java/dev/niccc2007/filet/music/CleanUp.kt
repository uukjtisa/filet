package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath

/** A tag Clean up music library changes, by the label every audio tag format here gives it. */
enum class TagField(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    ALBUM_ARTIST("Album artist"),
    TRACK("Track"),

    /** Written under "Year" where a format has that slot and "Date" elsewhere; see [MusicFill]. */
    YEAR("Year"),

    /** The disc number: ID3 TPOS, MP4 disk, Vorbis DISCNUMBER; filled only by [MusicFill]. */
    DISC("Disc"),

    /** ID3 TCON, MP4 ©gen, Vorbis GENRE; filled only by Relabel ([MusicFill]). */
    GENRE("Genre"),
}

/**
 * What Clean up music library would change, worked out from the songs' tags as the media index
 * reads them, before anything is written.
 *
 * Four kinds of fix, each listed on the page under its own heading and each one switchable:
 *
 *  - **Artists spelled more than one way.** Names that are one by [MusicNames.key] take the
 *    spelling most files use. Where two spellings lead with the same count the choice is the
 *    person's ([Item.needsPick]); until it is made, those files are left alone.
 *  - **Albums spelled more than one way.** The same, within one album as Music groups it.
 *  - **Junk in titles.** "(Official Video)", "[HD]", "(Lyrics)" and the like; a leading track
 *    number, moved to the track tag when that is empty; underscores for spaces.
 *  - **Artist only in the title.** "Arctic Monkeys - R U Mine?" with no artist tag, when the part
 *    before " - " is an act that has songs of its own here: it becomes the artist, the rest the
 *    title. An unknown name before the dash is left, since half of all titles have a dash in them.
 *
 * Decision: a name every file already spells the same way is never touched, even where it looks
 * wrong ("ARCTIC MONKEYS" on every file). The tool settles disagreements between files; deciding
 * that a consistent spelling is wrong would be a guess, and a guess here rewrites files.
 *
 * Pure: songs and choices in, a [Plan] out. The page computes it again on every switch.
 */
object CleanUp {

    enum class Kind {
        ARTIST_SPELLING,
        ALBUM_SPELLING,
        TITLE_JUNK,
        ARTIST_IN_TITLE,

        /** A download stamp, junk brackets or a credit in the wrong place, taken out by [TitleRepair]. */
        TITLE_REPAIR,

        /** An artist tag that is a placeholder, read out of "Artist - Title" by [TitleRepair]. */
        ARTIST_FROM_TITLE,

        /** A song with no album, its album, year, numbers and cover found on MusicBrainz ([MusicFill]). */
        MISSING_DETAILS,

        /** Tags in styled Unicode letters, written as the plain letters they stand for ([Relabel.plain]). */
        FANCY_LETTERS,
    }

    /**
     * One line on the page.
     *
     * For a spelling, [from] holds the spellings that change and [to] the one kept: null for an
     * even split nobody has picked yet, whose leaders are [tie]. [all] is every spelling with its
     * count. [by] is an album's artist. For a title, [from] is the title as it is and [to] the title
     * it becomes; [artist] is the artist it gains and [track] the number moved to the track tag.
     * [files] is how many files it changes.
     */
    data class Item(
        val id: String,
        val kind: Kind,
        val from: List<String>,
        val to: String?,
        val files: Int,
        val tie: List<String> = emptyList(),
        val all: List<MusicNames.Spelling> = emptyList(),
        val by: String? = null,
        val artist: String? = null,
        val track: Int = 0,
        /** For a title: what changes in it, as the page says it. */
        val why: String = "",
        /** False for a line the page should leave unticked: a guess rather than a certainty. */
        val strong: Boolean = true,
        /** A lookup line's keys, each with the file's value before and the value it gets ([MusicFill.shown]). */
        val changes: List<Shown> = emptyList(),
    ) {
        /** An even split with no pick yet: nothing is written for it. */
        val needsPick: Boolean get() = tie.isNotEmpty() && to == null
    }

    /** One key a line writes, as the metadata writer names it: the file's value before ([old], null for none) and after. */
    data class Shown(val key: String, val old: String?, val new: String)

    /** What the person changed on the page: lines switched off, and picks for even splits. */
    data class Choices(val off: Set<String> = emptySet(), val picks: Map<String, String> = emptyMap())

    /** One field of one file: what it says now and what it will say. */
    data class Change(val old: String?, val new: String)

    /** One file's changes, and the MusicBrainz ids written with them ([dev.niccc2007.filet.metadata.BrainzIds]). */
    data class Edit(val path: VPath, val fields: Map<TagField, Change>, val ids: Map<String, String> = emptyMap())

    /**
     * [read] songs looked at, every line the page lists (as though every line were on, so the list
     * does not jump as lines are switched), and the files that change under the [Choices] given.
     */
    data class Plan(
        val read: Int,
        val items: List<Item>,
        val edits: List<Edit>,
        /** Covers to fetch and write, by file: the MusicBrainz release each comes from ([MusicFill]). */
        val covers: Map<VPath, String> = emptyMap(),
    ) {
        val toPick: Int get() = items.count { it.needsPick }
    }

    fun plan(songs: List<Song>, choices: Choices = Choices()): Plan = Plan(
        read = songs.size,
        items = work(songs, Choices(picks = choices.picks)).first,
        edits = work(songs, choices).second,
    )

    // ── titles ───────────────────────────────────────────────────────────────────────────────

    /**
     * A title cleaned, the track number taken off its front (0 when none was), and [why]: what was
     * taken out, as the page says it.
     */
    data class Title(val text: String, val track: Int, val why: String = "")

    /**
     * [title] without its junk, or null when there is none. [track] is the file's track tag (the
     * index's disc-times-1000 form): a leading number moves to it only when it is empty, and is only
     * taken off when it is empty or says the same number, since "7 - Rings" on track 3 is not
     * clearly a track number. [artist] is the file's own artist: a title that starts with it and a
     * dash says it twice, and loses it.
     */
    fun cleanTitle(title: String, track: Int, artist: String? = null): Title? {
        var t = title
        val removed = ArrayList<String>()
        val words = ArrayList<String>()
        var number: String? = null
        var moved = 0
        // "Arctic_Monkeys_-_R_U_Mine", "chase_atlantic-swim": underscores standing for spaces, in a
        // title with no spaces, where a bare dash between words was the dash between two parts.
        if ('_' in t && ' ' !in t.trim()) {
            t = t.replace('_', ' ').replace(BARE_DASH, " - ")
            words += "underscores"
        }
        t = JUNK_BRACKET.replace(t) { m ->
            if (normal(m.groupValues[1]) in JUNK) {
                removed += m.value.trim()
                " "
            } else {
                m.value
            }
        }
        t = tidy(t)
        LEADING_NUMBER.matchEntire(t)?.let { m ->
            val n = m.groupValues[1].toInt()
            val rest = m.groupValues[2].trim()
            val tagged = track % 1000
            if (n >= 1 && rest.isNotEmpty() && !rest.all { it.isDigit() } && (tagged == 0 || tagged == n)) {
                t = rest
                if (tagged == 0) moved = n
                number = if (tagged == 0) "the number moves to the track tag" else "the track number removed"
            }
        }
        if (artist != null && !MusicNames.missing(artist)) {
            val own = setOf(MusicNames.key(artist), MusicNames.key(ArtistSplit.lead(artist)))
            DASH.find(t)?.let { m ->
                val left = t.substring(0, m.range.first).trim()
                val right = t.substring(m.range.last + 1).trim()
                if (right.isNotEmpty() && MusicNames.key(left) in own) {
                    t = right
                    words.add(0, "artist")
                }
            }
        }
        if (t == title || t.isBlank()) return null
        val gone = removed.map { "“$it”" } + words
        val why = listOfNotNull(gone.takeIf { it.isNotEmpty() }?.let { and(it) + " removed" }, number).joinToString("; ")
        return Title(t, moved, why)
    }

    /**
     * The artist and title of "Artist - Title" when the artist is a [known] act, else null. The
     * first " - " is the cut: "Arctic Monkeys - Do I Wanna Know? - Live" keeps its second dash.
     */
    fun artistInTitle(title: String, known: (String) -> Boolean): Pair<String, String>? {
        val m = DASH.find(title) ?: return null
        val left = title.substring(0, m.range.first).trim()
        val right = title.substring(m.range.last + 1).trim()
        if (left.isEmpty() || right.isEmpty()) return null
        if (!known(ArtistSplit.lead(left))) return null
        return left to right
    }

    /** Whether the two older title kinds (junk in titles, artist only in the title) have a line for [song]. */
    internal fun olderTitleLine(song: Song, known: (String) -> Boolean): Boolean {
        val title = song.title ?: return false
        val artist = song.artist?.takeUnless(MusicNames::missing)
        if (cleanTitle(title, song.track, artist) != null) return true
        return artist == null && artistInTitle(title, known) != null
    }

    // ── the work ─────────────────────────────────────────────────────────────────────────────

    /** One file as it will be: starts as the index reads it. */
    private class Work(val song: Song) {
        var title: String? = song.title
        var artist: String? = song.artist?.takeUnless(MusicNames::missing)
        var albumArtist: String? = song.albumArtist?.takeUnless(MusicNames::missing)
        var album: String? = song.album?.takeUnless(MusicNames::missing)
        var track = 0

        /** The artist came out of the title: respelled as the library spells it, never counted. */
        var artistFromTitle = false
    }

    private fun work(songs: List<Song>, choices: Choices): Pair<List<Item>, List<Edit>> {
        val items = ArrayList<Item>()
        val files = songs.distinctBy { it.path }.map(::Work)
        val knownKeys = ArtistSplit.knownKeys(songs.flatMap { listOf(it.artist, it.albumArtist) })
        val isKnown = { name: String -> MusicNames.key(name) in knownKeys }
        fun on(id: String) = id !in choices.off

        // Title repair first: a download stamp, junk brackets, a credit out of place, and an artist
        // read out of "Artist - Title" when the artist tag is a placeholder ([TitleRepair]). A file
        // it has a line for is left out of the two older title kinds below, which would otherwise
        // offer a second line for the same words, and a hidden one when its own line is off.
        //
        // It takes a file only when the file holds what only it reads (TitleRepair.needs) or when
        // the older kinds have nothing for it. Bug identified here: handing it every file lost
        // what the older kinds do and it does not, a leading track number moved to the track tag
        // ("05 - Arctic Monkeys - R U Mine?" came out with the number still in the title and no
        // artist), so a file the older kinds read whole stays theirs.
        val repair = TitleRepair.plan(songs, choices.off, take = { TitleRepair.needs(it) || !olderTitleLine(it, isKnown) })
        items += repair.items
        val repairs = repair.edits.associateBy { it.path }
        for (w in files) {
            val e = repairs[w.song.path] ?: continue
            e.fields[TagField.TITLE]?.let { w.title = it.new }
            e.fields[TagField.ARTIST]?.let {
                w.artist = it.new
                w.artistFromTitle = true
            }
        }

        // Junk in titles.
        for (w in files) {
            if (w.song.path in repair.paths) continue
            val title = w.song.title ?: continue
            val clean = cleanTitle(title, w.song.track, w.artist) ?: continue
            val id = "title:" + w.song.path
            items += Item(id, Kind.TITLE_JUNK, listOf(title), clean.text, 1, track = clean.track, why = clean.why)
            if (on(id)) {
                w.title = clean.text
                w.track = clean.track
            }
        }

        // Artist only in the title: on the title as it now stands.
        for (w in files) {
            if (w.artist != null || w.song.path in repair.paths) continue
            val title = w.title ?: continue
            val (artist, rest) = artistInTitle(title, isKnown) ?: continue
            val id = "split:" + w.song.path
            items += Item(id, Kind.ARTIST_IN_TITLE, listOf(title), rest, 1, artist = artist, why = SPLIT_WHY)
            if (on(id)) {
                w.artist = artist
                w.title = rest
                w.artistFromTitle = true
            }
        }

        // Artists: the spellings each name has, by the files that use them, from the tags as they
        // are. An artist taken from a title is not a vote.
        val votes = LinkedHashMap<String, LinkedHashMap<String, MutableSet<VPath>>>()
        for (w in files) {
            for (credit in listOfNotNull(w.song.artist, w.song.albumArtist)) {
                if (MusicNames.missing(credit)) continue
                for (part in ArtistSplit.parts(credit, isKnown)) {
                    val key = MusicNames.key(part.text)
                    if (key.isEmpty() || key in MusicLibrary.VARIOUS_KEYS) continue
                    // Spelled in plain letters: a styled spelling is the same spelling drawn another
                    // way, and the one kept must be one the page can show and a search can find.
                    votes.getOrPut(key) { LinkedHashMap() }.getOrPut(Relabel.plain(part.text)) { HashSet() } += w.song.path
                }
            }
        }
        // What each name is respelled to, where it is respelled; and how the library spells each
        // name, for artists out of titles.
        val respell = HashMap<String, String>()
        val spelled = HashMap<String, String>()
        for ((key, spellings) in votes) {
            val counts = spellings.mapValues { it.value.size }
            spelled[key] = MusicNames.shown(counts.flatMap { (text, n) -> List(n) { text } })
            if (spellings.size < 2) continue
            val id = "artist:$key"
            val pick = MusicNames.pick(counts)
            val target = target(id, pick, choices)
            if (target == null) {
                items += tieItem(id, Kind.ARTIST_SPELLING, pick, null)
                continue
            }
            spelled[key] = target
            val changing = spellings.filterKeys { it != target }
            items += Item(
                id, Kind.ARTIST_SPELLING, changing.keys.toList(), target,
                files = changing.values.flatten().toSet().size,
                tie = (pick as? MusicNames.Pick.Tie)?.leaders.orEmpty(),
                all = allOf(pick),
            )
            if (on(id)) respell[key] = target
        }
        for (w in files) {
            w.artist = w.artist?.let { respelled(it, if (w.artistFromTitle) spelled else respell, isKnown) }
            w.albumArtist = w.albumArtist?.let { respelled(it, respell, isKnown) }
        }

        // Albums: within one album as Music groups it.
        val byPath = files.associateBy { it.song.path }
        for (album in MusicLibrary.albums(songs)) {
            val spellings = LinkedHashMap<String, MutableSet<VPath>>()
            for (s in album.songs) spellings.getOrPut(Relabel.plain(s.album!!.trim())) { HashSet() } += s.path
            if (spellings.size < 2) continue
            val id = "album:" + album.key
            val counts = spellings.mapValues { it.value.size }
            val pick = MusicNames.pick(counts)
            val target = target(id, pick, choices)
            if (target == null) {
                items += tieItem(id, Kind.ALBUM_SPELLING, pick, album.artist)
                continue
            }
            val changing = spellings.filterKeys { it != target }
            items += Item(
                id, Kind.ALBUM_SPELLING, changing.keys.toList(), target,
                files = changing.values.flatten().toSet().size,
                tie = (pick as? MusicNames.Pick.Tie)?.leaders.orEmpty(),
                all = allOf(pick),
                by = album.artist,
            )
            if (on(id)) for (s in album.songs) byPath[s.path]?.album = target
        }

        // Styled letters, last, on each field as it now stands: whatever the lines above leave in a
        // styled spelling is written in the plain letters it stands for. Needs no lookup.
        for (w in files) {
            val fancy = listOfNotNull(w.title, w.artist, w.album, w.albumArtist).filter(Relabel::fancy)
            if (fancy.isEmpty()) continue
            val id = plainId(w.song.path)
            items += Item(id, Kind.FANCY_LETTERS, listOf(w.title ?: fancy.first()), Relabel.plain(w.title ?: fancy.first()), 1, why = PLAIN_WHY)
            if (on(id)) {
                w.title = w.title?.let(Relabel::plain)
                w.artist = w.artist?.let(Relabel::plain)
                w.album = w.album?.let(Relabel::plain)
                w.albumArtist = w.albumArtist?.let(Relabel::plain)
            }
        }

        val edits = files.mapNotNull { w ->
            val s = w.song
            val fields = LinkedHashMap<TagField, Change>()
            fun note(field: TagField, old: String?, new: String?) {
                if (new != null && new != old) fields[field] = Change(old, new)
            }
            note(TagField.TITLE, s.title, w.title)
            note(TagField.ARTIST, s.artist?.takeUnless(MusicNames::missing), w.artist)
            note(TagField.ALBUM_ARTIST, s.albumArtist?.takeUnless(MusicNames::missing), w.albumArtist)
            note(TagField.ALBUM, s.album?.takeUnless(MusicNames::missing), w.album)
            if (w.track > 0) fields[TagField.TRACK] = Change(null, w.track.toString())
            if (fields.isEmpty()) null else Edit(s.path, fields)
        }
        return items.sortedWith(compareBy<Item> { it.kind.ordinal }.thenBy { MusicNames.sortKey(it.to ?: it.tie.firstOrNull() ?: it.from.first()) }) to edits
    }

    /**
     * The spelling kept for [id]: the person's, where they picked one (an even split, or Change on
     * any line), else the majority's. An even split nobody picked has none.
     */
    private fun target(id: String, pick: MusicNames.Pick, choices: Choices): String? =
        choices.picks[id]?.trim()?.takeIf { it.isNotEmpty() } ?: (pick as? MusicNames.Pick.Kept)?.text

    private fun tieItem(id: String, kind: Kind, pick: MusicNames.Pick, by: String?): Item {
        val all = allOf(pick)
        return Item(
            id, kind, all.map { it.text }, null,
            files = all.sumOf { it.files },
            tie = (pick as? MusicNames.Pick.Tie)?.leaders.orEmpty(),
            all = all,
            by = by,
        )
    }

    private fun allOf(pick: MusicNames.Pick): List<MusicNames.Spelling> = when (pick) {
        is MusicNames.Pick.Kept -> pick.all
        is MusicNames.Pick.Tie -> pick.all
        MusicNames.Pick.None -> emptyList()
    }

    /** [credit] with each act in [to] respelled in place; the joins and the rest left as written. */
    internal fun respelled(credit: String, to: Map<String, String>, known: (String) -> Boolean): String {
        if (to.isEmpty()) return credit
        val out = StringBuilder(credit)
        // split the artists without splitting ac/dc
        for (part in ArtistSplit.parts(credit, known).sortedByDescending { it.start }) {
            val target = to[MusicNames.key(part.text)] ?: continue
            if (target != part.text) out.replace(part.start, part.end, target)
        }
        return out.toString()
    }

    private const val SPLIT_WHY = "split at “ - ”; a known artist here"

    private const val PLAIN_WHY = "styled letters written plain"

    /** A Fancy letters line's id. */
    fun plainId(path: VPath) = "plain:$path"

    /** "a", "a and b", "a, b and c". */
    private fun and(parts: List<String>): String =
        if (parts.size <= 1) parts.joinToString("") else parts.dropLast(1).joinToString(", ") + " and " + parts.last()

    private fun normal(s: String) = s.trim().lowercase().replace(SPACES, " ")

    private fun tidy(s: String) = s.replace(SPACES, " ").trim().replace(TRAILING_DASH, "").trim()

    /** A bracketed part of a title: "(Official Video)", "[HD]". */
    private val JUNK_BRACKET = Regex("""\s*[(\[]([^()\[\]]*)[)\]]""")

    /** What a bracket in a title holds when it says nothing about the song. "(Live)" and "(Remastered)" do. */
    private val JUNK = setOf(
        "official video", "official music video", "official audio", "official lyric video",
        "official lyrics video", "official visualizer", "official visualiser", "official hd video",
        "official video hd", "official", "music video", "lyric video", "lyrics video", "lyrics",
        "lyric", "with lyrics", "audio", "hd", "hq", "4k", "visualizer", "visualiser",
        "video oficial", "videoclip", "video clip", "official videoclip",
    )

    /**
     * A number at the front, then "." or ")" and a space, or a dash with a space on one side:
     * "01. Intro", "3) Song", "07 - Song". Never "2-Step", "7 Rings", "1.5 Degrees" or "1979".
     */
    private val LEADING_NUMBER = Regex("""^(\d{1,3})(?:\s*[.)]\s+|\s*-\s+|\s+-\s*)(.+)$""")

    /** " - " (or with an en dash) between an artist and a title. */
    private val DASH = Regex("""\s[-–]\s""")

    /** A dash between two words with no space either side: "atlantic-swim" once underscores are spaces. */
    private val BARE_DASH = Regex("""(?<=\S)-(?=\S)""")

    // double spaces, my enemy
    private val SPACES = Regex("""\s+""")
    private val TRAILING_DASH = Regex("""\s*[-–|]+$""")
}
