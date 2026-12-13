package dev.niccc2007.filet.apk

import dev.niccc2007.filet.browser.humanSize
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app work dialogue: what it says while it runs, and how it moves from question to answer. */
class AppWorkTest {

    @Test
    fun `copying says how far, with a bar only when the size is known`() {
        val known = AppWork.Stage.Copying(412L * 1024 * 1024, 660L * 1024 * 1024)
        assertEquals("Copying · ${humanSize(known.done)} of ${humanSize(known.total)}", AppWorkWords.status(known))
        assertEquals(0.624f, AppWorkWords.fraction(known)!!, 0.01f)
        val unknown = AppWork.Stage.Copying(5_000_000, -1)
        assertEquals("Copying · ${humanSize(5_000_000)}", AppWorkWords.status(unknown))
        assertNull(AppWorkWords.fraction(unknown))
        assertEquals("Installing…", AppWorkWords.status(AppWork.Stage.Working("Installing")))
    }

    @Test
    fun `Cancel only while copying, Hide once Android has it`() {
        assertTrue(AppWorkWords.cancellable(AppWork.Stage.Copying(0, 10)))
        assertFalse(AppWorkWords.cancellable(AppWork.Stage.Working("Installing")))
        assertTrue(AppWorkWords.running(AppWork.Stage.Working("Installing")))
        assertFalse(AppWorkWords.running(AppWork.Stage.Done(emptyList())))
        assertFalse(AppWorkWords.running(AppWork.Stage.Failed("no")))
    }

    @Test
    fun `the header's line is the version and the size, whichever are known`() {
        assertEquals("4.4.5 · ${humanSize(660L * 1024 * 1024)}", AppWorkWords.sub("4.4.5", 660L * 1024 * 1024))
        assertEquals("4.4.5", AppWorkWords.sub("4.4.5", -1))
        assertNull(AppWorkWords.sub(null, 0))
        assertEquals("14 s", AppWorkWords.took(14_200))
        assertEquals("under a second", AppWorkWords.took(300))
        assertEquals("2 min 5 s", AppWorkWords.took(125_000))
    }

    @Test
    fun `a question answered no closes the dialogue, yes keeps it for the work`() = runBlocking {
        val work = AppWork()
        val ask = AppWork.Stage.Ask("body", null, "Go back", danger = false)
        val no = async { work.ask(AppWork.Kind.INSTALL, "Go back to 1.0?", null, ask) }
        yield()
        assertEquals(ask, work.view.value?.stage)
        work.answer(false)
        assertFalse(no.await())
        assertNull(work.view.value)

        val yes = async { work.ask(AppWork.Kind.INSTALL, "Go back to 1.0?", null, ask) }
        yield()
        work.answer(true)
        assertTrue(yes.await())
        assertEquals(ask, work.view.value?.stage)
    }

    @Test
    fun `an answer that comes while hidden is said as a message, and the dialogue is gone`() {
        val work = AppWork()
        var said: String? = null
        work.say = { said = it }
        work.show(AppWork.Kind.INSTALL, "Installing GTA V", "4.4.5", AppWork.Stage.Working("Installing"))
        work.hide()
        work.end("Couldn't install GTA V", AppWork.Stage.Failed("a newer version is already installed"))
        assertNull(work.view.value)
        assertEquals("Couldn't install GTA V: a newer version is already installed", said)
    }

    @Test
    fun `an answer shown keeps the dialogue up with the new title, Cancel stops the job`() {
        val work = AppWork()
        var stopped = false
        work.show(AppWork.Kind.INSTALL, "Installing GTA V", null, AppWork.Stage.Copying(0, 10))
        work.cancel = { stopped = true }
        work.cancelNow()
        assertTrue(stopped)
        assertNull(work.view.value)

        work.show(AppWork.Kind.INSTALL, "Installing GTA V", null, AppWork.Stage.Working("Installing"))
        work.end("Installed GTA V", AppWork.Stage.Done(listOf("Installed in 14 s"), opens = "com.example"))
        assertEquals("Installed GTA V", work.view.value?.title)
        assertEquals("com.example", (work.view.value?.stage as AppWork.Stage.Done).opens)
    }
}
