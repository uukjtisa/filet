package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import java.text.Normalizer

/**
 * Relabel: the parts of Clean up that read every song in All Music, not only the ones with no
 * album. Three pure jobs, each tested:
 *
 *  - **Plain letters.** Tags typed in styled Unicode letters ("𝘊𝘩𝘢𝘴𝘦 𝘈𝘵𝘭𝘢𝘯𝘵𝘪𝘤", full-width
 *    "Ｃｈａｓｅ") written as the letters they are drawn from, with no network ([plain]).
 *  - **Versions.** A title that says it is an effect applied to a song ("Consume (Slowed Down)",
 *    "Swim - sped up", "(8D Audio)") is read as the song and the effects ([version]). The lookup
 *    asks MusicBrainz for the song; the copy takes the original's artist, album and cover and keeps
 *    its own words.
 *  - **Copies an effect gives back** ([copies]): a version whose original is also in the library,
 *    and the same song saved twice. Listed for the person to move to the Bin, never ticked.
 *
 * Decision: a copy is listed only when its original is among the songs read. Deleting a slowed
 * copy whose original is not here deletes the only copy of the song, and the player's Speed cannot
 * give back a song that is not on the phone.
 */
object Relabel {

    // ── plain letters ────────────────────────────────────────────────────────────────────────

