package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Kept records and the check that trusts them. See [KeptSizeStore], [SizeCodec], [DirCheck] and
 * [Recheck].
 */
class KeptSizeStoreTest {

    private fun p(s: String, scheme: String = "local") = VPath(scheme, s)

    /** A [SizeFile] that keeps rows in a map, with the same delete-then-write order as the table. */
    private class MapFile : SizeFile {
        val rows = java.util.TreeMap<String, SizeFile.Row>()
        var writes = 0
        override fun load() = rows.values.toList()
        override fun write(rows: List<SizeFile.Row>, trees: List<VPath>) {
            writes++
            for (t in trees) {
                val (from, to) = SizeFile.under(t)
                this.rows.remove(SizeFile.key(t))
                this.rows.subMap(from, to).clear()
            }
            for (r in rows) this.rows[SizeFile.key(r.path)] = r
        }
        override fun clear() = rows.clear()
    }

    private fun recordsOf(s: KeptSizeStore, top: VPath): Map<VPath, SizeRecord> {
        val out = HashMap<VPath, SizeRecord>()
        fun go(at: VPath) {
            val r = s.get(at) ?: return
            out[at] = r
            for (k in s.children(at)) go(at.child(k))
        }
        go(top)
        return out
    }

    @Test fun `after any changes and a flush, a fresh start reads back every record, unchecked`() {
        val names = listOf("a", "b", "c")
        for (seed in 1..40) {
            val r = Random(seed)
            val file = MapFile()
            val s = KeptSizeStore(file, keeps = { true })
            val known = mutableListOf(p("/r"))
            repeat(80) { step ->
                val at = known[r.nextInt(known.size)]
                when (r.nextInt(8)) {
                    in 0..4 -> {
                        val kids = names.filter { r.nextBoolean() }
                        s.put(at, DirFacts(r.nextLong(0, 500), r.nextInt(0, 5), kids.size, exts = mapOf("jpg" to ExtTally(1, 1))), kids, step.toLong())
                        for (k in kids) at.child(k).let { if (it !in known && it.segments.size < 6) known += it }
                    }
                    5 -> s.block(at, step.toLong())
                    6 -> if (at != p("/r")) s.remove(at)
                    else -> {
                        val to = known[r.nextInt(known.size)].child(names[r.nextInt(names.size)])
                        if (to.segments.size < 6) {
                            s.move(at, to)
                            if (to !in known) known += to
                        }
                    }
                }
                if (r.nextInt(5) == 0) s.flush()
            }
            s.flush()
            val before = recordsOf(s, p("/"))
            val again = KeptSizeStore(file, keeps = { true }).also { it.load() }
            val after = recordsOf(again, p("/"))
            assertEquals("seed $seed: the same folders", before.keys, after.keys)
            for ((path, b) in before) {
                val a = after.getValue(path)
                assertEquals("seed $seed $path", b.state, a.state)
                assertEquals("seed $seed $path", b.facts, a.facts)
                assertEquals("seed $seed $path", b.listedAt, a.listedAt)
                assertEquals("seed $seed $path", b.sub.bytes, a.sub.bytes)
                assertEquals("seed $seed $path", b.sub.open, a.sub.open)
                if (a.state != DirState.UNLISTED) assertFalse("read back unchecked", a.checked)
            }
        }
    }

    @Test fun `a scheme that must not reach the disk is never written, and a quiet flush writes nothing`() {
        val file = MapFile()
        val s = KeptSizeStore(file, keeps = { it.scheme != "locker" })
        s.put(p("/secret", "locker"), DirFacts(10, 1, 0), emptyList(), 1)
        s.put(p("/open"), DirFacts(10, 1, 0), emptyList(), 1)
        s.flush()
        assertTrue(file.rows.keys.none { it.startsWith("locker:") })
        assertTrue(file.rows.keys.any { it.endsWith("/open") })
        val writes = file.writes
        s.flush()
        assertEquals(writes, file.writes)
    }

    @Test fun `a removed folder's whole subtree leaves the file, and a sibling sharing its prefix stays`() {
        val file = MapFile()
        val s = KeptSizeStore(file, keeps = { true })
        s.put(p("/d"), DirFacts(0, 0, 2), listOf("a", "ab"), 1)
        s.put(p("/d/a"), DirFacts(1, 1, 1), listOf("x"), 1)
        s.put(p("/d/ab"), DirFacts(1, 1, 0), emptyList(), 1)
        s.flush()
        s.remove(p("/d/a"))
        s.flush()
        assertTrue(file.rows.keys.none { it.endsWith("/d/a") || it.contains("/d/a/") })
        assertTrue(file.rows.keys.any { it.endsWith("/d/ab") })
    }

    @Test fun `the extension and large-file tables survive their bytes`() {
        val exts = mapOf("mp4" to ExtTally(5L shl 30, 3), "" to ExtTally(7, 2))
        assertEquals(exts, SizeCodec.exts(SizeCodec.exts(exts)))
        val large = listOf(LargeFile("film.mkv", 3L shl 30, "mkv"), LargeFile("é.bin", 1L shl 20, "bin"))
        assertEquals(large, SizeCodec.large(SizeCodec.large(large)))
        assertEquals(emptyMap<String, ExtTally>(), SizeCodec.exts(null))
    }

    // ── checking a kept record ──

    private val day = 24L * 60 * 60 * 1000
    private fun kept(mtime: Long, inode: Long = 9, at: Long = 1_000) =
        SizeRecord(p("/d"), DirState.LISTED, DirFacts(10, 1, 0, mtime = mtime, inode = inode), at, SubTotals(bytes = 10), checked = false)

    @Test fun `an unchanged folder is kept with one stat, a changed or old one is listed, a missing one is gone`() {
        val now = 2 * day
        assertEquals(DirCheck.Verdict.KEEP, DirCheck.decide(kept(500), DirCheck.Stat(500, 9), now))
        assertEquals(DirCheck.Verdict.RELIST, DirCheck.decide(kept(500), DirCheck.Stat(501, 9), now))
        assertEquals("a new folder under the same name", DirCheck.Verdict.RELIST, DirCheck.decide(kept(500), DirCheck.Stat(500, 10), now))
        assertEquals("no time, no trust", DirCheck.Verdict.RELIST, DirCheck.decide(kept(0), DirCheck.Stat(0, 9), now))
        assertEquals(DirCheck.Verdict.RELIST, DirCheck.decide(kept(500, at = 1_000), DirCheck.Stat(500, 9), 1_000 + DirCheck.MAX_AGE_MS + 1))
        assertEquals(DirCheck.Verdict.GONE, DirCheck.decide(kept(500), null, now))
    }

    @Test fun `a small folder is checked every time, a drive at most every half hour unless hinted`() {
        val now = 10L * 60 * 60 * 1000
        assertTrue(Recheck.due(folders = 10, checkedAt = now - 1, now = now, hint = false))
        assertFalse(Recheck.due(folders = 5_000, checkedAt = now - 60_000, now = now, hint = false))
        assertTrue(Recheck.due(folders = 5_000, checkedAt = now - Recheck.DRIVE_MS, now = now, hint = false))
        assertTrue(Recheck.due(folders = 5_000, checkedAt = now - Recheck.HINTED_MS, now = now, hint = true))
        assertTrue("never checked", Recheck.due(folders = 5_000, checkedAt = 0, now = now, hint = false))
    }
}
