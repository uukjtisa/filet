package dev.niccc2007.filet.script

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Where a run was started, as the history says it. */
const val RUN_FROM_LIST = "Scripts"
const val RUN_FROM_EDITOR = "Editor"

/** How a run ended, or that it has not. */
enum class RunEnd { RUNNING, DONE, FAILED, STOPPED, TIMED_OUT }

/**
 * One run of a script, as the terminal shows it and the history keeps it.
 *
 * @param scriptId the script's id when it is one of Filet's own scripts; for a file run from the
 *   editor somewhere else, its path.
 * @param from where it was started, said in the history: "Scripts" or "Editor".
 */
data class ScriptRun(
    val id: Long,
    val scriptId: String,
    val scriptName: String,
    val from: String,
    val startedAt: Long,
    val elapsedMs: Long = 0,
    val end: RunEnd = RunEnd.RUNNING,
    val error: String? = null,
    val output: String = "",
    /** The output was longer than the history keeps; only its end is here. */
    val clipped: Boolean = false,
) {
    val running: Boolean get() = end == RunEnd.RUNNING

    /** The line an error names, for the terminal's error strip. */
    val errorLine: Int? get() = error?.let { RunHistory.lineOf(it) }
}

/** The history's rules, kept apart from the file so they can be tested. Pure. */
object RunHistory {
    /** How many runs are kept. */
    const val KEEP = 50

    /** How much of a run's output is kept once it has ended: its end, which is where the answer is. */
    const val OUTPUT_KEPT = 64 * 1024

    /** [run] in front, an older entry with the same id replaced, the oldest past [KEEP] dropped. */
    fun adding(runs: List<ScriptRun>, run: ScriptRun): List<ScriptRun> =
        (listOf(kept(run)) + runs.filterNot { it.id == run.id }).take(KEEP)

    /** A finished run as the history stores it: the output's end, marked when cut. */
    fun kept(run: ScriptRun): ScriptRun =
        if (run.output.length <= OUTPUT_KEPT) run
        else run.copy(output = run.output.takeLast(OUTPUT_KEPT).substringAfter('\n'), clipped = true)

    /**
     * The line number in a Lua error, which LuaJ writes as `script:12: attempt to ...` after the
     * chunk's name (see [ScriptEngine.CHUNK]). Null when it names none, a denied path for one.
     */
    fun lineOf(error: String): Int? =
        Regex("""\b${ScriptEngine.CHUNK}"?]?:(\d+)\b""").find(error)?.groupValues?.get(1)?.toIntOrNull()

    fun toJson(runs: List<ScriptRun>): String = JSONArray().also { a ->
        for (r in runs) {
            a.put(
                JSONObject()
                    .put("id", r.id)
                    .put("script", r.scriptId)
                    .put("name", r.scriptName)
                    .put("from", r.from)
                    .put("at", r.startedAt)
                    .put("ms", r.elapsedMs)
                    .put("end", r.end.name)
                    .put("error", r.error ?: JSONObject.NULL)
                    .put("out", r.output)
                    .put("clipped", r.clipped),
            )
        }
    }.toString()

    /** Whatever can be read back; a damaged entry is skipped rather than costing the rest. */
    fun fromJson(text: String): List<ScriptRun> {
        // run history got eaten. fresh page
        val a = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                val end = RunEnd.entries.firstOrNull { it.name == o.optString("end") } ?: RunEnd.FAILED
                ScriptRun(
                    id = o.getLong("id"),
                    scriptId = o.getString("script"),
                    scriptName = o.optString("name"),
                    from = o.optString("from"),
                    startedAt = o.getLong("at"),
                    elapsedMs = o.optLong("ms"),
                    // A run saved while it was going did not end: the process did.
                    end = if (end == RunEnd.RUNNING) RunEnd.STOPPED else end,
                    error = if (o.isNull("error")) null else o.optString("error"),
                    output = o.optString("out"),
                    clipped = o.optBoolean("clipped"),
                )
            }.getOrNull()
        }
    }
}

/**
 * Every run, newest first, kept across restarts in Filet's own private storage.
 *
 * Private, not beside the scripts: the scripts folder is one a person browses, and a history
 * file in it would sit in the list of scripts looking like one. Where it is kept is AppFiles'
 * business; this is handed a way to read it and a way to write it.
 */
class ScriptRunLog(private val read: () -> String?, private val write: (String) -> Unit) {
    private val _runs = MutableStateFlow(load())
    val runs: StateFlow<List<ScriptRun>> = _runs.asStateFlow()

    private fun load(): List<ScriptRun> =
        runCatching { read()?.let { RunHistory.fromJson(it) } }.getOrNull().orEmpty()

    /** Put [run] in, or replace its earlier state. Only a run that has ended is written to disk. */
    @Synchronized
    fun put(run: ScriptRun) {
        _runs.value = RunHistory.adding(_runs.value, run)
        if (!run.running) save()
    }

    @Synchronized
    fun clear(scriptId: String? = null) {
        _runs.value = if (scriptId == null) emptyList() else _runs.value.filterNot { it.scriptId == scriptId }
        save()
    }

    fun get(id: Long): ScriptRun? = _runs.value.firstOrNull { it.id == id }

    private fun save() {
        runCatching { write(RunHistory.toJson(_runs.value.filterNot { it.running })) }
    }
}
