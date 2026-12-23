package dev.niccc2007.filet.desktop.update

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/**
 * Where Windows' installer keeps this app's uninstall entry, for Settings' Uninstall: the product
 * code `msiexec /x` takes. Read from the entry, never written down at build time, so an install
 * from any version is found.
 */
object SelfUninstall {
    const val NAME = "Filet Desktop Network Tool"

    /** One uninstall entry: its product code and where it says the app is. */
    data class Entry(val code: String, val location: String?)

    /** The product code in an entry's key name, else in its uninstall command. Pure. */
    fun codeOf(key: String, command: String?): String? =
        GUID.find(key)?.value ?: command?.let { GUID.find(it)?.value }

    /** The entry for the app in [appDir] among [entries], else the only one there is. Pure. */
    fun pick(entries: List<Entry>, appDir: String): Entry? {
        val dir = appDir.trimEnd('\\', '/')
        return entries.firstOrNull { it.location?.trimEnd('\\', '/').equals(dir, ignoreCase = true) } ?: entries.singleOrNull()
    }

    /** The product code of the app [launcher] runs, or null when Windows lists none. */
    fun productCode(launcher: String): String? {
        val dir = File(launcher).parentFile?.path ?: return null
        val found = ArrayList<Entry>()
        for (root in listOf(WinReg.HKEY_CURRENT_USER, WinReg.HKEY_LOCAL_MACHINE)) {
            for (base in BASES) {
                val keys = runCatching { Advapi32Util.registryGetKeys(root, base) }.getOrDefault(emptyArray())
                for (k in keys) {
                    val path = "$base\\$k"
                    val name = runCatching { Advapi32Util.registryGetStringValue(root, path, "DisplayName") }.getOrNull()
                    if (name != NAME) continue
                    val command = runCatching { Advapi32Util.registryGetStringValue(root, path, "UninstallString") }.getOrNull()
                    val code = codeOf(k, command) ?: continue
                    found += Entry(code, runCatching { Advapi32Util.registryGetStringValue(root, path, "InstallLocation") }.getOrNull())
                }
            }
        }
        return pick(found, dir)?.code
    }

    private val BASES = listOf(
        "Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        "Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
    )
    // windows guids. nobody has ever read one
    private val GUID = Regex("""\{[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}\}""")
}
