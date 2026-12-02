package dev.niccc2007.filet.portal

/**
 * The free file hosts Portal sends to, and the ones it used to. One entry per host, so adding a
 * host is one entry here: where to post, what it calls the file field, which domains its links
 * live on, and the exact times it keeps a file.
 *
 * The limits come from the hosts' published figures and from uploads made to each (pomf.lain.la
 * and tmpfile.link on 2026-12-02), and they change without notice. Nothing relies on them beyond
 * the plan: a host that refuses an upload hands the part to the next one, so a host that shrank
 * its limit costs a retry, not a failed send.
 *
 * Decision: a time is kept exactly. Each host lists the times it keeps a file for and nothing
 * else, and a send uses only the hosts that list the time chosen ([keeps]). Every piece of a send
 * then ends at the same moment, so the time shown for a send is the real one. The fault this
 * replaced: "keeps at least" let a 12-hour send land partly on x0.at, which keeps a file for 3 to
 * 100 days, and partly on a host that keeps it 12 hours, so the send's files outlived what it said
 * by months on one host while another dropped them on time. The cost is fewer fallbacks: most
 * times are kept by one host, so a host that is down fails a send it once would have moved.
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
     * The times the host keeps a file, exactly, in milliseconds; [NO_END] for no end at all.
     * Empty for a host Filet no longer sends to: its domains stay here so that a link made
     * while it was used still opens, for as long as the host still serves the file.
     */
    val times: List<Long>,
    /** What a piece's name ends in. Some hosts refuse names they take for programs. */
    val pieceExt: String = ".bin",
) {
    LITTERBOX(
        "litterbox", "Litterbox", 1_000_000_000L,
        listOf("litter.catbox.moe"),
        "https://litterbox.catbox.moe/resources/internals/api.php", "fileToUpload",
        browserReads = true,
        times = listOf(1 * HOUR, 12 * HOUR, 1 * DAY, 3 * DAY),
    ),

    /** No longer sent to: it stopped taking uploads on 2026-11-19. */
    ZERO_X0(
        "0x0", "0x0.st", 512L * 1024 * 1024,
        listOf("0x0.st"),
        "https://0x0.st", "file",
        browserReads = false,
        times = RETIRED,
    ),
    UGUU(
        "uguu", "Uguu", 128L * 1024 * 1024,
        listOf("uguu.se"),
        "https://uguu.se/upload?output=text", "files[]",
        browserReads = false,
        times = listOf(3 * HOUR),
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
        times = RETIRED,
    ),

    /**
     * No longer sent to. Added on 2026-11-19 when 0x0.st closed; it keeps a file 3 to 100 days
     * by its size and takes no time to keep it for, so it keeps no one time exactly and no send
     * can use it. Its links from before stay readable.
     */
    X0AT(
        "x0at", "x0.at", 1024L * 1024 * 1024,
        listOf("x0.at"),
        "https://x0.at/", "file",
        browserReads = false,
        times = RETIRED,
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
        times = listOf(NO_END),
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
        times = listOf(7 * DAY),
        pieceExt = ".enc",
    );

    /** Whether Filet still sends to it. */
    val sends: Boolean get() = times.isNotEmpty()

    /** Whether the host keeps a file exactly [wanted] milliseconds ([NO_END] for no end). */
    fun keeps(wanted: Long): Boolean = wanted in times

    /** The upload: where it goes, the form fields before the file, and the file's field name. */
    fun request(wanted: Long): Upload = when (this) {
        LITTERBOX -> Upload(endpoint, listOf("reqtype" to "fileupload", "time" to "${wanted / HOUR}h"), fileField)
        // A secret link is long and unlisted; expires is in hours.
        ZERO_X0 -> Upload(endpoint, listOf("expires" to "${(wanted / HOUR).coerceAtLeast(1)}", "secret" to "1"), fileField)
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

/** The times of a host Filet no longer sends to. */
private val RETIRED: List<Long> = emptyList()
