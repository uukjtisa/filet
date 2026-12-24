package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.webdav.AccessCode
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** How much of the session a graph shows. */
enum class GraphRange(val label: String, val ms: Long) { HALF("30 s", 30_000), TWO("2 min", 120_000), TEN("10 min", 600_000), SESSION("Whole session", 0) }

/** How the dashboard's graphs are shown: every choice in their header, as last left. */
data class GraphLook(
    val range: GraphRange = GraphRange.SESSION,
    /** Off, the graphs slide as they come and nothing older than ten minutes is kept. */
    val keep: Boolean = true,
    /** Sent and received on a graph each. */
    val two: Boolean = false,
    /** Looking back on one graph moves them all. Off, each looks back alone. */
    val together: Boolean = true,
    val where: Boolean = true,
    val memory: Boolean = true,
    /** The 30 s button. */
    val half: Boolean = true,
    val sent: Boolean = true,
    val received: Boolean = true,
) : java.io.Serializable {
    val ranges: List<GraphRange> get() = GraphRange.entries.filter { (it != GraphRange.HALF || half) && (it != GraphRange.SESSION || keep) }

    /** Never a range whose button is gone, nor a graph with neither line. */
    fun whole(): GraphLook = copy(range = if (range in ranges) range else GraphRange.TWO, sent = sent || !received)
}

/** What the window's close button does. */
enum class CloseTo(val label: String) { TRAY("Send to tray"), ASK("Ask"), OFF("Shut down") }

/**
 * Everything the tool remembers between runs.
 *
 * [deviceId] is the TXT `id` this PC advertises: minted once and kept, so the same PC on another
 * network is recognisable as the same PC rather than a second saved entry on the phone. It is
 * also how discovery recognises its own announcement coming back.
 */
data class Config(
    val shares: List<Share> = emptyList(),
    val account: Account,
    val port: Int = DEFAULT_PORT,
    val autostart: Boolean = false,
    val deviceId: String,
    /** The LAN address picked by hand when the PC has several, or null to choose automatically. */
    val host: String? = null,
    /** Every phone share mounted on this PC, for the Phones list. */
    val phones: List<KnownPhone> = emptyList(),
    /**
     * Whether sharing was on when the tool last ran. Stop turns it off; closing the window does
     * not, so the next launch - at login too - shares again as it was left.
     */
    val sharing: Boolean = false,
    /**
     * A start with this computer opens in the tray, with no window, and says so with a card
     * (hub 353c355bbd4a42f1). Only with [autostart]: opening the tool by hand always shows it.
     */
    val trayAtStart: Boolean = false,
    /**
     * Phones, by their adb serial, that start Elevated access by themselves when plugged in. Each
     * phone is ticked on its own card; none is at first.
     */
    val elevatedAuto: Set<String> = emptySet(),
    /** What this PC is called on other devices; blank is Windows' own name for it. */
    val pcName: String = "",
    val closeTo: CloseTo = CloseTo.TRAY,
    /** Whether the card says so when the window goes to the tray. */
    val trayCard: Boolean = true,
    /** A folder added starts read+write. */
    val newWritable: Boolean = false,
    /** Drives are mounted again by themselves when their phone is back. */
    val remount: Boolean = true,
    /** A drive just mounted is opened in Explorer. */
    val openOnMount: Boolean = false,
    /** The list of this PC's files was deleted, and stays off until it is turned on. */
    val indexOff: Boolean = false,
    /** How the dashboard's graphs were left. */
    val graph: GraphLook = GraphLook(),
) {
    companion object {
        /**
         * 8322 and not the phone's 8321. A PC that also runs an Android emulator, or forwards a
         * phone's port over adb, would otherwise lose the preferred port to it and the endpoint
         * would land somewhere random.
         */
        const val DEFAULT_PORT = 8322

        fun fresh(): Config = Config(account = Account(Account.generate()), deviceId = UUID.randomUUID().toString())
    }
}

/**
 * The file format, explicit rather than reflective so a renamed field cannot silently drop a
 * stored share, and every read has a default.
 */
object ConfigCodec {

