package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath

/**
 * Repairs for titles and artists that a downloader wrote, worked out from the tags alone.
 *
 * Songs saved by a downloader arrive as "Circles _054104" with the artist "Music" (the folder's
 * name), or "DJ Snake ft. Justin Bieber - Let Me Love You _014649". Another names its files
 * "<video title>-<uploader>-<32 hex digits>" and writes no tags, so the title is that whole name;
 * it also takes the dashes out of both parts, leaving "Luther Vandross   Dance With My Father"
 * where the video said "Luther Vandross - Dance With My Father". Four repairs, in this order:
 *
 *  1. The stamp at the very end ("_054646", with or without a space before it) goes, and so do
 *     the uploader and the code after the title ([DOWNLOAD_CODE]). There a run of three or more
 *     spaces is the dash that was taken out. The uploader is the artist when there is none and
 *     the title names none: certain for YouTube's "<act> - Topic" channels and for an act the
 *     library knows, a guess otherwise.
 *  2. Junk brackets go: "(Official Video)", "[HD]", "(Lyrics)". A bracket that says something about
 *     the version stays (Slowed, Reverb, Remix, Live, Remastered, feat.), and so does every bracket
 *     not on the junk list, "(Rated R)" and "(PURPOSE - The Movement)" among them.
 *  3. A placeholder artist ([placeholder]) is replaced by the part of the title before the first
 *     dash: "A - T" becomes artist A and title T. A dash with no spaces ("D4vd-Celeste") is read
 *     the same way, and is certain only where A is an act with songs of its own in the library.
 *  4. A credit ("ft.", "feat.", "featuring", in or out of a bracket) is written " (feat. X)" at the
 *     end of the title. One in the artist part of "A ft. B - T" moves to the title too.
 *
 * Decision: removing too little is cheaper than removing too much, so the junk list is closed and
 * everything else is kept. A wrong guess here rewrites a file's tags.
 *
 * Each change carries a confidence ([CleanUp.Item.strong]). Stamps, junk, credits and a spaced
 * dash under a placeholder artist are certain. A dash with no spaces under an act the library does
 * not know is a guess, offered unticked: "Spider-Man" would otherwise become an artist "Spider".
 *
 * [CleanUp.plan] runs [plan] first and hands it a file only when the file needs it ([needs]) or
 * the older title kinds have nothing for it; a file it takes is left out of those kinds, since
 * running both on one file would offer two edits of one title.
 *
 * Pure: songs in, items and edits out.
 */
object TitleRepair {

    /** The lines the page lists, and the edits the lines that are on make. */
    /** [paths]: every file with a line, on or off. */
    data class Result(val items: List<CleanUp.Item>, val edits: List<CleanUp.Edit>, val paths: Set<VPath> = emptySet())

    /** A song's title and artist once every repair has been made (a guess included). */
    data class Repaired(val title: String, val artist: String?)

    /**
     * Artist and title read out of a title. [artist] has no credit in it, [credit] is the featured
     * act that was in it, [rest] is the title as it stands after the dash.
     */
    data class Split(val artist: String, val credit: String?, val rest: String, val strong: Boolean)

    /**
     * A title with its stamp and junk brackets taken off, and what was taken, as the page says it.
     * [uploader] is the act a downloader's file name ends with ([DOWNLOAD_CODE]), [topic] when it
     * was YouTube's channel for that act.
     */
    data class Cleaned(val text: String, val removed: List<String>, val uploader: String? = null, val topic: Boolean = false)

    /** The ids of the lines of one file. */
    fun repairId(path: VPath) = "repair:$path"

    fun artistId(path: VPath) = "artist-title:$path"

    /** The lines to leave unticked to begin with. */
    fun defaultOff(items: List<CleanUp.Item>): Set<String> = items.filterNot { it.strong }.map { it.id }.toSet()

