package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.DiskLink.Step
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Disk map's switch. Bug identified here: after Home or a page the pane's flag was off while the
 * setting was on, and the switch wrote "on" over "on", so it did nothing.
 */
class DiskLinkTest {

    @Test fun `turning the map on links the pane, turning it off unlinks it`() {
        assertEquals(Step.LINK, DiskLink.step(on = true, linked = false, paneOn = false))
        assertEquals(Step.UNLINK, DiskLink.step(on = false, linked = true, paneOn = true))
    }

    @Test fun `a pane whose flag fell while the setting stayed on is put right`() {
        // Home or a page built fresh dropped the flag; the link and the setting stood.
        assertEquals(Step.MARK, DiskLink.step(on = true, linked = true, paneOn = false))
    }

    @Test fun `a pane that already matches the setting is left alone`() {
        assertEquals(Step.NONE, DiskLink.step(on = true, linked = true, paneOn = true))
        assertEquals(Step.NONE, DiskLink.step(on = false, linked = false, paneOn = false))
    }

    @Test fun `off clears a flag or a link left over either way`() {
        assertEquals(Step.UNLINK, DiskLink.step(on = false, linked = false, paneOn = true))
        assertEquals(Step.UNLINK, DiskLink.step(on = false, linked = true, paneOn = false))
    }
}
