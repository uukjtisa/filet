package dev.niccc2007.filet.vfs.elevated

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevatedCoreTest {
    private val filet = 10234
    private val self = CallerCheck.SHELL_UID

    @Test
    fun `only Filet's uid may ask for anything, a second app is refused`() {
        for (op in ElevatedWire.Op.entries) assertTrue(op.name, CallerCheck.allows(filet, filet, self, op))
        for (op in ElevatedWire.Op.entries) assertFalse(op.name, CallerCheck.allows(10500, filet, self, op))
    }

    @Test
    fun `a starter may only ask whether it runs and tell it to stop`() {
        for (uid in listOf(CallerCheck.SHELL_UID, CallerCheck.ROOT_UID)) {
            assertTrue(CallerCheck.allows(uid, filet, self, ElevatedWire.Op.PING))
            assertTrue(CallerCheck.allows(uid, filet, self, ElevatedWire.Op.STOP))
            assertFalse(CallerCheck.allows(uid, filet, self, ElevatedWire.Op.READ))
            assertFalse(CallerCheck.allows(uid, filet, self, ElevatedWire.Op.EXEC))
        }
    }

    @Test
    fun `an unknown Filet uid lets nobody in`() {
        assertFalse(CallerCheck.allows(-1, -1, self, ElevatedWire.Op.LIST))
    }

    @Test
    fun `Android data and obb are closed on any volume, Filet's own folders there are not`() {
        assertTrue(ClosedFolders.isClosed("/storage/emulated/0/Android/data"))
        assertTrue(ClosedFolders.isClosed("/storage/emulated/0/Android/data/com.spotify.music/files"))
        assertTrue(ClosedFolders.isClosed("/storage/1234-ABCD/Android/obb/com.game"))
        assertFalse(ClosedFolders.isClosed("/storage/emulated/0/Android/media"))
        assertFalse(ClosedFolders.isClosed("/storage/emulated/0/Android"))
        assertFalse(ClosedFolders.isClosed("/storage/emulated/0/Download/data"))
        assertFalse(ClosedFolders.isClosed("/storage/emulated/0/Android/data/dev.niccc2007.filet/cache", own = "dev.niccc2007.filet"))
        assertTrue(ClosedFolders.isClosed("/storage/emulated/0/Android/data", own = "dev.niccc2007.filet"))
    }

    @Test
    fun `only Android data and obb themselves are the folders that hold every app's folder`() {
        assertTrue(ClosedFolders.isTop("/storage/emulated/0/Android/data"))
        assertTrue(ClosedFolders.isTop("/storage/emulated/0/Android/data/"))
        assertTrue(ClosedFolders.isTop("/storage/1234-ABCD/Android/obb"))
        assertFalse(ClosedFolders.isTop("/storage/emulated/0/Android/data/dev.niccc2007.filet"))
        assertFalse(ClosedFolders.isTop("/storage/emulated/0/Android"))
        assertFalse(ClosedFolders.isTop("/storage/emulated/0/Android/media"))
    }

    @Test
    fun `the start line backgrounds the service with the package and its source`() {
        val line = ElevatedStart.command("/data/app/~~x/dev.niccc2007.filet-y/base.apk", "dev.niccc2007.filet", ElevatedStart.Source.USB)
        assertTrue(line.contains("CLASSPATH='/data/app/~~x/dev.niccc2007.filet-y/base.apk'"))
        assertTrue(line.contains(ElevatedStart.SERVER_CLASS + " 'dev.niccc2007.filet' 'usb'"))
        assertTrue(line.contains("nohup") && line.contains("&)"))
        assertTrue(line.endsWith("echo filet-elevated-started"))
        // Its shell waits for the service's first line: one that ends at once takes it down.
        assertTrue(line.contains("grep -qE '${ElevatedStart.STARTED}|Exception|Error'"))
        assertTrue(line.indexOf("&)") < line.indexOf("while"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a package name that could break the line is refused`() {
        ElevatedStart.command("/data/app/base.apk", "x'; rm -rf /", ElevatedStart.Source.ROOT)
    }

    @Test
    fun `pm's answers read`() {
        assertEquals("/data/app/~~a/dev.niccc2007.filet-b/base.apk", ElevatedStart.apkFrom("package:/data/app/~~a/dev.niccc2007.filet-b/split_config.arm64.apk\npackage:/data/app/~~a/dev.niccc2007.filet-b/base.apk\n"))
        assertEquals(10234, ElevatedStart.uidFrom("package:dev.niccc2007.filet.debug uid:10300\npackage:dev.niccc2007.filet uid:10234\n", "dev.niccc2007.filet"))
        assertEquals(10300, ElevatedStart.uidFrom("package:dev.niccc2007.filet.debug uid:10300\n", "dev.niccc2007.filet.debug"))
        assertNull(ElevatedStart.uidFrom("package:dev.niccc2007.filet.debug uid:10300\n", "dev.niccc2007.filet"))
    }

    @Test
    fun `chunks carry bytes whole and end on a zero`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val wire = ByteArrayOutputStream()
        ElevatedWire.sendChunks(ByteArrayInputStream(data), DataOutputStream(wire))
        val back = ByteArrayOutputStream()
        ElevatedWire.receiveChunks(DataInputStream(ByteArrayInputStream(wire.toByteArray())), back)
        assertArrayEquals(data, back.toByteArray())
    }

    @Test
    fun `the caller's uid is its own socket's line in proc net`() {
        val table = """  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0100007F:A1B2 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 1 1 0000000000000000 100 0 0 10 0
   1: 0100007F:A1B2 0100007F:C350 01 00000000:00000000 00:00000000 00000000  2000        0 2 1 0000000000000000 20 4 30 10 -1
   2: 0100007F:C350 0100007F:A1B2 01 00000000:00000000 00:00000000 00000000 10234        0 3 1 0000000000000000 20 4 30 10 -1"""
        assertEquals(10234, ProcNet.uidOf(table, clientPort = 0xC350, serverPort = 0xA1B2))
        assertNull(ProcNet.uidOf(table, clientPort = 0xC351, serverPort = 0xA1B2))
    }

    @Test
    fun `each side's proof is its own, and only the token makes it`() {
        val nonce = ByteArray(ElevatedWire.NONCE) { it.toByte() }
        val filet = ElevatedWire.proof("0123abcd", ElevatedWire.Side.FILET, nonce)
        assertEquals(ElevatedWire.PROOF, filet.size)
        assertTrue(ElevatedWire.sameProof(filet, ElevatedWire.proof("0123abcd", ElevatedWire.Side.FILET, nonce)))
        // A stranger replaying Filet's proof back is not the service.
        assertFalse(ElevatedWire.sameProof(filet, ElevatedWire.proof("0123abcd", ElevatedWire.Side.SERVICE, nonce)))
        assertFalse(ElevatedWire.sameProof(filet, ElevatedWire.proof("0123abce", ElevatedWire.Side.FILET, nonce)))
        assertFalse(ElevatedWire.sameProof(filet, ElevatedWire.proof("0123abcd", ElevatedWire.Side.FILET, ByteArray(ElevatedWire.NONCE))))
    }

    @Test
    fun `a closed folder's bin is the app's own folder it is in`() {
        assertEquals("/storage/emulated/0/Android/data/x", ClosedFolders.binTopFor("/storage/emulated/0/Android/data/x/y/z"))
        assertEquals("/storage/1A2B-3C4D/Android/obb/x", ClosedFolders.binTopFor("/storage/1A2B-3C4D/Android/obb/x/main.obb"))
        assertEquals(null, ClosedFolders.binTopFor("/storage/emulated/0/Android/data"))
        assertEquals(null, ClosedFolders.binTopFor("/storage/emulated/0/Android/data/x/"))
        assertEquals(null, ClosedFolders.binTopFor("/storage/emulated/0/Download/a.txt"))
        assertEquals(null, ClosedFolders.binTopFor("/storage/emulated/0/Android/media/x/y"))
        assertTrue(ClosedFolders.isUnder("/storage/emulated/0/Android/data/x/files"))
    }

    @Test
    fun `a service killed under adb is told from one stopped on purpose`() {
        assertTrue(ElevatedStart.killed("filet-elevated: starting\nfilet-elevated: running as uid 2000 for x (uid 1), started by usb\n"))
        assertFalse(ElevatedStart.killed("filet-elevated: starting\nfilet-elevated: running as uid 2000\nfilet-elevated: stopped\n"))
        // A start that failed rewrote the log: not a service that was running.
        assertFalse(ElevatedStart.killed("Error: Could not find class dev.niccc2007.filet.vfs.provider.elevated.ElevatedServer"))
        assertFalse(ElevatedStart.killed(""))
    }

    @Test
    fun `a refused write falls through to the service anywhere but the kernel's own folders`() {
        assertTrue(ElevatedReach.mayWrite("/data/local/tmp/a.txt"))
        assertTrue(ElevatedReach.mayWrite("/storage/emulated/0/Android/data/x/y"))
        assertTrue(ElevatedReach.mayWrite("/system/etc/hosts"))
        assertFalse(ElevatedReach.mayWrite("/proc/sys/vm/swappiness"))
        assertFalse(ElevatedReach.mayWrite("/sys"))
        assertFalse(ElevatedReach.mayWrite("/dev/block/sda"))
        assertTrue(ElevatedReach.mayWrite("/device/x"))
    }
}
