package dev.niccc2007.filet.stage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where Stages are kept: one file per Stage, by its id. An interface so the store is a test with
 * no files at all; the app's own is `AppFiles.stageFiles`, the one bridge to storage (rule R3).
 */
interface StageFiles {
    /** The ids of every Stage kept. */
    fun ids(): List<String>

    /** The text kept for [id], or null when there is none. */
    fun read(id: String): String?

    /** Keeps [text] for [id], whole or not at all. */
    fun write(id: String, text: String)

    /** Moves [id]'s file aside as `<id>.broken.json`, so a file that cannot be read is never lost. */
    fun setAside(id: String)

    /** The files set aside, by the name they were set aside under, less `.broken.json`. */
    fun brokenIds(): List<String>

    /** Deletes a file set aside. Only ever on a person's word, from the Stages page. */
    fun dropBroken(id: String)

    fun delete(id: String)
}

/** A Stage as the Stages page lists it: read, or kept but unreadable. */
sealed interface StageEntry {
    val id: String

    data class Ok(val stage: Stage) : StageEntry {
        override val id: String get() = stage.id
    }

    /**
     * A file that could not be read. It is set aside, not deleted, and listed on every load
     * until it is deleted from the Stages page, so it cannot disappear unremarked after one look.
     */
    data class Broken(override val id: String) : StageEntry
}

/**
 * The Stages and their files. Reads and writes are blocking: callers run them off the main
 * thread. The list is newest opened first.
 */
class StageStore(private val files: StageFiles, private val now: () -> Long = System::currentTimeMillis) {

    private val _entries = MutableStateFlow<List<StageEntry>>(emptyList())
    val entries: StateFlow<List<StageEntry>> = _entries.asStateFlow()

    /** The file of each Stage as last read or written, so fields this version does not know survive. */
    private val raw = HashMap<String, JSONObject>()

    /** Reads every Stage. A file that cannot be read is set aside and listed as broken. */
    @Synchronized
    fun load(): List<StageEntry> {
        val out = ArrayList<StageEntry>()
        for (id in files.ids()) {
            val text = files.read(id) ?: continue
            val read = StageCodec.read(text)?.takeIf { it.first.id == id }
            if (read == null) {
                files.setAside(id)
            } else {
                raw[id] = read.second
                out += StageEntry.Ok(read.first)
            }
        }
        files.brokenIds().forEach { out += StageEntry.Broken(it) }
        publish(out)
        return _entries.value
    }

    fun get(id: String): Stage? = (_entries.value.firstOrNull { it.id == id } as? StageEntry.Ok)?.stage

    /** Writes [stage] and lists it. */
    @Synchronized
    fun save(stage: Stage) {
        val json = StageCodec.write(stage, raw[stage.id])
        files.write(stage.id, json.toString())
        raw[stage.id] = json
        publish(_entries.value.filterNot { it.id == stage.id } + StageEntry.Ok(stage))
    }

    /** A new, empty Stage, named the first "Stage N" free, written at once. */
    fun create(id: String): Stage {
        val t = now()
        val names = _entries.value.mapNotNull { (it as? StageEntry.Ok)?.stage?.name }
        val stage = Stage(id = id, name = StageRules.newName(names), tiles = emptyList(), created = t, opened = t)
        save(stage)
        return stage
    }

    /** [id] opened now, so it rises to the top of the page. */
    fun opened(id: String): Stage? {
        val s = get(id) ?: return null
        return s.copy(opened = now()).also { save(it) }
    }

    fun rename(id: String, name: String) {
        val s = get(id) ?: return
        val clean = name.trim()
        if (clean.isEmpty() || clean == s.name) return
        save(s.copy(name = clean))
    }

    /** A copy under [newId], named after the original, with its tiles stopped at their start. */
    fun duplicate(id: String, newId: String): Stage? {
        val s = get(id) ?: return null
        val names = _entries.value.mapNotNull { (it as? StageEntry.Ok)?.stage?.name }.toSet()
        var name = "${s.name} copy"
        var n = 2
        // copy 2 of copy of whatever
        while (name in names) name = "${s.name} copy ${n++}"
        val t = now()
        val copy = s.copy(id = newId, name = name, created = t, opened = t)
        save(copy)
        return copy
    }

    @Synchronized
    fun delete(id: String) {
        files.delete(id)
        raw.remove(id)
        publish(_entries.value.filterNot { it.id == id })
    }

