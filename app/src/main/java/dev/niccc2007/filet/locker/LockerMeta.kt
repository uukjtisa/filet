package dev.niccc2007.filet.locker

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The Locker's own record, sealed inside it ([LockerVault.readMeta]): what is set for this Locker
 * alone, and which of its files are on the Share page. Nothing in it is in Filet's plain settings.
 *
 * Decision: sealed in the Locker rather than kept in Filet's settings. Its Share-page list names
 * Locker files, which plain settings must never hold; and each Locker keeps its own settings, so
 * a second Locker, or a backup opened as one, brings its own.
 *
 * Keys it does not know are kept as they were, so a record written by a later Filet survives
 * being saved by this one.
 */
class LockerMeta private constructor(private val o: JSONObject) {

    /** A Locker's lock rules and Keep unlocked. The defaults are what Filet always had. */
    data class Rules(
        val lockOnLeave: Boolean = true,
        val lockInBackground: Boolean = true,
        val blockScreens: Boolean = true,
        val holdMode: HoldMode = HoldMode.IN_FILET,
        val holdMs: Long = HOLD_MS,
    ) {
        companion object {
            // fifteen minutes. then the door shuts
            const val HOLD_MS = 15 * 60_000L
        }
    }

    /** "Ask before a file leaves the Locker". On unless turned off. */
    val askToLeave: Boolean get() = o.optBoolean(ASK, true)

    /** Its files on the Share page, in the Share page's own form; null when there are none. */
    val shared: String? get() = o.optString(SHARED).takeIf { it.isNotEmpty() }

    /** Its files in fast shares, in the fast shares' own form; null when there are none. */
    val fast: String? get() = o.optString(FAST).takeIf { it.isNotEmpty() }

    fun withAskToLeave(on: Boolean): LockerMeta = copy { put(ASK, on) }

    /** What a delete in this Locker does: ask each time, or its remembered choice. */
    enum class WhenDeleting { ASK, TO_BIN, FOR_GOOD }

    /** "When deleting": [WhenDeleting.ASK] until a choice is remembered. */
    val whenDeleting: WhenDeleting get() = WhenDeleting.entries.firstOrNull { it.name == o.optString(DELETING) } ?: WhenDeleting.ASK

    fun withWhenDeleting(w: WhenDeleting): LockerMeta = copy { if (w == WhenDeleting.ASK) remove(DELETING) else put(DELETING, w.name) }

    /** "Ask for the password before deleting". Off unless turned on. */
    val passwordToDelete: Boolean get() = o.optBoolean(DELETE_PASSWORD, false)

    fun withPasswordToDelete(on: Boolean): LockerMeta = copy { put(DELETE_PASSWORD, on) }

    /**
     * Its lock rules and Keep unlocked: this Locker's alone ("everything its own"), read when it
     * opens. A Locker whose record has none yet has the defaults, which were Filet's.
     */
    val rules: Rules get() = o.optJSONObject(RULES)?.let { r ->
        Rules(
            lockOnLeave = r.optBoolean("leave", true),
            lockInBackground = r.optBoolean("background", true),
            blockScreens = r.optBoolean("screens", true),
            holdMode = HoldMode.entries.firstOrNull { it.name == r.optString("holdMode") } ?: HoldMode.IN_FILET,
            holdMs = r.optLong("holdMs", Rules.HOLD_MS).coerceAtLeast(1_000L),
        )
    } ?: Rules()

    /** Whether [rules] were ever written, which the first Locker's move off Filet's settings asks. */
    val hasRules: Boolean get() = o.has(RULES)

    fun withRules(r: Rules): LockerMeta = copy {
        put(RULES, JSONObject().put("leave", r.lockOnLeave).put("background", r.lockInBackground)
            .put("screens", r.blockScreens).put("holdMode", r.holdMode.name).put("holdMs", r.holdMs))
    }

    /**
     * How its folders are shown (Show as, Sort, Disk map, hidden files), in the pane's own form:
     * its own, apart from the rest of Filet's and from every other Locker's. Null for Filet's defaults.
     */
    val view: String? get() = o.optString(VIEW).takeIf { it.isNotEmpty() }

    fun withView(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(VIEW) else put(VIEW, json) }

    /**
     * How its Home is laid out ([LockerHomeLayout]: the cards' order, the ones taken off, the
     * folded ones, how many new files show), its own and sealed, so a backup carries it. Null for
     * the default Home.
     */
    val home: String? get() = o.optString(HOME).takeIf { it.isNotEmpty() }

    fun withHome(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(HOME) else put(HOME, json) }

    /**
     * Its name, sealed: what a backup of it is called again when it is added as a Locker. The name
     * on this phone is kept with the drive names ([LockerRoster]); this copy rides inside the
     * record, so a zip program looking at the backup sees no name.
     */
    val name: String? get() = LockerRoster.clean(o.optString(NAME))

