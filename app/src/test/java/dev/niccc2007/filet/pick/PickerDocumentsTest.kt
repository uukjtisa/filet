package dev.niccc2007.filet.pick

import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filet's places in Android's file picker: what a name names, what each place may do, and a slow drive. */
@OptIn(ExperimentalCoroutinesApi::class)
class PickerDocumentsTest {

    private val pdf = VPath.of("local", "/storage/emulated/0/Download/a b|c.pdf")
    private val secret = VPath.of("locker", "/main/Photos/me.jpg")

    @Test fun a_name_reads_back_as_the_path_it_was_made_from() {
        assertEquals(DocId.Named(pdf), DocId.read(DocId.of(pdf)))
        assertEquals(DocId.Named(secret, "o1"), DocId.read(DocId.of(secret, "o1")))
    }

    @Test fun a_locker_path_with_a_bar_in_it_keeps_all_of_its_name() {
        val odd = VPath.of("locker", "/main/a|b.txt")
        assertEquals(DocId.Named(odd, "o1"), DocId.read(DocId.of(odd, "o1")))
    }

    @Test fun rubbish_names_nothing() {
        for (bad in listOf(null, "", "nothing", "opening:|locker:///main", "opening:o1|local:///storage", "opening:o1")) assertNull(bad, DocId.read(bad))
    }

    @Test fun an_app_given_a_folder_has_what_is_under_it_and_nothing_beside_it() {
        val folder = DocId.of(VPath.of("local", "/storage/emulated/0/Download"))
        assertTrue(DocId.within(folder, DocId.of(pdf)))
        assertTrue(DocId.within(folder, folder))
        assertFalse(DocId.within(folder, "local:///storage/emulated/0/Downloads/x"))
        assertFalse(DocId.within(folder, "local:///storage/emulated/0/Download/../DCIM/x.jpg"))
        assertFalse(DocId.within(folder, "smb:///storage/emulated/0/Download/x"))
    }

    @Test fun nothing_in_a_locker_is_ever_inside_a_folder_an_app_was_given() {
        assertFalse(DocId.within("locker:///main", DocId.of(secret, "o1")))
        assertFalse(DocId.within(DocId.of(secret.parent!!, "o1"), DocId.of(secret, "o1")))
        assertFalse(DocId.within("local:///", DocId.of(secret, "o1")))
    }

    @Test fun the_way_down_to_a_file_starts_at_its_place() {
        val top = VPath.of("local", "/storage/emulated/0")
        assertEquals(listOf("0", "Download", "a b|c.pdf"), DocId.walk(top, pdf).map { it.name })
        assertEquals(emptyList<VPath>(), DocId.walk(VPath.of("local", "/storage/1234-5678"), pdf))
    }

    private fun place(kind: PickerPlace.Kind, writable: Boolean = true) = PickerPlace("id", "t", kind, writable)
    private infix fun Int.has(flag: Int) = this and flag != 0

    @Test fun a_locker_is_never_offered_when_an_app_asks_for_a_whole_folder() {
        assertFalse(place(PickerPlace.Kind.LOCKER).flags has Root.FLAG_SUPPORTS_IS_CHILD)
        for (k in PickerPlace.Kind.entries - PickerPlace.Kind.LOCKER) assertTrue(k.name, place(k).flags has Root.FLAG_SUPPORTS_IS_CHILD)
    }

    @Test fun save_as_offers_only_the_places_that_take_a_file() {
        assertTrue(place(PickerPlace.Kind.NETWORK).flags has Root.FLAG_SUPPORTS_CREATE)
        assertFalse(place(PickerPlace.Kind.NETWORK, writable = false).flags has Root.FLAG_SUPPORTS_CREATE)
        assertFalse(place(PickerPlace.Kind.PHONE, writable = false).flags has Root.FLAG_SUPPORTS_CREATE)
    }

