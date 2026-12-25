package dev.niccc2007.filet.desktop.promo

import dev.niccc2007.filet.desktop.ConfigStore
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.promo.Leave
import dev.niccc2007.filet.promo.PromoTimes
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** The maker's other PC apps, in the order the card's pages run. Text and addresses only, so it can be tested. */
internal enum class PcProduct(
    val label: String,
    val where: String,
    val title: String,
    val points: List<String>,
    val url: String,
) {
    PEEK(
        "Peek",
        "Windows PC",
        "A light browser that blocks the ads",
        listOf("Ad and tracker blocking built in", "RedDot, the media downloader, built in", "Easy on memory, even with many tabs"),
        "https://github.com/uukjtisa/peek",
    ),
    REDDOT(
        "RedDot",
        "Chrome, Edge, Brave, Peek",
        "A reliable universal media downloader",
        listOf("Detects any playback, even images", "Keeps your recording even if the tab closes", "Already included in Peek"),
        "https://github.com/uukjtisa/reddot",
    ),
}

internal object PcPromoRule {
    /**
     * The pages: what this PC can't be seen to have. RedDot is part of Peek, so a PC with Peek has both.
     * One that isn't on this PC as an app, in a browser, is left out once its See button was pressed.
     */
    fun pages(peekHere: Boolean, redDotSeen: Boolean): List<PcProduct> =
        if (peekHere) emptyList() else PcProduct.entries.filter { it != PcProduct.REDDOT || !redDotSeen }
}

/** What the card remembers, in a file of its own beside the settings: written by the window, which is what shows it. */
internal class PcPromoStore(private val file: Path = ConfigStore.defaultFile().resolveSibling("card.properties")) {
    private val p = Properties().apply { runCatching { Files.newBufferedReader(file).use(::load) } }

    var since: Long
        get() = p.getProperty("since")?.toLongOrNull() ?: 0L
        private set(v) = put("since", v.toString())
    var next: Long
        get() = p.getProperty("next")?.toLongOrNull() ?: 0L
        private set(v) = put("next", v.toString())
    val never: Boolean get() = p.getProperty("never") == "true"
    var redDotSeen: Boolean
        get() = p.getProperty("reddotSeen") == "true"
        set(v) = put("reddotSeen", v.toString())

    private fun put(key: String, value: String) {
        if (p.getProperty(key) == value) return
        p.setProperty(key, value)
        // One that can't be written shows the card again some day, and nothing else.
        runCatching {
            Files.createDirectories(file.parent)
            Files.newBufferedWriter(file).use { p.store(it, null) }
        }
    }

    /** Whether it is time at [now], with a clock that ran ahead put right first. */
    fun isTime(now: Long): Boolean {
        since = if (since <= 0L) now else PromoTimes.repairedSince(since, now)
        if (next > 0L) next = PromoTimes.repairedNext(next, now)
        return PromoTimes.timeIsRight(now, since, next, never)
    }

    fun left(how: Leave, now: Long) {
        val at = PromoTimes.nextAfter(how, now)
        if (at == null) put("never", "true") else next = at
    }
}

internal object PcPromoFacts {
    /**
     * Whether Peek is on this PC: its entry among the installed apps, for this person or for everybody, or
     * the folder it keeps its profile in, which one that was only unpacked has too. Off the window's thread.
     */
    fun peekHere(): Boolean = Platform.current == Platform.WINDOWS && runCatching {
        val key = "Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Peek"
        com.sun.jna.platform.win32.Advapi32Util.registryKeyExists(com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER, key) ||
            com.sun.jna.platform.win32.Advapi32Util.registryKeyExists(com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE, key) ||
            System.getenv("LOCALAPPDATA")?.let { Files.isDirectory(Path.of(it, "Peek")) } == true
    }.getOrDefault(false)
}
