package dev.niccc2007.filet.apk

import android.graphics.Bitmap
import androidx.compose.ui.graphics.vector.ImageVector
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Jobs on apps, each shown in ONE dialogue from its question to its answer ([AppWorkDialog]): an
 * install (through Elevated access or Android's own installer, with its uninstall and going back a
 * version), Undo update, Clear data.
 *
 * Bug identified here: with Elevated access on, an install skipped Android's own install screen,
 * which had been the only thing on screen, and Filet showed nothing in its place until a two-second
 * message at the end (hidden under the APK screen besides). A press that shows nothing reads as a
 * press that did nothing. Decision: a dialogue, not a card or a second screen. It stays up while
 * the work runs, with what it is doing and a bar, and ends on the answer with the next step (Open).
 *
 * **Every job is also a row in Activity** ([JobKind.APP]), which is where a hidden one is found
 * again. The row is the one place its bytes, speed and time left are kept; the dialogue reads them
 * from there. Bug identified here: Hide left nothing on screen and nothing in Activity, so a
 * hidden install could not be looked at again, and a second one started meanwhile wrote its steps
 * over the first's.
 *
 * An install from an APK file shows on that APK's own screen, not in the dialogue ([View.inline]):
 * the screen already has the app, its version and what the install would do, so a dialogue over it
 * said the same things twice.
 */
