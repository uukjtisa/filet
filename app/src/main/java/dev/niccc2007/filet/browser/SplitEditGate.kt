package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgOption
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.vfs.provider.SplitEditAsk
import dev.niccc2007.filet.vfs.provider.SplitEditChoice
import dev.niccc2007.filet.vfs.provider.SplitEditHost
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * The question a change inside a split archive asks before it is written: Merge into one archive
 * first, or Rebuild the parts (archive tools mock §5). The archive provider asks it once per
 * batch through [SplitEditHost]; [SplitEditPrompt] draws it and answers.
 *
 * Nothing on screen to answer means no answer: a change made with no window up (a script, a
 * provider call from another app's session) is refused and the set is left as it was, rather
 * than waiting on a dialogue that will never be drawn.
 */
object SplitEditGate : SplitEditHost {

    /** A question waiting on its answer. */
    class Pending(val ask: SplitEditAsk, internal val answer: CompletableDeferred<SplitEditChoice?>)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    /** How many prompts are on screen to answer. */
    private val drawn = AtomicInteger()

    private val _merges = MutableSharedFlow<Pair<List<String>, String>>(extraBufferCapacity = 4)

    /** A set merged in place of a change: its old parts and the archive that stands for them now. */
    val merges: SharedFlow<Pair<List<String>, String>> = _merges.asSharedFlow()

    override suspend fun ask(ask: SplitEditAsk): SplitEditChoice? {
        if (drawn.get() == 0) return null
        val answer = CompletableDeferred<SplitEditChoice?>()
        val mine = Pending(ask, answer)
        // One question at a time: a second batch waits for the first to be answered.
        while (true) {
            val up = _pending.value ?: if (_pending.compareAndSet(null, mine)) break else continue
            // save it, dump it or stand there forever
            runCatching { up.answer.await() }
        }
        return try {
            answer.await()
        } finally {
            withContext(NonCancellable) {
                if (!answer.isCompleted) answer.complete(null)
                _pending.compareAndSet(mine, null)
            }
        }
    }

    override fun merged(parts: List<String>, into: String) {
        _merges.tryEmit(parts to into)
    }

    /** The prompt's answer; null is Cancel. */
    fun answer(choice: SplitEditChoice?) {
        // nobody asked anything
        val up = _pending.value ?: return
        up.answer.complete(choice)
        _pending.compareAndSet(up, null)
    }

    internal fun attach() = drawn.incrementAndGet()
    internal fun detach() = drawn.decrementAndGet()
}

/**
 * The prompt for [SplitEditGate], drawn wherever the app's dialogues are: Merge first is chosen
 * when it opens and marked Recommended, because it leaves one ordinary archive and touches no part.
 */
@Composable
fun SplitEditPrompt() {
    DisposableEffect(Unit) {
        SplitEditGate.attach()
        onDispose { SplitEditGate.detach() }
    }
    val pending by SplitEditGate.pending.collectAsState()
    val p = pending ?: return
    val ask = p.ask
    val set = ask.set
    var choice by remember(p) { mutableStateOf(SplitEditChoice.MERGE_FIRST) }
    val count = set.parts.size
    val cancel = { SplitEditGate.answer(null) }
    Dlg(onDismiss = cancel, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Parts, "Change a split archive", sub = "${ask.what} in ${set.archiveName}", tone = DlgTone.WARN, onClose = cancel)
        DlgBody {
            DlgCaption("${set.archiveName} is in $count parts (${humanSize(set.totalBytes)}). A change inside it rewrites every part.")
            DlgOption(
                on = choice == SplitEditChoice.MERGE_FIRST,
                label = "Merge into one archive, then change it",
                sub = "One file from here on. The parts stay unless you delete them.",
                badge = "Recommended",
            ) { choice = SplitEditChoice.MERGE_FIRST }
            DlgOption(
                on = choice == SplitEditChoice.REBUILD,
                label = "Rebuild the $count parts",
                sub = SplitWords.rebuildLine(set.partBytes),
            ) { choice = SplitEditChoice.REBUILD }
            DlgCaption(SplitWords.spaceLine(ask.needBytes, ask.freeBytes))
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = cancel)
            DlgBtn("Continue", kind = BtnKind.PRIMARY, enabled = ask.freeBytes >= ask.needBytes) { SplitEditGate.answer(choice) }
        }
    }
}