    /**
     * Whether [artist] is no artist: blank, "<unknown>", "Unknown", "Unknown artist", or "Music",
     * the name of the folder a downloader files its songs in.
     */
    fun placeholder(artist: String?): Boolean {
        if (artist.isNullOrBlank()) return true
        return artist.trim().lowercase() in PLACEHOLDERS
    }

    /** [title] without a download stamp at its very end; blank if the stamp was all there was. */
    fun stripStamp(title: String): String = STAMP.replace(title.trimEnd(), "")

    /** [title] without the junk brackets on the closed list. */
    fun stripJunk(title: String): Cleaned {
        val removed = ArrayList<String>()
        val out = BRACKET.replace(title) { m ->
            if (normal(m.groupValues[1]) in JUNK) {
                removed += m.value.trim()
                " "
            } else {
                m.value
            }
        }
        return Cleaned(tidy(out), removed)
    }

    /** The downloader's ending, then the stamp, then the junk, off [title]; what was taken is in [Cleaned.removed]. */
    fun clean(title: String): Cleaned {
        val tail = DOWNLOAD_CODE.find(title.trimEnd())
        val body = if (tail == null) title else title.trimEnd().substring(0, tail.range.first).replace(LOST_DASH, " - ")
        val channel = tail?.groupValues?.get(1)?.replace(SPACES, " ")?.trim().orEmpty()
        val topic = TOPIC.containsMatchIn(channel)
        val uploader = channel.replace(TOPIC, "").replace(CHANNEL_WORDS, "").trim().takeIf { u -> u.any { it.isLetter() } }
        val noStamp = stripStamp(body)
        val stamped = noStamp != body.trimEnd()
        val junk = stripJunk(noStamp)
        val removed = junk.removed.map { "“$it”" } +
            listOfNotNull("download number".takeIf { stamped }, "uploader and download code".takeIf { tail != null })
        return Cleaned(junk.text, removed, uploader, topic && uploader != null)
    }

    /**
     * The artist a downloader's file name gives ([Cleaned.uploader]) when [artist] is a
     * placeholder and the title names none, else null.
     */
    fun fromUploader(cleaned: Cleaned, artist: String?, known: (String) -> Boolean): Split? {
        val up = cleaned.uploader ?: return null
        // nothing to work with here
        if (!placeholder(artist) || cleaned.text.isBlank()) return null
        val credit = pullCredit(up)
        val act = (credit?.rest ?: up).trim().takeIf { it.isNotEmpty() } ?: return null
        return Split(act, credit?.credit, cleaned.text, strong = cleaned.topic || known(act))
    }

    /**
     * The artist and title [title] holds when [artist] is a placeholder, else null. [known] says
     * whether a name is an act with songs of its own in the library.
     */
    fun split(title: String, artist: String?, known: (String) -> Boolean): Split? {
        if (!placeholder(artist)) return sameAct(title, artist!!)
        SPACED_DASH.find(title)?.let { m ->
            val left = title.substring(0, m.range.first).trim()
            val right = title.substring(m.range.last + 1).trim()
            if (VERSION_ONLY.matches(right)) return null
            return build(left, right, strong = true)
        }
        BARE_DASH.matchEntire(title)?.let { m ->
            val left = m.groupValues[1]
            val right = m.groupValues[2].trim()
            if (known(left)) return build(left, right, strong = true)
            if (left.length >= 3 && right.length >= 3) return build(left, right, strong = false)
        }
        return null
    }

    /**
     * "A - T" under the artist A: the act's name taken off the front of the title, so the title is
     * T alone. Null for any other title.
     */
    private fun sameAct(title: String, artist: String): Split? {
        val m = SPACED_DASH.find(title) ?: return null
        val left = title.substring(0, m.range.first).trim()
        val right = title.substring(m.range.last + 1).trim()
        if (right.isEmpty() || VERSION_ONLY.matches(right)) return null
        if (MusicNames.key(left).isEmpty() || MusicNames.key(left) != MusicNames.key(artist)) return null
        return Split(artist.trim(), null, right, strong = true)
    }