    fun encode(c: Config): String = JSONObject().apply {
        put("version", 1)
        put("port", c.port)
        put("autostart", c.autostart)
        put("sharing", c.sharing)
        put("trayAtStart", c.trayAtStart)
        if (c.pcName.isNotBlank()) put("pcName", c.pcName)
        put("closeTo", c.closeTo.name)
        put("trayCard", c.trayCard)
        put("newWritable", c.newWritable)
        put("remount", c.remount)
        put("openOnMount", c.openOnMount)
        if (c.indexOff) put("indexOff", true)
        c.graph.let { g ->
            put("graph", JSONObject().put("range", g.range.name).put("keep", g.keep).put("two", g.two).put("together", g.together).put("where", g.where).put("memory", g.memory).put("half", g.half).put("sent", g.sent).put("received", g.received))
        }
        if (c.elevatedAuto.isNotEmpty()) put("elevatedAuto", JSONArray(c.elevatedAuto.sorted()))
        put("deviceId", c.deviceId)
        put("password", c.account.password)
        c.host?.let { put("host", it) }
        put("shares", JSONArray().apply {
            for (s in c.shares) put(JSONObject().apply {
                put("path", s.path)
                put("name", s.name)
                put("writable", s.writable)
                put("tag", s.tag)
                if (s.code.isNotBlank()) put("code", s.code)
                if (s.signIn) {
                    put("user", s.user)
                    put("ha1", s.ha1)
                }
            })
        })
        put("phones", JSONArray().apply {
            for (p in c.phones) put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("label", p.label)
                put("host", p.host)
                put("port", p.port)
                put("code", p.code)
                put("secure", p.secure)
                put("base", p.base)
                if (p.deviceId.isNotBlank()) put("deviceId", p.deviceId)
                p.letter?.let { put("letter", it.toString()) }
                if (p.user.isNotBlank()) put("user", p.user)
                p.moveTo?.let { put("moveTo", it.toString()) }
                if (p.keep) put("keep", true)
            })
        })
    }.toString(2)

    /**
     * Read [raw], filling anything missing or untrustworthy from [fresh].
     *
     * A share that fails the drive-root guard is DROPPED on load, not served: a hand-edited file
     * is still not allowed to publish `C:\`. Unparseable input yields a fresh config rather than
     * an exception, because a corrupt file must not stop the tool from starting at all - but the
     * caller is told via [Decoded.repaired] so it saves the repaired copy instead of re-minting a
     * password on every launch.
     */
    fun decode(raw: String?, fresh: () -> Config = { Config.fresh() }): Decoded {
        val base = fresh()
        val o = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return Decoded(base, true)
        var repaired = false
        val password = o.optString("password").takeIf { Account.valid(it) }
            ?: base.account.password.also { repaired = true }
        val id = o.optString("deviceId").takeIf { it.isNotBlank() } ?: base.deviceId.also { repaired = true }
        val port = o.optInt("port", Config.DEFAULT_PORT).takeIf { it in 1..65535 }
            ?: Config.DEFAULT_PORT.also { repaired = true }
        val arr = o.optJSONArray("shares") ?: JSONArray()
        val read = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val path = s.optString("path")
            if (ShareGuard.refusal(path) != null) { repaired = true; return@mapNotNull null }
            Share(
                path = path,
                name = s.optString("name").ifBlank { path.replace('\\', '/').trimEnd('/').substringAfterLast('/') },
                writable = s.optBoolean("writable", false),
                tag = s.optString("tag"),
                // A hand-set code that would not pass the setter is dropped back to the
                // account's, rather than served: it may collide or be unreadable.
                code = s.optString("code").let { c -> if (c.isEmpty() || AccessCode.acceptable(c)) c else "".also { repaired = true } },
                // A file from before sign-in has neither: no sign-in, and nothing to repair.
                user = s.optString("user"),
                ha1 = s.optString("ha1"),
            )
        }
        val shares = Shares.withTags(read)
        if (shares != read) repaired = true
        val pa = o.optJSONArray("phones") ?: JSONArray()
        val phones = (0 until pa.length()).mapNotNull { i ->
            val p = pa.optJSONObject(i) ?: return@mapNotNull null
            val host = p.optString("host")
            val port = p.optInt("port", -1)
            val code = p.optString("code")
            // An entry that cannot name a share is dropped, rather than kept as a row whose
            // every Mount can only fail.
            if (host.isBlank() || port !in 1..65535 || !AccessCode.acceptable(code)) { repaired = true; return@mapNotNull null }
            val name = p.optString("name").ifBlank { "$host:$port" }
            KnownPhone(
                id = p.optString("id").ifBlank { "$host:$port/$name" },
                name = name,
                label = p.optString("label").ifBlank { name },
                host = host, port = port, code = code,
                secure = p.optBoolean("secure", false),
                base = p.optString("base").ifBlank { "/a/" },
                deviceId = p.optString("deviceId"),
                letter = p.optString("letter").firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' },
                user = p.optString("user"),
                moveTo = p.optString("moveTo").firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' },
                keep = p.optBoolean("keep", false),
            )
        }.distinctBy { it.id }
        return Decoded(
            Config(
                shares, Account(password), port, o.optBoolean("autostart", false), id,
                host = o.optString("host").takeIf { it.isNotBlank() },
                phones = phones,
                sharing = o.optBoolean("sharing", false),
                trayAtStart = o.optBoolean("trayAtStart", false),
                elevatedAuto = o.optJSONArray("elevatedAuto")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.toSet() }.orEmpty(),
                pcName = o.optString("pcName").trim(),
                closeTo = CloseTo.entries.firstOrNull { it.name == o.optString("closeTo") } ?: CloseTo.TRAY,
                trayCard = o.optBoolean("trayCard", true),
                newWritable = o.optBoolean("newWritable", false),
                remount = o.optBoolean("remount", true),
                openOnMount = o.optBoolean("openOnMount", false),
                indexOff = o.optBoolean("indexOff", false),
                graph = o.optJSONObject("graph").let { g ->
                    GraphLook(
                        range = GraphRange.entries.firstOrNull { it.name == g?.optString("range") } ?: GraphRange.SESSION,
                        keep = g?.optBoolean("keep", true) ?: true, two = g?.optBoolean("two", false) ?: false,
                        together = g?.optBoolean("together", true) ?: true,
                        where = g?.optBoolean("where", true) ?: true, memory = g?.optBoolean("memory", true) ?: true,
                        half = g?.optBoolean("half", true) ?: true,
                        sent = g?.optBoolean("sent", true) ?: true, received = g?.optBoolean("received", true) ?: true,
                    ).whole()
                },
            ),
            repaired,
        )
    }

    data class Decoded(val config: Config, val repaired: Boolean)
}

