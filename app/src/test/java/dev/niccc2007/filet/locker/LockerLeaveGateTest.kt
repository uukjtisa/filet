package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerLeave.Row
import dev.niccc2007.filet.locker.LockerLeave.Way
import dev.niccc2007.filet.locker.LockerLeaveGate.Step
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The one door out of the Locker: what it shows, in what order, and what runs at the end. */
class LockerLeaveGateTest {

    private val root: File = Files.createTempDirectory("locker-gate").toFile()
    private val vault = LockerVault(File(root, "locker"), File(root, "open"), rounds = 1000).also { it.create("pw".toCharArray()) }
    private var onLeave = false
    private var away = false
    private val calls = mutableListOf<String>()

    private val hooks = object : LockerLeaveGate.Hooks {
        override fun copyOut(items: List<VNode>, into: VPath, then: (List<VNode>) -> Unit) {
            calls += "copyOut ${items.size} -> ${into.path}"
            then(items.map { VNode(VPath.of("local", into.path + "/" + it.name), isDir = false, size = 1, mtime = 0) })
        }
        override fun fastShareNow(items: List<VNode>) { calls += "fast ${items.size}" }
        override fun filetOpens(node: VNode) = node.name.endsWith(".pdf")
        override fun openInFilet(node: VNode) { calls += "viewer ${node.name}" }
    }

    private val gate = LockerLeaveGate(
        vaultOf = { vault },
        rulesOf = { LockerMeta.Rules(lockOnLeave = onLeave, lockInBackground = away) },
        hooks = hooks,
        main = Dispatchers.Unconfined,
    )

    private fun locker(name: String) = VNode(LockerPaths.of(LockerPaths.MAIN, "/$name"), isDir = false, size = 10, mtime = 0)
    private fun plain(name: String) = VNode(VPath.of("local", "/storage/emulated/0/$name"), isDir = false, size = 10, mtime = 0)
    private val outside = VPath.of("local", "/storage/emulated/0/Download")
    private var ran: List<VNode>? = null
    private val run: (List<VNode>) -> Unit = { ran = it }

    @After fun tidy() {
        root.deleteRecursively()
    }

    @Test fun `a file outside the locker goes straight through`() {
        gate.leave(Way.SEND, listOf(plain("a.jpg")), run = run)
        assertNull(gate.step.value)
        assertEquals(1, ran?.size)
    }

    @Test fun `a locker file asks first, by fingerprint when it can, and goes only when confirmed`() {
        gate.leave(Way.SEND, listOf(locker("a.jpg"), locker("b.jpg")), run = run)
        val ask = gate.step.value as Step.Ask
        assertFalse(ask.password)
        assertTrue(ask.field)
        assertEquals("2 files, to another app", ask.ask.sub)
        assertNull(ran)
        gate.usePassword()
        assertTrue((gate.step.value as Step.Ask).password)
        gate.confirmed()
        assertNull(gate.step.value)
        assertEquals(2, ran?.size)
    }

    @Test fun `cancel runs nothing`() {
        gate.leave(Way.NEARBY, listOf(locker("a.jpg")), run = run)
        gate.cancel()
        assertNull(gate.step.value)
        assertNull(ran)
    }

    @Test fun `portal reads its warning first, and still warns with the ask off`() {
        gate.leave(Way.PORTAL, listOf(locker("a.jpg")), run = run)
        val on = gate.step.value as Step.Ask
        assertTrue(on.password)
        assertTrue(on.field)
        gate.cancel()
        vault.record.change { it.withAskToLeave(false) }
        val deadline = System.currentTimeMillis() + 5_000
        while (vault.record.meta.value.askToLeave && System.currentTimeMillis() < deadline) Thread.sleep(20)
        gate.leave(Way.PORTAL, listOf(locker("a.jpg")), run = run)
        val off = gate.step.value as Step.Ask
        assertFalse(off.field)
        gate.confirmed()
        assertEquals(1, ran?.size)
        gate.leave(Way.SEND, listOf(locker("b.jpg")), run = run)
        assertNull(gate.step.value)
        assertEquals("b.jpg", ran?.single()?.name)
    }

    @Test fun `send to with a put-away lock offers the ways round it, and fast share instead asks as fast share`() {
        away = true
        gate.leave(Way.SEND, listOf(locker("a.jpg")), run = run)
        val hand = gate.step.value as Step.HandOff
        assertEquals(listOf(Row.COPY_OUT, Row.FAST_INSTEAD, Row.KEEP), hand.dialog.rows)
        gate.pick(Row.FAST_INSTEAD)
        assertEquals(Way.FAST, (gate.step.value as Step.Ask).request.way)
        gate.confirmed()
        assertEquals(listOf("fast 1"), calls)
        assertNull(ran)
    }

    @Test fun `copy them out first asks as a copy, then sends the copies`() {
        away = true
        gate.leave(Way.SEND, listOf(locker("a.jpg")), run = run)
        gate.pick(Row.COPY_OUT)
        val ask = gate.step.value as Step.Ask
        assertEquals(Way.COPY, ask.request.way)
        assertEquals("a.jpg, into Download", ask.ask.sub)
        gate.confirmed()
        assertEquals(listOf("copyOut 1 -> /storage/emulated/0/Download"), calls)
        assertEquals("/storage/emulated/0/Download/a.jpg", ran?.single()?.path?.path)
        assertFalse(LockerPaths.isPrivate(ran!!.single().path))
    }

    @Test fun `open with offers filet's viewer only for what filet opens`() {
        away = true
        gate.leave(Way.OPEN, listOf(locker("a.pdf")), run = run)
        assertTrue(Row.FILET_VIEWER in (gate.step.value as Step.HandOff).dialog.rows)
        gate.pick(Row.FILET_VIEWER)
        assertNull(gate.step.value)
        assertEquals(listOf("viewer a.pdf"), calls)
        gate.leave(Way.OPEN, listOf(locker("a.xyz")), run = run)
        assertFalse(Row.FILET_VIEWER in (gate.step.value as Step.HandOff).dialog.rows)
    }

    @Test fun `keep unlocked holds, then the share goes on to its ask`() {
        onLeave = true
        gate.leave(Way.NEARBY, listOf(locker("a.jpg")), run = run)
        gate.pick(Row.KEEP)
        assertTrue(gate.step.value is Step.Keep)
        gate.kept()
        assertEquals(Way.NEARBY, (gate.step.value as Step.Ask).request.way)
    }

    @Test fun `the settings link drops the share`() {
        onLeave = true
        gate.leave(Way.FAST, listOf(locker("a.jpg")), run = run)
        gate.settings()
        assertTrue(gate.step.value is Step.Settings)
        gate.cancel()
        assertNull(ran)
    }

    @Test fun `a job waits for the answer, and nothing waits when the copy stays inside`() = runBlocking {
        val yes = async(Dispatchers.Unconfined) { gate.allow(Way.MOVE, listOf(locker("a.jpg")), outside) }
        assertEquals(Way.MOVE, (gate.step.value as Step.Ask).request.way)
        gate.confirmed()
        assertTrue(yes.await())
        val no = async(Dispatchers.Unconfined) { gate.allow(Way.RELEASE, listOf(locker("a.jpg")), outside) }
        gate.cancel()
        assertFalse(no.await())
        assertTrue(gate.allow(Way.COPY, listOf(locker("a.jpg")), VPath(LockerPaths.SCHEME, "/Trips")))
        assertTrue(gate.allow(Way.COPY, listOf(plain("a.jpg")), outside))
        assertNull(gate.step.value)
    }
}