    private fun build(left: String, right: String, strong: Boolean): Split? {
        if (left.none { it.isLetter() } || right.isEmpty()) return null
        val credit = pullCredit(left)
        val artist = (credit?.rest ?: left).trim()
        if (artist.isEmpty()) return null
        return Split(artist, credit?.credit, right, strong)
    }

    /** A credit found in a text: the text without it, and who it names. */
    data class Credit(val rest: String, val credit: String, val canonical: Boolean)

    /** The first "(feat. X)", "[ft. X]" or " ft. X" in [s], or null. */
    fun pullCredit(s: String): Credit? {
        BRACKETED_CREDIT.find(s)?.let { m ->
            val who = m.groupValues[1].trim()
            val rest = tidy(s.removeRange(m.range))
            return Credit(rest, who, canonical = m.value.trim() == "(feat. $who)")
        }
        BARE_CREDIT.find(s)?.let { m ->
            val who = m.groupValues[1].trim()
            if (who.isEmpty()) return null
            return Credit(tidy(s.removeRange(m.range)), who, canonical = false)
        }
        return null
    }

    /**
     * [title] with its credit written " (feat. X)" at the end; [extra] is a credit that came out of
     * the artist part and is joined to any the title has. A title whose only credit is already a
     * "(feat. X)" is left as it is, wherever the bracket stands.
     */
    fun moveCredit(title: String, extra: String? = null): String {
        val own = pullCredit(title)
        val who = listOfNotNull(extra, own?.credit).joinToString(", ")
        if (who.isEmpty()) return title
        if (own != null && own.canonical && extra == null) return title
        return tidy((own?.rest ?: title) + " (feat. $who)")
    }

    /** What [song] becomes with every repair made, or null when it has no title. */
    fun repaired(song: Song, known: (String) -> Boolean): Repaired? {
        val a = analyse(song, known) ?: return null
        val artist = a.split?.artist
        val title = when {
            a.split != null -> a.composed(a.split)
            else -> a.credited
        }
        return Repaired(title, artist ?: song.artist)
    }

    /**
     * Whether [song] holds what only title repair reads: a download stamp at the end of its title,
     * or a placeholder artist the media index does not already blank ("Music", "Unknown artist").
     * Junk brackets, a leading track number and an artist in the title under no artist at all are
     * the older title kinds' too ([CleanUp.olderTitleLine]).
     */
    fun needs(song: Song): Boolean {
        val title = song.title?.takeIf { it.isNotBlank() } ?: return false
        if (stripStamp(title) != title.trimEnd()) return true
        if (DOWNLOAD_CODE.containsMatchIn(title.trimEnd())) return true
        val artist = song.artist
        return !artist.isNullOrBlank() && placeholder(artist) && !MusicNames.missing(artist)
    }

    /** The test every artist name is held to: an act with songs of its own among [songs]. */
    fun knownBy(songs: List<Song>): (String) -> Boolean {
        val keys = ArtistSplit.knownKeys(
            songs.flatMap { listOf(it.artist, it.albumArtist) }.map { if (placeholder(it)) null else it },
        )
        return { name -> MusicNames.key(name) in keys }
    }

    /**
     * Every line for [songs], as though every line were on, and the edits the lines not in [off]
     * make. A line is [off] by its id ([repairId], [artistId]); [defaultOff] is the page's start.
     */
    fun plan(songs: List<Song>, off: Set<String> = emptySet(), take: (Song) -> Boolean = { true }): Result {
        val known = knownBy(songs)
        val items = ArrayList<CleanUp.Item>()
        val edits = ArrayList<CleanUp.Edit>()
        val paths = HashSet<VPath>()
        for (song in songs.distinctBy { it.path }) {
            if (!take(song)) continue
            val a = analyse(song, known) ?: continue
            val lines = a.items()
            if (lines.isEmpty()) continue
            items += lines
            paths += song.path
            a.edit(off)?.let { edits += it }
        }
        return Result(items.sortedBy { MusicNames.sortKey(it.to ?: it.from.first()) }.sortedBy { it.kind.ordinal }, edits, paths)
    }

