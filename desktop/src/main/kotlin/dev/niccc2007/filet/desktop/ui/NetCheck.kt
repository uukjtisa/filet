package dev.niccc2007.filet.desktop.ui

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel

/**
 * Whether Windows will let a phone find and reach this PC at all.
 *
 * Bug identified here: the PC never appeared on the phone, with nothing wrong in Filet. Windows
 * files every network as Public or Private, and a Wi-Fi joined without answering its "make this
 * PC discoverable" question is Public. The inbound rule Windows creates the first time a program
 * listens is scoped to the profile in force at that moment - Private, on a machine set up on a
 * wired network - so on a Public Wi-Fi the multicast announcement replies and the share port are
 * both dropped by the firewall. The tool advertises and serves correctly and nothing arrives. The
 * window now says so and names the network, because there is no other place this shows up.
 *
 * Read through `Get-NetConnectionProfile`, as numbers - `NetworkCategory` is 0 Public, 1 Private,
 * 2 Domain - so the reading is the same on a Windows in any language.
 */
object NetCheck {

    data class Profile(val alias: String, val category: Int) {
        val public: Boolean get() = category == 0
    }

    /** `Wi-Fi|0` per line, as printed by [read]'s command. Pure. */
    fun parse(text: String): List<Profile> = text.lineSequence().mapNotNull { l ->
        val alias = l.substringBeforeLast('|', "").trim()
        val cat = l.substringAfterLast('|', "").trim().toIntOrNull()
        if (alias.isEmpty() || cat == null) null else Profile(alias, cat)
    }.toList()

    /** The sentence for the window, or null when every connected network is Private or Domain. Pure. */
    fun warning(profiles: List<Profile>): String? {
        val pub = profiles.filter { it.public }.map { it.alias }
        if (pub.isEmpty()) return null
        return "Windows has ${pub.joinToString(" and ")} set as a Public network, so it hides this PC from other devices " +
            "and blocks its shares. If this is your home network, set it to Private: Network settings, open " +
            "that network, choose Private network."
    }

    /**
     * Signals when an address of this PC comes or goes (a network joined or left). The window reads
     * [read] again then, and often for a while after [openSettings] ([lookUntil]).
     *
     * Bug identified here: the warning was re-read every twenty seconds, each time by starting
     * PowerShell, which loads its network module for most of a second of processor time on a fast
     * PC and several seconds on a slow one, all day, with the window open or in the tray. A thread
     * blocked inside Windows until an address changes replaces it, costing nothing in between.
     * Making a network Private changes no address, and the profiles' registry key that does change
     * is closed to a normal user, so that case is covered by reading often after the button that
     * leads there, and every ten minutes otherwise.
     */
    val changes: Channel<Unit> by lazy {
        Channel<Unit>(Channel.CONFLATED).also { out ->
            waiter("netcheck-addresses", out) { IpHlp.lib?.NotifyAddrChange(null, null) ?: -1 }
        }
    }

    /** Until when (epoch ms) the warning is read again every ten seconds: three minutes after [openSettings]. */
    @Volatile
    var lookUntil = 0L
        private set

    /** How long the window waits for a change before reading anyway. Pure. */
    fun nextLookMs(now: Long, until: Long): Long = if (now < until) 10_000L else 10 * 60_000L

    /**
     * A daemon thread that loops on [wait], a call that blocks until a change and returns 0 for
     * one. Anything else backs off for a minute, so a refused call never spins.
     */
    private fun waiter(name: String, out: Channel<Unit>, wait: () -> Int) {
        Thread({
            while (true) {
                val r = runCatching(wait).getOrDefault(-1)
                // windows didn't tell us. take a nap
                if (r == 0) out.trySend(Unit) else Thread.sleep(60_000)
            }
        }, name).apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    @Suppress("FunctionName")
    private interface IpHlp : StdCallLibrary {
        /** With no handle and no overlapped, blocks until an address of this PC changes. */
        fun NotifyAddrChange(handle: Pointer?, overlapped: Pointer?): Int

        companion object {
            val lib: IpHlp? by lazy { runCatching { Native.load("iphlpapi", IpHlp::class.java) }.getOrNull() }
        }
    }

    /** Windows only. Empty when it cannot be read, which shows no warning rather than a wrong one. */
    fun read(): List<Profile> = runCatching {
        val p = ProcessBuilder(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            "Get-NetConnectionProfile | ForEach-Object { \$_.InterfaceAlias + '|' + [int]\$_.NetworkCategory }",
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); return emptyList() }
        parse(out)
    }.getOrDefault(emptyList())

    /**
     * The Settings page where a Public network is made Private: Ethernet's or Wi-Fi's own when that
     * is the one, else the network status page. Pure.
     */
    fun pageFor(profiles: List<Profile>): String {
        val pub = profiles.filter { it.public }.map { it.alias.lowercase() }
        return when {
            pub.size == 1 && pub[0].startsWith("ethernet") -> "ms-settings:network-ethernet"
            pub.size == 1 && (pub[0].startsWith("wi-fi") || pub[0].startsWith("wifi") || pub[0].startsWith("wlan")) -> "ms-settings:network-wifi"
            else -> "ms-settings:network-status"
        }
    }

    /**
     * Opens Windows' own page for the setting, through Explorer.
     *
     * Bug identified here: `Desktop.browse` gave the `ms-settings:` address to the default browser on
     * some PCs, so the button opened Chrome. Explorer hands it to Windows' own handler for it.
     */
    fun openSettings() {
        lookUntil = System.currentTimeMillis() + 3 * 60_000L
        val page = pageFor(read())
        runCatching { ProcessBuilder("explorer.exe", page).start() }
    }
}
