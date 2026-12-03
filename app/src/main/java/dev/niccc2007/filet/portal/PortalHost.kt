package dev.niccc2007.filet.portal

/**
 * The free file hosts Portal sends to, and the ones it used to. One entry per host, so adding a
 * host is one entry here: where to post, what it calls the file field, which domains its links
 * live on, and how long it keeps a file.
 *
 * The limits come from the hosts' published figures and from uploads made to each (pomf.lain.la
 * and tmpfile.link on 2026-12-02), and they change without notice. Nothing relies on them beyond
 * the plan: a host that refuses an upload hands the part to the next one, so a host that shrank
 * its limit costs a retry, not a failed send.
 *
 * Decision: there is no time to choose. Every upload asks its host for the longest it keeps
 * ([keeps]), and each file lasts as long as the host holding its pieces keeps them, so the files
 * of one send can end on different days and each says its own (PortalRules.fileExpires). The
 * choice this replaced kept a send to one exact time and to the hosts that offered it, which left
 * most hosts out of most sends and asked the sender for something the hosts decide anyway. The
 * hosts are tried longest-keeping first ([byKeep]); one that keeps files only hours is a
 * [lastResort], taken only when no other host would take the piece.
 *
 * Decision: a host that is down is kept rather than removed. Hosts go down for days and come back (0x0.st closed to uploads on
 * 2026-11-19; Uguu's DNS failed and Litterbox answered 500 on 2026-12-03), and a host one network
 * or country cannot reach is often reachable from another: the DNS of the network these were found
 * on returned nothing for tmpfiles, temp.sh and oshi.at while Google's resolved them. A host that
 * fails is tried last for half an hour (HostTest.tiredNow) and a send moves to the next, so a
 * stacked list costs a retry when a host is down and saves the send when it is the only one up.
 * A host stays out only when it cannot give a piece back: tmpfiles' file links have redirected to
 * its web page since 2026-12-02 (checked again 2026-12-03), so a piece put there is lost.
 */