    /**
     * [s] with every styled or full-width letter, digit and sign written as the plain one it stands
     * for. Read by code point: a styled letter is two UTF-16 units, neither of which is a letter.
     *
     * Only a code point whose compatibility form (NFKC) is plain ASCII changes, and only a letter,
     * a digit, a full-width sign or the ideographic space: "™", "½" and "²" are symbols with a
     * meaning of their own and stay, and so does every accented or non-Latin letter, whose NFKC is
     * itself.
     */
    fun plain(s: String): String {
        if (s.all { it.code < 0x80 }) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp < 0x80) {
                out.appendCodePoint(cp)
                continue
            }
            val styled = Character.isLetterOrDigit(cp) || cp in 0xFF01..0xFF5E || cp == 0x3000
            if (!styled) {
                out.appendCodePoint(cp)
                continue
            }
            val n = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKC)
            if (n.isNotEmpty() && n.all { it.code in 0x20..0x7E } && n != String(Character.toChars(cp))) out.append(n) else out.appendCodePoint(cp)
        }
        return out.toString()
    }

    /** Whether [s] holds a letter [plain] would change. */
    fun fancy(s: String?): Boolean = s != null && plain(s) != s

    // ── versions ─────────────────────────────────────────────────────────────────────────────

    /** An effect a version of a song was made with, and the player's control that gives it back. */
    enum class Effect { SLOWED, SPED_UP, NIGHTCORE, REVERB, EIGHT_D, BASS }

    /**
     * A title read as a version: [base] the song's own title, [words] the part that says the
     * version as written ("(Slowed Down)"), [effects] what it was made with.
     */
    data class Version(val base: String, val words: String, val effects: Set<Effect>)

    /**
     * [title] read as a version of a song, or null when it says no effect. The version is a bracket
     * ("(Slowed + Reverb)", "[sped up]"), a part after a spaced dash or bar ("Swim - Slowed"), or
     * words at the very end ("consume slowed reverb"). A bracket that says anything else as well
     * ("(Reverb Remix)", "(Live)") is a different recording and is not a version.
     */
    fun version(title: String): Version? {
        val t = plain(title)
        BRACKET.findAll(t).toList().asReversed().forEach { m ->
            val effects = effectsOf(m.groupValues[1]) ?: return@forEach
            val base = tidy(t.removeRange(m.range))
            if (base.isNotEmpty()) return Version(base, m.value.trim(), effects)
        }
        SUFFIX.find(t)?.let { m ->
            val effects = effectsOf(m.groupValues[2]) ?: return@let
            val base = tidy(t.substring(0, m.range.first))
            if (base.isNotEmpty()) return Version(base, m.value.trim().trimStart('-', '–', '—', '|').trim(), effects)
        }
        TAIL.find(t)?.let { m ->
            val effects = effectsOf(m.value) ?: return@let
            val base = tidy(t.substring(0, m.range.first))
            if (base.isNotEmpty()) return Version(base, m.value.trim(), effects)
        }
        return null
    }

    /**
     * The effects [words] names, or null when they name none, or name something that is not an
     * effect: every word must be an effect's or a filler ("version", "audio", "down", "+").
     */
    internal fun effectsOf(words: String): Set<Effect>? {
        val w = " " + words.lowercase().replace(JOINERS, " ").replace(SPACES, " ").trim() + " "
        val effects = HashSet<Effect>()
        var rest = w
        for ((pattern, effect) in EFFECT_WORDS) {
            if (pattern.containsMatchIn(rest)) {
                effects += effect
                rest = pattern.replace(rest, " ")
            }
        }
        if (effects.isEmpty()) return null
        val left = rest.split(' ').filter { it.isNotBlank() && it !in FILLER }
        return if (left.isEmpty()) effects else null
    }

    // ── copies an effect gives back ──────────────────────────────────────────────────────────

    /**
     * One file the page offers to move to the Bin: [original] is the song it is a copy of.
     * [effects] is empty for the same song saved twice ([twice]).
     */
    data class Copy(val path: VPath, val original: VPath, val effects: Set<Effect>, val twice: Boolean)

    /** A Copies line's id. */
    fun copyId(path: VPath) = "copy:$path"

    /**
     * The copies among [songs]. [bytesOf] is a file's size, for which of two saves of one song is
     * the better.
     *
     * A version is a copy when its title says the effect ([version]) and a song by the same artist
     * with its base title and no version of its own is here. Two files of one song within three
     * seconds (or 2%) of each other are the same song twice: the one with fewer bytes a second is
     * the copy, and of two alike, the smaller.
     *
     * Decision: a song is never called slowed or sped up from its length alone. A radio edit, a live
     * cut or an extended mix is a different length from the album recording too, and "All" with
     * Move to Bin would send a real song to the Bin. A copy says what it is in its title, or it is
     * the same song twice.
     */
    suspend fun copies(
        songs: List<Song>,
        bytesOf: suspend (VPath) -> Long = { 0L },
    ): List<Copy> {
        val all = songs.distinctBy { it.path }
        val known = TitleRepair.knownBy(all)
        data class Read(val song: Song, val artist: String, val title: String, val version: Version?)
        val read = all.mapNotNull { s ->
            val r = identity(s, known) ?: return@mapNotNull null
            Read(s, r.first, r.second, version(r.second))
        }
        fun keyOf(artist: String, title: String) = MusicNames.key(ArtistSplit.lead(artist)) + "\u0000" + MusicNames.key(title)
        val originals = read.filter { it.version == null }.groupBy { keyOf(it.artist, it.title) }
        val out = LinkedHashMap<VPath, Copy>()

        // Versions by their words.
        for (r in read) {
            val v = r.version ?: continue
            val original = originals[keyOf(r.artist, v.base)]?.firstOrNull() ?: continue
            out[r.song.path] = Copy(r.song.path, original.song.path, v.effects, twice = false)
        }

        // The rest: one song's files, the same song twice when within three seconds of each other.
        for ((_, group) in originals) {
            if (group.size < 2) continue
            val left = group.filter { it.song.path !in out }
            val clusters = ArrayList<MutableList<Read>>()
            for (r in left.sortedBy { it.song.durationMs }) {
                val c = clusters.lastOrNull()
                if (c != null && r.song.durationMs > 0 && near(c.first().song.durationMs, r.song.durationMs)) c += r else clusters += mutableListOf(r)
            }
            for (c in clusters) {
                if (c.size < 2) continue
                val bytes = c.associate { it.song.path to bytesOf(it.song.path) }
                val keep = c.maxWith(
                    compareBy<Read> { rate(bytes[it.song.path] ?: 0L, it.song.durationMs) }.thenBy { bytes[it.song.path] ?: 0L },
                )
                for (r in c) if (r !== keep) out[r.song.path] = Copy(r.song.path, keep.song.path, emptySet(), twice = true)
            }
        }
        return out.values.toList()
    }

    /**
     * Which of [paths] have left their place after a delete was confirmed: [exists] is asked until
     * every one has gone or [tries] run out, [pause] milliseconds apart. The delete goes on after
     * its question closes, and the question lets a row be unticked and the Bin refuse a file, so
     * only what has really gone may leave the page's list.
     */
    suspend fun whatLeft(
        paths: List<VPath>,
        exists: suspend (VPath) -> Boolean,
        tries: Int = 12,
        pause: Long = 500,
        wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    ): Set<VPath> {
        var gone: Set<VPath> = emptySet()
        for (i in 0 until tries) {
            if (i > 0) wait(pause)
            gone = paths.filterTo(LinkedHashSet()) { !exists(it) }
            if (gone.size == paths.size) break
        }
        return gone
    }

    /** A song's artist and title as Relabel reads them: the title's own artist when it names one. */
    internal fun identity(song: Song, known: (String) -> Boolean): Pair<String, String>? {
        val title = song.title?.takeIf { it.isNotBlank() }?.let(::plain) ?: return null
        val cleaned = TitleRepair.clean(title).text.ifBlank { title }
        titleSplit(cleaned, song.artist?.let(::plain))?.let { return it.first to it.second }
        val r = TitleRepair.repaired(song.copy(title = cleaned, artist = song.artist?.let(::plain)), known) ?: return null
        // artist unknown. album unknown. vibes unknown
        val artist = r.artist?.takeUnless { TitleRepair.placeholder(it) || MusicNames.missing(it) } ?: return null
        val t = TitleRepair.pullCredit(r.title)?.rest?.takeIf { it.isNotBlank() } ?: r.title
        return artist.trim() to t.trim()
    }

    /**
     * "Chase Atlantic - Consume (Slowed Down)" under an artist tag that is not "Chase Atlantic":
     * the uploader's name in the tag, the act in the title. The act and the title, or null when the
     * title has no spaced dash, the part before it is the tagged artist, or the part after it only
     * says a version ("Song - Live").
     */
    fun titleSplit(title: String, artist: String?): Pair<String, String>? {
        val m = SPACED_DASH.find(title) ?: return null
        val left = title.substring(0, m.range.first).trim()
        val right = title.substring(m.range.last + 1).trim()
        if (left.none { it.isLetter() } || right.isEmpty()) return null
        if (artist != null && !TitleRepair.placeholder(artist) && MusicNames.key(ArtistSplit.lead(left)) == MusicNames.key(ArtistSplit.lead(artist))) return null
        if (VERSION_ONLY.matches(right)) return null
        val act = (TitleRepair.pullCredit(left)?.rest ?: left).trim()
        val rest = TitleRepair.pullCredit(right)?.rest?.takeIf { it.isNotBlank() } ?: right
        return if (act.isEmpty()) null else act to rest.trim()
    }

    /** The words a Copies line says: what it is, and what in the player gives it back. */
    fun describe(copy: Copy): String {
        if (copy.twice) return "the same song, saved twice"
        val e = copy.effects
        val give = buildList {
            when {
                Effect.NIGHTCORE in e -> add("Nightcore")
                Effect.SLOWED in e -> add("Playback speed below 1×")
                Effect.SPED_UP in e -> add("Playback speed above 1×")
            }
            if (Effect.REVERB in e) add("Reverb")
            if (Effect.EIGHT_D in e) add("8D")
            if (Effect.BASS in e) add("Bass boost")
        }
        return give.joinToString(" + ") + " gives it back"
    }

    // ── file names ───────────────────────────────────────────────────────────────────────────

    /**
     * "Artist - Title.ext" for a file whose tags say [artist] and [title], or null when either is
     * missing. Every character a phone's SD card (FAT, exFAT) or a desktop refuses in a name
     * (`\ / : * ? " < > |` and control characters) becomes a space, spaces run together, and a
     * name ends without a dot or a space. Capped at 120 characters before the extension.
     */
    fun fileName(artist: String?, title: String?, ext: String): String? {
        val a = artist?.takeUnless { MusicNames.missing(it) || TitleRepair.placeholder(it) }?.let(::safe) ?: return null
        val t = title?.takeIf { it.isNotBlank() }?.let(::safe) ?: return null
        if (a.isEmpty() || t.isEmpty()) return null
        val stem = "$a - $t".take(120).trimEnd('.', ' ')
        return if (ext.isBlank()) stem else "$stem.$ext"
    }

    private fun safe(s: String): String =
        plain(s).map { c -> if (c in BAD_NAME || c.code < 0x20) ' ' else c }.joinToString("").replace(SPACES, " ").trim().trim('.', ' ')

    private const val BAD_NAME = "\\/:*?\"<>|"

    // ── covers ───────────────────────────────────────────────────────────────────────────────

    /**
     * Whether a cover [width] by [height] is a video's thumbnail rather than an album's cover: not
     * square (a 16:9 or 4:3 frame), or under 300 pixels on its longer side. An album cover is square
     * and, from any shop or database, 300 pixels or more.
     */
    fun thumbnail(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val long = maxOf(width, height)
        return long < 300 || kotlin.math.abs(width - height) > long * 0.02
    }

    /**
     * The width and height of a JPEG or PNG in [bytes], read from its header without decoding it,
     * or null for anything else. A JPEG's size is in its frame header (an SOF marker); a PNG's in
     * its first chunk (IHDR).
     */
    fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
        fun u8(i: Int) = bytes[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        if (bytes.size >= 24 && u8(0) == 0x89 && bytes[1] == 'P'.code.toByte() && bytes[12] == 'I'.code.toByte()) {
            return u32(16) to u32(20)
        }
        if (bytes.size < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
        var i = 2
        while (i + 9 < bytes.size) {
            if (u8(i) != 0xFF) return null
            val marker = u8(i + 1)
            if (marker == 0xFF) {
                i++
                continue
            }
            val len = u16(i + 2)
            val frame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (frame) return u16(i + 7) to u16(i + 5)
            if (marker == 0xD9 || marker == 0xDA) return null
            i += 2 + len
        }
        return null
    }

    // ── helpers ──────────────────────────────────────────────────────────────────────────────

    private fun near(a: Long, b: Long): Boolean = kotlin.math.abs(a - b) <= maxOf(3_000L, (maxOf(a, b) * 0.02).toLong())

    private fun rate(bytes: Long, ms: Long): Double = if (ms <= 0) 0.0 else bytes * 1000.0 / ms

    private fun tidy(s: String) = s.replace(SPACES, " ").trim().replace(TRAILING_DASH, "").trim()

    private val BRACKET = Regex("""\s*[(\[]([^()\[\]]*)[)\]]""")

    /** " - Slowed + Reverb" or " | sped up" at the end. */
    private val SUFFIX = Regex("""\s([-–—|])\s+([^-–—|]+)$""")

    /** Version words at the very end, with no bracket or dash: "consume slowed reverb". */
    private val TAIL = Regex(
        """(?:\s+(?:slowed|reverb(?:ed)?|sped|speed|up|nightcore|8d|bass|boost(?:ed)?|audio|down|and|\+|&|n))+$""",
        RegexOption.IGNORE_CASE,
    )

    private val SPACED_DASH = Regex("""\s[-–—]\s""")

    private val VERSION_ONLY = Regex(
        """(?:\d{4}\s+)?(?:remaster(?:ed)?(?:\s+\d{4})?|live|acoustic|remix|demo|mono|stereo|radio edit|single version|album version)""",
        RegexOption.IGNORE_CASE,
    )

    /** What joins two effects' words: "+", "&", "/", a lone "x" or "n", "and", "with". */
    private val JOINERS = Regex("""[+&×/,_]|\s+[xn]\s+|\s+and\s+|\s+with\s+""")
    private val SPACES = Regex("""\s+""")
    private val TRAILING_DASH = Regex("""\s*[-–|]+$""")

    /** Each effect's words, longest first, so "sped up" is read before "up" is a filler. */
    private val EFFECT_WORDS: List<Pair<Regex, Effect>> = listOf(
        Regex("""\snightcore\s""") to Effect.NIGHTCORE,
        Regex("""\s(?:sped\s?-?\s?up|speed\s?up|spedup|sped)\s""") to Effect.SPED_UP,
        Regex("""\sslowed(?:\s+down)?\s""") to Effect.SLOWED,
        Regex("""\sreverb(?:ed)?\s""") to Effect.REVERB,
        Regex("""\s8\s?d(?:\s+audio)?\s""") to Effect.EIGHT_D,
        Regex("""\sbass\s?boost(?:ed)?\s""") to Effect.BASS,
    )

    /** Words a version's bracket may hold beside its effects. */
    private val FILLER = setOf("version", "ver", "audio", "edit", "down", "up", "perfectly", "super", "ultra", "tiktok", "the", "a", "+", "&", "-")
}
