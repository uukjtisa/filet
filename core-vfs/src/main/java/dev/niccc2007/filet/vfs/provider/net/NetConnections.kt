package dev.niccc2007.filet.vfs.provider.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class NetProtocol(val scheme: String, val defaultPort: Int, val label: String) {
    SMB("smb", 445, "SMB / Windows share"),
    SFTP("sftp", 22, "SFTP"),
    FTP("ftp", 21, "FTP"),
    WEBDAV("dav", 80, "WebDAV"),
}

/**
 * A saved remote.
 *
 * [id] is what appears in a VPath (`smb:///<id>/Documents/notes.txt`) rather than the host,
 * so renaming a server or changing its address does not invalidate every bookmark and
 * shortcut that points into it.
 */
data class NetConnection(
    val id: String,
    val protocol: NetProtocol,
    val label: String,
    /**
     * The address typed into the entry, and the one tried first when nothing is known to work.
     *
     * Kept as a single field rather than folded into [altHosts] so every existing caller keeps
     * working: this is still "the address of this remote" for anything that only needs one.
     */
    val host: String,

    /**
     * Other ways to reach the SAME device - a hotspot address, an mDNS name, a second network.
     *
     * A device is not its IP. The tablet on home Wi-Fi and the tablet on a phone hotspot is one
     * device with two routes, and making it two saved entries duplicates the credentials, the
     * storage card and the work of setting it up again. See [Endpoints] for the ordering.
     *
     * Some of these are typed and some are learned from discovery; they are not distinguished
     * here because by the time an address is in this list it is simply a route that may work.
     */
    val altHosts: List<String> = emptyList(),

    /**
     * The address that most recently answered.
     *
     * Stored rather than held in memory so a restart does not go back to sweeping: the network
     * a device was last reached on is almost always the network it is still on.
     */
    val lastGood: String = "",

    /**
     * The advertising device's stable id, when this remote was created from a discovered host.
     *
     * The key that makes learning an address safe. Matching on the access code instead would
     * mean two shares that happen to share a code could teach each other addresses, and Filet
     * would then send credentials to whichever answered - so an empty id learns nothing.
     */
    val deviceId: String = "",
    val port: Int,
    val user: String,
    val password: String,
    /** SMB share name, or the base path for WebDAV. Unused by SFTP and FTP. */
    val share: String = "",
    val domain: String = "",
    val useTls: Boolean = false,
    val anonymous: Boolean = false,

    /**
     * The folder inside the share to open at, rather than its root.
     *
     * A NAS whose root is fifteen department folders is a share you navigate past every single
     * time. Empty means the root, which is the old behaviour.
     */
    val startPath: String = "",

    /**
     * Refuse writes to this share from inside Filet.
     *
     * Not a security control - the server decides what is really permitted, and it is the only
     * thing that can. This is a guard against the accident: a drag that lands in the wrong pane
     * on a share holding the only copy of something.
     */
    val readOnly: Boolean = false,

    /**
     * FTP passive mode.
     *
     * On by default because a phone is behind NAT essentially always, and active mode asks the
     * server to open a connection back to it - which is the thing NAT exists to prevent. The
     * switch exists because some old servers only speak active.
     */
    val passive: Boolean = true,

    /** How long to wait on a connection before giving up. */
    val timeoutSeconds: Int = 15,

    /**
     * An OpenSSH or PEM private key for SFTP, in place of a password.
     *
     * Held with the password, under the same keystore-backed encryption, because it is the
     * same kind of secret and storing it anywhere weaker would undo the point of encrypting
     * the password at all.
     */
    val privateKey: String = "",

    /** Passphrase for [privateKey], if it has one. */
    val keyPassphrase: String = "",

    /**
     * When this remote was last opened, as epoch millis. 0 means never.
     *
     * Stored so the list can be in the order somebody actually uses it. On a list of six
     * shares the one wanted is almost always the one used last, and alphabetical order puts
     * it wherever its name happens to fall.
     *
     * Written on OPEN rather than on a successful listing: opening is the intent, and a share
     * that was reached for and failed is still the one most likely to be reached for again -
     * which is exactly when somebody is trying to fix it.
     */
    val lastUsedAt: Long = 0L,

    /**
     * Keep an index of this share's names, so a search can find them without walking it live.
     *
     * Off by default, for every share, always - SEARCH.md §13.6. Walking a 222 GB share per
     * keystroke is hopeless, so somebody who searches one NAS daily can pay for it once; nobody
     * else pays at all. Names, sizes and dates only: nothing is opened, hashed or thumbnailed,
     * and nothing watches the share for changes - the index is as fresh as its last pass.
     */
    val indexed: Boolean = false,
)

