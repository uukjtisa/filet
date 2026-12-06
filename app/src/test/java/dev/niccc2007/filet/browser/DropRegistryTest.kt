package dev.niccc2007.filet.browser

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Drop targets, Disk map's boxes among them. Bug identified here: the boxes took no drop, so a file
 * let go over a folder's box fell through to the pane, and a drop into the folder it was already in
 * asked to make a copy. The box area now names the folder under the finger.
 */
class DropRegistryTest {

    private val dcim = VPath("local", "/storage/emulated/0/DCIM")
    private val row = VPath("local", "/storage/emulated/0/Download")

    /** Two boxes side by side: a folder on the left half, a file on the right. */
    private fun boxes(r: DropRegistry) = r.putArea("boxes-1", Rect(0f, 0f, 200f, 100f), depth = 2) { p ->
        if (p.x < 100f) DropTarget.Folder(dcim) else DropTarget.Pane(1)
    }

    @Test fun `a folder's box takes the drop into that folder, the rest of the area is the pane`() {
        val r = DropRegistry()
        r.put("pane-1", Rect(0f, 0f, 400f, 800f), DropTarget.Pane(1), depth = 0)
        boxes(r)
        assertEquals(DropTarget.Folder(dcim), r.hitTest(Offset(40f, 50f)))
        assertEquals(DropTarget.Pane(1), r.hitTest(Offset(150f, 50f)))
        // Outside the boxes, the pane as before.
        assertEquals(DropTarget.Pane(1), r.hitTest(Offset(300f, 500f)))
    }

    @Test fun `the boxes win over a folder row under them`() {
        val r = DropRegistry()
        r.put("row", Rect(0f, 0f, 400f, 60f), DropTarget.Folder(row), depth = 1)
        boxes(r)
        assertEquals(DropTarget.Folder(dcim), r.hitTest(Offset(40f, 30f)))
    }

    @Test fun `gone boxes take nothing`() {
        val r = DropRegistry()
        boxes(r)
        r.remove("boxes-1")
        assertNull(r.hitTest(Offset(40f, 50f)))
    }
}
