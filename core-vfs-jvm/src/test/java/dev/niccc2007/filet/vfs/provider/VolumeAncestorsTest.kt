package dev.niccc2007.filet.vfs.provider

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The folders above the volumes list the steps down to them, and are never measured. */
class VolumeAncestorsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val phone = listOf("/storage/emulated/0", "/storage/1A2B-3C4D")

    @Test
    fun `each folder above a volume holds the next step down`() {
        assertEquals(listOf("0"), VolumeAncestors.childrenOf("/storage/emulated", phone))
        assertEquals(listOf("emulated", "1A2B-3C4D"), VolumeAncestors.childrenOf("/storage", phone))
        assertEquals(listOf("storage"), VolumeAncestors.childrenOf("/", phone))
    }

    @Test
    fun `a volume and what is inside it are not above any volume`() {
        assertEquals(emptyList<String>(), VolumeAncestors.childrenOf("/storage/emulated/0", phone))
        assertEquals(emptyList<String>(), VolumeAncestors.childrenOf("/storage/emulated/0/DCIM", phone))
        assertEquals(emptyList<String>(), VolumeAncestors.childrenOf("/system", phone))
        // A name that only starts like a volume's is not on the way to it.
        assertEquals(emptyList<String>(), VolumeAncestors.childrenOf("/storage/emu", phone))
    }

    @Test
    fun `the system side and the folders above the volumes are outside them`() {
        for (p in listOf("/", "", "/storage", "/storage/", "/storage/emulated", "/storage/self", "/storage/self/primary", "/proc", "/system/app")) {
            assertTrue(p, VolumeAncestors.outsideVolumes(p))
        }
        for (p in listOf("/storage/emulated/0", "/storage/emulated/0/Music", "/storage/1A2B-3C4D", "/data/user/0/dev.niccc2007.filet/files")) {
            assertFalse(p, VolumeAncestors.outsideVolumes(p))
        }
    }

    @Test
    fun `an ordinary empty folder stays empty`() = runBlocking {
        // The fallback is asked only for an empty or refused listing, and a folder inside a
        // volume has no step down to give: it stays empty rather than borrowing anything.
        // (A refused listing cannot be made on the test machine's temp folder; the pure rule above
        // is what decides the steps.)
        val volume = tmp.newFolder("vol")
        val empty = java.io.File(volume, "Empty").apply { mkdirs() }
        val provider = LocalProvider(listOf(volume))
        assertEquals(emptyList<String>(), provider.list(vp(empty)).map { it.name })
        assertEquals(0, provider.countChildren(vp(empty)))
    }

    private fun vp(f: java.io.File) = VPath.of(LocalProvider.SCHEME, f.absolutePath.replace(java.io.File.separatorChar, '/'))
}
