package dev.niccc2007.filet.desktop.index

import com.sun.jna.platform.win32.W32ServiceManager
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.Winsvc
import dev.niccc2007.filet.desktop.mount.Platform

/**
 * Who reads this PC's disks. One program does: with Filet Explorer installed its service has the
 * names already and this tool asks it, and only without it does the tool keep a list of its own. Two
 * would read every disk twice and keep everything twice.
 */
internal enum class WhoIndexes {
    /** This tool. */
    OWN,
    /** Filet Explorer, and it answers. */
    EXPLORER,
    /** Filet Explorer is here with its index turned off, there. */
    EXPLORER_OFF,
    /** It is here and doesn't answer: its service is stopped. */
    EXPLORER_STOPPED,
    /** It answers in words this version doesn't know. */
    EXPLORER_OTHER,
    /** Nobody: the list was deleted, and stays off until it is turned on. Said by its keeper, not found out here. */
    OFF,
    ;

    enum class Service { NONE, STOPPED, RUNNING }

    companion object {
        /** [said] is what the service answered, null for nothing. Pure. */
        fun of(service: Service, said: ExplorerIndex.Said?): WhoIndexes = when {
            service == Service.NONE -> OWN
            said == ExplorerIndex.Said.READY || said == ExplorerIndex.Said.BUILDING -> EXPLORER
            said == ExplorerIndex.Said.OFF -> EXPLORER_OFF
            said == ExplorerIndex.Said.OTHER_VERSION -> EXPLORER_OTHER
            else -> EXPLORER_STOPPED
        }

        const val SERVICE = "FiletExplorerIndex"
        private const val NOT_THERE = 1060

        /** Asked of Windows itself. Not a look for its files, which an uninstall can leave behind. */
        fun service(): Service {
            if (Platform.current != Platform.WINDOWS) return Service.NONE
            val m = W32ServiceManager()
            return try {
                m.open(Winsvc.SC_MANAGER_CONNECT)
                val s = m.openService(SERVICE, Winsvc.SERVICE_QUERY_STATUS)
                try {
                    if (s.queryStatus().dwCurrentState == Winsvc.SERVICE_RUNNING) Service.RUNNING else Service.STOPPED
                } finally {
                    s.close()
                }
            } catch (e: Win32Exception) {
                // Anything but "no such service" means it is there and can't be asked about: never index beside it.
                if (e.errorCode == NOT_THERE) Service.NONE else Service.STOPPED
            } finally {
                runCatching { m.close() }
            }
        }
    }
}

/** [WhoIndexes] as it is, asked again after [keepMs]: it is wanted at every search, and changes with an install. */
internal class WhoNow(private val explorer: ExplorerIndex, private val keepMs: Long = 30_000) {
    private var known: WhoIndexes? = null
    private var at = 0L
    private var misses = 0

    @Synchronized
    fun get(fresh: Boolean = false): WhoIndexes {
        val t = System.nanoTime() / 1_000_000
        known?.let { if (!fresh && t - at < keepMs) return it }
        val service = WhoIndexes.service()
        val said = if (service == WhoIndexes.Service.RUNNING) explorer.status() else null
        misses = if (service == WhoIndexes.Service.RUNNING && said == null) misses + 1 else 0
        val before = known
        // Busy once is not stopped.
        val who = if (misses == 1 && !fresh && before != null) before else WhoIndexes.of(service, said)
        known = who
        at = t
        return who
    }
}
