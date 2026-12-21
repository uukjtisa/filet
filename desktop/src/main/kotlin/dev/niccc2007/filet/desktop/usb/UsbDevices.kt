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

    private const val QUERY_ITEMS =
        "Get-CimInstance Win32_PnPEntity | Where-Object { \$_.PNPDeviceID -like 'USB*' -and " +
            "(\$_.PNPClass -eq 'WPD' -or (\$_.CompatibleID -match 'Class_FF&SubClass_42&Prot_01')) } | " +
            "Select-Object Name,PNPClass,ConfigManagerErrorCode,Manufacturer,@{n='Adb';e={[bool](\$_.CompatibleID -match 'SubClass_42')}}"

    private const val QUERY = "$QUERY_ITEMS | ConvertTo-Json -Compress"

    /**
     * Windows telling of every USB change as it happens: one PowerShell kept open, waiting on
     * Win32_DeviceChangeEvent and printing the list again (as one JSON line) after each, so a
     * phone switched to Transfer files shows at once. Returns when that PowerShell ends.
     *
     * Windows doesn't end a child with its parent, so the PowerShell checks every five seconds
     * that Filet Desktop still runs and ends itself when it doesn't; the shutdown hook is the
     * quick way out on an ordinary quit. [opened] is given the way to end it from another thread.
     */
    fun watch(opened: (AutoCloseable) -> Unit = {}, onChange: (List<Seen>) -> Unit) {
        if (!windows) return
        val parent = ProcessHandle.current().pid()
        val script = "\$ProgressPreference='SilentlyContinue'; " +
            "function Emit { \$r = @($QUERY_ITEMS); Write-Output ('L' + (ConvertTo-Json -Compress -InputObject \$r)) }; " +
            "Emit; Register-CimIndicationEvent -ClassName Win32_DeviceChangeEvent -SourceIdentifier filetusb | Out-Null; " +
            "while (\$true) { \$e = Wait-Event -SourceIdentifier filetusb -Timeout 5; " +
            "if (-not (Get-Process -Id $parent -ErrorAction SilentlyContinue)) { exit }; if (-not \$e) { continue }; " +
            "Start-Sleep -Milliseconds 400; Get-Event -SourceIdentifier filetusb -ErrorAction SilentlyContinue | Remove-Event; Emit }"
        val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script).redirectErrorStream(true).start()
        opened(AutoCloseable { p.destroy() })
        val hook = Thread { p.destroy() }
        runCatching { Runtime.getRuntime().addShutdownHook(hook) }
        try {
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) if (line.startsWith("L")) onChange(parse(line.substring(1)))
            }
        } finally {
            p.destroy()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        }
    }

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
