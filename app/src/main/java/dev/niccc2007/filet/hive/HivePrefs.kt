package dev.niccc2007.filet.hive

import dev.niccc2007.filet.home.MediaCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The lists another device's files can be shown in: New files, and each category. */
enum class HiveList(val category: MediaCategory?) {
    NEW(null),
    IMAGES(MediaCategory.IMAGES),
    VIDEOS(MediaCategory.VIDEOS),
    AUDIO(MediaCategory.AUDIO),
    DOCUMENTS(MediaCategory.DOCUMENTS),
    ARCHIVES(MediaCategory.ARCHIVES),
    APPS(MediaCategory.APPS);

    val label: String get() = category?.label ?: "New files"

    companion object {
        fun of(category: MediaCategory): HiveList = entries.first { it.category == category }
    }
}

/** What is chosen for each saved Filet: which lists its files are in, and whether a copy of its names is kept. */
class HivePrefs(private val read: () -> String?, private val write: (String?) -> Unit) {
    data class Of(val lists: Set<HiveList> = DEFAULT, val off: Boolean = false)

    private val _all = MutableStateFlow(decode(read()))
    val all: StateFlow<Map<String, Of>> = _all.asStateFlow()

    private val _off = MutableStateFlow(offs())

    /** The places whose copy was deleted by hand: none is made again until one is asked for. */
    val off: StateFlow<Set<String>> = _off.asStateFlow()

    fun shownIn(id: String): Set<HiveList> = _all.value[id]?.lists ?: DEFAULT

    fun toggle(id: String, list: HiveList) = change(id) { it.copy(lists = if (list in it.lists) it.lists - list else it.lists + list) }

    fun setOff(id: String, off: Boolean) = change(id) { it.copy(off = off) }

    /** Only the places in [ids] are Filet's still. */
    fun keepOnly(ids: Set<String>) {
        if (_all.value.keys.all { it in ids }) return
        put(_all.value.filterKeys { it in ids })
    }

    private fun change(id: String, how: (Of) -> Of) = put(_all.value + (id to how(_all.value[id] ?: Of())))

    @Synchronized
    private fun put(m: Map<String, Of>) {
        val kept = m.filterValues { it != Of() }
        _all.value = kept
        _off.value = offs()
        write(if (kept.isEmpty()) null else encode(kept))
    }

    private fun offs() = _all.value.filterValues { it.off }.keys

    companion object {
        const val KEY = "hive.places"

        /** What arrives anywhere is new everywhere; ten years of another phone's photos among one's own is asked for. */
        val DEFAULT = setOf(HiveList.NEW)

        fun encode(m: Map<String, Of>): String = JSONObject().apply {
            for ((id, o) in m) put(id, JSONObject().put("in", JSONArray(o.lists.map { it.name })).put("off", o.off))
        }.toString()

        /** A list this version doesn't know is left out, and rubbish is nothing chosen. */
        fun decode(raw: String?): Map<String, Of> = runCatching {
            val o = JSONObject(raw.orEmpty())
            o.keys().asSequence().associateWith { id ->
                val one = o.getJSONObject(id)
                val names = one.optJSONArray("in")
                val lists = if (names == null) DEFAULT else (0 until names.length()).mapNotNull { i -> HiveList.entries.firstOrNull { it.name == names.optString(i) } }.toSet()
                Of(lists, one.optBoolean("off", false))
            }
        }.getOrDefault(emptyMap())
    }
}
