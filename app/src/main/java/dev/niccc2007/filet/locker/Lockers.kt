package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Every Locker on this phone, and the one way to reach any of them: by its id, or by a path in it.
 *
 * Each Locker is its own [LockerVault]: its own key, password, recovery key, fingerprint, lock
 * rules, Keep unlocked, files and backups. Opening one never opens another. This class only keeps
 * the list ([LockerRoster]: ids, names, and what each card shows while locked), makes and erases
 * them, and wires each vault the way the one Locker used to be wired in the app's graph: what a
 * lock clears, the Keep unlocked timer, the shade's notice, and a hold resumed after Filet starts.
 *
 * A backup being looked inside ([look]) is a Locker for as long as it is open, read only, and is
 * never saved in the list: it goes at its lock, or when Filet closes.
 */
class Lockers(
    private val store: Store,
    /** The old Filet-wide "show what's in it while locked", which becomes the first Locker's own. */
    showCountBefore: Boolean,
    private val scope: CoroutineScope,
    /** Makes the vault for an id (`LockerVault.at`). */
    private val make: (id: String) -> LockerVault,
    /** After any Locker locks, with its id: what was shown from it is cleared. */
    private val onLocked: (id: String) -> Unit = {},
    /** The shade's notice for every Everywhere hold (`LockerNotice.sync`). */
    private val notice: (List<LockerNotice.Held>) -> Unit = {},
    /**
     * The old Filet-wide lock rules, from before each Locker had its own: the first Locker's own
     * until its record has some (see [settled]). Null where there were none to keep.
     */
    private val legacyRules: () -> LockerMeta.Rules? = { null },
    /**
     * Emptied before any Locker is made: what was read out of a Locker, and the copied-out heads of
     * backups looked inside, which a Filet that died while one was open left behind.
     */
    startWipe: () -> Unit = {},
    private val elapsed: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {

    /** Where the list is kept: Filet's settings, beside the drive names. */
    interface Store {
        fun read(): String?
        fun write(text: String)
    }

    private val _roster = MutableStateFlow(LockerRoster.decode(store.read(), showCountBefore))

    /** The Lockers this phone has, in the order they were made. */
    val roster: StateFlow<LockerRoster> = _roster.asStateFlow()

    /**
     * A backup opened read only ([LockerLook]): [file] is where it lives, shown on its card, and
     * [work] the folder its key and list were copied out to, which goes when it closes.
     */
    data class Look(val id: String, val name: String, val file: VPath, val discard: () -> Unit = {})

    private val _looks = MutableStateFlow<List<Look>>(emptyList())

    /** The backups being looked inside right now. */
    val looks: StateFlow<List<Look>> = _looks.asStateFlow()

    private val vaults = ConcurrentHashMap<String, LockerVault>()
    private val wiring = ConcurrentHashMap<String, Job>()
    private val onMade = java.util.concurrent.CopyOnWriteArrayList<(LockerVault) -> Unit>()

    /** Put in the map and wired; told to [each]'s blocks unless it is a backup looked inside. */
    private fun adopt(v: LockerVault) {
        vaults[v.id] = v
        wire(v)
        if (!LockerPaths.isBackupId(v.id)) onMade.forEach { it(v) }
    }

    /**
     * Runs [block] for every Locker on this phone, now and each one made or added after: what the
     * one Locker used to be handed once when the app's graph was made. Never a backup looked
     * inside, which is read only and goes at its lock.
     */
    fun each(block: (LockerVault) -> Unit) {
        val now = synchronized(vaults) {
            onMade += block
            vaults.values.filterNot { LockerPaths.isBackupId(it.id) }
        }
        now.forEach(block)
    }

    /** The Locker [id], or null for one this phone does not have. */
    fun of(id: String?): LockerVault? {
        if (id == null) return null
        vaults[id]?.let { return it }
        val known = _roster.value.of(id) != null || _looks.value.any { it.id == id }
        if (!known) return null
        return synchronized(vaults) { vaults[id] ?: make(id).also(::adopt) }
    }

    /** The Locker [path] is in. */
    fun of(path: VPath): LockerVault? = of(LockerPaths.idOf(path))

    /** The Locker something private came from, wherever its path sits in [raw] (see [LockerPaths.idIn]). */
    fun ofRaw(raw: String): LockerVault? = of(LockerPaths.idIn(raw))

    /** The first Locker in the list: what is opened where no Locker is named. */
    val first: LockerVault get() = of(_roster.value.ids.first())!!

    /** Every Locker, looked-inside backups last. */
    fun all(): List<LockerVault> = (_roster.value.ids + _looks.value.map { it.id }).mapNotNull(::of)

    /** What [id] is called, on its card and in every sentence about it. */
    fun nameOf(id: String?): String =
        _roster.value.of(id ?: "")?.name ?: _looks.value.firstOrNull { it.id == id }?.name ?: LockerRoster.FIRST_NAME

    /** Whether [id] is a backup being looked inside. */
    fun isLook(id: String?): Boolean = _looks.value.any { it.id == id }

    init {
        // wipe it. all of it. quietly
        runCatching { startWipe() }
        // Made at once, as the one Locker was: a Keep unlocked from before Filet closed comes back now.
        _roster.value.ids.forEach(::of)
    }

    /**
     * The lock rules of [id]: its record's while it is open. The first Locker, before its record
     * has any, keeps the old Filet-wide ones. Locked, or before its record is read, the defaults,
     * which lock the most: nothing is ever kept open by a record not yet read.
     */
    fun rulesOf(id: String?): LockerMeta.Rules {
        val v = of(id) ?: return LockerMeta.Rules()
        if (!v.open.value || !v.record.loaded.value) return LockerMeta.Rules()
        return rules(v.record.meta.value, v.id == LockerPaths.MAIN, legacyRules())
    }

    /**
     * How [id]'s files are shown, its own (hub 476721a4): the defaults unless it is open and its
     * record read, as nothing of a Locker's is readable while it is locked. A backup looked inside
     * keeps a view for as long as it is open, since nothing is written into it.
     */
    fun viewOf(id: String?): LockerView {
        val v = of(id) ?: return LockerView.DEFAULT
        if (!v.open.value) return LockerView.DEFAULT
        if (v.readOnly) {
            _lookViews.value[v.id]?.let { return it }
        }
        if (!v.record.loaded.value) return LockerView.DEFAULT
        // Read on every render of a pane in it: decoded once per change, not once per read.
        val raw = v.record.meta.value.view
        viewCache[v.id]?.let { (was, view) -> if (was == raw) return view }
        return LockerView.decode(raw).also { viewCache[v.id] = raw to it }
    }

    private val viewCache = ConcurrentHashMap<String, Pair<String?, LockerView>>()

    /** Changes [id]'s own view: false while it is locked. */
    fun setView(id: String, change: (LockerView) -> LockerView): Boolean {
        val v = of(id) ?: return false
        if (!v.open.value) return false
        if (v.readOnly) {
            val now = viewOf(v.id)
            _lookViews.update { it + (v.id to change(now)) }
            return true
        }
        return v.record.change { m -> m.withView(change(LockerView.of(m))) }
    }

    /** The views of the backups being looked inside, which cannot be written into them. */
    private val _lookViews = MutableStateFlow<Map<String, LockerView>>(emptyMap())

    /** Every Locker's view as [viewOf] gives it, by id, redrawn as any of them changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val viewsNow: StateFlow<Map<String, LockerView>> by lazy {
        combine(_roster, _looks) { r, l -> r.ids + l.map { it.id } }
            .flatMapLatest { ids ->
                val flows = ids.mapNotNull { id ->
                    of(id)?.let { v -> combine(v.open, v.record.loaded, v.record.meta, _lookViews) { _, _, _, _ -> id to viewOf(id) } }
                }
                if (flows.isEmpty()) flowOf(emptyMap()) else combine(flows) { it.toMap() }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())
    }

    /**
     * Changes [id]'s own rules, sealed in its record: false while it is locked, when they cannot be
     * written. The first Locker, before its record has any, starts from the old Filet-wide ones.
     */
    fun setRules(id: String, change: (LockerMeta.Rules) -> LockerMeta.Rules): Boolean {
        val v = of(id) ?: return false
        return v.record.change { m -> m.withRules(change(rules(m, v.id == LockerPaths.MAIN, legacyRules()))) }
    }

    /**
     * Every Locker's rules as [rulesOf] gives them, by id, for a screen to redraw on: as one opens,
     * its record is read or changed, and it locks.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val rulesNow: StateFlow<Map<String, LockerMeta.Rules>> by lazy {
        combine(_roster, _looks) { r, l -> r.ids + l.map { it.id } }
            .flatMapLatest { ids ->
                val flows = ids.mapNotNull { id ->
                    of(id)?.let { v -> combine(v.open, v.record.loaded, v.record.meta) { _, _, _ -> id to rulesOf(id) } }
                }
                if (flows.isEmpty()) flowOf(emptyMap()) else combine(flows) { it.toMap() }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())
    }

    /** Which Lockers are open, by id. Anything listing them redraws on this. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val opens: StateFlow<Map<String, Boolean>> = combine(_roster, _looks) { r, l -> r.ids + l.map { it.id } }
        .flatMapLatest { ids ->
            val flows = ids.mapNotNull { id -> of(id)?.open?.map { id to it } }
            if (flows.isEmpty()) flowOf(emptyMap()) else combine(flows) { it.toMap() }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Whether any Locker is open. */
    val anyOpen: Boolean get() = all().any { it.open.value }

    /**
     * Sets up the Locker with [password], called [name] when one is given, and returns its id.
     * There is one Locker (decided 2026-11-28: one Locker with backups that open, over several
     * Lockers); ids exist for the backups looked inside, never shown as a second Locker. Refused when it is
     * already set up. Slow on purpose (the password is stretched): off the main thread.
     */
    fun create(name: String?, password: CharArray, tie: Boolean = false): String {
        val only = _roster.value.entries.first()
        val v = of(only.id)!!
        check(!v.made) { "the Locker is already set up" }
        v.create(password, tie)
        LockerRoster.clean(name)?.let { save(_roster.value.rename(only.id, it)) }
        return only.id
    }

    /**
     * Opens the backup shown as [shown] read only, as its own root until it is closed
     * ([LockerLook]); [open] opens it under the id it is given (LockerLook.opener). The id it
     * opened as, or null with why not.
     */
    fun openLook(shown: VPath, open: (String) -> Pair<LockerLook.Result, LockerLook.Opened?>): Pair<LockerLook.Result, String?> {
        var id: String
        // roll the dice till the name is free
        do id = LockerPaths.newId(backup = true) while (vaults.containsKey(id))
        val (r, opened) = open(id)
        if (opened == null) return r to null
        val name = LockerRoster.clean(opened.name) ?: LockerRoster.clean(shown.name.removeSuffix("." + LockerBackup.EXT)) ?: LockerRoster.FIRST_NAME
        look(Look(id, name, shown, opened.discard), opened.vault)
        return r to id
    }

    /** False with nothing changed when [name] is refused ([LockerRoster.refusal] says why). */
    fun rename(id: String, name: String): Boolean {
        if (LockerRoster.refusal(_roster.value, name, self = id) != null || _roster.value.of(id) == null) return false
        val clean = LockerRoster.clean(name)!!
        save(_roster.value.rename(id, clean))
        // The sealed copy, which a backup carries, follows while it is open; else at its next open.
        of(id)?.record?.change { it.withName(clean) }
        return true
    }

    fun setShowCount(id: String, on: Boolean) {
        if (_roster.value.of(id) != null) save(_roster.value.showCount(id, on))
    }

    /** Whether Erase asks for [id]'s password first. See [LockerRoster.Entry.eraseAsks]. */
    fun setEraseAsks(id: String, on: Boolean) {
        if (_roster.value.of(id) != null) save(_roster.value.eraseAsks(id, on))
    }

    /**
     * Erases [id]: its key, its list and every sealed file, and takes it off the list. The last
     * one leaves the first Locker unmade in its place (see [LockerRoster.remove]).
     */
    fun erase(id: String) {
        val v = of(id) ?: return
        v.erase()
        val after = _roster.value.remove(id)
        if (after.of(id) == null) forget(id)
        save(after)
    }

    /** Locks every Locker (Lock now in the shade, Lock all). */
    fun lockAll() = all().forEach { it.lock() }

    /**
     * Holds open every Locker [paths] name until what this returns is closed ([LockerVault.hold]):
     * a copy between two Lockers holds both. Null, with nothing held, when one of them is locked.
     */
    fun holdFor(paths: Collection<VPath>, send: Boolean = false): AutoCloseable? {
        val held = ArrayList<AutoCloseable>()
        for (id in paths.mapNotNull(LockerPaths::idOf).toSet()) {
            val h = of(id)?.hold(send)
            if (h == null) {
                held.forEach { runCatching { it.close() } }
                return null
            }
            held += h
        }
        return AutoCloseable { held.forEach { runCatching { it.close() } } }
    }

    /** Holds open every Locker that is open now, or null when none is (see [holdFor]). */
    fun holdOpen(send: Boolean = false): AutoCloseable? {
        val open = all().filter { it.open.value }
        if (open.isEmpty()) return null
        return holdFor(open.map { LockerPaths.rootOf(it.id) }, send)
    }

    /** Filet was put away: each open Locker whose own rules say so locks (see [HoldRule]). */
    fun leftFilet() {
        for (v in all()) {
            if (v.open.value && HoldRule.locks(LockEvent.LEFT_FILET, v.hold.value, rulesOf(v.id).lockInBackground)) v.lock()
        }
    }

    /**
     * Adds [look], a backup opened read only by [vault], as a Locker until it is closed. Its card
     * appears at once; it goes away at its lock.
     */
    fun look(look: Look, vault: LockerVault) {
        require(LockerPaths.isBackupId(look.id) && vault.id == look.id && vault.readOnly)
        synchronized(vaults) { adopt(vault) }
        _looks.value = _looks.value.filterNot { it.id == look.id } + look
    }

    /**
     * Stops looking inside [id] by locking it, so a copy or a send still reading from it finishes
     * first ([LockerVault.lock] waits for its holds); it goes at that lock ([close], from [wire]).
     * What every way of closing one asks for: its Close, and the Locker locking.
     */
    fun closeLook(id: String) {
        val v = of(id)
        if (v != null && v.open.value) v.lock() else close(id)
    }

    /** Lets [id] go now: it locks, its file is let go, and it is no longer listed. */
    fun close(id: String) {
        val look = _looks.value.firstOrNull { it.id == id } ?: return
        _looks.value = _looks.value.filterNot { it.id == id }
        of(id)?.let { v -> v.lock(); v.release() }
        forget(id)
        _lookViews.update { it - id }
        runCatching { look.discard() }
    }

    private fun forget(id: String) {
        wiring.remove(id)?.cancel()
        vaults.remove(id)
    }

    private fun save(r: LockerRoster) {
        _roster.value = r
        runCatching { store.write(r.encode()) }
    }

    /** What the app's graph did for the one Locker, for each of them. */
    private fun wire(v: LockerVault) {
        v.onLocked = {
            onLocked(v.id)
            // A backup looked inside is gone at its lock: it was never more than open. And at the
            // Locker's: Lock means nothing sealed is on show, a backup's files included.
            if (isLook(v.id)) scope.launch { close(v.id) }
            if (v.id == LockerPaths.MAIN) scope.launch { _looks.value.forEach { closeLook(it.id) } }
        }
        wiring[v.id]?.cancel()
        wiring[v.id] = scope.launch {
            // At each open: the first Locker takes the old Filet-wide rules once, and the sealed
            // name follows a rename made while it was locked. Nothing is written when both hold.
            if (!v.readOnly) launch {
                v.open.collect { open ->
                    if (open) v.record.change { settled(it, v.id == LockerPaths.MAIN, legacyRules(), _roster.value.of(v.id)?.name) }
                }
            }
            // An Everywhere hold outlives Filet being closed: opened again here, once, if the phone
            // has not restarted and the time is not up. Off the main thread: a file and the keystore.
            launch(Dispatchers.IO) { if (!v.readOnly) v.resumeHold() }
            // A Keep unlocked ends with a lock, on time. Keyed on the hold itself, so a new one or
            // a stop replaces the wait rather than racing it.
            v.hold.collectLatest { h ->
                syncNotice()
                if (h == null) return@collectLatest
                delay(h.leftMs(elapsed()))
                if (v.hold.value == h && HoldRule.locks(LockEvent.TIMER_UP, h, true)) v.lock()
            }
        }
    }

    private fun syncNotice() {
        notice(all().mapNotNull { v -> v.hold.value?.let { LockerNotice.Held(nameOf(v.id), it) } })
    }

    companion object {
        /** Where the list is kept in Filet's settings. Not in a settings file: no other phone has these Lockers. */
        const val KEY = "lockers.v1"

        /** Where the heads of backups being looked inside are copied: kept from backups, emptied at start. */

        /** The rules [meta] says, or for the first Locker ([main]) before it says any, [legacy]. */
        internal fun rules(meta: LockerMeta, main: Boolean, legacy: LockerMeta.Rules?): LockerMeta.Rules =
            if (main && !meta.hasRules && legacy != null) legacy else meta.rules

        /**
         * [meta] as it should be once open: the first Locker's old rules written in if it has none
         * of its own, and the [listed] name if the sealed one differs. Unchanged when both hold.
         */
        internal fun settled(meta: LockerMeta, main: Boolean, legacy: LockerMeta.Rules?, listed: String?): LockerMeta {
            var m = meta
            if (main && !m.hasRules && legacy != null) m = m.withRules(legacy)
            if (listed != null && m.name != listed) m = m.withName(listed)
            return m
        }
    }
}