    // ── one file ─────────────────────────────────────────────────────────────────────────────

    // who names a song "track01_final(2)"
    private fun analyse(song: Song, known: (String) -> Boolean): Analysis? {
        val raw = song.title?.takeIf { it.isNotBlank() } ?: return null
        val cleaned = clean(raw)
        val text = cleaned.text.ifBlank { raw }
        return Analysis(song, raw, if (cleaned.text.isBlank()) emptyList() else cleaned.removed, text, known, cleaned)
    }

    private class Analysis(
        val song: Song,
        val raw: String,
        val removed: List<String>,
        /** The title with stamp and junk gone. */
        val text: String,
        val known: (String) -> Boolean,
        val cleaned: Cleaned,
    ) {
        private val titleSplit: Split? = split(text, song.artist, known)
        val split: Split? = titleSplit ?: fromUploader(cleaned, song.artist, known)

        /** What the artist line says it did. */
        private val artistNote: String = when {
            split == null -> ""
            !placeholder(song.artist) -> "artist's name taken off the title"
            titleSplit == null -> "artist taken from the uploader"
            else -> "artist taken from the title"
        }

        /** [text] with its credit at the end: the title of a file with no artist to read. */
        val credited: String get() = moveCredit(text)

        fun composed(s: Split): String = moveCredit(s.rest, s.credit)

        private fun why(vararg extra: String): String {
            val gone = if (removed.isEmpty()) null else and(removed) + " removed"
            return listOfNotNull(gone, *extra.map { it.takeIf(String::isNotEmpty) }.toTypedArray()).joinToString("; ")
        }

        fun items(): List<CleanUp.Item> {
            val id = repairId(song.path)
            val aid = artistId(song.path)
            if (split == null) {
                val to = credited
                if (to == raw) return emptyList()
                return listOf(CleanUp.Item(id, CleanUp.Kind.TITLE_REPAIR, listOf(raw), to, 1, why = why(creditNote(text))))
            }
            val to = composed(split)
            if (split.strong) {
                val note = why(artistNote, creditNote(split.rest, split.credit))
                return listOf(CleanUp.Item(aid, CleanUp.Kind.ARTIST_FROM_TITLE, listOf(raw), to, 1, artist = split.artist, why = note))
            }
            val out = ArrayList<CleanUp.Item>()
            val from = if (text != raw) {
                out += CleanUp.Item(id, CleanUp.Kind.TITLE_REPAIR, listOf(raw), text, 1, why = why())
                text
            } else {
                raw
            }
            out += CleanUp.Item(
                aid, CleanUp.Kind.ARTIST_FROM_TITLE, listOf(from), to, 1, artist = split.artist,
                why = if (titleSplit == null) artistNote else "artist taken from the title, no spaces around the dash", strong = false,
            )
            return out
        }

        fun edit(off: Set<String>): CleanUp.Edit? {
            val id = repairId(song.path)
            val aid = artistId(song.path)
            var title = raw
            var artist: String? = null
            if (split == null) {
                if (id !in off) title = credited
            } else if (split.strong) {
                if (aid !in off) {
                    title = composed(split)
                    artist = split.artist
                }
            } else {
                if (text != raw && id !in off) title = text
                if (aid !in off) {
                    // On the title as it now stands: the stamp is still there when its line is off.
                    val again = split(title, song.artist, known)
                    if (again != null) {
                        title = composed(again)
                        artist = again.artist
                    } else {
                        // The uploader names the artist only; the title is the title line's to change.
                        fromUploader(cleaned, song.artist, known)?.let { artist = it.artist }
                    }
                }
            }
            val fields = LinkedHashMap<TagField, CleanUp.Change>()
            if (title != raw) fields[TagField.TITLE] = CleanUp.Change(song.title, title)
            artist?.let { if (it != song.artist) fields[TagField.ARTIST] = CleanUp.Change(song.artist, it) }
            return if (fields.isEmpty()) null else CleanUp.Edit(song.path, fields)
        }

        private fun creditNote(before: String, extra: String? = null): String =
            if (extra != null || moveCredit(before) != before) "credit moved to the end" else ""
    }

