package dev.niccc2007.filet.elevated

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Going back a version and undoing an update through Elevated access. */
class DowngradeTest {

    @Test
    fun `each phone goes back the best way it has`() {
        for (sdk in 26..36) {
            assertEquals(Downgrade.Way.KEEP_DATA_DEBUGGABLE, Downgrade.way(installedDebuggable = true, root = false, sdk = sdk))
            assertEquals(Downgrade.Way.KEEP_DATA_DEBUGGABLE, Downgrade.way(installedDebuggable = true, root = true, sdk = sdk))
            assertEquals(Downgrade.Way.KEEP_DATA_ROOT, Downgrade.way(installedDebuggable = false, root = true, sdk = sdk))
            // Android 10 to 13 take it from the shell user; 9 and 14 on refuse it.
            val shell = if (sdk in 29..33) Downgrade.Way.KEEP_DATA_SHELL else Downgrade.Way.LOSE_DATA
            assertEquals(shell, Downgrade.way(installedDebuggable = false, root = false, sdk = sdk))
        }
    }

    @Test
    fun `only losing data is a red question, and the way that keeps it says what is saved first`() {
        for (w in Downgrade.Way.entries) assertEquals(w == Downgrade.Way.LOSE_DATA, DowngradeWords.ask("Game", "2.0", w).danger)
        assertTrue("2.0 is saved first" in DowngradeWords.ask("Game", "2.0", Downgrade.Way.KEEP_DATA_SHELL).body)
    }

    @Test
    fun `a phone that refuses an older version is told from every other failure`() {
        assertEquals(PmWords.NEWER, PmWords.failure("Failure [INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected]"))
        assertFalse(PmWords.failure("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]") == PmWords.NEWER)
    }

    @Test
    fun `older asks, newer keeps a rollback, the same version and a first install do neither`() {
        assertTrue(Downgrade.isOlder(4, 5))
        assertFalse(Downgrade.isOlder(5, 5))
        assertFalse(Downgrade.isOlder(4, null))
        assertTrue(Downgrade.keepsRollback(6, 5))
        assertFalse(Downgrade.keepsRollback(5, 5))
        assertFalse(Downgrade.keepsRollback(6, null))
    }

    @Test
    fun `pm's session line carries rollback for an update and -d for going back with data`() {
        assertEquals(listOf("pm", "install-create", "-r"), Downgrade.createArgs(rollback = false, downgrade = false))
        assertEquals(listOf("pm", "install-create", "-r", "--enable-rollback"), Downgrade.createArgs(rollback = true, downgrade = false))
        assertEquals(listOf("pm", "install-create", "-r", "-d"), Downgrade.createArgs(rollback = false, downgrade = true))
    }

    @Test
    fun `the service's rollback list is read, and a line that doesn't parse is skipped`() {
        val said = "129010823 com.example.game 2 1\nnot a line\n7 org.other 40 39"
        assertEquals(
            listOf(Downgrade.Rollback(129010823, "com.example.game", 2, 1), Downgrade.Rollback(7, "org.other", 40, 39)),
            Downgrade.rollbacks(said),
        )
        assertEquals(emptyList<Downgrade.Rollback>(), Downgrade.rollbacks(""))
    }

    @Test
    fun `scripts take only a real package name, never anything a shell would read`() {
        assertTrue(Downgrade.safePackage("com.rockstargames.gtasa"))
        assertFalse(Downgrade.safePackage("com.x; rm -rf /"))
        assertFalse(Downgrade.safePackage("nodot"))
        assertFalse(Downgrade.safePackage("com.x\$(id)"))
        for (script in listOf<(String) -> String>({ Downgrade.keepScript(it, data = true) }, Downgrade::putBackScript, Downgrade::undoKeepScript, Downgrade::reinstallKeptScript)) {
            val refused = runCatching { script("com.x;reboot") }.isFailure
            assertTrue(refused)
        }
    }

    @Test
    fun `without root only the APKs are set aside, with root the data too, and it comes back owned by the new app`() {
        val plain = Downgrade.keepScript("com.example.game", data = false)
        assertTrue(plain.contains("pm path com.example.game"))
        assertFalse(plain.contains("/data/data/"))
        val root = Downgrade.keepScript("com.example.game", data = true)
        assertTrue(root.contains("cp -a /data/data/com.example.game"))
        assertTrue(root.contains("mv /data/media/0/Android/obb/com.example.game"))
        val back = Downgrade.putBackScript("com.example.game")
        assertTrue(back.contains("chown -R \$uid:1078 /data/media/0/Android/data/com.example.game"))
        assertTrue(back.contains("chown -R \$uid:1079 /data/media/0/Android/obb/com.example.game"))
        assertTrue(back.contains("restorecon -RF /data/data/com.example.game"))
        assertTrue(back.endsWith("echo restored"))
    }