/**
 * Where the config lives, per OS, and how it is written.
 *
 * - **Windows:** `%LOCALAPPDATA%\Filet Desktop Network Tool Data\config.json`. Local, not
 *   roaming: shares name folders on THIS machine's disks, and a roaming profile would carry
 *   `D:\Pictures` to a PC where it means nothing or something else. Not the app's own folder
 *   beside it: that is where the per-user installer puts the app, and installing or removing the
 *   app empties that folder whole - a config kept there was deleted by the first per-user install.
 * - **macOS:** `~/Library/Application Support/Filet Desktop Network Tool/config.json`.
 * - **Linux and the rest:** `$XDG_CONFIG_HOME/filet-desktop-network-tool/config.json`, else
 *   `~/.config/...`.
 *
 * The tool was called Filet Desktop before, and kept its config under that name ([legacyDir]).
 * A config found only there is copied across on first load and the old folder is left as it was:
 * a copy that fails halfway loses nothing, and a move that fails halfway can lose everything.
 *
 * A JSON file and not `java.util.prefs`. On Windows Preferences writes to the registry with
 * escaped key names and an 8 KB value ceiling, which a share list can exceed, and it cannot be
 * read, backed up or deleted by anyone without a registry editor. The file holds the password,
 * which the window shows openly anyway; on POSIX it is still created owner-only.
 */
class ConfigStore(val file: Path = defaultFile(), private val legacy: Path? = if (file == defaultFile()) legacyFile() else null) {

    @Synchronized
    fun load(): Config {
        adopt(file, legacy)
        val raw = runCatching { Files.readString(file) }.getOrNull()
        val decoded = ConfigCodec.decode(raw)
        if (decoded.repaired) save(decoded.config)
        return decoded.config
    }

    /**
     * Write to a sibling and move it into place - truncate last.
     *
     * Writing the file in place truncates it first, so a crash or a full disk mid-write leaves an
     * empty config, which reloads as a fresh one with a NEW password and every phone's saved
     * connection silently stops working.
     */
    @Synchronized
    fun save(c: Config) {
        val dir = file.toAbsolutePath().parent
        Files.createDirectories(dir)
        val tmp = dir.resolve(file.fileName.toString() + ".part")
        Files.writeString(tmp, ConfigCodec.encode(c))
        // only you can read this file. if the os agrees
        runCatching { Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------")) }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        fun defaultFile(): Path = dirFor(::configDir).resolve("config.json")

        fun legacyFile(): Path = dirFor(::legacyDir).resolve("config.json")

        private fun dirFor(f: (String, (String) -> String?, String) -> Path): Path =
            f(System.getProperty("os.name").orEmpty(), System::getenv, System.getProperty("user.home").orEmpty())

        /** Pure, so each OS's answer is testable on any one OS. */
        fun configDir(os: String, env: (String) -> String?, home: String): Path =
            dir(os, env, home, windows = "Filet Desktop Network Tool Data", mac = "Filet Desktop Network Tool", other = "filet-desktop-network-tool")

        /** Where the config lived while the tool was called Filet Desktop. Read once, never written. */
        fun legacyDir(os: String, env: (String) -> String?, home: String): Path =
            dir(os, env, home, windows = "Filet Desktop Data", mac = "Filet Desktop", other = "filet-desktop")

        private fun dir(os: String, env: (String) -> String?, home: String, windows: String, mac: String, other: String): Path {
            val name = os.lowercase()
            return when {
                name.startsWith("windows") ->
                    Paths.get(env("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: "$home/AppData/Local", windows)
                name.startsWith("mac") || name.contains("darwin") ->
                    Paths.get(home, "Library", "Application Support", mac)
                else ->
                    Paths.get(env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.config", other)
            }
        }

        /**
         * Copies the config from its old place to [file] when [file] has none and the old one
         * exists. Returns whether it copied. The old file is never touched.
         */
        fun adopt(file: Path, legacy: Path?): Boolean {
            if (legacy == null || Files.exists(file) || !Files.isRegularFile(legacy)) return false
            return runCatching {
                val dir = file.toAbsolutePath().parent
                Files.createDirectories(dir)
                val tmp = dir.resolve(file.fileName.toString() + ".part")
                Files.copy(legacy, tmp, StandardCopyOption.REPLACE_EXISTING)
                Files.move(tmp, file)
                true
            }.getOrDefault(false)
        }
    }
}