    /** "a", "a and b", "a, b and c". */
    private fun and(parts: List<String>): String =
        if (parts.size <= 1) parts.joinToString("") else parts.dropLast(1).joinToString(", ") + " and " + parts.last()

    private fun normal(s: String) = s.trim().lowercase().replace(SPACES, " ")

    private fun tidy(s: String) = s.replace(SPACES, " ").trim().replace(TRAILING_DASH, "").trim()

    private val PLACEHOLDERS = setOf("music", "<unknown>", "unknown", "unknown artist")

    /** "_054646", or " _014649": six digits after an underscore, at the very end. */
    private val STAMP = Regex("""\s*_\d{6}$""")

    // (official video) (lyrics) (hd) (real)
    private val BRACKET = Regex("""\s*[(\[]([^()\[\]]*)[)\]]""")

    /** What a bracket holds when it says nothing about the song. Closed: anything else stays. */
    private val JUNK = setOf(
        "official video", "official music video", "official audio", "official lyrics",
        "official lyric video", "lyrics", "lyric video", "lyricslyric video", "audio",
        "visualizer", "hd", "hq", "4k", "mv",
    )

    private val SPACED_DASH = Regex("""\s[-–—]\s""")

    /** One word, a dash with no space either side, and the title: "D4vd-Celeste (Slowed Reverb)". */
    private val BARE_DASH = Regex("""^([^\s\-–—]+)-(\S.*)$""")

    /** What follows a dash when the dash was not between an artist and a title: "Song - Live". */
    private val VERSION_ONLY = Regex(
        """(?:\d{4}\s+)?(?:remaster(?:ed)?(?:\s+\d{4})?|live|acoustic|remix|demo|mono|stereo|radio edit|single version|album version)""",
        RegexOption.IGNORE_CASE,
    )

    private val BRACKETED_CREDIT = Regex(
        """\s*[(\[]\s*(?:feat|ft|featuring)\b\.?\s+([^()\[\]]+?)\s*[)\]]""",
        RegexOption.IGNORE_CASE,
    )

    /** " ft. X", ending at a bracket, a spaced dash, or the end of the text. */
    private val BARE_CREDIT = Regex(
        """\s+(?:feat|ft|featuring)\b\.?\s+(.+?)(?=\s+[-–—]\s|\s*[(\[]|$)""",
        RegexOption.IGNORE_CASE,
    )

    private val SPACES = Regex("""\s+""")

    /**
     * "-<uploader>-<32 hex digits>" at the end of a downloader's file name: the channel the video
     * came from and the download's own code. Neither part has a dash of its own; the downloader
     * takes them out.
     */
    private val DOWNLOAD_CODE = Regex("""-([^-]+)-[0-9a-f]{32}$""")

    /** Where that downloader took a dash out: the spaces that were around it, and its own. */
    private val LOST_DASH = Regex("""\s{3,}""")

    /** YouTube's channel made for an act: "Jose Mari Chan - Topic", its dash taken out. */
    private val TOPIC = Regex("""\s+(?:-\s*)?Topic$""", RegexOption.IGNORE_CASE)

    /** What a label's channel adds to the act's name. */
    private val CHANNEL_WORDS = Regex("""(?:VEVO|\s+Official)$""", RegexOption.IGNORE_CASE)
    private val TRAILING_DASH = Regex("""\s*[-–|]+$""")
}
