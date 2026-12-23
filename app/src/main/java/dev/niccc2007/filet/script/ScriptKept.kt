package dev.niccc2007.filet.script

import org.json.JSONObject
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.TwoArgFunction
import java.security.MessageDigest

/**
 * Where kept values live: one text per script, by [ScriptKept.idOf]. On the phone it is
 * `AppFiles.keptFiles`, which is where the file handles stay (rule R3); in the tests, a map.
 */
interface KeptFiles {
    /** The text kept under [id], or null when there is none. */
    fun read(id: String): String?

    /** [text] under [id], whole or not at all. */
    fun write(id: String, text: String)

    fun delete(id: String)
}

/**
 * What a script keeps between runs: `store.get` and `store.set`. The last time it ran, a counter,
 * a list of what it already handled.
 *
 * Decision: the script's own, and nothing else's. One small JSON text per script in Filet's
 * private storage, so remembering one number needs no `@write` anywhere and reaches nothing a
 * person keeps; the header has nothing to grant for it. Keyed by the script's name, which is
 * what a person knows it by: a renamed script starts again, as a new one would. Deleting a script
 * forgets what it kept ([forget]).
 *
 * Decision: read once, written once. The text is read on the first call and written when the run
 * ends, however it ends, so a script setting a counter in a loop of ten thousand writes once and
 * not ten thousand times. A run the process dies under keeps what the last finished run kept.
 *
 * @param files where the values are kept, or null where there is nowhere to keep anything: then
 *   every call says so, rather than forgetting quietly.
 */
internal class ScriptKept(private val files: KeptFiles?, script: String) {

    private val id = idOf(script)

    /** Key to the value's JSON text. Null until the first call reads what was kept. */
    private var values: LinkedHashMap<String, String>? = null
    private var dirty = false

    private fun loaded(): LinkedHashMap<String, String> {
        values?.let { return it }
        val files = files ?: throw LuaError("store is not available here")
        val read = LinkedHashMap<String, String>()
        // Unreadable is treated as empty: a script that kept nothing and one whose values were
        // lost start the same way, and neither should fail on its first line.
        runCatching {
            files.read(id)?.let { text ->
                val o = JSONObject(text)
                for (k in o.keys()) read[k] = o.getString(k)
            }
        }
        values = read
        return read
    }

    @Synchronized
    fun get(key: String): LuaValue = loaded()[key]?.let { LuaJson.decode(it) } ?: LuaValue.NIL

    /** [value] kept under [key]; nil forgets it. Anything `json.encode` can write can be kept. */
    @Synchronized
    fun set(key: String, value: LuaValue) {
        if (key.isEmpty() || key.length > KEY_CAP) throw LuaError("store.set: a key is 1 to $KEY_CAP characters")
        val map = loaded()
        if (value.isnil()) {
            if (map.remove(key) != null) dirty = true
            return
        }
        val text = try {
            LuaJson.encode(value)
        } catch (e: LuaError) {
            throw LuaError("store.set: " + (e.message ?: "cannot keep that").removePrefix("json.encode: "))
        }
        val size = map.entries.sumOf { (k, v) -> if (k == key) 0 else k.length + v.length } + key.length + text.length
        if (size > CAP) {
            throw LuaError("store.set: a script keeps up to ${CAP / 1024} KB; keep less, or write a file with fs.write")
        }
        map[key] = text
        dirty = true
    }

    /**
     * Writes what changed; a script left with nothing has nothing kept for it at all.
     * Synchronized with [set]: a run abandoned at its time limit may still be setting as it is called.
     */
    @Synchronized
    fun flush() {
        val map = values ?: return
        val files = files ?: return
        if (!dirty) return
        runCatching {
            if (map.isEmpty()) {
                files.delete(id)
            } else {
                val o = JSONObject()
                for ((k, v) in map) o.put(k, v)
                files.write(id, o.toString())
            }
            dirty = false
        }
    }

    fun library(): LuaTable {
        val t = LuaTable()
        t.set("get", object : OneArgFunction() {
            // Qualified: inside a LuaValue, a bare get or set is the value's own.
            override fun call(key: LuaValue): LuaValue = this@ScriptKept.get(key.checkjstring())
        })
        t.set("set", object : TwoArgFunction() {
            override fun call(key: LuaValue, value: LuaValue): LuaValue {
                this@ScriptKept.set(key.checkjstring(), value)
                return LuaValue.NONE
            }
        })
        return t
    }

    companion object {
        /** The most one script keeps: a list of a few thousand names, and no database. */
        const val CAP = 256 * 1024
        // 200 letters is a long name for a key
        const val KEY_CAP = 200

        /** [script]'s name hashed: 32 hex digits, so any name is a safe file name and no name reaches out. */
        fun idOf(script: String): String =
            MessageDigest.getInstance("SHA-256").digest(script.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        /** What [script] kept, gone: for a script that is deleted. */
        fun forget(files: KeptFiles, script: String) {
            // script's gone. its memories too
            runCatching { files.delete(idOf(script)) }
        }
    }
}