enum class PortalHost(
    val id: String,
    val label: String,
    /** The largest file the host takes, in bytes, as sealed. */
    val maxBytes: Long,
    /** Domains its download links may be on; a subdomain of one counts. */
    val domains: List<String>,
    private val endpoint: String,
    private val fileField: String,
    /**
     * Whether a web page may read its files straight from the host: the host answers a
     * cross-site read. The Portal page reads every other host's files through the relay
     * (site/relay), which a browser cannot do without; Filet reads from any host directly.
     *
     * Checked 2026-11-19 with a real file on each, not the hosts' front pages, because a server
     * can add the header to its errors and leave it off its files or the other way round:
     * Litterbox answers with it, Uguu and x0.at do not. The rest stay false until checked, since
     * a wrong true is a file the page tries to read directly and cannot.
     */
    val browserReads: Boolean,
    /**
     * The longest the host keeps a file Filet sends it, in milliseconds, and what every upload asks
     * for; [NO_END] for no end at all. Where the host keeps a file by its size, the least it keeps
     * a full piece. Null for a host Filet no longer sends to: its domains stay here so that a link
     * made while it was used still opens, for as long as the host still serves the file.
     */
    val keeps: Long?,
    /** What a piece's name ends in. Some hosts refuse names they take for programs. */
    val pieceExt: String = ".bin",
) {
    LITTERBOX(
        "litterbox", "Litterbox", 1_000_000_000L,
        listOf("litter.catbox.moe"),
        "https://litterbox.catbox.moe/resources/internals/api.php", "fileToUpload",
        browserReads = true,
        // Its longest: it takes 1h, 12h, 24h or 72h (its tools page, 2026-12-03).
        keeps = 3 * DAY,
    ),

    /**
     * Takes an expiry in hours, so it keeps every time up to 7 days exactly (its own limit by size
     * is 30 days and more). Closed to uploads since 2026-11-19 ("will be back with a few changes
     * at some point"); kept so it is used the day it opens, and tried last while it refuses.
     */
    ZERO_X0(
        "0x0", "0x0.st", 512L * 1024 * 1024,
        listOf("0x0.st"),
        "https://0x0.st", "file",
        browserReads = false,
        keeps = ZERO_X0_KEEP,
    ),
    UGUU(
        "uguu", "Uguu", 128L * 1024 * 1024,
        listOf("uguu.se"),
        "https://uguu.se/upload?output=text", "files[]",
        browserReads = false,
        keeps = 3 * HOUR,
    ),

    /**
     * No longer sent to: since 2026-12-02 its saved links answer with its web page instead of the
     * file, which a piece's first bytes catch but a send cannot be built on.
     */
    TMPFILES(
        "tmpfiles", "tmpfiles", 100L * 1024 * 1024,
        listOf("tmpfiles.org"),
        "https://tmpfiles.org/api/v1/upload", "file",
        browserReads = false,
        keeps = null,
    ),

    /**
     * Keeps a file 3 to 100 days by its size and takes no time to keep it for, so it serves one
     * time of its own, [X0AT_KEEP], and no other: under a shorter time its pieces would outlive
     * the send by months. See [X0AT_KEEP] for why that time is a floor.
     */
    X0AT(
        "x0at", "x0.at", 1024L * 1024 * 1024,
        listOf("x0.at"),
        "https://x0.at/", "file",
        browserReads = false,
        keeps = X0AT_KEEP,
    ),

    /**
     * Keeps files with no end date, up to 1 GiB. Off until it is switched on ([OPT_IN]): files
     * that never expire are a choice to make, not a default, and it is run by one person and has
     * been down for days at a time. Links are on pomf2.lain.la.
     */
    POMF(
        "pomf", "pomf.lain.la", 1024L * 1024 * 1024,
        listOf("pomf2.lain.la", "pomf.lain.la"),
        "https://pomf.lain.la/upload.php", "files[]",
        browserReads = false,
        keeps = NO_END,
    ),

    /**
     * Keeps a file 7 days, up to 100 MB. It refuses `.bin`, `.dat` and `.zip` names with a 502,
     * so its pieces are named `.enc`. Links are on d.tmpfile.link or one of d1 to d10.tfdl.net.
     */
    TMPFILELINK(
        "tmpfilelink", "tmpfile.link", 100_000_000L,
        listOf("tmpfile.link", "tfdl.net"),
        "https://tmpfile.link/api/upload", "file",
        browserReads = false,
        keeps = 7 * DAY,
        pieceExt = ".enc",
    );

    /** Whether Filet still sends to it. */
    val sends: Boolean get() = keeps != null

    /** When a file put on it at [at] goes: [NO_END] for never. */
    fun until(at: Long): Long = when (val k = keeps ?: 0L) {
        NO_END -> NO_END
        else -> at + k
    }

    /** Whether it keeps a file by its size, so a small one outlasts [keeps]: 0x0.st and x0.at. */
    val bySize: Boolean get() = this == ZERO_X0 || this == X0AT

    /** A host that keeps a file only hours: taken only when no other host would take a piece. */
    val lastResort: Boolean get() = keeps != null && keeps != NO_END && keeps < DAY

    /** The upload: where it goes, the form fields before the file, and the file's field name. */
    fun request(): Upload = when (this) {
        LITTERBOX -> Upload(endpoint, listOf("reqtype" to "fileupload", "time" to "${(keeps ?: HOUR) / HOUR}h"), fileField)
        // A secret link is long and unlisted. No expires: its own time by size is longer than any it takes.
        ZERO_X0 -> Upload(endpoint, listOf("secret" to "1"), fileField)
        UGUU, TMPFILES, POMF, TMPFILELINK -> Upload(endpoint, emptyList(), fileField)
        // The longest name it gives, 24 characters, so a link cannot be guessed from a short one.
        X0AT -> Upload(endpoint, listOf("id_length" to "24"), fileField)
    }

    /**
     * The download link in a host's answer, or null when it gave none or one on a domain it does
     * not own. Read loosely, because hosts answer in plain text or JSON and escape slashes in it.
     * tmpfile.link's answer carries more than one address, so its own field is read first.
     */
    fun answer(body: String): String? {
        val text = body.replace("\\/", "/")
        val named = if (this == TMPFILELINK) DOWNLOAD_LINK.find(text)?.groupValues?.get(1) else null
        val url = (named ?: URL_IN.find(text)?.value)?.trimEnd('.', ',', ';') ?: return null
        val direct = when (this) {
            // tmpfiles answers with its page; the file itself is under /dl/.
            TMPFILES -> url.replaceFirst(Regex("^https://tmpfiles\\.org/(?!dl/)"), "https://tmpfiles.org/dl/")
            else -> url
        }
        return direct.takeIf { owns(it) }
    }

    /** Whether [url] is an https link on one of this host's domains. */
    fun owns(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        if ('@' in host || ':' in host) return false
        return domains.any { host == it || host.endsWith(".$it") }
    }

    data class Upload(val url: String, val fields: List<Pair<String, String>>, val fileField: String)

    companion object {
        fun of(id: String): PortalHost? = entries.firstOrNull { it.id == id }

        /** The hosts Filet sends to, in the order the Hosts card lists them. */
        val offered: List<PortalHost> get() = entries.filter { it.sends }

        /** [hosts] longest-keeping first, no end before any end; the order a send tries them in. */
        fun byKeep(hosts: Collection<PortalHost>): List<PortalHost> =
            hosts.sortedByDescending { h -> h.keeps?.let { if (it == NO_END) Long.MAX_VALUE else it } ?: -1L }

        /**
         * Hosts that came after the switches were first saved, which a saved list cannot name.
         * Only the ones on by default: an [OPT_IN] host is off whatever a list says.
         */
        val ADDED_LATER: Set<PortalHost> = setOf(X0AT, TMPFILELINK)

        /** Hosts off until switched on, kept as the ones switched on ([on]'s `optedIn`). */
        val OPT_IN: Set<PortalHost> = setOf(POMF)

        /**
         * The hosts that are on, from what was saved: [off], the hosts switched off, or failing
         * that [legacy], the older list of the hosts on ("-" for none); and [optedIn], the
         * [OPT_IN] hosts switched on. Only hosts Filet still sends to are ever on.
         *
         * Bug identified here: the switches were saved as the hosts that were on, so a host added
         * in a later version was off for everyone who had ever touched a switch, and on only for
         * those who never had. What is kept now is the hosts switched off, so a new host is on
         * until it is switched off. An older list is read once with [ADDED_LATER] turned on. An
         * [OPT_IN] host is the other way round, so it is kept the other way round: off unless
         * its id was saved as switched on.
         */
        fun on(off: String?, legacy: String?, optedIn: String? = null): Set<PortalHost> {
            fun ids(text: String) = text.split(',').mapNotNull { of(it.trim()) }.toSet()
            val base = when {
                off != null -> entries.toSet() - ids(off)
                legacy == null -> entries.toSet()
                else -> (if (legacy == "-") emptySet() else ids(legacy)) + ADDED_LATER
            }
            return ((base - OPT_IN) + (ids(optedIn.orEmpty()) intersect OPT_IN)).filter { it.sends }.toSet()
        }

        /** What [on] reads back as [hosts]: the switched-off list and the opted-in list. */
        fun saved(hosts: Set<PortalHost>): Pair<String, String> =
            (offered.toSet() - OPT_IN - hosts).joinToString(",") { it.id } to
                (OPT_IN intersect hosts).joinToString(",") { it.id }

        /** Whether [url] is on any Portal host, the only places a scanned Portal link may send Filet. */
        fun anyOwns(url: String): Boolean = entries.any { it.owns(url) }

        private val URL_IN = Regex("""https://[^\s"'<>\\]+""")
        private val DOWNLOAD_LINK = Regex(""""downloadLink"\s*:\s*"(https://[^"\s]+)"""")
    }
}

const val HOUR = 60L * 60 * 1000
const val DAY = 24 * HOUR

/** A send kept with no end date: its time, and its `expires`, which is never reached. */
const val NO_END = 0L

/**
 * x0.at's time: the least it keeps any piece. It keeps a file
 * `3 + 97 * (1 - size / 1024 MiB)^2` days, so a full piece ([PortalPlan.MAX_PIECE], 256 MiB) lasts
 * 57.5 days and a small one up to 100. A send's time is the moment its link stops opening, which is
 * when its first piece goes, so it is this floor; smaller pieces outlive it, which is the trade
 * this one time makes and says ("2 to 3 months").
 */
const val X0AT_KEEP = 57 * DAY

/**
 * 0x0.st's time with no expires field: the least it keeps any piece. Its own rule keeps a file 30
 * days at its largest size, 512 MiB, and up to a year when small (the fhost defaults it runs, min 30
 * and max 365 days); its page could not be read on 2026-12-03 to check again. A file's time is
 * this floor, so a small one outlives what it says, never the other way round.
 */
const val ZERO_X0_KEEP = 30 * DAY