    @Test fun an_app_asking_for_files_on_the_phone_is_not_shown_the_network() {
        assertTrue(place(PickerPlace.Kind.STORAGE).flags has Root.FLAG_LOCAL_ONLY)
        assertTrue(place(PickerPlace.Kind.LOCKER).flags has Root.FLAG_LOCAL_ONLY)
        assertFalse(place(PickerPlace.Kind.NETWORK).flags has Root.FLAG_LOCAL_ONLY)
        assertFalse(place(PickerPlace.Kind.PHONE).flags has Root.FLAG_LOCAL_ONLY)
    }

    @Test fun a_read_only_file_can_only_be_read() {
        val f = DocFlags.of(isDir = false, write = false, rename = false, delete = false, createDir = true, picture = true)
        assertEquals(Document.FLAG_SUPPORTS_THUMBNAIL, f)
    }

    @Test fun a_folder_takes_new_files_only_where_one_can_be_written() {
        assertTrue(DocFlags.of(true, true, true, true, true, false) has Document.FLAG_DIR_SUPPORTS_CREATE)
        assertFalse(DocFlags.of(true, false, false, false, true, false) has Document.FLAG_DIR_SUPPORTS_CREATE)
    }

    @Test fun a_new_file_gets_the_extension_its_type_has() {
        assertEquals("report.pdf", DocFlags.nameFor("report", "pdf", null))
        assertEquals("report.pdf", DocFlags.nameFor("report.pdf", "pdf", "pdf"))
        assertEquals("photo.jpeg", DocFlags.nameFor("photo.jpeg", "jpg", "jpeg"))
        assertEquals("v1.2.pdf", DocFlags.nameFor("v1.2", "pdf", null))
        assertEquals("backup", DocFlags.nameFor("backup", null, null))
    }

    @Test fun a_name_cannot_leave_the_folder_it_is_made_in() {
        assertEquals(".._x.txt", DocFlags.nameFor("../x.txt", "txt", "txt"))
        assertEquals("_", DocFlags.nameFor("..", null, null))
        assertEquals("Untitled", DocFlags.nameFor("  ", null, null))
    }

    // ── a slow drive ──

    private val folder = VPath.of("smb", "/id/share")
    private val file = VNode(folder.child("a.txt"), isDir = false, size = 1, mtime = 1)

    private fun TestScope.listings(read: suspend (VPath) -> List<VNode>) =
        DocListings(this, { currentTime }, { it.message.orEmpty() }, read)

    @Test fun a_quick_folder_is_answered_at_once_and_read_again_next_time() = runTest {
        var reads = 0
        val l = listings { reads++; listOf(file) }
        repeat(2) { assertEquals(DocListings.Answer.Here(listOf(file)), l.of(folder, 6_000) {}) }
        assertEquals(2, reads)
    }

    @Test fun a_slow_folder_says_it_is_reading_and_then_hands_over_what_it_read() = runTest {
        val gate = CompletableDeferred<List<VNode>>()
        var reads = 0
        var landed = 0
        val l = listings { reads++; gate.await() }
        assertEquals(DocListings.Answer.Reading, l.of(folder, 6_000) { landed++ })
        assertEquals(6_000L, currentTime)
        // Asked again before it is here: the same read, and one notice when it lands.
        assertEquals(DocListings.Answer.Reading, l.of(folder, 100) { landed++ })
        gate.complete(listOf(file))
        runCurrent()
        assertEquals(1, landed)
        assertEquals(DocListings.Answer.Here(listOf(file)), l.of(folder, 6_000) {})
        assertEquals(1, reads)
    }

    @Test fun a_listing_nobody_came_back_for_is_not_shown_later() = runTest {
        var reads = 0
        val l = listings { reads++; kotlinx.coroutines.delay(10_000); listOf(file) }
        assertEquals(DocListings.Answer.Reading, l.of(folder, 6_000) {})
        kotlinx.coroutines.delay(60_000)
        l.of(folder, 20_000) {}
        assertEquals(2, reads)
    }

    @Test fun a_drive_that_is_off_says_why() = runTest {
        val l = listings { throw java.io.IOException("NAS didn't answer") }
        assertEquals(DocListings.Answer.Failed("NAS didn't answer"), l.of(folder, 6_000) {})
    }
}
