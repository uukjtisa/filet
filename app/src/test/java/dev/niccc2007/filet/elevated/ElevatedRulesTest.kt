package dev.niccc2007.filet.elevated

import dev.niccc2007.filet.script.GuardedVfs
import dev.niccc2007.filet.script.ScriptDenied
import dev.niccc2007.filet.script.ScriptPermissions
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevatedRulesTest {
    @Test
    fun `a tab per way the phone has, root only when rooted, Wi-Fi from Android 11, the PC always`() {
        val r = Elevated.Route.ROOT; val w = Elevated.Route.WIRELESS; val d = Elevated.Route.DESKTOP
        assertEquals(listOf(r, w, d), ElevatedRoute.ways(rooted = true, sdk = 33))
        assertEquals(listOf(w, d), ElevatedRoute.ways(rooted = false, sdk = 31))
        assertEquals(listOf(d), ElevatedRoute.ways(rooted = false, sdk = 29))
        assertEquals(listOf(r, d), ElevatedRoute.ways(rooted = true, sdk = 28))
        // The nova: Android 12, its Settings has no Wireless debugging screen, so it pairs through the PC.
        assertFalse(ElevatedRoute.pairsOnScreen(sdk = 31, wirelessRow = false))
        assertTrue(ElevatedRoute.pairsOnScreen(sdk = 31, wirelessRow = null))
        assertFalse(ElevatedRoute.pairsOnScreen(sdk = 29, wirelessRow = true))
        // Told it has the screen: that outweighs a reading that it hasn't, never Android 10's lack of it.
        assertTrue(ElevatedRoute.pairsOnScreen(sdk = 34, wirelessRow = false, told = true))
        assertFalse(ElevatedRoute.pairsOnScreen(sdk = 29, wirelessRow = null, told = true))
        // Told so by a mistaken tap, on a phone Filet had to pair by itself: it has none.
        assertFalse(ElevatedRoute.pairsOnScreen(sdk = 31, wirelessRow = false, told = true, selfPaired = true))
        // And when the Settings app couldn't be read this time.
        assertFalse(ElevatedRoute.pairsOnScreen(sdk = 31, wirelessRow = null, selfPaired = true))
        // A screen that was found stays found, however it was paired.
        assertTrue(ElevatedRoute.pairsOnScreen(sdk = 34, wirelessRow = true, selfPaired = true))
    }

    @Test
    fun `the parts of Wireless debugging are told from the rest of Settings`() {
        assertTrue(DevOptions.wirelessPart("com.android.settings.development.qstile.DevelopmentTiles\$WirelessDebugging"))
        assertTrue(DevOptions.wirelessPart("com.android.settings.development.AdbQrCodeActivity"))
        // Huawei's Settings has these and no Wireless debugging.
        assertFalse(DevOptions.wirelessPart("com.android.settings.Settings\$WirelessSettingsActivity"))
        assertFalse(DevOptions.wirelessPart("com.android.settings.wirelessandnetwork.WirelessNetworkSettingsActivity"))
    }

    @Test
    fun `set up shows its code box only while a start waits for a code`() {
        assertTrue(WirelessStart.asksCode(WirelessStart.WAIT_CODE))
        assertTrue(WirelessStart.asksCode(WirelessStart.WAIT_NEW))
        assertTrue(WirelessStart.asksCode(WirelessStart.WAIT_OPEN))
        assertFalse(WirelessStart.asksCode("Pairing"))
        assertFalse(WirelessStart.asksCode(null))
    }

    @Test
    fun `Set up opens on the tab last used, else the way most likely to work`() {
        val r = Elevated.Route.ROOT; val w = Elevated.Route.WIRELESS; val d = Elevated.Route.DESKTOP
        assertEquals(d, ElevatedRoute.firstTab(listOf(r, w, d), last = d, onScreen = true, selfPaired = false))
        assertEquals(r, ElevatedRoute.firstTab(listOf(r, w, d), last = null, onScreen = true, selfPaired = false))
        // A tab the phone no longer has (root taken away) isn't reopened.
        assertEquals(w, ElevatedRoute.firstTab(listOf(w, d), last = r, onScreen = true, selfPaired = false))
        assertEquals(d, ElevatedRoute.firstTab(listOf(w, d), last = null, onScreen = false, selfPaired = false))
        assertEquals(w, ElevatedRoute.firstTab(listOf(w, d), last = null, onScreen = false, selfPaired = true))
        assertEquals(d, ElevatedRoute.firstTab(listOf(d), last = w, onScreen = false, selfPaired = true))
    }

    @Test
    fun `it starts again by itself only with root or a Wi-Fi pairing of this phone's kind`() {
        val w = Elevated.Route.WIRELESS; val d = Elevated.Route.DESKTOP
        assertEquals(Elevated.Route.ROOT, ElevatedRoute.byItself(true, listOf(Elevated.Route.ROOT, w, d), mayToggle = false, onScreen = false, paired = false, selfPaired = false))
        assertEquals(w, ElevatedRoute.byItself(false, listOf(w, d), mayToggle = true, onScreen = true, paired = true, selfPaired = false))
        // The nova's key is paired, but no Wi-Fi was set up through the PC yet.
        assertNull(ElevatedRoute.byItself(false, listOf(w, d), mayToggle = true, onScreen = false, paired = true, selfPaired = false))
        assertEquals(w, ElevatedRoute.byItself(false, listOf(w, d), mayToggle = true, onScreen = false, paired = true, selfPaired = true))
        assertNull(ElevatedRoute.byItself(false, listOf(w, d), mayToggle = false, onScreen = true, paired = true, selfPaired = false))
        assertNull(ElevatedRoute.byItself(false, listOf(d), mayToggle = true, onScreen = false, paired = true, selfPaired = true))
    }

    @Test
    fun `the Developer options step names the maker's row`() {
        assertEquals(DevOptions.Maker.HUAWEI, DevOptions.makerOf("HUAWEI", "HUAWEI"))
        assertEquals(DevOptions.Maker.HUAWEI, DevOptions.makerOf("HONOR", "HONOR"))
        assertEquals(DevOptions.Maker.XIAOMI, DevOptions.makerOf("Xiaomi", "Redmi"))
        assertEquals(DevOptions.Maker.OPPO, DevOptions.makerOf("OnePlus", "OnePlus"))
        assertEquals(DevOptions.Maker.OTHER, DevOptions.makerOf("Google", "google"))
        assertTrue(DevOptions.howToTurnOn(DevOptions.Maker.SAMSUNG).contains("*Software information*"))
        assertTrue(DevOptions.howToTurnOn(DevOptions.Maker.XIAOMI).contains("*OS version*"))
        assertTrue(DevOptions.howToTurnOn(DevOptions.Maker.VIVO).contains("*Software version*"))
    }

    @Test
    fun `the Settings row says one short state and has one button`() {
        assertNull(ElevatedWords.state(Elevated.State.Off))
        assertEquals(ElevatedWords.Button.SET_UP, ElevatedWords.button(Elevated.State.Off))
        assertEquals("On · Filet Desktop", ElevatedWords.state(Elevated.State.On(ElevatedStart.Source.USB, false)))
        assertEquals("On · root", ElevatedWords.state(Elevated.State.On(ElevatedStart.Source.ROOT, true)))
        assertEquals(ElevatedWords.Button.STOP, ElevatedWords.button(Elevated.State.On(ElevatedStart.Source.WIRELESS, false)))
        assertEquals("Stopped at restart", ElevatedWords.state(Elevated.State.Stopped(atRestart = true)))
        assertEquals(ElevatedWords.Button.START, ElevatedWords.button(Elevated.State.Stopped(atRestart = true)))
        assertEquals("Stopped · plug into your PC", ElevatedWords.state(Elevated.State.Stopped(atRestart = false)))
    }

    @Test
    fun `starting again says how and has Cancel, a Start of one's own keeps Set up`() {
        val again = Elevated.State.Starting(Elevated.Route.WIRELESS, "Turning on Wireless debugging", again = true)
        assertEquals("Starting again over Wi-Fi…", ElevatedWords.state(again))
        assertEquals(ElevatedWords.Button.CANCEL, ElevatedWords.button(again))
        val own = Elevated.State.Starting(Elevated.Route.DESKTOP, "Waiting for Filet Desktop")
        assertEquals("Starting…", ElevatedWords.state(own))
        assertEquals(ElevatedWords.Button.WATCH, ElevatedWords.button(own))
        assertEquals("Starting again with root…", ElevatedWords.state(Elevated.State.Starting(Elevated.Route.ROOT, "Asking for root", again = true)))
        // A root prompt can't be cancelled, so a start again with root offers Set up, not Cancel.
        assertEquals(ElevatedWords.Button.WATCH, ElevatedWords.button(Elevated.State.Starting(Elevated.Route.ROOT, "Asking for root", again = true)))
    }

    @Test
    fun `the cable coming out is an unplug, a plug-in or a mode change is not`() {
        assertTrue(ElevatedRoute.unplugged("android.intent.action.ACTION_POWER_DISCONNECTED", null))
        assertTrue(ElevatedRoute.unplugged(ElevatedRoute.USB_STATE, connected = false))
        assertFalse(ElevatedRoute.unplugged(ElevatedRoute.USB_STATE, connected = true))
        assertFalse(ElevatedRoute.unplugged(ElevatedRoute.USB_STATE, connected = null))
        assertFalse(ElevatedRoute.unplugged("android.intent.action.ACTION_POWER_CONNECTED", null))
        assertFalse(ElevatedRoute.unplugged(null, false))
    }

    @Test
    fun `a gone service starts again at most once a minute, except right after an unplug`() {
        assertFalse(ElevatedRoute.reviveNow(sinceLastMs = 10_000, afterUnplug = false))
        assertTrue(ElevatedRoute.reviveNow(sinceLastMs = 10_000, afterUnplug = true))
        assertTrue(ElevatedRoute.reviveNow(sinceLastMs = 60_000, afterUnplug = false))
        // Six seconds of looks fit well inside the time an unplug is held to be the cause.
        assertTrue(ElevatedRoute.UNPLUG_LOOK_MS * ElevatedRoute.UNPLUG_LOOKS < ElevatedRoute.UNPLUG_RECENT_MS)
    }

    @Test
    fun `a service that died twice in a minute is still looked after, one that is held isn't`() {
        assertTrue(ElevatedRoute.keepsLooking(turnedOn = true, held = false, on = true, stoppedNow = false))
        assertTrue("gone, and its start again only put off", ElevatedRoute.keepsLooking(turnedOn = true, held = false, on = false, stoppedNow = true))
        assertFalse("a start that failed or was cancelled waits for a hand", ElevatedRoute.keepsLooking(turnedOn = true, held = true, on = false, stoppedNow = true))
        assertFalse("stopped by Stop", ElevatedRoute.keepsLooking(turnedOn = false, held = false, on = false, stoppedNow = true))
        assertFalse("never on in this boot, or starting", ElevatedRoute.keepsLooking(turnedOn = true, held = false, on = false, stoppedNow = false))
    }

    @Test
    fun `starting again by itself says what took it down and how, in words`() {
        assertEquals("USB was unplugged; starting it again over Wi-Fi", ElevatedWords.again(Elevated.Route.WIRELESS, afterUnplug = true))
        assertEquals("Starting it again with root", ElevatedWords.again(Elevated.Route.ROOT, afterUnplug = false))
    }

    @Test
    fun `a failed start is said in a few words, each with its way back`() {
        assertEquals("Wi-Fi isn't set up on this network", ElevatedWords.short("This Wi-Fi isn't set up yet: start it from Filet Desktop once while on it."))
        assertEquals("Not on Wi-Fi", ElevatedWords.short("Join a Wi-Fi network first. Android runs Wireless debugging only on Wi-Fi."))
        assertEquals("Root was not given", ElevatedWords.short("Root was not given."))
        assertEquals("It couldn't start over Wi-Fi", ElevatedWords.short("The service did not answer after starting."))
    }

    @Test
    fun `pm's install answers read`() {
        assertEquals(1234, PmWords.session("Success: created install session [1234]"))
        assertTrue(PmWords.success("Success\n"))
        assertFalse(PmWords.success("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"))
        assertEquals("a newer version is already installed", PmWords.failure("Failure [INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected]"))
    }

    @Test
    fun `an OBB goes to its package's folder in Android obb`() {
        assertEquals("/storage/emulated/0/Android/obb/com.game.big/main.42.com.game.big.obb", ObbPlace.target("Android/obb/com.game.big/main.42.com.game.big.obb"))
        assertEquals("com.game.big", ObbPlace.packageOf("patch.7.com.game.big.obb"))
        assertNull(ObbPlace.target("extra.bin"))
    }

    @Test
    fun `runtime permissions get the names people know them by`() {
        assertEquals("Microphone", PermNames.of("android.permission.RECORD_AUDIO"))
        assertEquals("Location", PermNames.of("android.permission.ACCESS_FINE_LOCATION"))
        assertEquals("Nearby devices", PermNames.of("android.permission.BLUETOOTH_CONNECT"))
        assertNull(PermNames.of("com.example.permission.OWN"))
    }

    @Test
    fun `a script asks for elevated access in its header, and is refused Android data without it`() {
        val (_, asked) = ScriptPermissions.parse("-- @read local:///storage/emulated/0\n-- @elevated true\nprint(1)")
        assertTrue(asked.elevated)
        assertTrue(asked.describe().contains("List and read files in Android/data and Android/obb"))
        // Read only: nothing says it may change them.
        assertFalse(asked.describe().contains("Create, change and delete files there"))
        val (_, plain) = ScriptPermissions.parse("-- @read local:///storage/emulated/0\nprint(1)")
        assertFalse(plain.elevated)
        val inside = VPath.of("local", "/storage/emulated/0/Android/data/com.app/files")
        try {
            GuardedVfs(Vfs(emptyList()), plain).checkRead(inside)
            throw AssertionError("expected a refusal")
        } catch (e: ScriptDenied) {
            Unit
        }
        GuardedVfs(Vfs(emptyList()), asked).checkRead(inside)
    }
}
