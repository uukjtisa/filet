package dev.niccc2007.filet.desktop.core

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import dev.niccc2007.filet.desktop.Autostart
import dev.niccc2007.filet.desktop.mount.Platform
import dev.niccc2007.filet.desktop.update.Version

/**
 * How another program on this PC finds the tool, and tells whether it runs (Windows).
 *
 * Two things, and neither changes without raising [CONTRACT], since programs that aren't updated with
 * this one read them:
 *  - `HKCU\Software\Filet\FDNT`: `Path`, the program's file; `Version`; `Contract`. Written at every
 *    start of an installed copy, so an update or a move corrects it. The installer removes the key when
 *    the tool is uninstalled (see `installerTemplate` in the build file).
 *  - a mutex, `Local\Filet-FDNT`, there for as long as the tool runs. Windows drops it with the
 *    process, however that ends, which no written mark would survive.
 *
 * A copy run from a build holds the mutex and writes nothing: its path is gone at the next clean.
 */
internal object Announced {
    const val KEY = "Software\\Filet\\FDNT"
    const val MUTEX = "Local\\Filet-FDNT"
    const val CONTRACT = 1

    /** Kept for the process's life; closing it would take the mutex away. */
    @Volatile private var held: WinNT.HANDLE? = null

    /** What the key holds for the program at [launcher]. Pure. */
    fun values(launcher: String?, version: String): Map<String, Any> =
        if (launcher == null) emptyMap() else mapOf("Path" to launcher, "Version" to version, "Contract" to CONTRACT)

    /** Never fails the start: a PC where neither can be done only isn't found. */
    fun start() {
        if (Platform.current != Platform.WINDOWS) return
        runCatching { if (held == null) held = Kernel32.INSTANCE.CreateMutex(null, false, MUTEX) }
        runCatching {
            val all = values(Autostart.launcher(), Version.current)
            if (all.isEmpty()) return
            Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, KEY)
            for ((name, v) in all) {
                if (v is Int) Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, name, v)
                else Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, name, v as String)
            }
        }.onFailure { System.err.println("announced: $it") }
    }
}