    @Test
    fun `the question warns before data goes, and only that way is red`() {
        val lose = DowngradeWords.ask("GTA V", "4.4.5", Downgrade.Way.LOSE_DATA)
        assertTrue(lose.danger)
        assertEquals("Uninstall and install", lose.confirm)
        assertTrue(lose.warn!!.contains("deleted"))
        assertFalse(DowngradeWords.ask("GTA V", "4.4.5", Downgrade.Way.KEEP_DATA_DEBUGGABLE).danger)
        val root = DowngradeWords.ask("GTA V", "4.4.5", Downgrade.Way.KEEP_DATA_ROOT)
        assertFalse(root.danger)
        assertTrue(root.warn!!.contains("older version may not read"))
    }

    @Test
    fun `the install questions without Elevated access say what Android wants`() {
        val first = InstallWords.permission(still = false)
        assertEquals("Filet doesn't have the **Install unknown apps** permission. Android requires it before any app can install an APK.", first.body)
        assertEquals("Grant permission", first.confirm)
        assertEquals("**Install unknown apps** is still off for Filet, so Android blocks the install.", InstallWords.permission(still = true).body)

        val other = InstallWords.otherKey("Argus", rebuilt = false)
        assertEquals("The installed Argus is signed with another key, so Android won't put this one over it.", other.body)
        assertEquals("Uninstalling deletes its data on this phone: sign-in, settings and downloads.", other.warn)
        assertEquals("Uninstall and install", other.confirm)
        assertTrue(other.danger)
        assertTrue(InstallWords.otherKey("Argus", rebuilt = true).body.endsWith("This one was rebuilt by Filet and carries Filet's key."))
    }

    @Test
    fun `where the data can be kept the question is a choice, and opens on keeping it`() {
        for (w in Downgrade.Way.entries - Downgrade.Way.LOSE_DATA) {
            val ask = DowngradeWords.ask("Game", "2.0", w)
            assertEquals(listOf("Keep data", "Delete data"), ask.choices.map { it.label })
            assertEquals(0, ask.picked)
            val keep = ask.choices[0]
            assertEquals("the words shown are the picked one's", listOf(ask.body, ask.warn, ask.confirm, ask.danger), listOf(keep.body, keep.warn, keep.confirm, keep.danger))
            assertEquals("kept, the way it has", w, DowngradeWords.picked(w, 0))
            assertEquals("deleted, the one way that deletes", Downgrade.Way.LOSE_DATA, DowngradeWords.picked(w, 1))
        }
    }

    @Test
    fun `deleting is red, says what goes and that the newer version is saved`() {
        val delete = DowngradeWords.ask("Game", "2.0", Downgrade.Way.KEEP_DATA_SHELL).choices[1]
        assertTrue(delete.danger)
        assertEquals("Uninstall and install", delete.confirm)
        assertEquals("Its data on this phone is deleted: sign-in, settings and downloads.", delete.warn)
        assertTrue("2.0 is saved" in delete.body)
    }

    @Test
    fun `where the data goes in any case there is nothing to choose, and no offer by itself`() {
        val ask = DowngradeWords.ask("Game", "2.0", Downgrade.Way.LOSE_DATA)
        assertTrue(ask.choices.isEmpty())
        assertEquals(null, ask.offer)
    }

    @Test
    fun `Elevated access is offered only where it would keep the data`() {
        fun offered(sdk: Int, rooted: Boolean = false, on: Boolean = false, debuggable: Boolean = false) = Downgrade.worthSetup(on, debuggable, rooted, sdk)
        // Android 9, 10, 13, 14 and 15.
        assertEquals(listOf(false, true, true, false, false), listOf(28, 29, 33, 34, 35).map { offered(it) })
        for (sdk in listOf(28, 29, 33, 34, 35)) {
            assertTrue("rooted, $sdk", offered(sdk, rooted = true))
            assertTrue("a debuggable app, $sdk", offered(sdk, debuggable = true))
            assertFalse("on already, $sdk", offered(sdk, rooted = true, on = true))
        }
        assertEquals("root alone helps, so Set up opens on it", listOf(true, false, false, true, true), listOf(28, 29, 33, 34, 35).map { Downgrade.onlyRoot(false, it) })
    }
}
