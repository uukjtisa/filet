package dev.niccc2007.filet.vfs.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * A rebuilt split set put in place of the old one: every point a process can die at leaves one
 * whole set under the set's names after [SetSwap.recover].
 */
class SetSwapTest {

    /** Process death at a rename: nothing after it runs. */
    private class Killed : Error()

    /** Files by name, with folders implied by the names under them. */
    private class FakeFs(val files: MutableMap<String, String>, private val dieAtRename: Int = -1) : SetSwap.Fs {
        private var renames = 0
        override fun exists(name: String) = name in files || files.keys.any { it.startsWith("$name/") }
        override fun rename(from: String, to: String): Boolean {
            if (renames++ == dieAtRename) throw Killed()
            val v = files.remove(from) ?: return false
            files[to] = v
            return true
        }
        override fun delete(name: String) = files.remove(name) != null
        override fun mkdirs(name: String) {}
        override fun read(name: String) = files[name]
        override fun write(name: String, text: String) {
            files[name] = text
        }
        override fun deleteTree(name: String) {
            files.keys.removeAll { it == name || it.startsWith("$name/") }
        }
    }

    private val old = listOf("b.7z.001", "b.7z.002", "b.7z.003")
    private val new = listOf("b.7z.001", "b.7z.002")

    private fun start(): MutableMap<String, String> = HashMap<String, String>().apply {
        for (n in old) put(n, "old:$n")
        for (n in new) put("${SetSwap.staged("b.7z")}/$n", "new:$n")
    }

    private fun parts(files: Map<String, String>) = files.filterKeys { !it.startsWith(".") }

    @Test fun a_finished_swap_leaves_the_new_set_and_nothing_else() {
        val files = start()
        SetSwap.swap(FakeFs(files), "b.7z", old, new)
        assertEquals(new.associateWith { "new:$it" }, files)
    }

    @Test fun killed_while_old_parts_go_aside_the_original_comes_back() {
        for (die in 0 until old.size) {
            val files = start()
            try {
                SetSwap.swap(FakeFs(files, dieAtRename = die), "b.7z", old, new)
            } catch (_: Killed) {}
            assertEquals(SetSwap.Recovery.RESTORED_ORIGINAL, SetSwap.recover(FakeFs(files), "b.7z"))
            assertEquals("after death at rename $die", old.associateWith { "old:$it" }, parts(files))
            assertFalse(files.keys.any { it.startsWith(".") })
        }
    }

    @Test fun killed_while_new_parts_go_in_the_new_set_is_finished() {
        for (die in old.size until old.size + new.size) {
            val files = start()
            try {
                SetSwap.swap(FakeFs(files, dieAtRename = die), "b.7z", old, new)
            } catch (_: Killed) {}
            assertEquals(SetSwap.Recovery.FINISHED_NEW, SetSwap.recover(FakeFs(files), "b.7z"))
            assertEquals("after death at rename $die", new.associateWith { "new:$it" }, parts(files))
            // The old third part is not left behind as a stray of the new two-part set.
            assertFalse(files.containsKey("b.7z.003"))
        }
    }

    @Test fun killed_before_the_journal_the_work_folder_goes_and_the_set_is_untouched() {
        val files = start()
        assertEquals(SetSwap.Recovery.DROPPED_WORK, SetSwap.recover(FakeFs(files), "b.7z"))
        assertEquals(old.associateWith { "old:$it" }, files)
        assertEquals(SetSwap.Recovery.NOTHING, SetSwap.recover(FakeFs(files), "b.7z"))
    }

    @Test fun a_part_that_will_not_move_aside_puts_the_rest_back_and_says_so() {
        val files = start()
        val stubborn = object : SetSwap.Fs by FakeFs(files) {
            override fun rename(from: String, to: String): Boolean =
                if (from == "b.7z.002") false else FakeFs(files).rename(from, to)
        }
        try {
            SetSwap.swap(stubborn, "b.7z", old, new)
            throw AssertionError("a failed move went unreported")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("b.7z.002"))
        }
        assertEquals(old.associateWith { "old:$it" }, files)
    }
}
