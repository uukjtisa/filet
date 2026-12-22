package dev.niccc2007.filet.apk

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What the APK screen and a workspace's head say, from a fresh APK to a built one. */
class ApkWorkWordsTest {

    private val date: (Long) -> String = { "at ${it / 1000}" }
    private val made = WorkingCopy.State("/sdcard/a.apk", 10, 10, 1_000, 3, 900)
    private fun file(name: String, at: Long) = VNode(VPath.of("local", "/sdcard/$name"), isDir = false, size = 2048, mtime = at)

    @Test fun an_apk_nothing_was_done_to() {
        val w = ApkWork()
        assertEquals("Not made yet", ApkWorkWords.fullEdit(w))
        assertEquals("Not made yet", ApkWorkWords.workspace(w, date).text)
        assertEquals("Not yet", ApkWorkWords.quick(w, date))
        assertEquals("Not yet", ApkWorkWords.signed(w, date).text)
        assertNotNull(ApkWorkWords.buildBlocked(w))
    }

    @Test fun a_workspace_says_what_changed_and_when_it_was_built() {
        val w = ApkWork(copy = made, changes = 3)
        assertEquals("3 files changed", ApkWorkWords.fullEdit(w))
        assertEquals("Decompiled and ready for changes", ApkWorkWords.workspace(w, date).text)
        assertNull(ApkWorkWords.buildBlocked(w))
        val built = w.copy(changes = 1, built = file("a-filet.apk", 20_000))
        assertEquals("Decompiled and ready for changes", ApkWorkWords.workspace(built, date).text)
        assertEquals("Nothing changed", ApkWorkWords.fullEdit(w.copy(changes = 0)))
        assertEquals("Made", ApkWorkWords.fullEdit(w.copy(changes = null)))
    }

    @Test fun the_head_numbers() {
        val w = ApkWork(copy = made, changes = 1, built = file("a-filet.apk", 20_000))
        assertEquals(
            listOf("1" to "file changed", "14" to "dex", "at 20" to "last build"),
            ApkWorkWords.stats(w, 14, date),
        )
        assertEquals(listOf("—" to "files changed", "2" to "dex", "—" to "not built yet"), ApkWorkWords.stats(ApkWork(copy = made), 2, date))
    }

    @Test fun a_running_step_says_how_far() {
        val w = ApkWork(copy = made, running = ApkWork.Run(ApkStep.DECOMPILE, "classes3.dex · 3 of 5", 0.58f))
        assertEquals("Decompiling · 58%", ApkWorkWords.fullEdit(w))
        assertEquals("Decompiling · classes3.dex · 3 of 5", ApkWorkWords.workspace(w, date).text)
        val reset = ApkWork(copy = made, running = ApkWork.Run(ApkStep.RESET))
        assertEquals("Resetting", ApkWorkWords.workspace(reset, date).text)
        val signing = ApkWork(running = ApkWork.Run(ApkStep.SIGN))
        assertEquals("Not made yet", ApkWorkWords.fullEdit(signing))
        assertEquals("Signing", ApkWorkWords.quick(signing, date))
        assertEquals("Merging", ApkWorkWords.quick(ApkWork(running = ApkWork.Run(ApkStep.MERGE)), date))
    }

    @Test fun the_manifest_says_which_apk_it_is() {
        assertEquals("Of a.apk · saving asks: a new APK or replace this one", ApkWorkWords.manifest("a.apk", ApkWork()).text)
        assertEquals("Saving", ApkWorkWords.manifest("a.apk", ApkWork(running = ApkWork.Run(ApkStep.MANIFEST))).text)
    }

    @Test fun a_replaced_apk_puts_the_workspace_out_of_date() {
        val w = ApkWork(copy = made, stale = true)
        assertEquals("Out of date", ApkWorkWords.fullEdit(w))
        assertEquals(ApkWorkWords.Tone.WHY, ApkWorkWords.workspace(w, date).tone)
        assertNotNull(ApkWorkWords.buildBlocked(w))
    }

    @Test fun the_name_is_cut_at_its_extension() {
        assertEquals("Notes Pro", ApkWorkWords.stem("Notes Pro.APK"))
        assertEquals("a.b", ApkWorkWords.stem("a.b"))
        assertEquals("1 file", ApkWorkWords.files(1))
    }
}
