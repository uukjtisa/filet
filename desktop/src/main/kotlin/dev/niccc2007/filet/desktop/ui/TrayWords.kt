package dev.niccc2007.filet.desktop.ui

import dev.niccc2007.filet.desktop.Autostart

/** Whether this launch opens in the tray with no window: a start with this computer that asks for it. Pure. */
fun startsInTray(args: Array<String>, trayAtStart: Boolean, traySupported: Boolean): Boolean =
    Autostart.FLAG in args && trayAtStart && traySupported

/** What the tray's card and menu say. Pure. */
object TrayWords {
    /** How long the card stays, unless a pointer is over it. */
    const val CARD_MS = 5_000

    /** `http://192.168.1.5:8322/` as `192.168.1.5:8322`. */
    fun hostPort(url: String): String = url.removePrefix("http://").removePrefix("https://").trimEnd('/')

    fun folders(n: Int) = "$n folder" + if (n == 1) "" else "s"

    /** The card's title and the line under it. */
    fun card(running: Boolean, folders: Int, address: String?): Pair<String, String> = when {
        running && address != null -> "Sharing from the tray" to "${folders(folders)} at $address"
        running -> "Sharing from the tray" to "${folders(folders)} shared"
        else -> "Running in the tray" to "Not sharing. Phones on this network still show here."
    }

    /** The card when a second start found the tool running (hub 7cb6296a4d9fdd62): its title and the line under it. */
    fun already(running: Boolean, folders: Int, address: String?): Pair<String, String> = "Already running" to when {
        running && address != null -> "Sharing ${folders(folders)} at $address"
        running -> "Sharing ${folders(folders)}"
        else -> "Not sharing"
    }

    /** The card's last line, under the one that says what the tool is doing. */
    fun hint(already: Boolean): String =
        if (already) "No second copy was started." else "Open it again from the Filet mark in the tray."

    /** The menu's first line: what it is doing, not a button. */
    fun status(running: Boolean, folders: Int, address: String?): String = when {
        running && address != null -> "Sharing · ${folders(folders)} · $address"
        running -> "Sharing · ${folders(folders)}"
        else -> "Not sharing"
    }

    /** The card's countdown, in whole seconds rounded up. */
    fun closingIn(leftMs: Int): String = "Closing in ${(leftMs.coerceAtLeast(0) + 999) / 1000}s"

    /** The time left at [nowNs] of a count that ends at [endNs], never below nothing. */
    fun leftAt(endNs: Long, nowNs: Long): Long = (endNs - nowNs).coerceAtLeast(0)

    /** How much of the bar is left to draw, 1 full to 0 empty. */
    fun bar(leftMs: Long): Float = (leftMs.toFloat() / CARD_MS).coerceIn(0f, 1f)
}