    fun withName(name: String?): LockerMeta = copy { if (name == null) remove(NAME) else put(NAME, name) }

    /**
     * The record as a Locker added from a backup starts with: its Share-page and fast-share
     * entries left behind (their links and counts belonged to the phone that made them).
     */
    fun forAdded(): LockerMeta = copy { remove(SHARED); remove(FAST) }

    /**
     * The record with every Locker path in its share entries in the form they have since there
     * could be several Lockers (`locker:///<id>/...`). Done once: the record then carries [VERSION],
     * so a path already moved is never moved again, even one whose first folder is called "main".
     */
    fun upgraded(id: String): LockerMeta {
        if (o.optInt(V, 1) >= VERSION) return this
        return copy {
            for (k in listOf(SHARED, FAST)) {
                val text = optString(k).takeIf { it.isNotEmpty() } ?: continue
                put(k, rewrite(text) { LockerPaths.upgradedRaw(it, id) })
            }
            put(V, VERSION)
        }
    }

    fun withShared(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(SHARED) else put(SHARED, json) }

    fun withFast(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(FAST) else put(FAST, json) }

    fun encode(): String = o.toString()

    private fun copy(change: JSONObject.() -> Unit) = LockerMeta(JSONObject(o.toString()).apply(change))

    override fun equals(other: Any?): Boolean = other is LockerMeta && other.encode() == encode()

    override fun hashCode(): Int = encode().hashCode()

    companion object {
        private const val ASK = "askToLeave"
        private const val DELETING = "whenDeleting"
        private const val DELETE_PASSWORD = "passwordToDelete"
        private const val SHARED = "shared"
        private const val FAST = "fast"
        private const val RULES = "rules"
        private const val VIEW = "view"
        private const val HOME = "home"
        private const val NAME = "name"
        private const val V = "v"

        /** Version 2: Locker paths carry the Locker's id. */
        const val VERSION = 2

        /**
         * [json] with every string in it passed through [map]: the share entries are the Share
         * page's own form, so they are walked rather than matched as text (a slash in them may be
         * written escaped). Text that doesn't read as JSON is kept as it was.
         */
        internal fun rewrite(json: String, map: (String) -> String): String {
            fun walk(x: Any?): Any? = when (x) {
                is JSONObject -> JSONObject().also { out -> x.keys().forEach { k -> out.put(k, walk(x.get(k))) } }
                is org.json.JSONArray -> org.json.JSONArray().also { out -> for (i in 0 until x.length()) out.put(walk(x.get(i))) }
                is String -> map(x)
                else -> x
            }
            return runCatching { walk(org.json.JSONTokener(json).nextValue()).toString() }.getOrDefault(json)
        }

        /** The record in [text]; the defaults when there is none or it does not read. */
        fun decode(text: String?): LockerMeta =
            LockerMeta(text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject())

        val DEFAULT: LockerMeta get() = decode(null)
    }
}

/**
 * The open Locker's record, read when it opens and written through as it changes. While it is
 * locked [meta] holds the defaults, and nothing is written: the record is sealed under the key.
 *
 * Decision: every load and every change runs on one lane, in order, each change reading the
 * sealed record afresh. Two things change it (a switch here, the Share page's list), and a change
 * made from a copy that had not loaded yet would otherwise put the defaults back over the other.
 */
class LockerMetaStore(private val vault: LockerVault, private val scope: CoroutineScope) {

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val lane = Dispatchers.IO.limitedParallelism(1)

    private val _meta = MutableStateFlow(LockerMeta.DEFAULT)
    val meta: StateFlow<LockerMeta> = _meta.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /**
     * Whether [meta] is this open's record, read. False while locked and in the moment after an
     * open before the read lands, when [meta] is only the defaults: a setting is not to be taken
     * from it then.
     */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch {
            vault.open.collect { open ->
                if (open) {
                    launch(lane) {
                        _meta.value = read()
                        _loaded.value = vault.open.value
                    }
                } else {
                    _loaded.value = false
                    _meta.value = LockerMeta.DEFAULT
                }
            }
        }
    }

    // no meta? then act like it's new
    private fun read(): LockerMeta = LockerMeta.decode(runCatching { vault.readMeta() }.getOrNull())

    /**
     * Changes the record and seals it, in order after every change before it. False while locked,
     * when nothing can be written. [then] runs on the lane once it is sealed.
     */
    fun change(then: (LockerMeta) -> Unit = {}, block: (LockerMeta) -> LockerMeta): Boolean {
        if (!vault.open.value) return false
        scope.launch(lane) {
            if (!vault.open.value) return@launch
            val before = read()
            val after = block(before)
            if (after != before) runCatching { vault.writeMeta(after.encode()) }.onFailure { return@launch }
            if (vault.open.value) _meta.value = after
            then(after)
        }
        return true
    }
}
