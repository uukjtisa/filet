package dev.niccc2007.filet.storage

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Disk map's boxes in a folder of thousands. Bug identified here: every box's name was measured on
 * the main thread, a pick laid every box out again, and a change of room dropped full view.
 */
class DiskDrawerTest {

    private val camera = "local:///storage/emulated/0/DCIM/Camera"

    private fun file(name: String, bytes: Long, kind: SizeKind): DrawerItem {
        val path = "$camera/$name"
        return DrawerItem(path, name, bytes, kind, file = true, node = VNode(VPath.parse(path), isDir = false, size = bytes, mtime = 0L))
    }

    @Test fun `full view follows its room, the half and the fold stay where they are`() {
        // The selection pill takes its room, then gives it back.
        assertEquals(540f, DrawerState.followFull(at = 594f, was = 594f, now = 540f))
        assertEquals(594f, DrawerState.followFull(at = 540f, was = 540f, now = 594f))
        // Within half a dp of full view is full view.
        assertEquals(594f, DrawerState.followFull(at = 539.6f, was = 540f, now = 594f))
        assertNull(DrawerState.followFull(at = 250f, was = 540f, now = 594f))
        assertNull(DrawerState.followFull(at = 0f, was = 540f, now = 594f))
        // The first layout has no full view to follow from, and an unchanged room moves nothing.
        assertNull(DrawerState.followFull(at = 0f, was = 0f, now = 594f))
        assertNull(DrawerState.followFull(at = 540f, was = 540f, now = 540f))
    }

    @Test fun `only a box that can show a name is measured`() {
        assertTrue(BoxRoom.named(w = 40f, h = 20f, pictured = false))
        // Too short for a line, or too narrow for two letters after its padding.
        assertFalse(BoxRoom.named(w = 200f, h = 14f, pictured = false))
        assertFalse(BoxRoom.named(w = 27f, h = 60f, pictured = false))
        // A picture's edge takes more of its width.
        assertTrue(BoxRoom.named(w = 46f, h = 40f, pictured = true))
        assertEquals(30f, BoxRoom.room(46f, pictured = true))
        assertEquals(34f, BoxRoom.room(46f, pictured = false))
    }

    @Test fun `a picture shows only in a box big enough at the size it is drawn`() {
        assertTrue(BoxRoom.picture(pictured = true, w = 46f, h = 40f))
        assertFalse(BoxRoom.picture(pictured = true, w = 46f, h = 39f))
        assertFalse(BoxRoom.picture(pictured = false, w = 200f, h = 200f))
    }

    @Test fun `thousands of camera photos get boxes and not one label`() {
        val photos = (1..3000).map { file("IMG_2024_$it.jpg", 3_000_000L, SizeKind.PICTURES) }
        val plan = BoxPlan.of(photos, 360f, 640f)
        assertEquals(3000, plan.boxes.size)
        assertEquals(0, plan.named.size)
        assertEquals(0, plan.pictures.size)
    }

    @Test fun `the few big videos among them are named and pictured, and found where they are drawn`() {
        val videos = (1..4).map { file("VID_$it.mp4", 5_000_000_000L, SizeKind.VIDEOS) }
        val photos = (1..2000).map { file("IMG_$it.jpg", 3_000_000L, SizeKind.PICTURES) }
        val plan = BoxPlan.of(videos + photos, 360f, 640f)
        val named = plan.named.map { plan.items[plan.boxes[it].index].name }.toSet()
        val pictured = plan.pictures.map { plan.items[plan.boxes[it].index].name }.toSet()
        assertEquals(videos.map { it.name }.toSet(), named)
        assertEquals(videos.map { it.name }.toSet(), pictured)

        // Drawn at half the height, 2 px a dp across: the middle of the first video's box is its.
        val b = plan.boxes.first { plan.items[it.index].name == "VID_1.mp4" }
        val hit = plan.at(x = (b.x + b.w / 2f) * 2f, y = (b.y + b.h / 2f) * 2f * 0.5f, areaW = 720f, areaH = 640f)
        assertEquals("VID_1.mp4", hit?.name)
        assertNull(plan.at(10f, 10f, 0f, 0f))
    }

    @Test fun `a pick and the basket are marks, read by path and by key`() {
        val a = file("a.jpg", 10L, SizeKind.PICTURES)
        val b = file("b.jpg", 10L, SizeKind.PICTURES)
        val zip = VPath.parse("local:///storage/emulated/0/Download/x.zip")
        val elsewhere = DrawerItem("x", "x.zip", 10L, SizeKind.ARCHIVES, file = true, node = VNode(zip, isDir = false, size = 10L, mtime = 0L))
        val kind = DrawerItem("kind:VIDEOS", "Videos", 10L, SizeKind.VIDEOS, file = false)
        val items = listOf(a, b, elsewhere, kind)

        val folder = BasketItem(VPath.parse(camera), "Camera", 20L, isDir = true, kind = SizeKind.PICTURES, files = 2)
        assertEquals(setOf(a.key, b.key), DrawerMarks.basketed(items, listOf(folder)))
        val one = BasketItem(zip, "x.zip", 10L, isDir = false, kind = SizeKind.ARCHIVES, files = 1)
        assertEquals(setOf("x"), DrawerMarks.basketed(items, listOf(one)))
        assertTrue(DrawerMarks.basketed(items, emptyList()).isEmpty())

        val marks = DrawerMarks(setOf(a.node!!.path), setOf("x"))
        assertTrue(marks.picked(a))
        assertFalse(marks.picked(b))
        assertFalse(marks.picked(kind))
        assertTrue(marks.inBasket(elsewhere))
        assertFalse(marks.none)
        assertTrue(DrawerMarks.NONE.none)
    }
}
