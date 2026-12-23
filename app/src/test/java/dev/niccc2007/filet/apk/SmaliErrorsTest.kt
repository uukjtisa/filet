package dev.niccc2007.filet.apk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A mistake in edited code is told by the file in the workspace, wherever the app runs. */
class SmaliErrorsTest {
    private val said = "com/y/Main.smali, line 7: no such word"

    @Test fun `on a phone, which runs in the root folder`() {
        val root = "/data/user/0/app/files/work/smali_classes2"
        assertEquals(said, SmaliErrors.words("data/user/0/app/files/work/smali_classes2/com/y/Main.smali[7,4] no such word", root, "/"))
    }

    @Test fun `from a folder beside it, as on a build server`() {
        val printed = "../../../tmp/junit1/smali_classes2/com/y/Main.smali[7,4] no such word"
        assertEquals(said, SmaliErrors.words(printed, "/tmp/junit1/smali_classes2", "/home/work/filet"))
        assertEquals(said, SmaliErrors.words("build/tmp/smali/com/y/Main.smali[7,4] no such word", "/home/work/build/tmp/smali", "/home/work"))
    }

    @Test fun `in full, across the drives of a PC`() {
        assertEquals(said, SmaliErrors.words("C:\\Temp\\smali\\com\\y\\Main.smali[7,4] no such word", "C:\\Temp\\smali", "D:\\filet"))
    }

    @Test fun `the first mistake, how many more, and nothing out of nothing`() {
        val two = "work/a/A.smali[1,2] one\nsomething else\nwork/a/B.smali[3,-1] two"
        assertEquals("a/A.smali, line 1: one (and 1 more)", SmaliErrors.words(two, "/work", "/"))
        assertNull(SmaliErrors.words("no file named here", "/work", "/"))
    }
}
