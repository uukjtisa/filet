package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.Autostart
import dev.niccc2007.filet.desktop.CloseTo
import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.HostService
import dev.niccc2007.filet.desktop.Mdns
import dev.niccc2007.filet.desktop.PeerWatch
import dev.niccc2007.filet.desktop.PresenceBeacon
import dev.niccc2007.filet.desktop.ShareLink
import dev.niccc2007.filet.desktop.SingleInstance
import dev.niccc2007.filet.desktop.link.CoreLink
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Mounters
import dev.niccc2007.filet.desktop.mount.WindowsMounter
import dev.niccc2007.filet.desktop.ui.MountController
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.MountView
import dev.niccc2007.filet.desktop.sharesAtLaunch
import dev.niccc2007.filet.desktop.ui.TrayWords
import dev.niccc2007.filet.desktop.ui.startsInTray
import dev.niccc2007.filet.desktop.update.Offer
import dev.niccc2007.filet.desktop.update.Updater
import dev.niccc2007.filet.desktop.update.Version
import dev.niccc2007.filet.desktop.usb.AdbHost
import dev.niccc2007.filet.desktop.usb.PluggedController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The part of the tool that is always there: sharing, drives, discovery, USB phones, updates and the
 * tray. The window is another process ([WindowHost]) that shows what is here and asks for changes
 * over [CoreLink], so none of the window's toolkit is ever loaded in this one (`CoreIsSmallTest`).
 *
 * Everything that changes state runs on one thread, as it did when that thread was the window's.
 */