class AppWork(
    private val ledger: JobLedger,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {

    enum class Kind(val icon: ImageVector) { INSTALL(FiletIcons.Apk), UNDO(FiletIcons.Undo), CLEAR(FiletIcons.Delete) }

    /** The app a job is about. [was] and [now] are versions: the one installed, the one it goes to. */
    data class App(val label: String, val icon: Bitmap? = null, val was: String? = null, val now: String? = null, val size: String? = null)

    /** How the job is done, in the strip under the app: what the dialogue says and which colours it wears. */
    enum class Strip(val words: String) {
        /** Through Elevated access: the accent edge and tag. Nothing else wears them. */
        ELEVATED("Elevated access"),
        INSTALLER("Android's installer"),

        /** The installed app is signed with another key. A warning, since it asks to delete data. */
        SIGNATURE("Another signature"),

        /** Turned down before anything ran: this phone can't run it. */
        CHECKED("Checked before anything ran"),
    }

    sealed interface Stage {
        /** A question first: going back a version, Undo update, Clear data. */
        data class Ask(
            val body: String,
            val warn: String?,
            val confirm: String,
            val danger: Boolean,
            /** The ways it can be done, where there is more than one; the rest of this is the words of the [picked] one. */
            val choices: List<Choice> = emptyList(),
            val picked: Int = 0,
            /** A better way this phone would have, once it is set up. */
            val offer: Offer? = null,
        ) : Stage
        /**
         * Running; the steps say what. Once Android has it, it can't be stopped, only hidden.
         * [again]: Android's own screen was left open and may be shown again.
         */
        data class Working(val stoppable: Boolean, val again: Boolean = false) : Stage
        /** Android's own screen was backed out of: the step that waited on it is crossed, and Try again is offered. */
        data object Retry : Stage
        /** Turned down before anything ran, for [body]: only Close. */
        data class Cant(val body: String) : Stage
        /** [opens]: the package to open, when it has a screen to open. */
        data class Done(val lines: List<String>, val opens: String? = null) : Stage
        data object Failed : Stage
    }

    /** One way of doing what an [Stage.Ask] asks: [label] on its half of the switch, and what the question then says. */
    data class Choice(val label: String, val body: String, val warn: String?, val confirm: String, val danger: Boolean)

    /** Set Elevated access up and be asked again. [rootOnly]: only root would help here, so Set up opens on it. */
    data class Offer(val title: String, val how: String, val button: String, val rootOnly: Boolean)

    /** [title] is the large line: the app while it works, the question or the answer else. [row] is its line in Activity. */
    data class View(
        val key: Long,
        val kind: Kind,
        val app: App,
        val title: String,
        val stage: Stage,
        val steps: List<AppSteps.Step> = emptyList(),
        val row: Long? = null,
        val strip: Strip = Strip.ELEVATED,
        /** The APK it installs, as a VFS path string; empty for a job on an app already installed. */
        val from: String = "",
    ) {
        /** Shown on its APK's own screen ([ApkInstallPanel]) and never in the dialogue. */
        val inline: Boolean get() = from.isNotEmpty()
    }

    /** Every job not yet done with, and the one whose dialogue is up. */
    data class State(val runs: Map<Long, View> = emptyMap(), val shown: Long? = null) {
        val view: View? get() = shown?.let { runs[it] }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val keys = AtomicLong(1)
    private val answers = ConcurrentHashMap<Long, CompletableDeferred<Boolean>>()

    /** What Show it again does, for the job that has Android's screen open. */
    private val agains = ConcurrentHashMap<Long, () -> Unit>()

    /** Where an answer goes when the dialogue was hidden: a card. First: whether it failed. */
    @Volatile
    var say: (Boolean, String) -> Unit = { _, _ -> }

    /** The APK whose screen is up, or null. An install is on screen while its APK's screen is. */
    @Volatile
    private var looking: String? = null

    /** Opens the APK screen of the path given: a question came up while it was not on screen. */
    @Volatile
    var bring: (String) -> Unit = {}

    fun looksAt(from: String) {
        looking = from
    }

    /**
     * The APK screen of [from] was left. A question not answered there is a no, as dismissing its
     * dialogue was; an answer already read goes; work still running goes on, with its row in Activity.
     */
    fun left(from: String) {
        if (looking == from) looking = null
        val v = inlineOf(from) ?: return
        when (v.stage) {
            is Stage.Ask, Stage.Retry -> answer(v.key, false)
            is Stage.Done, Stage.Failed, is Stage.Cant -> drop(v.key)
            is Stage.Working -> Unit
        }
    }

    /** The install of the APK at [from], if there is one. */
    fun inlineOf(from: String): View? = _state.value.runs.values.lastOrNull { it.inline && it.from == from }

    /**
     * A job begins, its dialogue up. One that was only asking, or already done, makes way for it.
     * One [from] an APK is shown on that APK's screen instead, and leaves any dialogue alone.
     */
    fun begin(kind: Kind, app: App, title: String = app.label, strip: Strip = Strip.ELEVATED, from: String = ""): Run {
        if (from.isNotEmpty()) {
            inlineOf(from)?.let { v ->
                if (v.stage is Stage.Ask || v.stage is Stage.Retry) answer(v.key, false)
                if (v.stage !is Stage.Working) drop(v.key)
            }
            val key = keys.getAndIncrement()
            _state.update { it.copy(runs = it.runs + (key to View(key, kind, app, title, Stage.Working(stoppable = true), strip = strip, from = from))) }
            return Run(key)
        }
        _state.value.view?.let { v ->
            when (v.stage) {
                is Stage.Ask, Stage.Retry -> answer(v.key, false)
                is Stage.Done, Stage.Failed, is Stage.Cant -> drop(v.key)
                is Stage.Working -> Unit
            }
        }
        val key = keys.getAndIncrement()
        _state.update { State(it.runs + (key to View(key, kind, app, title, Stage.Working(stoppable = true), strip = strip)), key) }
        return Run(key)
    }

    /** Whether the job on Activity's [row] is on screen: its dialogue, or its APK's screen. */
    fun isShowing(row: Long): Boolean = _state.value.runs.values.any { it.row == row && onScreen(it) }

    private fun onScreen(v: View): Boolean = if (v.inline) v.from == looking else _state.value.shown == v.key

    /** Activity's row for a hidden job was pressed. */
    fun showRow(row: Long) = _state.update { s -> s.runs.values.firstOrNull { it.row == row && !it.inline }?.let { s.copy(shown = it.key) } ?: s }

    /** Out of the way; the work goes on, and Activity has it. */
    fun hide() = _state.update { it.copy(shown = null) }

    /** Done with: the answer was read. */
    fun close() {
        _state.value.shown?.let { drop(it) }
    }

    fun answer(yes: Boolean) {
        _state.value.shown?.let { answer(it, yes) }
    }

    /** Show it again: Android's own screen for the job that is up. */
    fun again() {
        _state.value.shown?.let { agains[it]?.invoke() }
    }

    /** Show it again, for the job [key]. */
    fun again(key: Long) {
        agains[key]?.invoke()
    }

    /** Stop the job that is up. Its coroutine ends where it stands, and so does its row. */
    fun cancelNow() {
        _state.value.shown?.let { cancel(it) }
    }

    fun cancel(key: Long) {
        val v = _state.value.runs[key] ?: return
        v.row?.let { ledger.requestCancel(it) }
        drop(v.key)
    }

    fun answer(key: Long, yes: Boolean) {
        answers.remove(key)?.complete(yes)
    }

    /** The other way of doing it was picked: the question of [key] says what that one does. Nothing is answered yet. */
    fun pick(key: Long, at: Int) = _state.update { s ->
        val v = s.runs[key] ?: return@update s
        val ask = v.stage as? Stage.Ask ?: return@update s
        s.copy(runs = s.runs + (key to v.copy(stage = ask.on(at))))
    }

    private fun Stage.Ask.on(at: Int): Stage.Ask =
        choices.getOrNull(at)?.let { copy(body = it.body, warn = it.warn, confirm = it.confirm, danger = it.danger, picked = at) } ?: this

    private fun drop(key: Long) {
        // forget it ever failed
        agains.remove(key)
        _state.update { State(it.runs - key, it.shown.takeIf { s -> s != key }) }
    }

    /** One job, for the code doing it. Every call is about this job, whichever dialogue is up. */
    inner class Run internal constructor(private val key: Long) {
        private val view: View? get() = _state.value.runs[key]

        private fun put(f: (View) -> View) = _state.update { s -> s.runs[key]?.let { s.copy(runs = s.runs + (key to f(it))) } ?: s }

        /**
         * It has a row in Activity from here. [job] is the coroutine doing it, which Stop ends.
         * [from] is the file it installs, as a VFS path string, which is also how the ledger knows a
         * Locker's file and keeps its row out of the saved history.
         */
        fun start(said: String, steps: List<String>, job: kotlinx.coroutines.Job?, from: String = "") {
            val v = view ?: return
            val source = if (v.strip == Strip.ELEVATED) "Elevated access" else "Android's installer"
            val row = ledger.start(said, AppWorkWords.sub(v.app), source = source, cancel = job, kind = JobKind.APP, from = from)
            put { it.copy(row = row, steps = AppSteps.plan(steps)) }
        }

        /** What is known about the app now. [said] renames its row. */
        fun about(app: App, title: String, said: String) {
            put { it.copy(app = app, title = title) }
            view?.row?.let { ledger.retitle(it, said, AppWorkWords.sub(app)) }
        }

        /** The steps still to come, now that it is known what they are. */
        fun plan(steps: List<String>) = put { it.copy(steps = AppSteps.replan(it.steps, steps)) }

        /** How this job is done, once that is known: another signature turns the strip to a warning. */
        fun strip(strip: Strip) = put { it.copy(strip = strip) }

        /** [name] was already true before the job began; it is ticked in its place. */
        fun did(name: String) = put { it.copy(steps = AppSteps.did(it.steps, name)) }

        /**
         * The running step waits on [note] ("Confirm on Android's screen"). [again]: Android's screen
         * is open and may be shown again by [again], which is what its button runs.
         */
        fun waitingOn(note: String?, again: (() -> Unit)? = null) {
            if (again != null) agains[key] = again else agains.remove(key)
            put { it.copy(steps = AppSteps.noted(it.steps, note), stage = Stage.Working(stoppable = true, again = again != null)) }
        }

        /**
         * Ask, and wait for the answer; its dialogue comes back up for it when it was hidden. No (or
         * dismissed, or another job taking the screen) ends the job and takes its row with it: nothing
         * was done.
         */
        suspend fun ask(title: String, ask: Stage.Ask): Boolean = choose(title, ask) != null

        /** The same for a question with [Stage.Ask.choices]: the one it was answered with, or null for no. */
        suspend fun choose(title: String, ask: Stage.Ask): Int? = answering(title, ask, "Waiting for your answer")

        /**
         * What this asks is no longer so, and is to be asked afresh: it ends as a no does, leaving nothing.
         * False when no question is up, or somebody answered it first: whoever takes it out is the one
         * who answers it, so a Cancel in the same moment stays a Cancel.
         */
        fun withdraw(): Boolean {
            val d = answers.remove(key) ?: return false
            withdrawn = true
            return d.complete(false)
        }

        /** The question ended because it was [withdraw]n, and not by an answer. */
        @Volatile
        var withdrawn = false
            private set

        /**
         * Android's own screen was backed out of at the running step: it is crossed with [why], and
         * Try again is offered. Yes means plan [again] and go on; no ends the job and takes its row,
         * since nothing was left half done.
         */
        suspend fun retry(why: String, again: List<String>): Boolean {
            // and forget this one too
            agains.remove(key)
            put { it.copy(steps = AppSteps.failed(it.steps, now(), why)) }
            val yes = answering(view?.title ?: "", Stage.Retry, "Cancelled on Android's screen") != null
            if (yes) put { it.copy(steps = AppSteps.retry(it.steps, again)) }
            return yes
        }

        private suspend fun answering(title: String, ask: Stage, rowSays: String): Int? {
            val d = CompletableDeferred<Boolean>()
            answers[key] = d
            val before = view?.title ?: title
            put { it.copy(title = title, stage = ask) }
            val v = view
            if (v != null && v.inline) {
                if (!onScreen(v)) bring(v.from)
            } else {
                _state.update { if (key in it.runs) it.copy(shown = key) else it }
            }
            view?.row?.let { ledger.waiting(it, rowSays) }
            val yes = d.await()
            val picked = (view?.stage as? Stage.Ask)?.picked ?: 0
            if (yes) {
                put { it.copy(title = before, stage = Stage.Working(stoppable = true)) }
            } else {
                view?.row?.let {
                    ledger.cancel(it)
                    ledger.remove(it)
                }
                drop(key)
            }
            return picked.takeIf { yes }
        }

        /** On to the step called [name]. */
        fun step(name: String, stoppable: Boolean = false) {
            put { it.copy(stage = Stage.Working(stoppable), steps = AppSteps.on(it.steps, name, now())) }
            view?.row?.let { ledger.stage(it, name, stoppable) }
        }

        /** How far the running step's bytes are; [total] -1 when unknown. */
        fun moved(done: Long, total: Long) {
            val v = view ?: return
            val name = v.steps.firstOrNull { it.at == AppSteps.At.NOW }?.name.orEmpty()
            v.row?.let {
                ledger.progress(it, AppWorkWords.fraction(done, total), detail = name, doneBytes = done, totalBytes = total.takeIf { t -> t > 0 })
            }
        }

        /** The running step went wrong and more is done about it: the reason comes with [failed]. */
        fun stumbled() = put { it.copy(steps = AppSteps.failed(it.steps, now(), null)) }

        /**
         * It worked. [said] is the whole of it in a line, for the row and the message. [seen]: Filet
         * was in front when it finished. Finished while Filet was away, Android's own page already
         * said so and offered Open, so asking again on return would be a button already answered:
         * the dialogue closes itself, and the row in Activity carries Installed with Open.
         */
        fun done(title: String, said: String, lines: List<String>, opens: String? = null, seen: Boolean = true) {
            view?.row?.let { row ->
                ledger.retitle(row, said)
                opens?.let { ledger.opensApp(row, it) }
                ledger.finish(row, lines.joinToString(" · "))
            }
            // An APK's screen has nothing to dismiss: it stays on Installed with its Open.
            if (!seen && view?.let { it.inline && onScreen(it) } != true) {
                drop(key)
                say(false, said)
                return
            }
            end(false, said) { it.copy(title = title, stage = Stage.Done(lines, opens), steps = AppSteps.ended(it.steps, now())) }
        }

        /** Turned down before anything ran: [body] says why, and the strip says it was checked first. */
        fun cant(title: String, said: String, why: String, body: String) {
            view?.row?.let { row ->
                ledger.retitle(row, said)
                ledger.fail(row, why)
            }
            end(true, "$said: $why") { it.copy(title = title, stage = Stage.Cant(body), strip = Strip.CHECKED) }
        }

        fun failed(title: String, said: String, why: String) {
            view?.row?.let { row ->
                ledger.retitle(row, said)
                ledger.fail(row, why)
            }
            end(true, "$said: $why") { it.copy(title = title, stage = Stage.Failed, steps = AppSteps.failed(it.steps, now(), why)) }
        }

        /** Handed to something else, or stopped: no answer to show. */
        fun gone() {
            answers.remove(key)
            view?.row?.let { ledger.cancel(it) }
            drop(key)
        }

        private fun end(failed: Boolean, said: String, f: (View) -> View) {
            if (view?.let { onScreen(it) } == true) {
                put(f)
            } else {
                drop(key)
                say(failed, said)
            }
        }
    }
}

/** The dialogue's words, pure so the tests read them. */
object AppWorkWords {
    /** The share moved, or null when the size isn't known. */
    fun fraction(done: Long, total: Long): Float? =
        if (total > 0) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else null

    /** "2.10 → 2.11 · 1.6 GB": the version change and the size, whichever are known, for Activity's row. */
    fun sub(app: AppWork.App): String {
        val version = when {
            app.was != null && app.now != null && app.was != app.now -> app.was + " → " + app.now
            else -> app.now ?: app.was
        }
        return listOfNotNull(version, app.size).joinToString(" · ")
    }

    /** [text] cut at its `**bold**` marks: each piece and whether it is bold. An unclosed mark stays as written. */
    fun spans(text: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        var at = 0
        while (true) {
            val open = text.indexOf("**", at)
            val close = if (open < 0) -1 else text.indexOf("**", open + 2)
            if (open < 0 || close < 0) break
            if (open > at) out += text.substring(at, open) to false
            out += text.substring(open + 2, close) to true
            at = close + 2
        }
        if (at < text.length) out += text.substring(at) to false
        return out
    }

    fun size(bytes: Long): String? = bytes.takeIf { it > 0 }?.let { humanSize(it) }

    /** "Installed in 14 s", rounded to what a person reads. */
    fun took(ms: Long): String = when {
        ms < 1_000 -> "under a second"
        ms < 60_000 -> "${ms / 1000} s"
        else -> "${ms / 60_000} min ${(ms % 60_000) / 1000} s"
    }

    /** The app's name under the title, where the title is an answer that doesn't say it. */
    fun name(view: AppWork.View): String? =
        view.app.label.takeIf { (view.stage is AppWork.Stage.Done || view.stage is AppWork.Stage.Failed) && it !in view.title }
}