/**
 * Saved remotes and their credentials.
 *
 * Passwords are encrypted with an **AES-GCM key held in the Android keystore**, so what lands
 * in shared preferences is ciphertext and the key itself is not extractable from the device.
 * Storing them in plaintext would be the single worst decision in this file, and "it is app-
 * private storage" stops being true the moment the device is rooted - which, for this app's
 * audience, is often.
 *
 * This is not a secret manager. It protects against casual disclosure, not against an
 * attacker who already has code execution as this app.
 */
class NetConnections(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("filet-net", Context.MODE_PRIVATE)

    fun all(): List<NetConnection> {
        val raw = sp.getString(KEY, null) ?: return emptyList()
        // the list of drives. guard it with your life
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> fromJson(arr.getJSONObject(i)) }
        }.getOrElse { emptyList() }
    }

    fun byId(id: String): NetConnection? = trying[id] ?: all().firstOrNull { it.id == id }

    /**
     * Remotes being tried from the add form before they are saved, by id.
     *
     * The form's Test opens the place through the same providers a saved one uses, so a green
     * test means opening it will work; the providers find a remote by id, so the one being tried
     * is held here for the length of the test. Never in [all]: it draws no drive card, and
     * nothing learned while trying it ([noteGood], [noteShareId]) is written to the store.
     */
    private val trying = java.util.concurrent.ConcurrentHashMap<String, NetConnection>()

    /** Hold [c] for a test. It answers [byId] until [endTry]. */
    fun tryOut(c: NetConnection) {
        trying[c.id] = c
    }

    /** Let a tried remote go, and close what was opened for it. */
    fun endTry(id: String) {
        if (trying.remove(id) != null) changed(id)
    }

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(String) -> Unit>()

    /**
     * Run [f] with a remote's id whenever what is dialled for it changes or it goes: an edit, a
     * forget, an import, the end of a try. Providers that hold a session open drop it here, so
     * an edited password is used on the next open. Bug identified here: nothing dropped them, and
     * an SMB or SFTP remote kept its old sign-in until the app was restarted.
     */
    fun whenChanged(f: (id: String) -> Unit) {
        listeners += f
    }

    private fun changed(id: String) {
        for (f in listeners) runCatching { f(id) }
    }

    /** Whether [a] and [b] dial the same way: what is learned while using a remote does not count. */
    private fun sameDial(a: NetConnection, b: NetConnection): Boolean =
        a.copy(lastGood = "", lastUsedAt = 0L, altHosts = emptyList()) ==
            b.copy(lastGood = "", lastUsedAt = 0L, altHosts = emptyList())

    /**
     * Addresses to try for [c], best first. See [Endpoints] for the ordering.
     */
    fun candidates(c: NetConnection): List<String> =
        Endpoints.dialable(Endpoints.ordered(c.host, c.altHosts, c.lastGood.takeIf { it.isNotBlank() }))

    /**
     * Remember that [host] answered.
     *
     * Written only when it CHANGES. A remote in steady use would otherwise rewrite the whole
     * connection store on every request, encrypting each password again on the way through.
     */
    fun noteGood(id: String, host: String) {
        trying[id]?.let { t -> trying[id] = t.copy(lastGood = host); return }
        val c = byId(id) ?: return
        if (c.lastGood.equals(host, ignoreCase = true)) return
        save(c.copy(lastGood = host))
    }

    /**
     * Which share of a Filet phone a saved remote is, as that phone numbers its shares
     * (`DavDiscovery.ATTR_SHARE`), learned from the phone's own replies to this remote.
     *
     * Kept beside the connections rather than in them: it is not part of what the remote IS (its
     * code is), so it needs no identity rule and no place in an export, and a value lost is only
     * learned again on the next reply. Written only when it changes.
     */
    fun shareIdOf(id: String): String = sp.getString(SHARE_IDS_PREFIX + id, null).orEmpty()

    fun noteShareId(id: String, shareId: String) {
        if (trying.containsKey(id)) return
        if (shareId.isBlank() || shareIdOf(id) == shareId) return
        sp.edit().putString(SHARE_IDS_PREFIX + id, shareId).apply()
    }

    /**
     * Record an address discovered for [id], if it is genuinely new.
     *
     * @return true when something was learned, which is also the signal not to write on every
     *   repeat sighting - discovery repeats constantly by design.
     */
    /**
     * Teach every remote that belongs to [deviceId] about an address it was seen at.
     *
     * @return true when anything was written, which is the signal not to act on the constant
     *   repeat sightings discovery produces by design.
     *
     * A blank [deviceId] learns nothing. An address is a place credentials get sent, so it is
     * added only when the far end proved which device it is.
     */
    fun learnForDevice(deviceId: String, host: String): Boolean {
        if (deviceId.isBlank() || host.isBlank()) return false
        var changed = false
        for (c in all()) {
            if (!c.deviceId.equals(deviceId, ignoreCase = true)) continue
            if (learnAddress(c.id, host)) changed = true
        }
        return changed
    }

    fun learnAddress(id: String, host: String): Boolean {
        val c = byId(id) ?: return false
        val known = listOf(c.host) + c.altHosts
        val grown = Endpoints.learn(known, host, keep = c.lastGood) ?: return false
        save(c.copy(altHosts = grown.drop(1)))
        return true
    }

    /** The fields [Sightings] compares a discovered host against. */
    private fun NetConnection.forMatching() =
        Sightings.Saved(id, deviceId, host, altHosts, port, shareIdOf(id))

    /**
     * Write whatever a discovered host teaches the saved remotes.
     *
     * The whole of the learning behaviour, in one call, so the screen that sees a sighting does
     * not also decide what it means. [Sightings] holds the decision and its test.
     *
     * @return true when anything was written, which is the signal to redraw. Almost always
     *   false: discovery re-announces every few seconds by design, and a write per packet
     *   re-encrypts every stored password on the way through.
     */
    fun learnFrom(seen: Sightings.Seen): Boolean {
        val learnings = Sightings.learningsFor(all().map { it.forMatching() }, seen)
        var changed = false
        for (l in learnings) {
            val c = byId(l.connectionId) ?: continue
            when (l) {
                is Sightings.Learning.Address -> if (learnAddress(c.id, l.host)) changed = true
                is Sightings.Learning.DeviceId -> {
                    save(c.copy(deviceId = l.deviceId))
                    changed = true
                }
            }
        }
        return changed
    }

    /** The saved remote a discovered host already is, or null when it is genuinely new. */
    fun savedFor(seen: Sightings.Seen): NetConnection? =
        Sightings.savedFor(all().map { it.forMatching() }, seen)?.let { byId(it) }

    /**
     * Attach a discovered host to a saved remote because the person said so.
     *
     * The escape hatch for the one case automatic learning cannot reach: an entry that has no
     * device id AND whose address has already changed has nothing left to match on, so it is
     * stranded - every entry saved before ids existed is one network change away from this. One
     * tap fixes it permanently, because from then on the entry has the id and follows the device
     * by itself.
     *
     * Trusted because it is an assertion, not an inference. It writes the id and the address
     * together; a link that only learned the address would be stranded again next time.
     */
    fun link(id: String, seen: Sightings.Seen): Boolean {
        val c = byId(id) ?: return false
        val known = listOf(c.host) + c.altHosts
        val grown = Endpoints.learn(known, seen.host)
        val next = c.copy(
            deviceId = seen.deviceId.ifBlank { c.deviceId },
            altHosts = grown?.drop(1) ?: c.altHosts,
        )
        if (next == c) return false
        save(next)
        return true
    }

    /**
     * Told the volume uuid of a share whose stored rows have just become wrong or unwanted:
     * the share was deleted, an edit changed what its paths mean, or indexing was switched off.
     * FiletApp points it at the index's sweep. Here, at the one place every save and delete
     * passes through, so no caller can forget it - `delete` used to rewrite the list and
     * nothing else, and every removed share left its rows behind (SEARCH.md §13.7).
     */
    var onRowsLost: (volumeUuid: String) -> Unit = {}

    fun save(connection: NetConnection) {
        val before = all()
        val old = before.firstOrNull { it.id == connection.id }
        write(before.filterNot { it.id == connection.id } + connection)
        if (old != null && RemoteIdentity.rowsLost(old, connection)) {
            onRowsLost(RemoteIdentity.volumeUuid(old))
        }
        if (old != null && !sameDial(old, connection)) changed(connection.id)
    }

    fun delete(id: String) {
        val before = all()
        val gone = before.firstOrNull { it.id == id }
        write(before.filterNot { it.id == id })
        if (gone != null) onRowsLost(RemoteIdentity.volumeUuid(gone))
        if (gone != null) changed(id)
    }

    fun newId(): String = "n" + System.currentTimeMillis().toString(36)

    /**
     * Every connection in PLAIN form, for carrying to another phone.
     *
     * The stored form cannot be carried. Passwords here are encrypted with an AES-GCM key
     * held in the Android keystore, and that key never leaves the device - so copying
     * `filet-net.xml` to a second phone moves ciphertext nobody can decrypt. Transferring a
     * usable password means moving the plaintext, which is why this is a separate method
     * with `plainSecrets` on it rather than something `all()` does quietly.
     *
     * @param plainSecrets true writes the real passwords and keys into the result. The caller
     *   is responsible for having asked; nothing here warns, because by this point the
     *   decision has been made.
     */
    fun exportAll(plainSecrets: Boolean): List<JSONObject> = all().map { c ->
        toJson(if (plainSecrets) c else c.copy(password = "", privateKey = "", keyPassphrase = ""))
            .also { o ->
                // Written back in plain, replacing what `toJson` just encrypted under THIS
                // phone's key. A re-encrypted blob is useless on the other side.
                o.put("password", if (plainSecrets) c.password else "")
                o.put("privateKey", if (plainSecrets) c.privateKey else "")
                o.put("keyPassphrase", if (plainSecrets) c.keyPassphrase else "")
            }
    }

    /**
     * Take connections from another phone, re-encrypting their secrets under this one's key.
     *
     * Matched by id: an entry already here is replaced rather than duplicated, because the id
     * is what paths already saved in bookmarks point at. Returns how many
     * were written.
     */
    fun importAll(entries: List<JSONObject>): Int {
        var n = 0
        val before = all().associateBy { it.id }
        val merged = before.toMutableMap()
        for (o in entries) {
            // `fromJson` would try to DECRYPT fields that arrived in plain, so the secrets are
            // lifted out first and put back on the parsed object.
            val plainPassword = o.optString("password")
            val plainKey = o.optString("privateKey")
            val plainPassphrase = o.optString("keyPassphrase")
            val stripped = JSONObject(o.toString()).apply {
                put("password", "")
                put("privateKey", "")
                put("keyPassphrase", "")
            }
            val parsed = fromJson(stripped) ?: continue
            merged[parsed.id] = parsed.copy(
                password = plainPassword,
                privateKey = plainKey,
                keyPassphrase = plainPassphrase,
            )
            n++
        }
        write(merged.values.toList())
        // An imported entry that replaced a saved one is an edit like any other, and can
        // change what the saved one's rows mean.
        for ((id, old) in before) {
            val now = merged[id] ?: continue
            if (RemoteIdentity.rowsLost(old, now)) onRowsLost(RemoteIdentity.volumeUuid(old))
            if (!sameDial(old, now)) changed(id)
        }
        return n
    }

    private fun write(list: List<NetConnection>) {
        val raw = sp.getString(KEY, null)
        val edit = sp.edit()
        // A list that can't be read at all reads as none, and the next save would be the end of it.
        if (raw != null && !NetConnectionJson.readable(raw)) edit.putString(KEY_UNREAD, raw)
        edit.putString(KEY, NetConnectionJson.store(raw, list, ::encrypt, ::opened) { id, field -> "$id/$field" in unopened }).apply()
    }

    // For an export, which seals nothing of its own: see exportAll.
    private fun toJson(c: NetConnection) = NetConnectionJson.encode(c, ::encrypt)

    private fun fromJson(o: JSONObject): NetConnection? {
        val id = o.optString("id")
        return NetConnectionJson.decode(o, ::opened) { field, opened -> if (opened) unopened -= "$id/$field" else unopened += "$id/$field" }
    }

    /**
     * The secrets the key store didn't open when they were last read, as id/field. Each reads as empty in its
     * [NetConnection], and empty is also what a cleared password is: this is what tells the two apart.
     */
    private val unopened: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // ── crypto ──

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            // The IV is generated per encryption and stored with the ciphertext. Reusing one
            // with GCM is catastrophic, so it is never derived or fixed.
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(body, Base64.NO_WRAP)
        }.getOrDefault("")
    }

    private fun decrypt(stored: String): String = opened(stored).orEmpty()

    /** [stored] opened, or null when the key store wouldn't. */
    private fun opened(stored: String): String? {
        if (stored.isEmpty()) return ""
        return runCatching {
            val (ivB64, bodyB64) = stored.split(":", limit = 2)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(bodyB64, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        const val KEY = "connections"
        const val KEY_UNREAD = "connections.unread"
        const val SHARE_IDS_PREFIX = "shareId."
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "filet-net-secrets"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

/**
 * Splits `scheme:///<connectionId>/remote/path` into its two halves.
 *
 * The connection id is the first segment, so every network provider shares one addressing
 * rule and a VPath stays a plain string.
 */
internal fun splitNetPath(path: dev.niccc2007.filet.vfs.VPath): Pair<String, String> {
    val segs = path.segments
    if (segs.isEmpty()) return "" to "/"
    val id = segs[0]
    val rest = segs.drop(1).joinToString("/")
    return id to "/$rest"
}

internal fun netPath(scheme: String, id: String, remote: String): dev.niccc2007.filet.vfs.VPath =
    dev.niccc2007.filet.vfs.VPath.of(scheme, "/$id/${remote.trimStart('/')}")

/**
 * The stored form of a [NetConnection], with the secrets sealed by whoever calls it.
 *
 * Separate from [NetConnections] so the shape can be tested on the JVM: the store itself needs
 * the Android keystore, but every field that can be lost on a round trip is lost here, and a
 * field written and never read back - the opt-in, say - fails nothing and is simply forgotten
 * on the next launch.
 */
object NetConnectionJson {
    private val SECRETS = listOf<Pair<String, (NetConnection) -> String>>(
        "password" to { it.password }, "privateKey" to { it.privateKey }, "keyPassphrase" to { it.keyPassphrase },
    )

    private fun objects(raw: String): List<JSONObject> = JSONArray(raw).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    fun readable(raw: String): Boolean = runCatching { objects(raw) }.isSuccess

    /**
     * The list to save as [now], over the one stored as [raw]. What this Filet can't read stays word for word,
     * and so does whatever it doesn't know about a remote it can.
     *
     * Bug identified here: the whole list was written afresh from what had been read of it. A remote of a
     * kind this version doesn't know, saved by a newer one, was gone at the next save, its sign-in with it.
     * And a key store that failed for a moment read every password as empty, which was then saved.
     *
     * A secret's stored text is only ever replaced by another that was really sealed, or by nothing where it
     * was really cleared. Each use of the key store can fail by itself, so none is taken as the answer to
     * another: [unopened] says whether an empty one in [now] is empty because it couldn't be read.
     */
    fun store(
        raw: String?,
        now: List<NetConnection>,
        seal: (String) -> String,
        open: (String) -> String?,
        unopened: (id: String, field: String) -> Boolean = { _, _ -> false },
    ): String {
        val stored = raw?.let { runCatching { objects(it) }.getOrNull() }.orEmpty()
        val byId = stored.associateBy { it.optString("id") }
        val out = JSONArray()
        for (c in now) {
            val fresh = encode(c, seal)
            val was = byId[c.id]
            if (was != null) {
                for ((name, of) in SECRETS) {
                    val text = was.optString(name)
                    if (text.isEmpty()) continue
                    val plain = of(c)
                    val keep = if (plain.isEmpty()) unopened(c.id, name) else fresh.optString(name).isEmpty() || open(text) == plain
                    if (keep) fresh.put(name, text)
                }
                for (key in was.keys()) if (!fresh.has(key)) fresh.put(key, was.get(key))
            }
            out.put(fresh)
        }
        val kept = now.mapTo(HashSet()) { it.id }
        for (o in stored) if (o.optString("id") !in kept && decode(o, { "" }) == null) out.put(o)
        return out.toString()
    }

    fun encode(c: NetConnection, seal: (String) -> String): JSONObject = JSONObject().apply {
        put("id", c.id)
        put("protocol", c.protocol.name)
        put("label", c.label)
        put("host", c.host)
        put("altHosts", org.json.JSONArray(c.altHosts))
        put("lastGood", c.lastGood)
        put("deviceId", c.deviceId)
        put("port", c.port)
        put("user", c.user)
        put("password", seal(c.password))
        put("share", c.share)
        put("domain", c.domain)
        put("tls", c.useTls)
        put("anon", c.anonymous)
        put("startPath", c.startPath)
        put("readOnly", c.readOnly)
        put("passive", c.passive)
        put("timeout", c.timeoutSeconds)
        // The key is a secret of the same kind as the password and gets the same treatment.
        put("privateKey", seal(c.privateKey))
        put("keyPassphrase", seal(c.keyPassphrase))
        put("lastUsedAt", c.lastUsedAt)
        put("indexed", c.indexed)
    }

    /** @param told each secret's field, and whether it could be opened. One that couldn't reads as empty. */
    fun decode(o: JSONObject, open: (String) -> String?, told: (field: String, opened: Boolean) -> Unit = { _, _ -> }): NetConnection? = runCatching {
        fun secret(field: String): String {
            val plain = open(o.optString(field))
            told(field, plain != null)
            return plain.orEmpty()
        }
        NetConnection(
            id = o.getString("id"),
            protocol = NetProtocol.valueOf(o.getString("protocol")),
            label = o.optString("label"),
            host = o.optString("host"),
            altHosts = o.optJSONArray("altHosts")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty(),
            lastGood = o.optString("lastGood"),
            deviceId = o.optString("deviceId"),
            port = o.optInt("port"),
            user = o.optString("user"),
            password = secret("password"),
            share = o.optString("share"),
            domain = o.optString("domain"),
            useTls = o.optBoolean("tls"),
            anonymous = o.optBoolean("anon"),
            startPath = o.optString("startPath"),
            readOnly = o.optBoolean("readOnly"),
            // Defaulted true rather than false: a connection saved before this field existed
            // was passive, and reading a missing boolean as false would silently switch every
            // one of them to active mode on the next launch.
            passive = o.optBoolean("passive", true),
            timeoutSeconds = o.optInt("timeout", 15).coerceIn(3, 120),
            privateKey = secret("privateKey"),
            keyPassphrase = secret("keyPassphrase"),
            lastUsedAt = o.optLong("lastUsedAt"),
            // Absent on everything saved before the opt-in existed, and absent means off.
            indexed = o.optBoolean("indexed", false),
        )
    }.getOrNull()
}
