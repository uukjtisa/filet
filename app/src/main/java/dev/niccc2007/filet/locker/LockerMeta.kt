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

    /** "Ask before a file leaves the Locker". On unless turned off. */
    val askToLeave: Boolean get() = o.optBoolean(ASK, true)

    /** Its files on the Share page, in the Share page's own form; null when there are none. */
    val shared: String? get() = o.optString(SHARED).takeIf { it.isNotEmpty() }

    /** Its files in fast shares, in the fast shares' own form; null when there are none. */
    val fast: String? get() = o.optString(FAST).takeIf { it.isNotEmpty() }

    fun withAskToLeave(on: Boolean): LockerMeta = copy { put(ASK, on) }

    fun withShared(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(SHARED) else put(SHARED, json) }

    fun withFast(json: String?): LockerMeta = copy { if (json.isNullOrEmpty()) remove(FAST) else put(FAST, json) }

    fun encode(): String = o.toString()

    private fun copy(change: JSONObject.() -> Unit) = LockerMeta(JSONObject(o.toString()).apply(change))

    override fun equals(other: Any?): Boolean = other is LockerMeta && other.encode() == encode()

    override fun hashCode(): Int = encode().hashCode()

    companion object {
        private const val ASK = "askToLeave"
        private const val SHARED = "shared"
        private const val FAST = "fast"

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

    init {
        scope.launch {
            vault.open.collect { open ->
                if (open) launch(lane) { _meta.value = read() } else _meta.value = LockerMeta.DEFAULT
            }
        }
    }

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
