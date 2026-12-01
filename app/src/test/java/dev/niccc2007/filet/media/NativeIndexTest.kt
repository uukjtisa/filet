package dev.niccc2007.filet.media

import dev.niccc2007.filet.media.GalleryRule.Row
import dev.niccc2007.filet.media.NativeIndex.Held
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which files the native index sweep hands to Android's index, and over which folders. */
class NativeIndexTest {

    private val phone = "/storage/emulated/0"
    private val card = "/storage/1A2B-3C4D"
    private val now = 1_000_000_000L
    private val old = now - 60_000L
    private val image = 1

    private fun file(path: String, size: Long = 2048, mtime: Long = old) = Held(path, false, size, mtime)

    private fun plan(
        held: List<Held>,
        rows: Map<String, Row> = emptyMap(),
        pending: Set<String> = emptySet(),
        marked: Set<String> = emptySet(),
        own: Set<String> = emptySet(),
        tried: Set<String> = emptySet(),
        modern: Boolean = true,
        limit: Int = NativeIndex.LIMIT,
    ) = NativeIndex.plan(held, rows, pending, marked, own, tried, now, modern, limit)

    private fun sent(p: NativeIndex.Plan) = p.send.map { it.path }

    // ── the folders ──

    @Test fun the_standard_folders_on_the_phone_and_the_card_android_media_and_received() {
        val d = NativeIndex.defaults(listOf(phone, card, "/", "$phone/Download"), "$phone/Filet/Received")
        assertTrue("$phone/Download" in d)
        assertTrue("$phone/DCIM" in d)
        assertTrue("$phone/Documents" in d)
        assertTrue("$phone/Android/media" in d)
        assertTrue("$phone/Filet/Received" in d)
        assertTrue("$card/DCIM" in d)
        // Android/media only on the phone; never the root, never a folder that is not a volume's top.
        assertFalse("$card/Android/media" in d)
        assertTrue(d.none { it.startsWith("/Download") || it.startsWith("$phone/Download/") })
        assertTrue(d.none { it.startsWith("$phone/Android/data") })
    }

    @Test fun a_pass_over_the_phone_sweeps_every_chosen_folder_on_it() {
        val folders = listOf("$phone/Download", "$phone/DCIM", "$card/DCIM")
        assertEquals(listOf("$phone/Download", "$phone/DCIM"), NativeIndex.scopes(listOf(phone), folders))
    }

    @Test fun a_pass_over_one_folder_sweeps_that_folder_only() {
        val folders = listOf("$phone/Download", "$phone/DCIM")
        assertEquals(listOf("$phone/Download/Telegram"), NativeIndex.scopes(listOf("$phone/Download/Telegram"), folders))
        // A folder outside every chosen one: nothing.
        assertTrue(NativeIndex.scopes(listOf("$phone/Games"), folders).isEmpty())
        // Not fooled by a name that only starts the same.
        assertTrue(NativeIndex.scopes(listOf("$phone/Downloads2"), folders).isEmpty())
    }

    @Test fun a_scope_inside_another_is_covered_by_it() {
        val folders = listOf("$phone/DCIM", "$phone/DCIM/Camera")
        assertEquals(listOf("$phone/DCIM"), NativeIndex.scopes(listOf(phone), folders))
    }

    @Test fun downloads_still_being_written_by_their_ending() {
        for (n in listOf("film.mkv.crdownload", "a.zip.part", "b.PART", "c.opdownload", "d.tmp")) assertTrue(n, NativeIndex.partial(n))
        for (n in listOf("film.mkv", "report.pdf", "part", ".part", "notes.txt")) assertFalse(n, NativeIndex.partial(n))
    }

    // ── what it hands over ──

    @Test fun a_file_android_has_no_row_for_is_sent() {
        val p = plan(listOf(file("$phone/Download/a.pdf"), file("$phone/Download/b.jpg")))
        assertEquals(listOf("$phone/Download/a.pdf", "$phone/Download/b.jpg"), sent(p))
    }