    /** Deletes a file that could not be read. See [StageEntry.Broken]. */
    @Synchronized
    fun dropBroken(id: String) {
        files.dropBroken(id)
        publish(_entries.value.filterNot { it is StageEntry.Broken && it.id == id })
    }

    private fun publish(list: List<StageEntry>) {
        _entries.value = list.sortedByDescending { (it as? StageEntry.Ok)?.stage?.opened ?: Long.MIN_VALUE }
    }
}

/**
 * A Stage to and from its file. Version 1. A field that is missing reads as its default; a field
 * that is not known is kept when the file is written back, so an older Filet does not destroy what
 * a newer one wrote, on the Stage and on each tile.
 */
object StageCodec {
    const val VERSION = 1

    /** The Stage in [text] with the object it came from, or null when it cannot be read. */
    fun read(text: String): Pair<Stage, JSONObject>? = runCatching {
        val o = JSONObject(text)
        if (o.optInt("v", VERSION) > VERSION) return null
        val id = o.getString("id")
        val arr = o.optJSONArray("tiles") ?: JSONArray()
        val tiles = (0 until arr.length()).mapNotNull { i -> tile(arr.getJSONObject(i)) }
        val stage = Stage(
            id = id,
            name = o.optString("name", "Stage"),
            tiles = tiles,
            created = o.optLong("created", 0L),
            opened = o.optLong("opened", 0L),
            boardX = o.optDouble("boardX", 0.0).toFloat(),
            boardY = o.optDouble("boardY", 0.0).toFloat(),
            zoom = o.optDouble("zoom", 1.0).toFloat().coerceIn(StageRules.MIN_ZOOM, StageRules.MAX_ZOOM),
            allMuted = o.optBoolean("allMuted", false),
        )
        stage to o
    }.getOrNull()

    private fun tile(o: JSONObject): StageTile? {
        // a tile from the future. skip it
        val kind = runCatching { TileKind.valueOf(o.getString("kind")) }.getOrNull() ?: return null
        return StageTile(
            id = o.getString("id"),
            path = o.getString("path"),
            kind = kind,
            x = o.optDouble("x", 0.0).toFloat(),
            y = o.optDouble("y", 0.0).toFloat(),
            w = o.optDouble("w", 240.0).toFloat(),
            h = o.optDouble("h", 135.0).toFloat(),
            turn = o.optDouble("turn", 0.0).toFloat(),
            z = o.optInt("z", 0),
            muted = o.optBoolean("muted", false),
            volume = o.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
            loop = o.optBoolean("loop", true),
            speed = o.optDouble("speed", 1.0).toFloat(),
            fill = o.optBoolean("fill", false),
            positionMs = o.optLong("positionMs", 0L),
            playing = o.optBoolean("playing", true),
        )
    }

    /** [stage] as a file, on top of [kept] - the object last read for it - so unknown fields stay. */
    fun write(stage: Stage, kept: JSONObject?): JSONObject {
        val o = kept?.let { JSONObject(it.toString()) } ?: JSONObject()
        val keptTiles = HashMap<String, JSONObject>()
        o.optJSONArray("tiles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                t.optString("id").takeIf { it.isNotEmpty() }?.let { keptTiles[it] = t }
            }
        }
        o.put("v", VERSION)
        o.put("id", stage.id)
        o.put("name", stage.name)
        o.put("created", stage.created)
        o.put("opened", stage.opened)
        o.put("boardX", stage.boardX.toDouble())
        o.put("boardY", stage.boardY.toDouble())
        o.put("zoom", stage.zoom.toDouble())
        o.put("allMuted", stage.allMuted)
        o.put("tiles", JSONArray().apply {
            stage.tiles.forEach { t ->
                put((keptTiles[t.id] ?: JSONObject()).apply {
                    put("id", t.id)
                    put("path", t.path)
                    put("kind", t.kind.name)
                    put("x", t.x.toDouble())
                    put("y", t.y.toDouble())
                    put("w", t.w.toDouble())
                    put("h", t.h.toDouble())
                    put("turn", t.turn.toDouble())
                    put("z", t.z)
                    put("muted", t.muted)
                    put("volume", t.volume.toDouble())
                    put("loop", t.loop)
                    put("speed", t.speed.toDouble())
                    put("fill", t.fill)
                    put("positionMs", t.positionMs)
                    put("playing", t.playing)
                })
            }
        })
        return o
    }
}
