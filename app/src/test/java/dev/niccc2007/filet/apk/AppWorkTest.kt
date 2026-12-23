package dev.niccc2007.filet.apk

import dev.niccc2007.filet.apk.AppSteps.At
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.jobs.JobAction
import dev.niccc2007.filet.jobs.JobActions
import dev.niccc2007.filet.jobs.JobCodec
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.jobs.JobState
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app work dialogue: its steps, its row in Activity, and how it moves from question to answer. */
class AppWorkTest {
    private var clock = 1_000L
    private val ledger = JobLedger()
    private val work = AppWork(ledger) { clock }
    private val app = AppWork.App("GTA V", was = "4.4.4", now = "4.4.5", size = "660 MB")
    private val ask = AppWork.Stage.Ask("body", null, "Install", danger = false)

    private fun row() = ledger.jobs.value.first()

    private fun installing(job: Job? = null): AppWork.Run =
        work.begin(AppWork.Kind.INSTALL, app).also {
            it.start("Installing GTA V", listOf("Read the app", "Copy to the phone", "Install"), job)
            it.step("Read the app", stoppable = true)
        }

    @Test
    fun `steps tick in order, each with the time it took`() {
        var s = AppSteps.plan(listOf("Read", "Copy", "Install"))
        s = AppSteps.on(s, "Read", 100)
        s = AppSteps.on(s, "Copy", 1_100)
        assertEquals(listOf(At.OK, At.NOW, At.WAIT), s.map { it.at })
        assertEquals(1_000L, s[0].took)
        assertEquals(s, AppSteps.on(s, "Copy", 5_000))
    }

    @Test
    fun `what is still to come can change, what has begun stays`() {
        val s = AppSteps.replan(AppSteps.on(AppSteps.plan(listOf("Read", "Copy", "Install")), "Read", 0), listOf("Copy", "Set its data aside", "Install 2.10"))
        assertEquals(listOf("Read", "Copy", "Set its data aside", "Install 2.10"), s.map { it.name })
        assertEquals(At.NOW, s[0].at)
    }

    @Test
    fun `a failure is marked where it stopped, and stays there while the old version goes back`() {
        var s = AppSteps.on(AppSteps.plan(listOf("Copy", "Install", "Put its data back")), "Install", 0)
        s = AppSteps.failed(s, 10, null)
        s = AppSteps.on(s, "Put 2.11 back", 10)
        s = AppSteps.failed(s, 20, "no space")
        assertEquals(listOf("Install" to At.BAD, "Put 2.11 back" to At.OK, "Put its data back" to At.WAIT), s.map { it.name to it.at })
        assertEquals("no space", s[0].why)
        assertEquals(listOf("Filet can't"), AppSteps.failed(emptyList(), 0, "Filet can't").map { it.name })
    }

    @Test
    fun `the row says how far while it copies, and neither that nor Stop once Android has it`() {
        val run = installing(Job())
        run.step("Copy to the phone", stoppable = true)
        run.moved(330, 660)
        assertEquals(JobKind.APP, row().kind)
        assertEquals(0.5f, row().progress!!, 0.01f)
        assertEquals(listOf(JobAction.SHOW, JobAction.STOP), JobActions.of(row()))
        run.step("Install")
        assertNull(row().progress)
        assertNull(row().doneBytes)
        assertEquals("Install", row().detail)
        assertEquals(listOf(JobAction.SHOW), JobActions.of(row()))
    }

    @Test
    fun `hidden, it goes on in Activity and its row shows it again`() {
        val run = installing()
        val id = row().id
        assertTrue(work.isShowing(id))
        work.hide()
        assertFalse(work.isShowing(id))
        run.step("Copy to the phone", stoppable = true)
        work.showRow(id)
        assertEquals("Copy to the phone", work.state.value.view!!.steps.first { it.at == At.NOW }.name)
    }

    @Test
    fun `a second job takes the screen and the first one's steps stay its own`() {
        val first = installing()
        val firstRow = row().id
        work.hide()
        val second = work.begin(AppWork.Kind.INSTALL, AppWork.App("Other"))
        second.start("Installing Other", listOf("Read the app"), null)
        first.step("Copy to the phone")
        assertEquals("Other", work.state.value.view!!.app.label)
        assertTrue(work.state.value.view!!.steps.none { it.name == "Copy to the phone" })
        work.showRow(firstRow)
        assertEquals("GTA V", work.state.value.view!!.app.label)
    }