    @Test fun a_whole_row_is_left_alone_and_a_stale_one_is_sent() {
        val held = listOf(file("$phone/DCIM/a.jpg"), file("$phone/DCIM/b.jpg"), file("$phone/Download/c.pdf"), file("$phone/DCIM/d.jpg"))
        val rows = mapOf(
            "$phone/DCIM/a.jpg" to Row(2048, image),
            // Made when the file was opened, never re-read.
            "$phone/DCIM/b.jpg" to Row(0, image),
            // A document's row has no media type by nature.
            "$phone/Download/c.pdf" to Row(2048, GalleryRule.MEDIA_TYPE_NONE),
            // A picture with no media type is in no gallery.
            "$phone/DCIM/d.jpg" to Row(2048, GalleryRule.MEDIA_TYPE_NONE),
        )
        assertEquals(listOf("$phone/DCIM/b.jpg", "$phone/DCIM/d.jpg"), sent(plan(held, rows)))
    }

    @Test fun nothing_hidden_is_ever_sent() {
        val held = listOf(
            file("$phone/Download/.secret.jpg"),
            file("$phone/Download/.private/holiday.jpg"),
            Held("$phone/Download/.private", true, 0, old),
        )
        assertTrue(sent(plan(held)).isEmpty())
    }

    @Test fun a_folder_with_a_nomedia_is_never_sent_from() {
        val held = listOf(
            file("$phone/Download/Stickers/.nomedia", size = 0),
            file("$phone/Download/Stickers/a.webp"),
            file("$phone/Download/Stickers/deep/b.webp"),
            file("$phone/Download/c.jpg"),
        )
        assertEquals(listOf("$phone/Download/c.jpg"), sent(plan(held)))
        // A .nomedia above the scope, read off the disk, hides the whole scope.
        assertTrue(sent(plan(listOf(file("$phone/Music/Mine/a.mp3")), marked = setOf("$phone/Music/Mine"))).isEmpty())
    }

    @Test fun a_nomedia_android_ignores_does_not_stop_it() {
        // Android 11 and later ignore a .nomedia straight in a standard folder, and show its files.
        val held = listOf(file("$phone/DCIM/.nomedia", size = 0), file("$phone/DCIM/a.jpg"))
        assertEquals(listOf("$phone/DCIM/a.jpg"), sent(plan(held, modern = true)))
        assertTrue(sent(plan(held, modern = false)).isEmpty())
    }

    @Test fun a_file_still_being_written_waits() {
        val held = listOf(
            file("$phone/Download/film.mkv.crdownload"),
            file("$phone/Download/pending.mp4"),
            file("$phone/Download/just.zip", mtime = now - 5_000),
        )
        val p = plan(held, pending = setOf("$phone/Download/pending.mp4"))
        assertTrue(sent(p).isEmpty())
        // Only the one written moments ago is looked at again; the other two are an app's.
        assertEquals(1, p.later)
    }

    @Test fun app_folders_and_filets_own_are_never_sent() {
        val held = listOf(
            file("$phone/Android/data/com.app/files/a.jpg"),
            file("$phone/Android/obb/com.game/main.obb"),
            file("$phone/Filet/Logs/today.log"),
            file("$phone/Android/media/com.whatsapp/WhatsApp/Media/b.jpg"),
        )
        val p = plan(held, own = setOf("$phone/Filet/Logs"))
        assertEquals(listOf("$phone/Android/media/com.whatsapp/WhatsApp/Media/b.jpg"), sent(p))
    }

    @Test fun a_file_sent_before_and_unchanged_is_not_sent_again() {
        val f = file("$phone/Download/odd.xyz")
        assertTrue(sent(plan(listOf(f), tried = setOf(f.key))).isEmpty())
        // Changed since: a new file, sent once more.
        val changed = f.copy(size = 4096)
        assertEquals(listOf(changed.path), sent(plan(listOf(changed), tried = setOf(f.key))))
    }

    @Test fun one_sweep_sends_at_most_its_limit() {
        val held = (1..10).map { file("$phone/Download/$it.jpg") }
        assertEquals(3, plan(held, limit = 3).send.size)
    }

    @Test fun folders_and_empty_files_are_not_sent_as_stale() {
        val held = listOf(Held("$phone/Download/Sub", true, 0, old), file("$phone/Download/empty.txt", size = 0))
        // An empty file's 0-byte row is right.
        assertTrue(sent(plan(held, rows = mapOf("$phone/Download/empty.txt" to Row(0, GalleryRule.MEDIA_TYPE_NONE)))).isEmpty())
    }
}
