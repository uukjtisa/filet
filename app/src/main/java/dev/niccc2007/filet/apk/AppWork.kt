package dev.niccc2007.filet.apk

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgStatus
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.dialogs.StatusTone
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One job on an app done through Elevated access, shown in ONE dialogue from its question to its
 * answer: an install (and going back a version), Undo update, Clear data.
 *
 * Bug identified here: with Elevated access on, an install skipped Android's own install screen,
 * which had been the only thing on screen, and Filet showed nothing in its place until a two-second
 * message at the end (hidden under the APK screen besides). A press that shows nothing reads as a
 * press that did nothing. Decision: a dialogue, not a card or a second screen. It stays up while
 * the work runs, with what it is doing and a bar, and ends on the answer with the next step (Open).
 */
class AppWork {

    enum class Kind(val icon: ImageVector) { INSTALL(FiletIcons.Apk), UNDO(FiletIcons.Undo), CLEAR(FiletIcons.Delete) }

    sealed interface Stage {
        /** A question first: going back a version, Undo update, Clear data. */
        data class Ask(val body: String, val warn: String?, val confirm: String, val danger: Boolean) : Stage
        /** Bytes going to the service; [total] -1 when unknown. Cancel still stops it. */
        data class Copying(val done: Long, val total: Long) : Stage
        /** Android doing its part, length unknown. Too late to cancel; Hide lets it run. */
        data class Working(val word: String) : Stage
        /** [opens]: the package to open, when it has a screen to open. */
        data class Done(val lines: List<String>, val opens: String? = null) : Stage
        data class Failed(val why: String) : Stage
    }

    data class View(val kind: Kind, val title: String, val sub: String?, val stage: Stage, val hidden: Boolean = false)

    private val _view = MutableStateFlow<View?>(null)
    val view: StateFlow<View?> = _view.asStateFlow()

    @Volatile
    private var answer: CompletableDeferred<Boolean>? = null

    /** Stops the running job; set by whoever starts one, cleared when it ends. */
    @Volatile
    var cancel: (() -> Unit)? = null

    /** Where an answer goes when the dialogue was hidden: Filet's short message. */
    @Volatile
    var say: (String) -> Unit = {}

    /** Ask, and wait for the answer. False when cancelled or dismissed; the dialogue closes then. */
    suspend fun ask(kind: Kind, title: String, sub: String?, ask: Stage.Ask): Boolean {
        val d = CompletableDeferred<Boolean>()
        answer?.complete(false)
        answer = d
        _view.value = View(kind, title, sub, ask)
        return d.await()
    }

    fun answer(yes: Boolean) {
        answer?.complete(yes)
        answer = null
        if (!yes) close()
    }

    /** Show [stage], under a [title] that can change with it; keeps a hidden dialogue hidden. */
    fun show(kind: Kind, title: String, sub: String?, stage: Stage) {
        _view.update { it?.copy(kind = kind, title = title, sub = sub, stage = stage) ?: View(kind, title, sub, stage) }
    }

    fun step(stage: Stage) = _view.update { it?.copy(stage = stage) }

    /** The answer. Hidden, it is said in a message instead and the dialogue is gone. */
    fun end(title: String, stage: Stage) {
        cancel = null
        val v = _view.value
        if (v == null || v.hidden) {
            _view.value = null
            say(AppWorkWords.said(title, stage))
        } else {
            _view.value = v.copy(title = title, stage = stage)
        }
    }

    fun hide() = _view.update { it?.copy(hidden = true) }

    fun close() {
        _view.value = null
        cancel = null
    }

    fun cancelNow() {
        cancel?.invoke()
        close()
    }
}

/** The dialogue's words, pure so the tests read them. */
object AppWorkWords {
    /** What the status line says while it runs. */
    fun status(stage: AppWork.Stage): String? = when (stage) {
        is AppWork.Stage.Copying ->
            if (stage.total > 0) "Copying · ${humanSize(stage.done)} of ${humanSize(stage.total)}" else "Copying · ${humanSize(stage.done)}"
        is AppWork.Stage.Working -> stage.word + "…"
        else -> null
    }

    /** The share copied, or null when the size isn't known. */
    fun fraction(stage: AppWork.Stage.Copying): Float? =
        if (stage.total > 0) (stage.done.toDouble() / stage.total).toFloat().coerceIn(0f, 1f) else null