    @Test
    fun `an answer that comes while hidden is said, and the row offers Open app after a restart too`() {
        var said: Pair<Boolean, String>? = null
        work.say = { failed, words -> said = failed to words }
        val run = installing()
        work.hide()
        run.done("Installed", "Installed GTA V", listOf("Installed in 14 s"), opens = "com.example")
        assertNull(work.state.value.view)
        assertEquals(false to "Installed GTA V", said)
        assertEquals("Installed GTA V", row().title)
        assertEquals(listOf(JobAction.OPEN_APP), JobActions.of(row()))
        assertEquals("com.example", JobCodec.decode(JobCodec.encode(ledger.jobs.value)).first().app)
    }

    @Test
    fun `a failure shown says why on its step, its row failed and opens nothing`() {
        val run = installing()
        run.failed("Couldn't install", "Couldn't install GTA V", "a newer version is already installed")
        val v = work.state.value.view!!
        assertEquals(AppWork.Stage.Failed, v.stage)
        assertEquals("a newer version is already installed", v.steps.first { it.at == At.BAD }.why)
        assertEquals("GTA V", AppWorkWords.name(v))
        assertEquals(JobState.FAILED, row().state)
        assertEquals(emptyList<JobAction>(), JobActions.of(row()))
    }

    @Test
    fun `no closes the question and leaves no row, yes keeps the dialogue for the work`() = runBlocking {
        val run = installing()
        val no = async { run.ask("Go back to 1.0?", ask) }
        yield()
        assertEquals(JobState.WAITING, row().state)
        work.answer(false)
        assertFalse(no.await())
        assertNull(work.state.value.view)
        assertTrue(ledger.jobs.value.isEmpty())

        val again = installing()
        work.hide()
        val yes = async { again.ask("Go back to 1.0?", ask) }
        yield()
        assertEquals("a question brings its dialogue back", ask, work.state.value.view!!.stage)
        work.answer(true)
        assertTrue(yes.await())
        assertEquals("GTA V", work.state.value.view!!.title)
    }

    @Test
    fun `another job taking the screen from a question answers it no`() = runBlocking {
        val clear = work.begin(AppWork.Kind.CLEAR, app)
        val asked = async { clear.ask("Clear GTA V's data?", ask) }
        yield()
        installing()
        assertFalse(asked.await())
    }

    @Test
    fun `Cancel stops the work and its row`() {
        val job = Job()
        installing(job)
        work.cancelNow()
        assertTrue(job.isCancelled)
        assertEquals(JobState.CANCELLED, row().state)
        assertNull(work.state.value.view)
    }

    @Test
    fun `the row's line is the version change and the size, whichever are known`() {
        assertEquals("4.4.4 → 4.4.5 · 660 MB", AppWorkWords.sub(app))
        assertEquals("4.4.5", AppWorkWords.sub(AppWork.App("a", was = "4.4.5", now = "4.4.5")))
        assertEquals("", AppWorkWords.sub(AppWork.App("a")))
        assertEquals(humanSize(660L * 1024 * 1024), AppWorkWords.size(660L * 1024 * 1024))
        assertNull(AppWorkWords.size(-1))
        assertEquals("14 s", AppWorkWords.took(14_200))
        assertEquals("under a second", AppWorkWords.took(300))
        assertEquals("2 min 5 s", AppWorkWords.took(125_000))
        assertNull(AppWorkWords.fraction(5, -1))
    }

    @Test
    fun `a step can wait on a note, which goes when it ends`() {
        var s = AppSteps.on(AppSteps.plan(listOf("Copy", "Install")), "Install", 0)
        s = AppSteps.noted(s, "Confirm on Android's screen")
        assertEquals("Confirm on Android's screen", s.first { it.at == At.NOW }.note)
        assertNull(AppSteps.ended(s, 5).first().note)
        assertNull(AppSteps.failed(s, 5, "no").first { it.at == At.BAD }.note)
    }

    @Test
    fun `a step true before the job began is ticked ahead of the ones to come`() {
        val s = AppSteps.did(AppSteps.plan(listOf("Read", "Copy")), "Install unknown apps granted")
        assertEquals(listOf("Install unknown apps granted" to At.OK, "Read" to At.WAIT, "Copy" to At.WAIT), s.map { it.name to it.at })
        val running = AppSteps.on(s, "Read", 10)
        assertEquals(listOf("Install unknown apps granted", "Read", "Copy"), running.map { it.name })
    }

    @Test
    fun `try again keeps what went well, and plans the failed step and the rest afresh`() {
        var s = AppSteps.plan(listOf("Read", "Copy", "Install"))
        s = AppSteps.on(s, "Read", 0)
        s = AppSteps.on(s, "Copy", 1)
        s = AppSteps.on(s, "Install", 5)
        s = AppSteps.failed(s, 9, "You cancelled on Android's screen")
        val again = AppSteps.retry(s, listOf("Copy", "Install"))
        assertEquals(listOf("Read" to At.OK, "Copy" to At.WAIT, "Install" to At.WAIT), again.map { it.name to it.at })
    }

