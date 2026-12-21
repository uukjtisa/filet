package dev.niccc2007.filet.desktop.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUninstallTest {
    private val code = "{F0AE6F64-32B6-3DBF-91C8-6E0585B7F2FC}"

    @Test
    fun `the product code is the entry's key, else in its uninstall command`() {
        assertEquals(code, SelfUninstall.codeOf(code, null))
        assertEquals(code, SelfUninstall.codeOf("some-app", "MsiExec.exe /X$code"))
        assertNull(SelfUninstall.codeOf("14ba26890a80a9ca3e13c4606c0b97fe", "chrome.exe --uninstall-app-id=x"))
    }

    @Test
    fun `the entry for this install is picked by its folder`() {
        val old = SelfUninstall.Entry("{00000000-0000-0000-0000-000000000001}", "C:\\Program Files\\Filet Desktop Network Tool\\")
        val here = SelfUninstall.Entry(code, "C:\\Users\\A\\AppData\\Local\\Filet Desktop Network Tool\\")
        assertEquals(here, SelfUninstall.pick(listOf(old, here), "C:\\Users\\a\\AppData\\Local\\Filet Desktop Network Tool"))
        assertEquals(old, SelfUninstall.pick(listOf(old), "D:\\elsewhere"))
        assertNull(SelfUninstall.pick(listOf(old, here), "D:\\elsewhere"))
    }

    @Test
    fun `the helper waits for the app, uninstalls quietly, and removes the settings only when asked`() {
        val keep = InstallScript.uninstall(listOf(12L, 34L), code, "C:\\t\\u.log", null)
        assertTrue(keep.contains("Wait-Process -Id 12,34 -Timeout 90"))
        assertTrue(keep.contains("@('/x', '$code', '/qn', '/norestart'"))
        assertTrue("Remove-Item" !in keep)
        val gone = InstallScript.uninstall(listOf(12L), code, "C:\\t\\u.log", "C:\\Users\\A\\AppData\\Local\\Filet Desktop Network Tool Data")
        assertTrue(gone.contains("Remove-Item -LiteralPath 'C:\\Users\\A\\AppData\\Local\\Filet Desktop Network Tool Data' -Recurse -Force"))
        // The class archive the app made isn't the installer's to remove; the helper takes it, then the empty folder.
        val app = InstallScript.uninstall(listOf(12L), code, "C:\\t\\u.log", null, "C:\\A\\Filet Desktop Network Tool")
        assertTrue(app.contains("Get-ChildItem -LiteralPath 'C:\\A\\Filet Desktop Network Tool\\app' -Filter 'fdnt*.jsa*' | Remove-Item -Force"))
        assertTrue(app.contains("if (-not (Get-ChildItem -LiteralPath 'C:\\A\\Filet Desktop Network Tool' -Recurse -File))"))
    }
}
