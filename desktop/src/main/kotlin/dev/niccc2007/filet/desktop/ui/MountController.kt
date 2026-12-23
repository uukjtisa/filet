package dev.niccc2007.filet.desktop.ui

import dev.niccc2007.filet.desktop.Sweep
import dev.niccc2007.filet.desktop.LanAddress
import dev.niccc2007.filet.desktop.KnownPhone
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.mount.Attached
import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.desktop.mount.DriveLetters
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Mounter
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.ProbeErrors
import dev.niccc2007.filet.desktop.mount.ProbeResult
import dev.niccc2007.filet.desktop.mount.Space
import dev.niccc2007.filet.desktop.mount.WebClientLimit
import dev.niccc2007.filet.desktop.mount.WindowsMounter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** One mounted drive as the window shows it. */
data class MountView(
    val attached: Attached,
    /** The share's own figure; see [Probe] for why Explorer's cannot be trusted. Null until read. */
    val space: Space? = null,
    /** Null until probed. False means the OS still holds the drive and nothing answers behind it. */
    val answering: Boolean? = null,
    /** Why it is not answering, when the share said something more specific than silence. */
    val note: String? = null,
) : java.io.Serializable

/**
 * The mounting half's state: the saved phones, and the drives as the OS reports them.
 *
 * The list of drives is re-read from the OS every [POLL_MS] and never edited in place. That is
 * what keeps a drive disconnected from Explorer, or reattached by Windows at login, from leaving
 * the window out of step: there is no second copy of "what is mounted" here to go stale. What is
 * kept is the other half, which the OS cannot say - which phone a drive is and what it is called -
 * in [known], saved through [savePhones] on every change.
 *
 * Every state change happens on [scope]'s thread, the window's; only the OS calls go to IO.
 */