    @Test
    fun `backing out of Android's screen offers Try again, and yes plans the install afresh`() = runBlocking {
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Read the app", "Copy to the installer", "Install"), null)
        run.step("Read the app")
        run.step("Copy to the installer")
        run.step("Install")
        run.waitingOn("Confirm on Android's screen")
        val again = async { run.retry("You cancelled on Android's screen", listOf("Copy to the installer", "Install")) }
        yield()
        val v = work.state.value.view!!
        assertEquals(AppWork.Stage.Retry, v.stage)
        assertEquals("You cancelled on Android's screen", v.steps.first { it.at == At.BAD }.why)
        assertEquals(JobState.WAITING, row().state)
        work.answer(true)
        assertTrue(again.await())
        assertEquals(listOf("Read the app" to At.OK, "Copy to the installer" to At.WAIT, "Install" to At.WAIT), work.state.value.view!!.steps.map { it.name to it.at })
        assertTrue(work.state.value.view!!.stage is AppWork.Stage.Working)
    }

    @Test
    fun `Close after backing out ends the job and leaves no row`() = runBlocking {
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Install"), null)
        run.step("Install")
        val again = async { run.retry("You cancelled on Android's screen", listOf("Install")) }
        yield()
        work.answer(false)
        assertFalse(again.await())
        assertNull(work.state.value.view)
        assertTrue(ledger.jobs.value.isEmpty())
    }

    @Test
    fun `Show it again runs what the open screen's button was given, and only while it is offered`() {
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Install"), null)
        run.step("Install")
        var shown = 0
        run.waitingOn("Android's screen is still open") { shown++ }
        assertEquals(AppWork.Stage.Working(stoppable = true, again = true), work.state.value.view!!.stage)
        assertEquals("Android's screen is still open", work.state.value.view!!.steps.first { it.at == At.NOW }.note)
        work.again()
        assertEquals(1, shown)
        run.waitingOn("Confirm on Android's screen")
        assertEquals(AppWork.Stage.Working(stoppable = true, again = false), work.state.value.view!!.stage)
        work.again()
        assertEquals(1, shown)
    }

    @Test
    fun `finished while Filet was away, the dialogue closes itself and the row reads Installed with Open`() {
        var said: Pair<Boolean, String>? = null
        work.say = { failed, words -> said = failed to words }
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Install"), null)
        run.step("Install")
        run.done("Installed", "Installed GTA V", listOf("Installed in 3 s"), opens = "com.example", seen = false)
        assertNull(work.state.value.view)
        assertEquals(false to "Installed GTA V", said)
        assertEquals(JobState.DONE, row().state)
        assertEquals(listOf(JobAction.OPEN_APP), JobActions.of(row()))
        assertEquals("Android's installer", row().source)
    }

    @Test
    fun `finished with Filet in front, the dialogue shows Installed as before`() {
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Install"), null)
        run.step("Install")
        run.done("Installed", "Installed GTA V", listOf("Installed in 3 s"), opens = "com.example")
        assertTrue(work.state.value.view!!.stage is AppWork.Stage.Done)
    }

    @Test
    fun `an app that can't run here is turned down with its reason, checked before anything ran`() {
        val run = work.begin(AppWork.Kind.INSTALL, app, strip = AppWork.Strip.INSTALLER)
        run.start("Installing GTA V", listOf("Read the app", "Copy to the installer", "Install"), null)
        run.step("Read the app")
        run.cant("GTA V", "Can't install GTA V", "Needs Android 14 · this phone has 12", "GTA V needs Android 14. This phone has Android 12.")
        val v = work.state.value.view!!
        assertEquals(AppWork.Stage.Cant("GTA V needs Android 14. This phone has Android 12."), v.stage)
        assertEquals(AppWork.Strip.CHECKED, v.strip)
        assertEquals(JobState.FAILED, row().state)
    }

    @Test
    fun `bold marks in a sentence are cut out, and an unclosed one stays as written`() {
        assertEquals(
            listOf("Filet doesn't have the " to false, "Install unknown apps" to true, " permission." to false),
            AppWorkWords.spans("Filet doesn't have the **Install unknown apps** permission."),
        )
        assertEquals(listOf("**open" to false), AppWorkWords.spans("**open"))
        assertEquals(listOf("plain" to false), AppWorkWords.spans("plain"))
    }

    private val apk = "local:///storage/emulated/0/Download/a.apk"

