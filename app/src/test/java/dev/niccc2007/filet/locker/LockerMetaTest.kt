package dev.niccc2007.filet.locker

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The Locker's own sealed record, the ask's password check, and a lock that waits for a send. */
class LockerMetaTest {

    private val root: File = Files.createTempDirectory("locker-meta").toFile()
    private val dir = File(root, "locker")
    private val vault = LockerVault(dir, File(root, "open"), rounds = 1000).also { it.create("pw".toCharArray()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tidy() {
        scope.cancel()
        root.deleteRecursively()
    }

    @Test fun `the record asks before a file leaves unless turned off, and keeps what it does not know`() {
        assertTrue(LockerMeta.DEFAULT.askToLeave)
        val off = LockerMeta.DEFAULT.withAskToLeave(false)
        assertFalse(LockerMeta.decode(off.encode()).askToLeave)
        val later = JSONObject(off.encode()).put("name", "Trips").toString()
        val kept = LockerMeta.decode(later).withShared("[1]")
        assertEquals("Trips", JSONObject(kept.encode()).getString("name"))
        assertEquals("[1]", kept.shared)
        assertNull(kept.withShared(null).shared)
        assertTrue(LockerMeta.decode("not json").askToLeave)
    }

    @Test fun `the record is sealed, and only the open locker reads or writes it`() {
        assertNull(vault.readMeta())
        vault.writeMeta(LockerMeta.DEFAULT.withAskToLeave(false).withShared("passport.jpg").encode())
        assertFalse(String(File(dir, "meta").readBytes(), Charsets.ISO_8859_1).contains("passport"))
        vault.lock()
        assertNull(vault.readMeta())
        try {
            vault.writeMeta("{}")
            fail("written while locked")
        } catch (e: LockerVault.Locked) {
            // as it should
        }
        assertTrue(vault.unlock("pw".toCharArray()))
        val back = LockerMeta.decode(vault.readMeta())
        assertFalse(back.askToLeave)
        assertEquals("passport.jpg", back.shared)
    }

    /** Waits up to five seconds for [ok]: the store loads and writes on its own lane. */
    private fun eventually(ok: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (!ok() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return ok()
    }

    @Test fun `the store reads the record at the open, writes through, and forgets it at the lock`() {
        val store = LockerMetaStore(vault, scope)
        assertTrue(store.change { it.withAskToLeave(false) })
        assertTrue(eventually { !LockerMeta.decode(vault.readMeta()).askToLeave })
        assertTrue(eventually { !store.meta.value.askToLeave })
        vault.lock()
        assertTrue(store.meta.value.askToLeave)
        assertFalse(store.change { it.withAskToLeave(true) })
        assertTrue(vault.unlock("pw".toCharArray()))
        assertTrue(eventually { !store.meta.value.askToLeave })
    }

    @Test fun `two changes close together both land`() {
        val store = LockerMetaStore(vault, scope)
        store.change { it.withAskToLeave(false) }
        store.change { it.withShared("[1]") }
        assertTrue(eventually { LockerMeta.decode(vault.readMeta()).shared == "[1]" })
        assertFalse(LockerMeta.decode(vault.readMeta()).askToLeave)
    }

    @Test fun `the ask checks the password without counting a wrong one, and only while open`() {
        val before = vault.tries.value.size
        assertTrue(vault.confirm("pw".toCharArray()))
        assertFalse(vault.confirm("nope".toCharArray()))
        assertEquals(before, vault.tries.value.size)
        assertTrue(vault.confirmWith(vault.fileKey()!!))
        assertFalse(vault.confirmWith(ByteArray(32)))
        vault.lock()
        assertFalse(vault.confirm("pw".toCharArray()))
    }

    @Test fun `a lock asked for during a send waits for it, and says it is a send`() {
        val send = vault.hold(send = true)!!
        assertTrue(vault.sending.value)
        vault.lock()
        assertTrue(vault.open.value)
        assertTrue(vault.pending.value)
        send.close()
        assertFalse(vault.open.value)
        assertFalse(vault.sending.value)
        assertFalse(vault.pending.value)
    }

    @Test fun `a copy is not a send`() {
        val copy = vault.hold()!!
        assertFalse(vault.sending.value)
        copy.close()
        copy.close()
        assertTrue(vault.open.value)
    }
}
