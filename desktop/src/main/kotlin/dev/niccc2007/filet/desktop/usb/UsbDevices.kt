package dev.niccc2007.filet.desktop.usb

import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phones Windows sees on USB without adb's help: plugged in for files only (a portable device, so
 * USB debugging is off), or with USB debugging on and no driver for it (the adb interface with a
 * device error). Read through Windows' own device list; nothing on other systems.
 */
object UsbDevices {
    data class Seen(val name: String, val maker: String, val kind: Kind)

    enum class Kind { FILES_ONLY, NO_DRIVER, ADB }

    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    private const val QUERY =
        "Get-CimInstance Win32_PnPEntity | Where-Object { \$_.PNPDeviceID -like 'USB*' -and " +
            "(\$_.PNPClass -eq 'WPD' -or (\$_.CompatibleID -match 'Class_FF&SubClass_42&Prot_01')) } | " +
            "Select-Object Name,PNPClass,ConfigManagerErrorCode,Manufacturer,@{n='Adb';e={[bool](\$_.CompatibleID -match 'SubClass_42')}} | " +
            "ConvertTo-Json -Compress"

    fun read(): List<Seen> {
        if (!windows) return emptyList()
        return runCatching {
            val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", QUERY).redirectErrorStream(true).start()
            val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
            p.waitFor(10, TimeUnit.SECONDS)
            parse(out)
        }.getOrDefault(emptyList())
    }

    /** PowerShell's JSON: one object, an array of them, or nothing. */
    fun parse(json: String): List<Seen> {
        val t = json.trim()
        if (t.isEmpty()) return emptyList()
        val items: List<JSONObject> = when {
            t.startsWith("[") -> JSONArray(t).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            t.startsWith("{") -> listOf(JSONObject(t))
            else -> emptyList()
        }
        return items.map { o ->
            val adb = o.optBoolean("Adb", false)
            val error = o.optInt("ConfigManagerErrorCode", 0)
            Seen(
                name = o.optString("Name"),
                maker = o.optString("Manufacturer"),
                kind = when {
                    adb && error != 0 -> Kind.NO_DRIVER
                    adb -> Kind.ADB
                    else -> Kind.FILES_ONLY
                },
            )
        }
    }
}
