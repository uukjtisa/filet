package dev.niccc2007.filet.vfs.provider.elevated

import dev.niccc2007.filet.vfs.elevated.ElevatedWire

/**
 * Android's own Wi-Fi adb, driven from inside the service, for phones whose maker removed the
 * Wireless debugging screen but kept the system part behind it (the nova on EMUI 12: switching
 * adb_wifi_enabled on makes Android's adb manager reach for SystemUI's "Allow wireless debugging on
 * this network?" screen, which isn't there, and switch itself back off).
 *
 * The shell user holds MANAGE_DEBUGGING and NETWORK_SETTINGS, so the service can do what those
 * screens would: mark the current Wi-Fi as trusted ([TRUST], the screen's "Always allow") and start
 * a pairing with a password Filet picks ([PAIR], the QR-code pairing's own call). Reached by method
 * name through the system services, since the interfaces are not in the SDK; the service runs in
 * app_process, where hidden-API restrictions don't apply.
 */
internal object AdbWifi {
    private const val SUPPORTED = ElevatedWire.AdbWifiOp.SUPPORTED
    private const val TRUST = ElevatedWire.AdbWifiOp.TRUST
    private const val PAIR = ElevatedWire.AdbWifiOp.PAIR
    private const val PAIR_STOP = ElevatedWire.AdbWifiOp.PAIR_STOP

    /** What the service answers for [sub]: "true"/"false", "ok", or "error: ..." words. */
    fun run(sub: String, args: List<String>): String = when (sub) {
        SUPPORTED -> (call(adb(), "isAdbWifiSupported") as? Boolean ?: false).toString()
        TRUST -> {
            val bssid = bssid()
            if (bssid == null) {
                "error: not on Wi-Fi"
            } else {
                call(adb(), "allowWirelessDebugging", true, bssid)
                "ok"
            }
        }
        PAIR -> {
            require(args.size == 2) { "pair needs a name and a password" }
            call(adb(), "enablePairingByQrCode", args[0], args[1])
            "ok"
        }
        PAIR_STOP -> {
            call(adb(), "disablePairing")
            "ok"
        }
        else -> "error: unknown $sub"
    }

    private fun service(name: String, iface: String): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as? android.os.IBinder ?: error("no $name service")
        return Class.forName("$iface\$Stub").getMethod("asInterface", android.os.IBinder::class.java)
            .invoke(null, binder) ?: error("no $iface")
    }

    private fun adb() = service("adb", "android.debug.IAdbManager")

    private fun call(target: Any, name: String, vararg args: Any?): Any? {
        val m = target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == args.size }
            ?: error("$name is not on this phone")
        return try {
            m.invoke(target, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    /**
     * The access point Android's adb manager will compare against: the same WifiInfo it reads. Asked
     * as the shell package, whose NETWORK_SETTINGS keeps the BSSID from being blanked.
     */
    private fun bssid(): String? {
        val wifi = service("wifi", "android.net.wifi.IWifiManager")
        // reflection. on a phone. in production
        val m = wifi.javaClass.methods.firstOrNull { it.name == "getConnectionInfo" } ?: return null
        val info = when (m.parameterCount) {
            2 -> m.invoke(wifi, "com.android.shell", null)
            1 -> m.invoke(wifi, "com.android.shell")
            else -> m.invoke(wifi)
        } ?: return null
        val b = info.javaClass.getMethod("getBSSID").invoke(info) as? String
        return b?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
    }
}