    /** "4.4.5 · 660 MB": the version and the size, whichever are known. */
    fun sub(version: String?, bytes: Long): String? =
        listOfNotNull(version?.takeIf { it.isNotBlank() }, bytes.takeIf { it > 0 }?.let { humanSize(it) }).joinToString(" · ").ifBlank { null }

    /** "Installed in 14 s", rounded to what a person reads. */
    fun took(ms: Long): String = when {
        ms < 1_000 -> "under a second"
        ms < 60_000 -> "${ms / 1000} s"
        else -> "${ms / 60_000} min ${(ms % 60_000) / 1000} s"
    }

    /** The message for an answer that came while the dialogue was hidden. */
    fun said(title: String, stage: AppWork.Stage): String = when (stage) {
        is AppWork.Stage.Failed -> "$title: ${stage.why}"
        else -> title
    }

    /** Whether the work can still be stopped, so the footer offers Cancel rather than Hide. */
    fun cancellable(stage: AppWork.Stage): Boolean = stage is AppWork.Stage.Copying

    /** Whether it is running: the scrim doesn't close it, and Back hides it. */
    fun running(stage: AppWork.Stage): Boolean = stage is AppWork.Stage.Copying || stage is AppWork.Stage.Working
}

@Composable
fun AppWorkDialog(work: AppWork, open: (String) -> Unit) {
    val now by work.view.collectAsState()
    val v = now ?: return
    if (v.hidden) return
    val stage = v.stage
    val running = AppWorkWords.running(stage)
    Dlg(
        onDismiss = {
            when {
                stage is AppWork.Stage.Ask -> work.answer(false)
                running -> work.hide()
                else -> work.close()
            }
        },
        dismissOnScrim = !running,
        focusFirst = false,
    ) {
        val tone = when {
            stage is AppWork.Stage.Failed -> DlgTone.BAD
            stage is AppWork.Stage.Ask && stage.danger -> DlgTone.BAD
            else -> DlgTone.NORMAL
        }
        DlgHeader(v.kind.icon, v.title, sub = v.sub, tone = tone)
        DlgBody {
            when (stage) {
                is AppWork.Stage.Ask -> {
                    Text(stage.body, fontSize = 13.sp, lineHeight = 19.sp, color = Filet.colors.fg2)
                    if (stage.warn != null) {
                        Spacer(Modifier.height(10.dp))
                        DlgWarn(stage.warn, bad = stage.danger)
                    }
                }
                is AppWork.Stage.Copying -> DlgStatus(StatusTone.ACCENT, AppWorkWords.status(stage).orEmpty(), bar = AppWorkWords.fraction(stage), busy = true)
                is AppWork.Stage.Working -> DlgStatus(StatusTone.ACCENT, AppWorkWords.status(stage).orEmpty(), busy = true)
                is AppWork.Stage.Done -> stage.lines.forEach { DlgStatus(StatusTone.GOOD, it) }
                is AppWork.Stage.Failed -> DlgStatus(StatusTone.BAD, stage.why)
            }
        }
        DlgFooter {
            when (stage) {
                is AppWork.Stage.Ask -> {
                    DlgBtn("Cancel") { work.answer(false) }
                    DlgBtn(stage.confirm, kind = if (stage.danger) BtnKind.DANGER else BtnKind.PRIMARY) { work.answer(true) }
                }
                is AppWork.Stage.Copying -> {
                    DlgSpacer()
                    DlgBtn("Cancel") { work.cancelNow() }
                }
                is AppWork.Stage.Working -> {
                    DlgSpacer()
                    DlgBtn("Hide") { work.hide() }
                }
                is AppWork.Stage.Done -> if (stage.opens != null) {
                    DlgBtn("Done") { work.close() }
                    DlgBtn("Open", kind = BtnKind.PRIMARY) {
                        work.close()
                        open(stage.opens)
                    }
                } else {
                    DlgSpacer()
                    DlgBtn("Done", kind = BtnKind.PRIMARY) { work.close() }
                }
                is AppWork.Stage.Failed -> {
                    DlgSpacer()
                    DlgBtn("Close") { work.close() }
                }
            }
        }
    }
}