class MountController(
    private val mounter: Mounter,
    private val peers: StateFlow<List<Peer>>,
    private val scope: CoroutineScope,
    loadPhones: () -> List<KnownPhone> = { emptyList() },
    private val savePhones: (List<KnownPhone>) -> Unit = {},
    /** Whether a drive whose phone is back is mounted again by itself. */
    private val remounts: () -> Boolean = { true },
    /** This PC's device id, so the sweep does not list this PC's own shares. */
    private val selfId: String = "",
    /** The sweep itself, replaceable so the controller can be driven without a network. */
    private val sweep: (ports: Set<Int>, known: Set<String>) -> List<Peer> =
        { ports, known -> Sweep.run(LanAddress.candidates(), ports, selfId, known) },
) {
    /** Windows mounts on a drive letter; everywhere else the OS picks a folder. */
    val usesLetters: Boolean = mounter.platform == Platform.WINDOWS

    private val _known = MutableStateFlow(loadPhones())
    /** Every phone share mounted here, mounted now or not. */
    val known: StateFlow<List<KnownPhone>> = _known.asStateFlow()

    private val _mounts = MutableStateFlow<List<MountView>>(emptyList())
    val mounts: StateFlow<List<MountView>> = _mounts.asStateFlow()

    private val _taken = MutableStateFlow<Set<Char>>(emptySet())
    /** Every drive letter in use, Filet's own included. Empty off Windows. */
    val taken: StateFlow<Set<Char>> = _taken.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)
    /** Why this platform cannot mount, or null. Read once off the event thread. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private val _letterFree = MutableStateFlow(true)
    val letterFree: StateFlow<Boolean> = _letterFree.asStateFlow()

    private val _limit = MutableStateFlow<WebClientLimit.Verdict?>(null)
    /** Windows' WebDAV file-size cap, or null off Windows. */
    val limit: StateFlow<WebClientLimit.Verdict?> = _limit.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    /** Row ids with an operation in flight, plus "refresh" and "limit". */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, MountResult.Failed>>(emptyMap())
    /** The last refusal per row id, cleared by the next attempt. */
    val errors: StateFlow<Map<String, MountResult.Failed>> = _errors.asStateFlow()

    private val spaces = ConcurrentHashMap<DavTarget, Pair<Space?, MountModel.Health>>()

    private val _swept = MutableStateFlow<List<Peer>>(emptyList())
    /** Shares the last sweep found; merged with mDNS's in [MountModel.seen]. */
    val swept: StateFlow<List<Peer>> = _swept.asStateFlow()

    private val _notices = MutableStateFlow<List<String>>(emptyList())
    /** What happened on its own - a moved phone reconnected, or could not be - until dismissed. */
    val notices: StateFlow<List<String>> = _notices.asStateFlow()

    fun dismiss(notice: String) = _notices.update { it - notice }

    fun tell(notice: String) = _notices.update { it + notice }

    /** Moves already tried, by [MountModel.attemptKey], so a failed one is not retried in a loop. */
    private val tried = HashSet<String>()
    private var sweptAt = 0L

    fun start() {
        scope.launch {
            withContext(Dispatchers.IO) {
                _problem.value = mounter.unavailable()
                if (mounter.platform == Platform.WINDOWS) _limit.value = WebClientLimit.read()
            }
            var tick = 0
            while (isActive) {
                refresh(probe = tick % PROBE_EVERY == 0)
                tick++
                delay(POLL_MS)
            }
        }
    }

    suspend fun refresh(probe: Boolean = false) {
        val attached = withContext(Dispatchers.IO) { runCatching { mounter.attached() }.getOrDefault(emptyList()) }
        val fresh = attached.filter { !spaces.containsKey(it.target) }
        if (probe || fresh.isNotEmpty()) withContext(Dispatchers.IO) {
            for (a in if (probe) attached else fresh) {
                // Signed in with what this session mounted it with, so the space can be read.
                val r = Probe.check(signedIn(a.target))
                val before = spaces[a.target]
                spaces[a.target] = ((r as? ProbeResult.Ok)?.space ?: before?.first) to MountModel.nextHealth(before?.second, r)
            }
        }
        spaces.keys.retainAll(attached.map { it.target }.toSet())
        val taken = (mounter as? WindowsMounter)?.let { m ->
            withContext(Dispatchers.IO) { runCatching { m.takenLetters() }.getOrDefault(emptySet()) }
        } ?: emptySet()
        _taken.value = taken
        _letterFree.value = !usesLetters ||
            MountModel.canTakeLetter(taken, attached.mapNotNull { DriveLetters.letterOf(it.where) }.toSet())
        // A drive mapped before the list was saved still gets a row, so it can be unmounted here.
        MountModel.adopt(_known.value, attached, peers.value).let { if (it != _known.value) save(it) }
        _mounts.value = attached.map { a ->
            val s = spaces[a.target]
            val h = s?.second
            MountView(a, s?.first, answering = if (!a.connected) false else h?.answering, note = h?.note)
        }
        followMoves()
        if (probe || fresh.isNotEmpty() || peers.value != heard) { heard = peers.value; putBack() }
    }

    private var heard: List<Peer> = emptyList()

    /** The sign-in this session has for [t], on it. */
    private fun signedIn(t: DavTarget): DavTarget = signIns[signInKey(t)]?.let { (u, p) -> t.copy(user = u, password = p) } ?: t

    /**
     * Drives this tool makes itself go when it is turned off, so it puts them back: each one that was
     * up, on its letter, once its phone answers. Nothing is said about one that doesn't answer yet.
     *
     * A share that asks for a sign-in stays for Mount to bring back: its password is never kept.
     *
     * Windows' own drives are taken over the same way once the tool can make drives: same letter,
     * same name, only when the phone answers and nothing on the drive is open.
     */
    private fun putBack() {
        val m = mounter as? WindowsMounter ?: return
        if ("back" in _busy.value) return
        val rows = MountModel.rows(_known.value, MountModel.seen(peers.value, _swept.value), _mounts.value.map { it.attached })
            .filter { it.id !in _busy.value && it.phone != null }
        if (!remounts()) return
        val due = rows.filter { if (it.drive == null) it.phone!!.keep else !it.drive.own }
        if (due.isEmpty()) return
        _busy.update { it + "back" }
        scope.launch {
            var changed = false
            for (row in due) {
                val phone = row.phone ?: continue
                if (row.id in _busy.value) continue
                val old = row.drive
                val base = old?.target ?: phone.target
                val target = signedIn(row.peer?.let { base.copy(host = it.host, port = it.port, secure = it.secure) } ?: base)
                _busy.update { it + row.id }
                val r = withContext(Dispatchers.IO) {
                    if (!m.hasDriver || Probe.check(target) !is ProbeResult.Ok) return@withContext null
                    val letter = DriveLetters.letterOf(old?.where) ?: phone.letter
                    if (old != null && m.unmount(old) is MountResult.Failed) return@withContext null
                    // Its own letter when nobody took it since, or else the next free one.
                    m.mount(target, phone.label, letter?.takeIf { it !in m.takenLetters() })
                }
                _busy.update { it - row.id }
                if (r is MountResult.Ok) {
                    remember(target)
                    save(MountModel.upsert(_known.value, phone.copy(
                        host = target.host, port = target.port, secure = target.secure,
                        letter = DriveLetters.letterOf(r.where) ?: phone.letter, keep = true,
                    )))
                    changed = true
                }
            }
            _busy.update { it - "back" }
            if (changed) refresh()
        }
    }

    /** Whether the tool can put its drive driver on this PC and hasn't: Windows then asks once. */
    val driverMissing: Boolean get() = (mounter as? WindowsMounter)?.let { !it.hasDriver && it.canInstallDriver } == true

    /** Windows said no to the driver this session, so Mount doesn't ask again by itself; the window offers Try again. */
    private val _refused = MutableStateFlow(false)
    val driverRefused: StateFlow<Boolean> = _refused.asStateFlow()

    /** Whether phone drives here are the tool's own (WinFsp), not Windows' network drives. */
    val ownDrives: Boolean get() = (mounter as? WindowsMounter)?.hasDriver == true

    /** Whether the tool carries the driver and can put it on this PC. */
    val canAddDriver: Boolean get() = (mounter as? WindowsMounter)?.canInstallDriver == true

    /** Whether this system has the choice of drives at all (Windows). */
    val choosesDrives: Boolean get() = mounter is WindowsMounter

    /** Put the driver on this PC, and take this PC's drives over with it. [onDone] hears whether it is here. */
    fun installDriver(onDone: (Boolean) -> Unit = {}) {
        if ("driver" in _busy.value) return
        _busy.update { it + "driver" }
        scope.launch {
            val ok = withContext(Dispatchers.IO) { (mounter as? WindowsMounter)?.installDriver() == true }
            _refused.value = !ok
            _problem.value = withContext(Dispatchers.IO) { mounter.unavailable() }
            _busy.update { it - "driver" }
            if (ok) refresh(probe = true)
            onDone(ok)
        }
    }

    /**
     * A phone that moved reconnects on its own, and the window says so afterwards.
     *
     * A dead drive whose phone is seen by id elsewhere is remounted there; a dead drive whose
     * phone is seen nowhere starts a sweep, at most once a minute, to look for it.
     */
    private fun followMoves() {
        val rows = MountModel.rows(_known.value, MountModel.seen(peers.value, _swept.value), _mounts.value.map { it.attached })
        val views = _mounts.value.associateBy { it.attached }
        var lost = false
        for (row in rows) {
            val view = row.drive?.let { views[it] }
            // A letter chosen while it did not answer, taken now that it does.
            MountModel.pendingMove(row, view?.answering, _taken.value)?.let { to ->
                if (row.id !in _busy.value) {
                    val label = row.label
                    changeLetter(row, MountModel.LetterChoice(to)) { err ->
                        _notices.update { it + (if (err == null) "$label answers again, and moved to $to:." else "$label answers again, and moving it to $to: failed: $err") }
                    }
                }
            }
            if (MountModel.shouldAutoRemount(row, view?.answering, tried)) {
                val to = MountModel.movedTo(row) ?: continue
                tried += MountModel.attemptKey(row, to)
                val label = row.label
                remount(row, view) { err ->
                    val where = DriveLetters.letterOf(row.drive?.where)?.let { "$it:" } ?: "The drive"
                    val notice = when {
                        err == null -> MountModel.movedNotice(label, to, where)
                        (_errors.value[row.id]?.code) == 403 -> MountModel.codeChangedNotice(label, to)
                        else -> "$label moved to ${to.host}:${to.port}, and reconnecting failed: $err"
                    }
                    _notices.update { it + notice }
                }
            } else if (view?.answering == false && row.phone?.deviceId?.isNotBlank() == true && MountModel.movedTo(row) == null) {
                lost = true
            }
        }
        if (lost && System.currentTimeMillis() - sweptAt > SWEEP_EVERY_MS) runSweep()
    }

    /** Look for phones on this PC's subnets; see [Sweep]. */
    private fun runSweep() {
        if ("sweep" in _busy.value) return
        sweptAt = System.currentTimeMillis()
        _busy.update { it + "sweep" }
        val ports = setOf(Sweep.PHONE_PORT) + _known.value.map { it.port } + peers.value.map { it.port }
        // Wherever a device has been: saved drives' hosts and every address a share was heard on.
        val seen = peers.value + _swept.value
        val known = _known.value.map { it.host }.toSet() + seen.flatMap { it.addresses.ifEmpty { listOf(it.host) } }
        scope.launch {
            _swept.value = withContext(Dispatchers.IO) { runCatching { sweep(ports, known) }.getOrDefault(_swept.value) }
            _busy.update { it - "sweep" }
            refresh()
        }
    }

    /**
     * Probe, free the letter if another Filet drive holds it, mount, and save the row.
     *
     * The address comes from the live peer when there is one, so a phone that came back on a new
     * address is mounted there, and from the saved entry otherwise. [onDone] runs on the event
     * thread with null on success.
     */
    /** The sign-ins this session mounted with, by endpoint. Memory only: never written anywhere. */
    private val signIns = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    private fun signInKey(t: DavTarget) = "${t.host.lowercase()}:${t.port}/${t.code}"

    private fun remember(t: DavTarget) {
        if (t.user.isNotEmpty()) signIns[signInKey(t)] = t.user to t.password else signIns.remove(signInKey(t))
    }

    /**
     * Change a saved share: its name, address, port, access code or sign-in. A change of where it
     * points is tried first; a mounted drive is then mounted again on the same letter. A name alone
     * is [rename].
     */
    fun edit(
        row: MountModel.PhoneRow,
        label: String,
        host: String,
        port: Int,
        code: String,
        user: String,
        password: String,
        onDone: (String?) -> Unit,
    ) {
        val phone = row.phone ?: return onDone("Mount it first.")
        val clean = DavTarget.cleanCode(code) ?: return onDone("Type the access code shown on the device.")
        val name = label.trim().ifEmpty { phone.name }
        if (!MountModel.moves(phone, host, port, clean, user, password)) return rename(row, name, onDone)
        val target = DavTarget(host.trim(), port, phone.secure, phone.base, clean, user.trim(), password)
        val drive = row.drive
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                when (val pr = Probe.check(target)) {
                    is ProbeResult.Refused -> MountResult.Failed(pr.message, pr.status)
                    ProbeResult.Unreachable -> MountResult.Failed(ProbeErrors.UNREACHABLE)
                    is ProbeResult.Ok -> {
                        spaces[target.bare()] = pr.space to MountModel.Health(true)
                        if (drive == null) MountResult.Ok("")
                        else (mounter.unmount(drive, force = false) as? MountResult.Failed)
                            ?: mounter.mount(target, name, DriveLetters.letterOf(drive.where))
                    }
                }
            }
            if (r is MountResult.Ok) {
                remember(target)
                save(MountModel.upsert(_known.value, phone.copy(
                    label = name, host = target.host, port = target.port, code = target.code, user = target.user,
                    letter = if (drive != null) DriveLetters.letterOf(r.where) ?: phone.letter else phone.letter,
                )))
            }
            finish(id, r)
            onDone((r as? MountResult.Failed)?.message)
        }
    }

    fun mount(
        row: MountModel.PhoneRow,
        label: String,
        code: String,
        letter: MountModel.LetterChoice?,
        user: String = "",
        password: String = "",
        onDone: (String?) -> Unit,
    ) {
        val clean = DavTarget.cleanCode(code) ?: return onDone("Type the access code shown on the device.")
        val target = (row.peer?.let { MountModel.targetOf(it, clean) } ?: row.phone?.target?.copy(code = clean))
            ?.copy(user = user.trim(), password = password)
            ?: return onDone("This device has left the network.")
        val name = label.trim().ifEmpty { row.peer?.name ?: row.phone?.name.orEmpty() }
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        val ousted = heldBy(letter)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                // Probe first: the share answers a wrong code with a distinct status in a second,
                // where the redirector folds it into one error after a long timeout.
                when (val pr = Probe.check(target)) {
                    is ProbeResult.Refused -> MountResult.Failed(pr.message, pr.status)
                    ProbeResult.Unreachable -> MountResult.Failed(ProbeErrors.UNREACHABLE)
                    is ProbeResult.Ok -> {
                        spaces[target.bare()] = pr.space to MountModel.Health(true)
                        // The first drive on this PC brings the driver for it. A no to Windows' question
                        // is taken as one: the drive is then made the way Windows itself does.
                        if (driverMissing && !_refused.value) {
                            _busy.update { it + "driver" }
                            try {
                                _refused.value = !(mounter as WindowsMounter).installDriver()
                            } finally {
                                _busy.update { it - "driver" }
                            }
                        }
                        free(letter) ?: mounter.mount(target, name, letter?.letter)
                    }
                }
            }
            if (result is MountResult.Ok) {
                remember(target)
                val peer = row.peer
                save(MountModel.upsert(without(ousted), KnownPhone(
                    id = id,
                    name = peer?.name ?: row.phone?.name ?: name,
                    label = name,
                    host = target.host, port = target.port, code = target.code,
                    secure = target.secure, base = target.base,
                    deviceId = peer?.deviceId?.takeIf { it.isNotBlank() } ?: row.phone?.deviceId.orEmpty(),
                    letter = DriveLetters.letterOf(result.where) ?: row.phone?.letter,
                    user = target.user,
                    keep = (mounter as? WindowsMounter)?.hasDriver == true,
                )))
            }
            finish(id, result)
            onDone((result as? MountResult.Failed)?.message)
        }
    }

    fun unmount(row: MountModel.PhoneRow, view: MountView?, force: Boolean = false) {
        val drive = row.drive ?: return
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        scope.launch {
            // A drive nothing answers behind cannot have open files worth waiting on.
            val r = withContext(Dispatchers.IO) { mounter.unmount(drive, force || view?.answering == false) }
            if (r is MountResult.Ok) save(_known.value.map { if (it.id == row.phone?.id) it.copy(keep = false) else it })
            finish(id, r)
        }
    }

    /**
     * Call the drive [label] here, and in Explorer when it is mounted.
     *
     * The saved name changes even if the OS refuses, so the row shows what was asked for and the
     * refusal says why Explorer does not.
     */
    fun rename(row: MountModel.PhoneRow, label: String, onDone: (String?) -> Unit) {
        val name = label.trim().ifEmpty { return onDone("Type a name.") }
        val phone = row.phone ?: return onDone("Mount it first; the name is set in the mount dialog.")
        save(_known.value.map { if (it.id == phone.id) it.copy(label = name) else it })
        val drive = row.drive ?: return onDone(null)
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        scope.launch {
            val r = withContext(Dispatchers.IO) { mounter.relabel(drive, name) }
            finish(id, r)
            onDone((r as? MountResult.Failed)?.message)
        }
    }

    /**
     * Move a mounted drive to another letter: unmount, free the new letter if a Filet drive holds
     * it, and mount again.
     *
     * Windows has no call that moves a mapping, so this is the only way. If the second mount
     * fails, the drive is put back on its old letter, so a refused move does not also lose it.
     */
    fun changeLetter(row: MountModel.PhoneRow, choice: MountModel.LetterChoice, onDone: (String?) -> Unit) {
        val drive = row.drive ?: return onDone("It is not mounted.")
        val phone = row.phone ?: return onDone("It is not mounted.")
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        val ousted = heldBy(choice)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                (mounter.unmount(drive) as? MountResult.Failed) ?: run {
                    val target = signedIn(drive.target)
                    val moved = free(choice) ?: mounter.mount(target, phone.label, choice.letter)
                    if (moved is MountResult.Failed) mounter.mount(target, phone.label, DriveLetters.letterOf(drive.where))
                    moved
                }
            }
            if (r is MountResult.Ok) save(without(ousted).map { if (it.id == phone.id) it.copy(letter = DriveLetters.letterOf(r.where), moveTo = null) else it })
            finish(id, r)
            onDone((r as? MountResult.Failed)?.message)
        }
    }

    /**
     * A letter for a phone that does not answer, or is not mounted: kept, and used when it can
     * be. A mounted drive moves there once it answers again ([followMoves]); one not mounted
     * mounts there next time.
     */
    fun letterLater(row: MountModel.PhoneRow, letter: Char) {
        val phone = row.phone ?: return
        save(_known.value.map {
            when {
                it.id != phone.id -> it
                row.drive != null -> it.copy(moveTo = letter.takeIf { l -> l != DriveLetters.letterOf(row.drive.where) })
                else -> it.copy(letter = letter, moveTo = null)
            }
        })
    }

    /**
     * Move a drive left on an old address to the one its phone answers on now: probe the new
     * address with the same code, unmount the old drive, and mount on the same letter.
     *
     * A button, not automatic, until moved devices are detected on their own.
     */
    fun remount(row: MountModel.PhoneRow, view: MountView?, onDone: (String?) -> Unit) {
        val drive = row.drive ?: return onDone("It is not mounted.")
        val peer = MountModel.movedTo(row) ?: return onDone("The device is already at that address.")
        val phone = row.phone ?: return onDone("It is not mounted.")
        val target = signedIn(drive.target).copy(host = peer.host, port = peer.port, secure = peer.secure)
        val id = row.id
        if (id in _busy.value) return
        _busy.update { it + id }
        _errors.update { it - id }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                when (val pr = Probe.check(target)) {
                    is ProbeResult.Refused -> MountResult.Failed(pr.message, pr.status)
                    ProbeResult.Unreachable -> MountResult.Failed(ProbeErrors.UNREACHABLE)
                    is ProbeResult.Ok -> {
                        spaces[target.bare()] = pr.space to MountModel.Health(true)
                        // A drive of ours is pointed at the new address where it stands, and a copy waiting
                        // on it goes on. Windows' is taken down first: its old address answers nothing, so
                        // nothing open on it can be saved by waiting.
                        if (mounter.retarget(drive, target)) MountResult.Ok(drive.where)
                        else (mounter.unmount(drive, force = view?.answering == false) as? MountResult.Failed)
                            ?: mounter.mount(target, phone.label, DriveLetters.letterOf(drive.where))
                    }
                }
            }
            if (r is MountResult.Ok) remember(target)
            if (r is MountResult.Ok) save(MountModel.upsert(_known.value, phone.copy(
                host = target.host, port = target.port, secure = target.secure,
                deviceId = peer.deviceId.ifBlank { phone.deviceId },
                letter = DriveLetters.letterOf(r.where) ?: phone.letter,
            )))
            finish(id, r)
            onDone((r as? MountResult.Failed)?.message)
        }
    }

    /** Drop a saved phone that is not mounted. A mounted one has to be unmounted first. */
    fun forget(row: MountModel.PhoneRow) {
        if (row.drive != null || row.phone == null) return
        _errors.update { it - row.id }
        save(_known.value.filterNot { it.id == row.phone.id })
    }

    /**
     * Ask again now: re-read the drives, probe every one, and restart discovery.
     *
     * Discovery is passive - a host that announced while this PC was asleep, or whose packet was
     * lost, is not heard until it announces again. [rescan] is the watch's own restart.
     */
    fun refreshNow(rescan: () -> Unit) {
        if ("refresh" in _busy.value) return
        _busy.update { it + "refresh" }
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { rescan() } }
            refresh(probe = true)
            _busy.update { it - "refresh" }
            // Refresh is the one place a person asks to look harder, so it also sweeps.
            runSweep()
        }
    }

    fun raiseLimit() {
        if ("limit" in _busy.value) return
        _busy.update { it + "limit" }
        scope.launch {
            _limit.value = withContext(Dispatchers.IO) { WebClientLimit.raise() }
            _busy.update { it - "limit" }
        }
    }

    /** The share whose drive [choice] takes the letter of. */
    private fun heldBy(choice: MountModel.LetterChoice?): DavTarget? = choice?.takeIf { it.replaces != null }
        ?.let { c -> _mounts.value.firstOrNull { DriveLetters.letterOf(it.attached.where) == c.letter } }?.attached?.target

    /** The saved phones, with [ousted]'s drive no longer one to put back: another has its letter by choice. */
    private fun without(ousted: DavTarget?): List<KnownPhone> =
        if (ousted == null) _known.value else _known.value.map { if (it.target.sameShare(ousted)) it.copy(keep = false) else it }

    /** Unmount the Filet drive on [choice]'s letter when it replaces one. Null when nothing failed. */
    private fun free(choice: MountModel.LetterChoice?): MountResult.Failed? {
        val holder = choice?.replaces ?: return null
        val drive = mounter.attached().firstOrNull { DriveLetters.letterOf(it.where) == choice.letter } ?: return null
        val r = mounter.unmount(drive) as? MountResult.Failed ?: return null
        return r.copy(message = "${choice.letter}: ($holder) could not be unmounted. ${r.message}")
    }

    private fun save(phones: List<KnownPhone>) {
        _known.value = phones
        runCatching { savePhones(phones) }
    }

    private suspend fun finish(id: String, r: MountResult) {
        if (r is MountResult.Failed) _errors.update { it + (id to r) }
        _busy.update { it - id }
        refresh()
    }

    private companion object {
        // every 3 seconds, are you mounted yet
        const val POLL_MS = 3_000L
        /** Probe every share every this-many polls: about thirty seconds. */
        const val PROBE_EVERY = 10
        const val SWEEP_EVERY_MS = 60_000L
    }
}
