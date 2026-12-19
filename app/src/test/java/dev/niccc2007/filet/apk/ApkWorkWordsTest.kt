package dev.niccc2007.filet.apk

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What the APK screen says each step holds, from a fresh APK to a rebuilt one. */
class ApkWorkWordsTest {

    private val date: (Long) -> String = { "at ${it / 1000}" }
    private val none = WorkingCopy.State("/sdcard/a.apk", 10, 10, 0, 0, 0, 0)
    private fun made(name: String, at: Long) = VNode(VPath.of("local", "/sdcard/$name"), isDir = false, size = 2048, mtime = at)
    private fun text(step: ApkStep, w: ApkWork) = ApkWorkWords.line(step, w, date).text

    @Test fun an_apk_nothing_was_done_to() {
        val w = ApkWork()
        assertEquals("Nothing yet", ApkWorkWords.chain(w, date))
        assertEquals("Not yet", ApkWorkWords.signed(w, date))
        assertEquals("Not yet", text(ApkStep.DECOMPILE, w))
        assertEquals("As it came", text(ApkStep.MANIFEST, w))
        assertEquals(ApkWorkWords.Tone.WHY, ApkWorkWords.line(ApkStep.REBUILD, w, date).tone)
        assertNotNull(ApkWorkWords.rebuildBlocked(w))
    }

    @Test fun a_manifest_edit_alone_is_enough_to_rebuild() {
        val w = ApkWork(copy = none.copy(manifestAt = 5_000))
        assertEquals("Manifest edited", ApkWorkWords.chain(w, date))
        assertEquals("Not yet · the working copy holds the manifest only", text(ApkStep.DECOMPILE, w))
        assertEquals("Edited at 5", text(ApkStep.MANIFEST, w))
        assertEquals("Not built yet", text(ApkStep.REBUILD, w))
        assertNull(ApkWorkWords.rebuildBlocked(w))
    }

    @Test fun the_fold_says_the_last_thing_that_happened() {
        val copy = none.copy(decompiledAt = 5_000, smaliFiles = 2)
        assertEquals("Decompiled", ApkWorkWords.chain(ApkWork(copy), date))
        assertEquals("Manifest edited", ApkWorkWords.chain(ApkWork(copy.copy(manifestAt = 9_000)), date))
        val built = made("a-filet.apk", 20_000)
        assertEquals("Rebuilt at 20", ApkWorkWords.chain(ApkWork(copy, rebuilt = built), date))
        assertEquals("Manifest edited", ApkWorkWords.chain(ApkWork(copy.copy(manifestAt = 30_000), rebuilt = built), date))
        assertEquals("Rebuilt at 20", ApkWorkWords.chain(ApkWork(copy.copy(manifestAt = 21_000), rebuilt = built), date))
    }

    @Test fun a_running_step_says_where_it_is_in_its_own_row() {
        val w = ApkWork(running = ApkWork.Run(ApkStep.DECOMPILE, "classes3.dex · 3 of 5", 0.58f))
        assertEquals("Decompiling · 58%", ApkWorkWords.chain(w, date))
        assertEquals("Decompiling · classes3.dex · 3 of 5", text(ApkStep.DECOMPILE, w))
        assertEquals("As it came", text(ApkStep.MANIFEST, w))
        val signing = ApkWork(running = ApkWork.Run(ApkStep.SIGN))
        assertEquals("Nothing yet", ApkWorkWords.chain(signing, date))
        assertEquals("Signing", ApkWorkWords.signed(signing, date))
    }

    @Test fun a_replaced_apk_can_t_be_built_from_the_old_copy() {
        val w = ApkWork(copy = none.copy(decompiledAt = 5_000), stale = true)
        assertEquals("Out of date", ApkWorkWords.chain(w, date))
        assertEquals(ApkWorkWords.Tone.WHY, ApkWorkWords.line(ApkStep.DECOMPILE, w, date).tone)
        assertNotNull(ApkWorkWords.rebuildBlocked(w))
    }

    @Test fun the_result_is_named_after_the_apk() {
        assertEquals("Notes Pro", ApkWorkWords.stem("Notes Pro.APK"))
        assertEquals("a.b", ApkWorkWords.stem("a.b"))
    }

    @Test fun the_assembler_s_complaint_becomes_a_file_and_a_line() {
        val said = "/data/w/smali/com/a/Main.smali[12,4] no viable alternative at input 'x'\n" +
            "/data/w/smali/com/a/B.smali[3,0] missing END_METHOD\n"
        assertEquals(
            "com/a/Main.smali, line 12: no viable alternative at input 'x' (and 1 more)",
            SmaliErrors.words(said, "/data/w/smali"),
        )
        assertNull(SmaliErrors.words("java.lang.RuntimeException: no", "/data/w/smali"))
    }
}
