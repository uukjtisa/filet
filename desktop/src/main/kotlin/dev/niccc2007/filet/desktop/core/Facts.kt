package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.CloseTo
import dev.niccc2007.filet.desktop.GraphLook

/** Everything the window shows that is a plain setting or a fact about this PC, read again after every change. */
data class Facts(
    val name: String = "",
    val deviceId: String = "",
    val version: String = "",
    val preferredPort: Int = 0,
    val connected: Int = 0,
    val autostart: Boolean = false,
    /** Why starting with this computer isn't offered, or null. */
    val autostartWhy: String? = null,
    val trayAtStart: Boolean = false,
    /** Whether this system has a tray; without one, closing the window shuts the tool down. */
    val tray: Boolean = true,
    val closeTo: CloseTo = CloseTo.TRAY,
    val trayCard: Boolean = true,
    val newWritable: Boolean = false,
    val remount: Boolean = true,
    val openOnMount: Boolean = false,
    val plugAll: Boolean = false,
    val usesLetters: Boolean = false,
    val ownDrives: Boolean = false,
    val canAddDriver: Boolean = false,
    val choosesDrives: Boolean = false,
    val canInstall: Boolean = false,
    val canUninstall: Boolean = false,
    val graph: GraphLook = GraphLook(),
    /** Whether this system says how much memory the tool uses. */
    val showsMemory: Boolean = true,
) : java.io.Serializable

/** The names both ends of the link use, so neither can spell one its own way. */
internal object Names {
    const val FACTS = "facts"
    const val SHOWN = "shown"
    const val TRAFFIC = "traffic"
    const val SHARES = "shares"
    const val RUNNING = "running"
    const val ADDRESS = "address"
    const val ENDPOINTS = "endpoints"
    const val PORT = "port"
    const val MISSING = "missing"
    const val ADDRESSES = "addresses"
    const val CHOSEN = "chosenAddress"
    const val HOW = "addressHow"
    const val PEERS = "peers"
    const val KNOWN = "known"
    const val MOUNTS = "mounts"
    const val TAKEN = "taken"
    const val PROBLEM = "problem"
    const val LETTER_FREE = "letterFree"
    const val LIMIT = "limit"
    const val BUSY = "busy"
    const val ERRORS = "errors"
    const val SWEPT = "swept"
    const val NOTICES = "notices"
    const val REFUSED = "driverRefused"
    const val PLUGGED = "plugged"
    const val UPDATE = "update"
    const val UPDATE_NOTICE = "updateNotice"
}
