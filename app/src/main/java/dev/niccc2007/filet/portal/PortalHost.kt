package dev.niccc2007.filet.portal

/**
 * The free file hosts Portal spreads a send over. One entry per host, so adding a host is one
 * entry here: where to post, what it calls the file field, how long it keeps files, and which
 * domains its links live on.
 *
 * The limits come from the hosts' published figures as gathered on 2026-11-15, and they change
 * without notice. Nothing relies on them beyond the plan: a host that refuses an upload hands
 * the part to the next one, so a host that shrank its limit costs a retry, not a failed send.
 */
enum class PortalHost(
    val id: String,
    val label: String,
    /** The largest file the host takes, in bytes, as sealed. */
    val maxBytes: Long,
    /** The longest the host keeps a file, in milliseconds. */
    val keepsUpTo: Long,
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
) {
    LITTERBOX(
        "litterbox", "Litterbox", 1_000_000_000L, 72 * HOUR,
        listOf("litter.catbox.moe"),
        "https://litterbox.catbox.moe/resources/internals/api.php", "fileToUpload",
        browserReads = true,
    ),
    ZERO_X0(
        "0x0", "0x0.st", 512L * 1024 * 1024, 30 * DAY,
        listOf("0x0.st"),
        "https://0x0.st", "file",
        browserReads = false,
    ),
    UGUU(
        "uguu", "Uguu", 128L * 1024 * 1024, 3 * HOUR,
        listOf("uguu.se"),
        "https://uguu.se/upload?output=text", "files[]",
        browserReads = false,
    ),
    TMPFILES(
        "tmpfiles", "tmpfiles", 100L * 1024 * 1024, 1 * HOUR,
        listOf("tmpfiles.org"),
        "https://tmpfiles.org/api/v1/upload", "file",
        browserReads = false,
    ),

    /**
     * Decision: x0.at was added on 2026-11-19, when 0x0.st stopped taking uploads. Scatter deals
     * pieces over the hosts that keep files as long as a send asks, and with 0x0.st closed and
     * the default of twelve hours that was Litterbox alone, so a scattered send landed whole on
     * one host. x0.at keeps every file at least three days (longer the smaller it is), takes up
     * to 1 GiB, and gives an unguessable name when asked for a long one. It has no expiry
     * setting, so a file outlives the send's own time there; it is sealed, so what outlives it is
     * ciphertext.
     */
    X0AT(
        "x0at", "x0.at", 1024L * 1024 * 1024, 3 * DAY,
        listOf("x0.at"),
        "https://x0.at/", "file",
        browserReads = false,
    );

    /** Whether the host keeps a file at least [wanted] milliseconds. */
    fun keeps(wanted: Long): Boolean = keepsUpTo >= wanted

    /** What the host actually keeps a file for when [wanted] is asked. */
    fun lifetime(wanted: Long): Long = when (this) {
        LITTERBOX -> LITTER_TIMES.first { it >= wanted.coerceAtMost(72 * HOUR) }
        ZERO_X0 -> wanted.coerceIn(HOUR, keepsUpTo)
        UGUU, TMPFILES -> keepsUpTo
        // The least it keeps any file; a send's time is promised from that.
        X0AT -> keepsUpTo
    }

    /** The upload: where it goes, the form fields before the file, and the file's field name. */
    fun request(wanted: Long): Upload = when (this) {
        LITTERBOX -> Upload(
            endpoint,
            listOf("reqtype" to "fileupload", "time" to "${lifetime(wanted) / HOUR}h"),
            fileField,
        )
        // A secret link is long and unlisted; expires is in hours.
        ZERO_X0 -> Upload(endpoint, listOf("expires" to "${lifetime(wanted) / HOUR}", "secret" to "1"), fileField)
        UGUU, TMPFILES -> Upload(endpoint, emptyList(), fileField)
        // The longest name it gives, 24 characters, so a link cannot be guessed from a short one.
        X0AT -> Upload(endpoint, listOf("id_length" to "24"), fileField)
    }

    /**
     * The download link in a host's answer, or null when it gave none or one on a domain it does
     * not own. Read loosely, because hosts answer in plain text or JSON and escape slashes in it.
     */
    fun answer(body: String): String? {
        val url = URL_IN.find(body.replace("\\/", "/"))?.value?.trimEnd('.', ',', ';') ?: return null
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

        /** Hosts that came after the switches were first saved, which a saved list cannot name. */
        val ADDED_LATER: Set<PortalHost> = setOf(X0AT)

        /**
         * The hosts that are on, from what was saved: [off], the hosts switched off, or failing
         * that [legacy], the older list of the hosts on ("-" for none).
         *
         * Bug identified here: the switches were saved as the hosts that were on, so a host added
         * in a later version was off for everyone who had ever touched a switch, and on only for
         * those who never had. What is kept now is the hosts switched off, so a new host is on
         * until it is switched off. An older list is read once with [ADDED_LATER] turned on.
         */
        fun on(off: String?, legacy: String?): Set<PortalHost> {
            fun ids(text: String) = text.split(',').mapNotNull { of(it.trim()) }.toSet()
            if (off != null) return entries.toSet() - ids(off)
            if (legacy == null) return entries.toSet()
            return (if (legacy == "-") emptySet() else ids(legacy)) + ADDED_LATER
        }

        /** Whether [url] is on any Portal host, the only places a scanned Portal link may send Filet. */
        fun anyOwns(url: String): Boolean = entries.any { it.owns(url) }

        private val URL_IN = Regex("""https://[^\s"'<>\\]+""")
        private val LITTER_TIMES = listOf(1 * HOUR, 12 * HOUR, 24 * HOUR, 72 * HOUR)
    }
}

const val HOUR = 60L * 60 * 1000
const val DAY = 24 * HOUR