    @Test
    fun `an install from a file shows on its screen and never in the dialogue`() {
        val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
        assertNull(work.state.value.view)
        assertEquals(app, work.inlineOf(apk)?.app)
        work.looksAt(apk)
        run.done("Installed", "Installed", listOf("Installed in 1 s"), opens = "x", seen = false)
        assertTrue(work.inlineOf(apk)?.stage is AppWork.Stage.Done)
        work.left(apk)
        assertNull("its answer was read", work.inlineOf(apk))
    }

    @Test
    fun `leaving the screen lets the work go on and its end is said`() {
        val said = ArrayList<String>()
        work.say = { _, s -> said += s }
        work.looksAt(apk)
        val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
        work.left(apk)
        assertTrue(work.inlineOf(apk)?.stage is AppWork.Stage.Working)
        run.done("Installed", "Installed it", emptyList())
        assertNull(work.inlineOf(apk))
        assertEquals(listOf("Installed it"), said)
    }

    @Test
    fun `leaving a question is a no and one asked away from its screen brings it up`() = runBlocking {
        val brought = ArrayList<String>()
        work.bring = { brought += it }
        val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
        val answer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { run.ask("?", AppWork.Stage.Ask("body", "warn", "Uninstall and install", danger = true)) }
        assertEquals(listOf(apk), brought)
        work.looksAt(apk)
        work.left(apk)
        assertFalse(answer.await())
        assertNull(work.inlineOf(apk))
    }

    private val either = ask.copy(
        choices = listOf(AppWork.Choice("Keep data", "body", null, "Install", false), AppWork.Choice("Delete data", "gone", "It goes", "Uninstall and install", true)),
    )

    private fun question(from: String) = work.inlineOf(from)?.stage as? AppWork.Stage.Ask

    @Test
    fun `picking changes what is asked and answers nothing, and yes answers with the one picked`() = runBlocking {
        work.looksAt(apk)
        val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
        val answer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { run.choose("?", either) }
        val key = work.inlineOf(apk)!!.key
        assertEquals("opens on the first", 0, question(apk)!!.picked)
        work.pick(key, 1)
        assertEquals(listOf("gone", "It goes", "Uninstall and install", true), question(apk)!!.run { listOf(body, warn, confirm, danger) })
        work.pick(key, 9)
        assertEquals("no such way", 1, question(apk)!!.picked)
        assertFalse(answer.isCompleted)
        work.answer(key, true)
        assertEquals(1, answer.await())
        work.pick(key, 0)
        assertTrue("answered, there is nothing to pick", work.inlineOf(apk)!!.stage is AppWork.Stage.Working)
    }

    @Test
    fun `asked again it opens on the first once more, whatever was picked before`() = runBlocking {
        work.looksAt(apk)
        repeat(2) {
            val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
            val answer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { run.choose("?", either) }
            assertEquals(0, question(apk)!!.picked)
            work.pick(work.inlineOf(apk)!!.key, 1)
            work.answer(work.inlineOf(apk)!!.key, false)
            assertNull(answer.await())
        }
    }

    @Test
    fun `a question withdrawn ends alone, leaving no row and the other one waiting`() = runBlocking {
        val other = "local:///b.apk"
        val a = work.begin(AppWork.Kind.INSTALL, app, from = apk).also { it.start("Installing A", listOf("Install"), null) }
        val b = work.begin(AppWork.Kind.INSTALL, app, from = other).also { it.start("Installing B", listOf("Install"), null) }
        assertFalse("nothing asked yet", a.withdraw())
        val first = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { a.ask("?", ask) }
        val second = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { b.ask("?", ask) }
        assertTrue(a.withdraw())
        assertFalse(first.await())
        assertTrue(a.withdrawn)
        assertFalse("once only", a.withdraw())
        assertNull(work.inlineOf(apk))
        assertTrue(question(other) != null && !second.isCompleted)
        assertEquals(1, ledger.jobs.value.size)
        work.answer(work.inlineOf(other)!!.key, true)
        assertTrue(second.await())
    }

    @Test
    fun `cancelled or left first, it stays cancelled and is not begun again`() = runBlocking {
        for (leave in listOf(false, true)) {
            work.looksAt(apk)
            val run = work.begin(AppWork.Kind.INSTALL, app, from = apk)
            val answer = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { run.ask("?", ask) }
            if (leave) work.left(apk) else work.answer(work.inlineOf(apk)!!.key, false)
            assertFalse("too late", run.withdraw())
            assertFalse(answer.await())
            assertFalse(run.withdrawn)
            assertNull(work.inlineOf(apk))
        }
    }
}