internal class Core(private val args: List<String>, private val instance: SingleInstance) {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "filet-core") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(
        SupervisorJob() + thread + CoroutineExceptionHandler { _, e -> System.err.println("core: $e") },
    )
    private val over = CountDownLatch(1)
    private val finishing = AtomicBoolean(false)

    private val mdns = Mdns()
    private val host = HostService(mdns = mdns, indexes = true)
    private val watch = PeerWatch(mdns, host.deviceId)
    private val presence = PresenceBeacon(mdns, { host.name }, host.deviceId)
    private val mounter = Mounters.forThisOs()
    private val mounts = MountController(
        mounter, watch.peers, scope, loadPhones = { host.phones }, savePhones = host::savePhones,
        remounts = { host.remount }, selfId = host.deviceId,
    )
    private val updater = Updater(scope).also { it.noteArgs(args) }
    private val plugged = PluggedController(
        scope, AdbHost(AdbHost.bundledHere()), autoStart = host::startsElevated, setAutoStart = host::setElevatedAuto,
    )
    private val traffic = Traffic(host.configFile.toFile().resolveSibling("traffic.properties")).also { it.keepAll(host.graph.keep) }
    private val memory = MemoryUse()
    private val facts = MutableStateFlow(Facts())
    /** [WindowHost.shown], from before there is one: the link is made first. */
    private val shownNow = MutableStateFlow(Shown(0, up = false))
    private val tray = CoreTray(
        now = ::trayNow, act = { id -> scope.launch { fromTray(id) } }, open = { scope.launch { show(null) } },
    )

    private val link: CoreLink = CoreLink(Version.current, values(), calls(), watched = { yes -> scope.launch { window.connected(yes); memory.changed(); if (yes) traffic.nudge() } })
    private val window = WindowHost(scope, start = { page -> startWindow(link, page) })

    /** Runs until the tool is shut down. */
    fun run() {
        link.open()
        val hidden = startsInTray(args.toTypedArray(), host.trayAtStart, tray.supported)
        // The window first: it takes the longest, and nothing below has to be there for it to begin.
        if (!hidden) scope.launch { show(null, small = Autostart.FLAG in args) }
        scope.launch {
            learn()
            tray.put()
            if (hidden) tray.card(already = false)
            wire()
            mounts.start()
            plugged.start()
            traffic.run(scope, watching = { window.isUp || tray.isOpen }, readMemory = memory::read)
        }
        Thread({
            watch.start()
            presence.start()
            Announced.start()
            // An install that moved leaves a login entry pointing at the old path; point it here.
            runCatching { Autostart.repair() }
            if (sharesAtLaunch(args.toTypedArray(), host.wasSharing)) host.start()?.let { System.err.println(it) }
        }, "filet-start").apply { isDaemon = true; start() }
        over.await()
    }

    private fun wire() {
        host.onBytes { path, n, out ->
            traffic.moved(path.substringAfterLast('/'), n, out, Traffic.folderOf(path.trimStart('/'), host.shares.value.map { it.path }))
        }
        (mounter as? WindowsMounter)?.apply {
            onBytes { where, label, name, n, out -> traffic.moved(name, n, out, Traffic.drive(where, label)) }
            onUnsent { name, kept -> mounts.tell("$name could not be sent. It is kept at ${kept.path}") }
        }
        // The host picks its address from the subnet a discovered peer is on, so it hears every change.
        scope.launch { watch.peers.collect { host.notePeers(it); tray.changed() } }
        scope.launch { host.running.collect { learn(); tray.changed() } }
        scope.launch { mounts.mounts.collect { tray.changed() } }
        scope.launch { mounts.busy.collect { learn() } }
        scope.launch { traffic.view.collect { if (tray.isOpen) tray.changed() } }
        scope.launch {
            for (ask in instance.asks) when (ask) {
                SingleInstance.Ask.SHOW -> show(null)
                SingleInstance.Ask.QUIT -> quit()
            }
        }
        // A first look shortly after starting, then twice a day.
        scope.launch {
            delay(8_000)
            while (true) {
                updater.check(manual = false)
                // twice a day is plenty
                delay(12 * 60 * 60 * 1000L)
            }
        }
        // The memory a copy took goes back once nothing has moved for a while.
        scope.launch {
            var quiet = 0L
            var since = Long.MAX_VALUE / 2
            while (true) {
                delay(HeapRest.LOOK_MS)
                quiet = if (traffic.busy()) 0 else quiet + HeapRest.LOOK_MS
                since += HeapRest.LOOK_MS
                if (HeapRest.look(quiet, since)) since = 0
            }
        }
        // Who is connected fades rather than ends, so it is counted, and only while it can be seen.
        scope.launch {
            while (true) {
                if (window.isUp) { facts.value = facts.value.copy(connected = host.connected()); lookAtIndex() }
                delay(5_000)
            }
        }
    }

    private fun learn() {
        facts.value = Facts(
            name = host.name, deviceId = host.deviceId, version = Version.current, preferredPort = host.preferredPort,
            connected = host.connected(), autostart = Autostart.isEnabled(), autostartWhy = Autostart.unavailable(),
            trayAtStart = host.trayAtStart, tray = tray.supported, closeTo = host.closeTo, trayCard = host.trayCard,
            newWritable = host.newWritable, remount = host.remount, openOnMount = host.openOnMount, plugAll = host.elevatedAll,
            usesLetters = mounts.usesLetters, ownDrives = mounts.ownDrives, canAddDriver = mounts.canAddDriver,
            choosesDrives = mounts.choosesDrives, canInstall = updater.canInstall, canUninstall = updater.canUninstall, graph = host.graph,
            index = facts.value.index,
            showsMemory = dev.niccc2007.filet.desktop.mount.Platform.current != dev.niccc2007.filet.desktop.mount.Platform.OTHER,
        )
    }

    private suspend fun lookAtIndex(fresh: Boolean = false) {
        val found = withContext(Dispatchers.IO) { host.indexFacts(fresh) }
        facts.value = facts.value.copy(index = found)
    }

    private fun show(page: String?, small: Boolean = false) {
        SingleInstance.allowFront()
        tray.cardGone()
        runCatching { window.open(page, small) }.onFailure { System.err.println("window: $it") }
    }

    private fun toTray() {
        window.closed()
        if (host.trayCard) tray.card(already = false)
    }

    // ── what the window sees and asks for ────────────────────────────────────────────────────

    private fun values(): Map<String, StateFlow<*>> = mapOf(
        Names.FACTS to facts, Names.SHOWN to shownNow, Names.TRAFFIC to traffic.view,
        Names.SHARES to host.shares, Names.RUNNING to host.running, Names.ADDRESS to host.address, Names.ENDPOINTS to host.endpoints,
        Names.PORT to host.port, Names.MISSING to host.missing, Names.ADDRESSES to host.addresses,
        Names.CHOSEN to host.chosenAddress, Names.HOW to host.addressHow, Names.PEERS to watch.peers,
        Names.KNOWN to mounts.known, Names.MOUNTS to mounts.mounts, Names.TAKEN to mounts.taken, Names.PROBLEM to mounts.problem,
        Names.LETTER_FREE to mounts.letterFree, Names.LIMIT to mounts.limit, Names.BUSY to mounts.busy, Names.ERRORS to mounts.errors,
        Names.SWEPT to mounts.swept, Names.NOTICES to mounts.notices, Names.REFUSED to mounts.driverRefused,
        Names.PLUGGED to plugged.phones, Names.UPDATE to updater.state, Names.UPDATE_NOTICE to updater.notice,
    )

    private fun calls(): Map<String, suspend (List<Any?>) -> Any?> {
        val all = HashMap<String, suspend (List<Any?>) -> Any?>()
        /** Done on the core's thread, and the settings read again after it. */
        fun on(name: String, act: suspend (List<Any?>) -> Any?) {
            all[name] = { a -> withContext(thread) { act(a).also { learn() } } }
        }
        fun unit(name: String, act: suspend (List<Any?>) -> Unit) = on(name) { act(it); null }

        on("start") { host.start() }
        unit("stop") { host.stop() }
        on("addShares") { a -> host.addShares((a[0] as List<*>).map { it as String }, writable = host.newWritable) }
        on("moveShare") { host.moveShare(it[0] as String, it[1] as String) }
        unit("removeShare") { host.removeShare(it[0] as String) }
        unit("setWritable") { host.setWritable(it[0] as String, it[1] as Boolean) }
        on("setSignIn") { host.setSignIn(it[0] as String, it[1] as String, it[2] as String) }
        on("setCode") { host.setCode(it[0] as String, it[1] as String?) }
        unit("renameShare") { host.rename(it[0] as String, it[1] as String) }
        unit("lookForExplorer") { lookAtIndex(fresh = true) }
        unit("deleteIndex") { withContext(Dispatchers.IO) { host.deleteIndex() }; lookAtIndex() }
        unit("buildIndex") { host.buildIndex(); lookAtIndex() }
        unit("openIndexFolder") { host.indexDir.mkdirs(); openPath(host.indexDir.path) }
        on("setPort") { host.setPort(it[0] as Int) }
        unit("chooseAddress") { host.chooseAddress(it[0] as String?) }
        unit("setName") { host.setName(it[0] as String) }

        unit("autostart") { host.autostart = Autostart.set(it[0] as Boolean) }
        unit("trayAtStart") { host.trayAtStart = it[0] as Boolean }
        unit("closeTo") { host.closeTo = it[0] as CloseTo }
        unit("trayCard") { host.trayCard = it[0] as Boolean }
        unit("newWritable") { host.newWritable = it[0] as Boolean }
        unit("remount") { host.remount = it[0] as Boolean }
        unit("openOnMount") { host.openOnMount = it[0] as Boolean }

        on("mount") { a ->
            val row = a[0] as MountModel.PhoneRow
            answered(row) { mounts.mount(row, a[1] as String, a[2] as String, a[3] as MountModel.LetterChoice?, a[4] as String, a[5] as String, it) }
                .also { why -> if (why == null && host.openOnMount) openMounted(row) }
        }
        on("edit") { a ->
            val row = a[0] as MountModel.PhoneRow
            answered(row) { mounts.edit(row, a[1] as String, a[2] as String, a[3] as Int, a[4] as String, a[5] as String, a[6] as String, it) }
        }
        on("changeLetter") { a ->
            val row = a[0] as MountModel.PhoneRow
            answered(row) { mounts.changeLetter(row, a[1] as MountModel.LetterChoice, it) }
        }
        on("remountRow") { a ->
            val row = a[0] as MountModel.PhoneRow
            answered(row) { mounts.remount(row, a[1] as MountView?, it) }
        }
        unit("unmount") { mounts.unmount(it[0] as MountModel.PhoneRow, it[1] as MountView?, it[2] as Boolean) }
        unit("letterLater") { mounts.letterLater(it[0] as MountModel.PhoneRow, it[1] as Char) }
        unit("forget") { mounts.forget(it[0] as MountModel.PhoneRow) }
        unit("dismiss") { mounts.dismiss(it[0] as String) }
        unit("refresh") { mounts.refreshNow { watch.rescan(); plugged.refresh() } }
        unit("raiseLimit") { mounts.raiseLimit() }
        unit("installDriver") { mounts.installDriver() }

        unit("plugAll") { host.elevatedAll = it[0] as Boolean; plugged.refresh() }
        unit("plugStart") { plugged.start(it[0] as String) }
        unit("plugStop") { plugged.stop(it[0] as String) }
        unit("plugAuto") { plugged.setAuto(it[0] as String, it[1] as Boolean) }

        unit("check") { updater.check(manual = true) }
        unit("install") { updater.install(it[0] as Offer, share = host.running.value, quit = ::quit) }
        unit("resetUpdate") { updater.reset() }
        unit("dismissNotice") { updater.dismissNotice() }
        on("uninstall") { updater.uninstall(it[0] as Boolean, quit = ::quit) }

        unit("graph") { host.graph = it[0] as GraphLook; traffic.keepAll(host.graph.keep) }
        // Asked for with every reading, so past the settings that every other call reads again.
        all["readings"] = { a -> withContext(thread) { traffic.page(a[0] as Long) } }

        unit("closed") { toTray() }
        unit("quit") { quit() }
        return all
    }

    /** A drive's change, waited for. One already under way for the same phone is never answered, so it isn't started. */
    private suspend fun answered(row: MountModel.PhoneRow, start: ((String?) -> Unit) -> Unit): String? {
        if (row.id in mounts.busy.value) return "Still working on ${row.label}."
        val done = CompletableDeferred<String?>()
        start { done.complete(it) }
        return done.await()
    }

    private fun openMounted(row: MountModel.PhoneRow) {
        val phone = mounts.known.value.firstOrNull { it.id == row.id } ?: return
        mounts.mounts.value.firstOrNull { it.attached.target.sameShare(phone.target) }?.let { openPath(it.attached.where) }
    }

    // ── the tray ─────────────────────────────────────────────────────────────────────────────

    /** Read on the drawing thread; everything here is a value already at hand. */
    private fun trayNow(): TrayItems.Now {
        val f = facts.value
        val shares = host.shares.value
        val running = host.running.value
        val first = host.endpoints.value.firstOrNull()?.takeIf { running }
        val t = traffic.view.value
        val rows = MountModel.rows(mounts.known.value, MountModel.seen(watch.peers.value, mounts.swept.value), mounts.mounts.value.map { it.attached })
        return TrayItems.Now(
            sharing = running,
            address = host.address.value?.let(TrayWords::hostPort),
            folders = shares.map { TrayItems.Folder(it.path, it.name, it.writable) },
            drives = rows.mapNotNull { r -> r.drive?.let { TrayItems.Drive(it.where, r.label) } },
            devices = rows.filter { it.online }.map { it.label }.distinct(),
            speed = (t.sentSpeed + t.receivedSpeed).takeIf { t.moving != null }, moving = t.moving,
            autostart = f.autostart, canAutostart = f.autostartWhy == null, trayAtStart = f.trayAtStart,
            link = first?.let { ShareLink.of(host.name, host.deviceId, it) }, linkName = first?.name.orEmpty(),
        )
    }

    private fun fromTray(id: String) {
        when {
            id == "open" -> show(null)
            id == "start" -> host.start()?.let { System.err.println(it) }
            id == "stop" -> host.stop()
            id == "quit" -> quit()
            id == "set:autostart" -> host.autostart = Autostart.set(!facts.value.autostart)
            id == "set:tray" -> host.trayAtStart = !host.trayAtStart
            id == "copy:address" -> host.address.value?.let { tray.copy(TrayWords.hostPort(it)) }
            id == "copy:code" -> host.endpoints.value.firstOrNull()?.let { tray.copy(it.code) }
            id.startsWith("folder:") || id.startsWith("drive:") -> openPath(id.substringAfter(':'))
            id.startsWith("page:") -> show(id.substringAfter(':'))
        }
        learn()
        tray.changed()
    }

    // ── the way out ──────────────────────────────────────────────────────────────────────────

    /** Every way to shut down ends here, once. */
    private fun quit() {
        if (!finishing.compareAndSet(false, true)) return
        // Off the core's thread, which may be the one waiting on a share that has gone quiet.
        Thread({
            runCatching { window.end() }
            runCatching { tray.gone() }
            link.close()
            traffic.save()
            // First, with more time than the rest: an edit on one of the tool's own drives is sent now or kept here.
            capped(20_000) { mounter.close() }
            // Goodbye packets, so phones drop this PC's rows now rather than when its records expire.
            capped(4_000) { host.close(); watch.stop(); presence.stop(); mdns.close() }
            instance.close()
            over.countDown()
        }, "filet-exit").start()
    }

    private fun capped(ms: Long, act: () -> Unit) =
        Thread({ runCatching(act).onFailure { System.err.println("closing: $it") } }, "filet-closing").apply { isDaemon = true; start(); join(ms) }

    init {
        scope.launch { window.shown.collect { shownNow.value = it } }
    }

    companion object {
        /** Off the caller's thread: opening a drive whose phone just went quiet blocks until it times out. */
        fun openPath(where: String) {
            Thread {
                runCatching { java.awt.Desktop.getDesktop().open(File(if (where.endsWith(":")) "$where\\" else where)) }
            }.apply { isDaemon = true }.start()
        }
    }
}
