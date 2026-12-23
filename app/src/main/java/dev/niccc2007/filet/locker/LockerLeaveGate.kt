package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerLeave.Row
import dev.niccc2007.filet.locker.LockerLeave.Way
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The one door out of the Locker. Every way a file can leave it comes through [leave] (a share, an
 * open with another app, an install) or [allow] (a copy, move, extraction or release, which a job
 * waits on), and goes on only once the Locker's rules say so: the hand-off dialogue when an
 * automatic lock would cut it short, then the ask, then the way itself.
 *
 * Nothing here draws: [step] says which dialogue is up, and LockerLeaveHost draws it and reports
 * back through [pick], [usePassword], [confirmed], [kept] and [cancel]. Files not in the Locker
 * go straight through, so a caller can route every share here without asking first.
 *
 * @param vaultOf the Locker a path is in: the files leaving say which Locker's rules apply.
 * @param rulesOf that Locker's own rules, "Lock when you leave the Locker" and "Lock when Filet
 *   is put away" among them.
 * @param main where the dialogue state changes, so a job's [allow] on another thread cannot race
 *   a tap.
 */
class LockerLeaveGate(
    private val vaultOf: (dev.niccc2007.filet.vfs.VPath) -> LockerVault?,
    private val rulesOf: (id: String?) -> LockerMeta.Rules,
    private val hooks: Hooks,
    private val main: CoroutineContext = Dispatchers.Main.immediate,
) {

    /** What the gate needs of the rest of the app, for the hand-off dialogue's rows. */
    interface Hooks {
        /** Plain copies of [items] in [into], then [then] with the copies: empty when none was made. */
        fun copyOut(items: List<VNode>, into: VPath, then: (List<VNode>) -> Unit)

        /** Fast share, already asked for: the sheet with its QR. */
        fun fastShareNow(items: List<VNode>)

        /** Whether Filet has a viewer of its own for [node]. */
        fun filetOpens(node: VNode): Boolean

        /** Opens [node] in Filet's own viewer, which the lock closes. */
        fun openInFilet(node: VNode)
    }

    /**
     * A way out waiting on its dialogue. [run] does the way with the files it is handed: these, or
     * the plain copies "Copy them out first" made of them.
     */
    class Request(
        val way: Way,
        val items: List<VNode>,
        val into: VPath?,
        val run: (List<VNode>) -> Unit,
        internal val answer: CompletableDeferred<List<VNode>?>? = null,
        /** The way this one stands in for (Copy them out first), cancelled with it. */
        internal val parent: Request? = null,
    ) {
        val count: Int get() = items.size
        val what: String get() = LockerLeave.what(items.map { it.name }, items.count { it.isDir })
        fun ask(): LockerLeave.Ask = LockerLeave.ask(way, what, count, into?.name.orEmpty())
    }

    /** The dialogue up now. */
    sealed interface Step {
        val request: Request

        /** Why an automatic lock would cut this short, and the ways round it. */
        class HandOff(override val request: Request, val dialog: LockerLeave.HandOff) : Step

        /**
         * The ask itself. [password] is Filet's dialogue rather than the fingerprint sheet; [field]
         * is false only for Portal's warning with the ask switched off.
         */
        class Ask(override val request: Request, val ask: LockerLeave.Ask, val password: Boolean, val field: Boolean) : Step

        /** The header's Keep unlocked sheet, set to hold everywhere. */
        class Keep(override val request: Request) : Step

        /** Locker settings, from the hand-off dialogue's link; the way itself is dropped. */
        class Settings(override val request: Request) : Step
    }

    private val _step = MutableStateFlow<Step?>(null)
    val step: StateFlow<Step?> = _step.asStateFlow()

    /**
     * Runs [run] with [items] once the Locker allows it: at once when none of them is in the
     * Locker, else after the dialogues. [into] is where a copy lands, for the words.
     */
    fun leave(way: Way, items: List<VNode>, into: VPath? = null, run: (List<VNode>) -> Unit) {
        if (!leaving(items, into)) return run(items)
        begin(Request(way, items, into, run))
    }

    /**
     * For a job that has to wait for the answer: true when it may go, false when it was cancelled.
     * True at once when nothing leaves: no file in the Locker, or [into] inside it.
     */
    suspend fun allow(way: Way, items: List<VNode>, into: VPath? = null): Boolean = handOver(way, items, into) != null

    /**
     * [allow], for a caller that hands the files on itself (the picker answering another app):
     * what to hand over, which is [items] or the plain copies "Copy them out first" made of them,
     * or null when it was cancelled.
     */
    suspend fun handOver(way: Way, items: List<VNode>, into: VPath? = null): List<VNode>? {
        if (!leaving(items, into)) return items
        val answer = CompletableDeferred<List<VNode>?>()
        withContext(main) { begin(Request(way, items, into, run = {}, answer = answer)) }
        return try {
            answer.await()
        } finally {
            // A job cancelled while its ask is up takes the ask with it.
            if (!answer.isCompleted) {
                withContext(NonCancellable + main) {
                    val up = _step.value?.request
                    if (up != null && (up.answer === answer || up.parent?.answer === answer)) cancel()
                }
            }
        }
    }

    /** The Locker the files of [r] are leaving: the first one's, as a request is from one pane. */
    private fun leavingFrom(r: Request): LockerVault? = r.items.firstOrNull { LockerPaths.isPrivate(it.path) }?.let { vaultOf(it.path) }

    private fun leaving(items: List<VNode>, into: VPath?): Boolean =
        items.any { LockerPaths.isPrivate(it.path) } && (into == null || !LockerPaths.isPrivate(into))

    private fun begin(r: Request) {
        _step.value?.let { end(it.request, null) }
        val first = r.items.singleOrNull()
        val vault = leavingFrom(r)
        val rules = rulesOf(vault?.id)
        val dialog = LockerLeave.handOff(
            r.way, r.what, r.count,
            leaveLocks = HoldRule.locks(LockEvent.LEFT_FOLDER, vault?.hold?.value, rules.lockOnLeave),
            awayLocks = HoldRule.locks(LockEvent.LEFT_FILET, vault?.hold?.value, rules.lockInBackground),
            filetOpens = first != null && !first.isDir && hooks.filetOpens(first),
        )
        if (dialog != null) _step.value = Step.HandOff(r, dialog) else toAsk(r)
    }

    private fun toAsk(r: Request) {
        // A Locker not known here asks: never less than its own setting would.
        val askOn = leavingFrom(r)?.record?.meta?.value?.askToLeave ?: true
        // you said don't ask. so i won't
        if (!LockerLeave.asks(r.way, askOn)) return go(r)
        val ask = r.ask()
        _step.value = Step.Ask(r, ask, password = !askOn || !ask.fingerprintFirst, field = askOn)
    }

    private fun go(r: Request) {
        if (_step.value?.request === r) _step.value = null
        end(r, r.items)
        r.run(r.items)
    }

    /** Answers a waiting job: what it hands on, or null for cancelled, which cancels its parent too. */
    private fun end(r: Request, handed: List<VNode>?) {
        r.answer?.complete(handed)
        if (handed == null) r.parent?.let { end(it, null) }
    }

    /** A row of the hand-off dialogue was tapped. */
    fun pick(row: Row) {
        val s = _step.value as? Step.HandOff ?: return
        val r = s.request
        when (row) {
            Row.GO_ON -> toAsk(r)
            Row.KEEP -> _step.value = Step.Keep(r)
            Row.FAST_INSTEAD -> {
                end(r, null)
                toAsk(Request(Way.FAST, r.items, null, hooks::fastShareNow))
            }
            Row.FILET_VIEWER -> {
                _step.value = null
                end(r, null)
                r.items.singleOrNull()?.let(hooks::openInFilet)
            }
            Row.COPY_OUT -> {
                val into = VPath.of("local", DOWNLOAD)
                // The copies stand in for the files from here: what is shared, opened or handed
                // back is the copy, which no lock reaches. A copy that failed answers cancelled.
                val copy = Request(Way.COPY, r.items, into, parent = r, run = { items ->
                    hooks.copyOut(items, into) { copies ->
                        if (copies.isEmpty()) end(r, null) else { r.run(copies); end(r, copies) }
                    }
                })
                toAsk(copy)
            }
        }
    }

    /** The hand-off dialogue's Change in Locker settings: the settings open, and this share is dropped. */
    fun settings() {
        val s = _step.value ?: return
        end(s.request, null)
        _step.value = Step.Settings(s.request)
    }

    /** Use password, on the fingerprint sheet, or after a fingerprint failure. */
    fun usePassword() {
        val s = _step.value as? Step.Ask ?: return
        _step.value = Step.Ask(s.request, s.ask, password = true, field = s.field)
    }

    /** The password or the fingerprint was right, or Portal's warning was read and Send tapped. */
    fun confirmed() {
        val s = _step.value as? Step.Ask ?: return
        go(s.request)
    }

    /** A Keep unlocked started from the hand-off dialogue: the share goes on to its ask. */
    fun kept() {
        val s = _step.value as? Step.Keep ?: return
        toAsk(s.request)
    }

    /** Any dialogue closed without going on. */
    fun cancel() {
        val s = _step.value ?: return
        _step.value = null
        end(s.request, null)
    }

    companion object {
        /** Where "Copy them out first" puts the copies. */
        const val DOWNLOAD = "/storage/emulated/0/Download"
    }
}
