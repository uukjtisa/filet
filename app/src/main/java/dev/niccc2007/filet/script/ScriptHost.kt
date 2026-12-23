package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What a script can ask of the app around it: the `filet` and `ui` tables.
 *
 * An interface so the engine stays testable without an Android screen: the sandbox tests run
 * with none, where every call answers "not available here" rather than pretending.
 *
 * Nothing here reaches storage. Paths it is handed have already been checked against the
 * script's grants by the engine, and a picked path is granted by the engine, not here.
 */
interface ScriptHost {
    suspend fun toast(text: String)

    /** Open a file in Filet's own viewer for it, or a folder in the focused pane. */
    suspend fun open(path: VPath)

    /** The focused pane goes to [path], a folder. */
    suspend fun go(path: VPath)

    suspend fun share(paths: List<VPath>)

    suspend fun copy(text: String)

    suspend fun refresh()

    /** The answers below wait for a person: the engine stops the clock while they do. */
    suspend fun ask(q: ScriptQuestion): ScriptAnswer
}

/** Something a running script has asked, waiting on screen for an answer. */
sealed interface ScriptQuestion {
    val script: String
    val title: String

    data class Confirm(override val script: String, override val title: String, val text: String) : ScriptQuestion

    data class Ask(override val script: String, override val title: String, val initial: String) : ScriptQuestion

    data class Choose(override val script: String, override val title: String, val options: List<String>) : ScriptQuestion

    data class Pick(override val script: String, override val title: String, val kind: PickKind) : ScriptQuestion

    /**
     * A line typed in the terminal, for `input` and `io.read`. Answered in the terminal itself when
     * one is on screen, as a script's own prompt would be anywhere else; as a card when the run has
     * no terminal showing, so a script started from a shortcut can still be answered.
     */
    data class Line(override val script: String, override val title: String) : ScriptQuestion
}

enum class PickKind { FILE, FILES, FOLDER }

sealed interface ScriptAnswer {
    data object None : ScriptAnswer
    data class Yes(val yes: Boolean) : ScriptAnswer
    data class Text(val text: String) : ScriptAnswer
    data class Index(val index: Int) : ScriptAnswer
    data class Paths(val paths: List<VPath>) : ScriptAnswer
}

/**
 * The one question on screen, and the way its answer gets back to the script that is waiting.
 *
 * One at a time: a script is a single thread, so it cannot ask twice at once, and only one
 * script runs at a time.
 */
class ScriptQuestions {
    private class Live(val q: ScriptQuestion, val answer: CompletableDeferred<ScriptAnswer>)

    private val _now = MutableStateFlow<Live?>(null)
    private val _shown = MutableStateFlow<ScriptQuestion?>(null)
    val shown: StateFlow<ScriptQuestion?> = _shown.asStateFlow()

    /**
     * How many terminals are on screen. A [ScriptQuestion.Line] is typed into one of them while
     * there is one, and asked on a card when there is none.
     */
    private val _terminals = MutableStateFlow(0)
    val terminals: StateFlow<Int> = _terminals.asStateFlow()

    /** A terminal came on screen; the returned function is called when it leaves. */
    fun terminalShown(): () -> Unit {
        _terminals.update { it + 1 }
        var gone = false
        return { if (!gone) { gone = true; _terminals.update { it - 1 } } }
    }

    suspend fun ask(q: ScriptQuestion): ScriptAnswer {
        val live = Live(q, CompletableDeferred())
        _now.value = live
        _shown.value = q
        return try {
            live.answer.await()
        } finally {
            if (_now.value === live) {
                _now.value = null
                _shown.value = null
            }
        }
    }

    fun answer(a: ScriptAnswer) {
        // nobody's running. who said that
        val live = _now.value ?: return
        _now.value = null
        _shown.value = null
        live.answer.complete(a)
    }
}
