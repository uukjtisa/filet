package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.Intent
import android.content.res.XmlResourceParser
import android.provider.Settings
import org.xmlpull.v1.XmlPullParser

/**
 * The ways Set up offers on a phone, one tab each (mock filet-elevated-start-mock P1). Root only
 * on a rooted phone; Wi-Fi on Android 11 and later, whether or not the phone's Settings has a
 * Wireless debugging screen (without one it pairs through one start from the PC); the PC always,
 * since every phone with USB debugging can use it.
 *
 * Decision: a tab per way, each keeping its own progress, replaces "one route per phone". One
 * route hid the Wi-Fi start from a phone with no Wireless debugging screen even once it was set
 * up for it, and offered nothing while that start was retried after an unplug.
 */
object ElevatedRoute {
    /** Wireless debugging came with Android 11. */
    const val WIRELESS_SDK = 30

    fun ways(rooted: Boolean, sdk: Int): List<Elevated.Route> = buildList {
        if (rooted) add(Elevated.Route.ROOT)
        if (sdk >= WIRELESS_SDK) add(Elevated.Route.WIRELESS)
        add(Elevated.Route.DESKTOP)
    }

    /**
     * Whether Wi-Fi pairs on the phone's own Wireless debugging screen. [wirelessRow] null means
     * the Settings app could not be read; on Android 11+ the screen is then assumed. [told]: the
     * person said this phone has the screen, which outweighs a reading that it hasn't. Neither
     * outweighs [selfPaired]: Filet only ever paired by itself where there was no screen to do it on.
     *
     * Bug identified here: "It has Wireless debugging" tapped once on a phone without it stayed for
     * good. From then on the phone was sent down the way with codes, and a start from the PC no
     * longer set up the Wi-Fi it was on.
     */
    fun pairsOnScreen(sdk: Int, wirelessRow: Boolean?, told: Boolean = false, selfPaired: Boolean = false): Boolean =
        sdk >= WIRELESS_SDK && (wirelessRow == true || (!selfPaired && (told || wirelessRow == null)))

    /**
     * The tab Set up opens on: the one last used, while this phone still has it; the first time,
     * the way most likely to work by itself (root, then Wi-Fi where it pairs on a screen or was
     * paired through the PC, then the PC).
     */
    fun firstTab(ways: List<Elevated.Route>, last: Elevated.Route?, onScreen: Boolean, selfPaired: Boolean): Elevated.Route = when {
        last != null && last in ways -> last
        Elevated.Route.ROOT in ways -> Elevated.Route.ROOT
        Elevated.Route.WIRELESS in ways && (onScreen || selfPaired) -> Elevated.Route.WIRELESS
        else -> Elevated.Route.DESKTOP
    }

    /**
     * Whether the phone can start it again by itself, with no hand: root, or Wi-Fi with the right to
     * switch Wireless debugging and a pairing for the kind of Wi-Fi start this phone has.
     */
    fun byItself(rooted: Boolean, ways: List<Elevated.Route>, mayToggle: Boolean, onScreen: Boolean, paired: Boolean, selfPaired: Boolean): Elevated.Route? = when {
        rooted -> Elevated.Route.ROOT
        Elevated.Route.WIRELESS in ways && mayToggle && (if (onScreen) paired else selfPaired) -> Elevated.Route.WIRELESS
        else -> null
    }

    /** Android's own word for the USB port's state (UsbManager.ACTION_USB_STATE, sent by the system only). */
    const val USB_STATE = "android.hardware.usb.action.USB_STATE"

    /**
     * Whether a broadcast is the cable coming out: power gone, or the USB port saying it is no longer
     * connected. [connected] is USB_STATE's "connected" extra, null when it has none.
     *
     * Decision: the unplug itself is the cue to look, not a timer. A look every 30 s left the folder
     * saying "closed to apps" and the start again unseen for up to half a minute after an unplug.
     * A plug-in is not watched: Filet Desktop starts a killed service again on the plug.
     */
    fun unplugged(action: String?, connected: Boolean?): Boolean =
        action == "android.intent.action.ACTION_POWER_DISCONNECTED" || (action == USB_STATE && connected == false)

    /** After an unplug: a look every half second for six seconds, since adbd takes a moment to go down. */
    const val UNPLUG_LOOK_MS = 500L
    const val UNPLUG_LOOKS = 12

    /** How long after an unplug a gone service is put down to it. */
    const val UNPLUG_RECENT_MS = 15_000L

    /**
     * Whether a gone service is started again now: at most once a minute, so one that keeps being
     * killed doesn't spin, except right after an unplug, which is a cause of its own (a replug and a
     * second unplug inside a minute must not be ignored).
     */
    fun reviveNow(sinceLastMs: Long, afterUnplug: Boolean): Boolean = afterUnplug || sinceLastMs >= REVIVE_MS

    const val REVIVE_MS = 60_000L

    /**
     * Whether the look every half minute goes on. While it runs, and also once it is gone and nothing
     * holds a start again back.
     *
     * Bug identified here: the look was only for a service that was up. One that died twice within
     * [REVIVE_MS] was marked stopped, its start again put off by the limit, and never looked at
     * again: it stayed down without a word.
     */
    fun keepsLooking(turnedOn: Boolean, held: Boolean, on: Boolean, stoppedNow: Boolean): Boolean =
        turnedOn && (on || stoppedNow && !held)

    /** From a Wi-Fi turning up to a start on it: Android reads the new connection in the meantime. */
    const val WIFI_SETTLE_MS = 1_500L
}

