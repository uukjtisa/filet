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
    fun `one route per phone, root first, then Wireless debugging where it exists`() {
        assertEquals(Elevated.Route.ROOT, ElevatedRoute.of(rooted = true, sdk = 33, wirelessRow = true))
        assertEquals(Elevated.Route.WIRELESS, ElevatedRoute.of(rooted = false, sdk = 33, wirelessRow = true))
        assertEquals(Elevated.Route.WIRELESS, ElevatedRoute.of(rooted = false, sdk = 31, wirelessRow = null))
        // The nova: Android 12, its Settings has no Wireless debugging row.
        assertEquals(Elevated.Route.DESKTOP, ElevatedRoute.of(rooted = false, sdk = 31, wirelessRow = false))
        assertEquals(Elevated.Route.DESKTOP, ElevatedRoute.of(rooted = false, sdk = 29, wirelessRow = null))
        assertEquals(Elevated.Route.ROOT, ElevatedRoute.of(rooted = true, sdk = 28, wirelessRow = false))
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
