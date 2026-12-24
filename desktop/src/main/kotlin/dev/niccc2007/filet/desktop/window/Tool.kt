package dev.niccc2007.filet.desktop.window

import dev.niccc2007.filet.desktop.AddressHow
import dev.niccc2007.filet.desktop.CloseTo
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.HostAddress
import dev.niccc2007.filet.desktop.KnownPhone
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.core.Facts
import dev.niccc2007.filet.desktop.core.Names
import dev.niccc2007.filet.desktop.core.SessionPage
import dev.niccc2007.filet.desktop.core.Shown
import dev.niccc2007.filet.desktop.core.TrafficView
import dev.niccc2007.filet.desktop.link.WindowLink
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.WebClientLimit
import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.MountView
import dev.niccc2007.filet.desktop.update.Offer
import dev.niccc2007.filet.desktop.update.UpdateState
import dev.niccc2007.filet.desktop.usb.PluggedController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The tool as the window knows it: every value it draws, and everything it can ask for. All of it is
 * in the other process (`core.Core`); this is the one place that names either across [link].
 */
internal class Tool(private val link: WindowLink, private val scope: CoroutineScope) {
    val up = link.up

    val facts = link.value(Names.FACTS, Facts())
    val shown = link.value(Names.SHOWN, Shown(0, up = false))
    val traffic = link.value(Names.TRAFFIC, TrafficView())
    val shares = link.value(Names.SHARES, emptyList<Share>())
    val running = link.value(Names.RUNNING, false)
    val address = link.value<String?>(Names.ADDRESS, null)
    val endpoints = link.value(Names.ENDPOINTS, emptyList<Endpoint>())
    val port = link.value(Names.PORT, 0)
    val missing = link.value(Names.MISSING, emptyList<Share>())
    val addresses = link.value(Names.ADDRESSES, emptyList<HostAddress>())
    val chosenAddress = link.value<HostAddress?>(Names.CHOSEN, null)
    val addressHow = link.value(Names.HOW, AddressHow.NOTHING)
    val peers = link.value(Names.PEERS, emptyList<Peer>())
    val known = link.value(Names.KNOWN, emptyList<KnownPhone>())
    val mounts = link.value(Names.MOUNTS, emptyList<MountView>())
    val taken = link.value(Names.TAKEN, emptySet<Char>())
    val problem = link.value<String?>(Names.PROBLEM, null)
    val letterFree = link.value(Names.LETTER_FREE, true)
    val limit = link.value<WebClientLimit.Verdict?>(Names.LIMIT, null)
    val busy = link.value(Names.BUSY, emptySet<String>())
    val errors = link.value(Names.ERRORS, emptyMap<String, MountResult.Failed>())
    val swept = link.value(Names.SWEPT, emptyList<Peer>())
    val notices = link.value(Names.NOTICES, emptyList<String>())
    val driverRefused = link.value(Names.REFUSED, false)
    val plugged = link.value(Names.PLUGGED, emptyList<PluggedController.Phone>())
    val update = link.value<UpdateState>(Names.UPDATE, UpdateState.Idle)
    val updateNotice = link.value<String?>(Names.UPDATE_NOTICE, null)

    /** Asks for [name]; [done] hears why it could not be, or null. */
    private fun ask(name: String, vararg args: Any?, done: (String?) -> Unit = {}) {
        scope.launch { done(runCatching { link.call<String?>(name, *args) }.getOrElse { it.message ?: "Filet Desktop did not answer." }) }
    }

    /** Several in order, stopping at the first that is refused; [done] hears why, or null. */
    fun inOrder(steps: List<Pair<String, List<Any?>>>, done: (String?) -> Unit) {
        scope.launch {
            for ((name, args) in steps) {
                val why = runCatching { link.call<String?>(name, *args.toTypedArray()) }.getOrElse { it.message ?: "Filet Desktop did not answer." }
                if (why != null) { done(why); return@launch }
            }
            done(null)
        }
    }

    fun start(done: (String?) -> Unit) = ask("start", done = done)
    fun stop() = ask("stop")
    fun moveShare(path: String, to: String, done: (String?) -> Unit) = ask("moveShare", path, to, done = done)
    fun removeShare(path: String) = ask("removeShare", path)
    fun setWritable(path: String, on: Boolean) = ask("setWritable", path, on)
    /** Every one of [paths], stopping at the first that can't be. */
    fun addShares(paths: List<String>, done: (String?) -> Unit) = inOrder(paths.map { "addShare" to listOf(it) }, done)
    fun lookForExplorer(done: (String?) -> Unit) = ask("lookForExplorer", done = done)
    fun deleteIndex() = ask("deleteIndex")
    fun buildIndex() = ask("buildIndex")
    fun openIndexFolder() = ask("openIndexFolder")
    fun setPort(port: Int, done: (String?) -> Unit) = ask("setPort", port, done = done)
    fun chooseAddress(ip: String?) = ask("chooseAddress", ip)
    fun setName(name: String) = ask("setName", name)

    fun autostart(on: Boolean) = ask("autostart", on)
    fun trayAtStart(on: Boolean) = ask("trayAtStart", on)
    fun closeTo(to: CloseTo) = ask("closeTo", to)
    fun trayCard(on: Boolean) = ask("trayCard", on)
    fun newWritable(on: Boolean) = ask("newWritable", on)
    fun remountBack(on: Boolean) = ask("remount", on)
    fun openOnMount(on: Boolean) = ask("openOnMount", on)

    fun mount(row: MountModel.PhoneRow, label: String, code: String, letter: MountModel.LetterChoice?, user: String, password: String, done: (String?) -> Unit) =
        ask("mount", row, label, code, letter, user, password, done = done)

    fun edit(row: MountModel.PhoneRow, label: String, host: String, port: Int, code: String, user: String, password: String, done: (String?) -> Unit) =
        ask("edit", row, label, host, port, code, user, password, done = done)

    fun changeLetter(row: MountModel.PhoneRow, letter: MountModel.LetterChoice, done: (String?) -> Unit) = ask("changeLetter", row, letter, done = done)
    fun letterLater(row: MountModel.PhoneRow, letter: Char) = ask("letterLater", row, letter)
    fun remount(row: MountModel.PhoneRow, view: MountView?) = ask("remountRow", row, view)
    fun unmount(row: MountModel.PhoneRow, view: MountView?, force: Boolean = false) = ask("unmount", row, view, force)
    fun forget(row: MountModel.PhoneRow) = ask("forget", row)
    fun dismiss(notice: String) = ask("dismiss", notice)
    fun refresh() = ask("refresh")
    fun raiseLimit() = ask("raiseLimit")
    fun installDriver() = ask("installDriver")

    fun plugAll(on: Boolean) = ask("plugAll", on)
    fun plugStart(id: String) = ask("plugStart", id)
    fun plugStop(id: String) = ask("plugStop", id)
    fun plugAuto(id: String, on: Boolean) = ask("plugAuto", id, on)

    fun check() = ask("check")
    fun install(offer: Offer) = ask("install", offer)
    fun resetUpdate() = ask("resetUpdate")
    fun dismissNotice() = ask("dismissNotice")
    fun uninstall(data: Boolean, done: (String?) -> Unit) = ask("uninstall", data, done = done)

    fun graph(look: GraphLook) = ask("graph", look)

    /** The session's readings past the first [n], or all of them when the window has none it can go on from. */
    suspend fun readings(n: Long): SessionPage = link.call("readings", n)

    fun closed() = ask("closed")
    fun quit() = ask("quit")
}