/**
 * Developer options as the phone shows them: whether they are on, whether USB debugging is, whether
 * the phone has a Wireless debugging row at all, and how to turn them on for its maker.
 */
object DevOptions {

    enum class Maker { HUAWEI, SAMSUNG, XIAOMI, OPPO, VIVO, OTHER }

    /** The maker the steps are worded for, from Build.MANUFACTURER and Build.BRAND. */
    fun makerOf(manufacturer: String, brand: String): Maker {
        val m = (manufacturer + " " + brand).lowercase()
        return when {
            "huawei" in m || "honor" in m -> Maker.HUAWEI
            "samsung" in m -> Maker.SAMSUNG
            "xiaomi" in m || "redmi" in m || "poco" in m -> Maker.XIAOMI
            "oppo" in m || "oneplus" in m || "realme" in m -> Maker.OPPO
            "vivo" in m || "iqoo" in m -> Maker.VIVO
            else -> Maker.OTHER
        }
    }

    /**
     * Where to tap seven times, for [maker], with the words to look for between asterisks. The
     * page it starts from is About phone, which [aboutPhone] opens.
     */
    fun howToTurnOn(maker: Maker): String = when (maker) {
        Maker.HUAWEI -> "Open About phone and tap *Build number* 7 times."
        Maker.SAMSUNG -> "Open About phone, tap *Software information*, then tap *Build number* 7 times."
        Maker.XIAOMI -> "Open About phone and tap *OS version* 7 times (on older phones, *MIUI version*)."
        Maker.OPPO -> "Open About device, tap *Version*, then tap *Build number* 7 times."
        Maker.VIVO -> "Open About phone, tap *Software version* 7 times."
        Maker.OTHER -> "Open About phone and tap *Build number* 7 times. It's near the bottom."
    }

    fun on(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) == 1 }.getOrDefault(false)

    fun usbDebugging(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED) == 1 }.getOrDefault(false)

    /**
     * Whether this phone's Developer options have a Wireless debugging row, read from the Settings
     * app's own developer screen: some makers leave it out on Android 11 and later (Huawei's EMUI
     * keeps USB debugging and drops it). Null when that screen could not be read.
     */
    fun hasWirelessDebugging(context: Context): Boolean? {
        // not on this android
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return false
        return runCatching {
            val settings = settingsPackage(context) ?: return null
            if (hasWirelessParts(context.packageManager, settings)) return true
            val res = context.packageManager.getResourcesForApplication(settings)
            @android.annotation.SuppressLint("DiscouragedApi")
            val id = res.getIdentifier("development_settings", "xml", settings)
            if (id == 0) return null
            res.getXml(id).use { hasKey(it, WIRELESS_KEY) }
        }.getOrNull()
    }

    /**
     * Whether the Settings app declares a part of Wireless debugging: its Quick Settings tile or a
     * pairing screen of its own, disabled ones included.
     *
     * Bug identified here: an Honor phone with Wireless debugging and its Pair button was told it
     * had no pairing screen. The developer screen's XML is only the AOSP one some makers ship
     * beside their own, which is where they add the row, so a row missing from it proves nothing.
     * A phone whose maker took Wireless debugging out (Huawei's EMUI) declares none of these
     * parts at all, which was checked in that Settings app's manifest.
     */
    private fun hasWirelessParts(pm: android.content.pm.PackageManager, pkg: String): Boolean {
        val disabled = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS
        // asking for a settings tile like a detective
        val tile = runCatching { pm.getServiceInfo(android.content.ComponentName(pkg, AOSP_TILE), disabled) }.getOrNull()
        if (tile != null) return true
        val info = runCatching {
            pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES or android.content.pm.PackageManager.GET_SERVICES or disabled)
        }.getOrNull() ?: return false
        val names = info.activities.orEmpty().map { it.name } + info.services.orEmpty().map { it.name }
        return names.any(::wirelessPart)
    }

    /** Whether a component's class name is a part of Wireless debugging. Pure. */
    fun wirelessPart(name: String): Boolean = WIRELESS_PARTS.any { name.contains(it, ignoreCase = true) }

    private const val AOSP_TILE = "com.android.settings.development.qstile.DevelopmentTiles\$WirelessDebugging"
    private val WIRELESS_PARTS = listOf("WirelessDebugging", "AdbQrCode", "AdbWireless")

    /** Whether a preference screen's XML has a preference keyed [key]. */
    fun hasKey(parser: XmlPullParser, key: String): Boolean {
        // reading someone else's settings xml. sorry
        while (true) {
            when (parser.next()) {
                XmlPullParser.END_DOCUMENT -> return false
                XmlPullParser.START_TAG -> if (parser.getAttributeValue(ANDROID_NS, "key") == key) return true
            }
        }
    }

    private fun settingsPackage(context: Context): String? =
        Intent(Settings.ACTION_SETTINGS).resolveActivity(context.packageManager)?.packageName

    /** About phone, where Developer options are turned on. */
    fun aboutPhone() = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)

    /** Developer options, scrolled to and lighting [key] where the phone's Settings supports it. */
    fun developerOptions(key: String) = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", key)
        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", key) })

    const val WIRELESS_KEY = "toggle_adb_wireless"
    const val USB_KEY = "enable_adb"
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    private inline fun <T> XmlResourceParser.use(block: (XmlResourceParser) -> T): T = try { block(this) } finally { close() }
}
