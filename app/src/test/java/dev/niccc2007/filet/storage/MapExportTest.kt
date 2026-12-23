package dev.niccc2007.filet.storage

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapExportTest {

    private val root = "local:///storage/emulated/0"
    private val utc = ZoneOffset.UTC
    // 2026-12-05 10:30 UTC
    private val t = 1_796_466_600_000L

    // a fake file. t is for whatever time it is
    private fun f(folder: String, name: String, bytes: Long, mtime: Long = t) =
        MapFile(if (folder.isEmpty()) root else "$root/$folder", name, bytes, mtime, SizeKind.OTHER)

    private val files = listOf(
        f("DCIM/Camera", "a.jpg", 600),
        f("DCIM/Camera/Raw", "b.dng", 300),
        f("DCIM", "c.jpg", 50),
        f("Music", "s.mp3", 40, mtime = t - 86_400_000L),
        f("", "note.txt", 10),
    )

    @Test fun `rows go biggest first, folders and files together, each counted with everything below it`() {
        val rows = MapExport.rows(files, root, Int.MAX_VALUE)
        assertEquals(
            listOf("", "DCIM", "DCIM/Camera", "DCIM/Camera/a.jpg", "DCIM/Camera/Raw", "DCIM/Camera/Raw/b.dng", "DCIM/c.jpg", "Music", "Music/s.mp3", "note.txt"),
            rows.map { it.rel },
        )
        val dcim = rows[1]
        assertEquals(950L, dcim.bytes)
        assertEquals(3, dcim.files)
        assertEquals(950.0 / 1000, dcim.share, 1e-9)
        assertEquals(1, dcim.level)
        // A folder's change is the newest of anything in it.
        assertEquals(t - 86_400_000L, rows.first { it.rel == "Music" }.changed)
        assertEquals(t, rows.first { it.rel == "DCIM" }.changed)
        assertEquals(1000L, rows[0].bytes)
    }

    @Test fun `a depth stops the rows, and the folders past it still count what is in them`() {
        assertEquals(listOf("", "DCIM", "Music", "note.txt"), MapExport.rows(files, root, 1).map { it.rel })
        val three = MapExport.rows(files, root, 3)
        assertTrue(three.any { it.rel == "DCIM/Camera/Raw" && it.bytes == 300L })
        assertTrue(three.none { it.rel == "DCIM/Camera/Raw/b.dng" })
    }

    @Test fun `a tally kept to three levels still counts every row of the whole drive`() {
        val t3 = ExportTally(root, 3)
        t3.add(files.take(2))
        t3.add(files.drop(2))
        assertEquals(5, t3.files)
        assertEquals(MapExport.rows(files, root, Int.MAX_VALUE).size, t3.everyRow)
        assertEquals(MapExport.rows(files, root, 3), t3.rows(3))
    }

    @Test fun `a root folder's children are walked without a doubled slash`() {
        val rows = MapExport.rows(listOf(MapFile("/x", "a", 5, t, SizeKind.OTHER), MapFile("/", "b", 1, t, SizeKind.OTHER)), "/", 9)
        assertEquals(listOf("", "x", "x/a", "b"), rows.map { it.rel })
    }

    @Test fun `csv quotes what needs it and says a folder by its slash`() {
        val rows = MapExport.rows(listOf(f("A, B", "say \"hi\".txt", 2048)), root, 9)
        val csv = MapExport.csv(rows, setOf(ExportColumn.PATH, ExportColumn.SIZE, ExportColumn.SHARE, ExportColumn.FILES), "Internal storage", utc)
        val lines = csv.split("\r\n")
        assertEquals("Path,Bytes,Size,% of its folder,Files inside", lines[0])
        assertEquals("Internal storage/,2048,2.0 KB,100.0,1", lines[1])
        assertEquals("\"Internal storage/A, B/\",2048,2.0 KB,100.0,1", lines[2])
        assertEquals("\"Internal storage/A, B/say \"\"hi\"\".txt\",2048,2.0 KB,100.0,", lines[3])
    }

    @Test fun `csv without the path names each row`() {
        val csv = MapExport.csv(MapExport.rows(files, root, 1), setOf(ExportColumn.CHANGED), "Internal storage", utc)
        val lines = csv.split("\r\n")
        assertEquals("Name,Last changed", lines[0])
        assertEquals("DCIM/,2026-12-05 10:30", lines[2])
    }

    @Test fun `the text tree draws its rails like tree does`() {
        val text = MapExport.tree(MapExport.rows(files, root, 9), setOf(ExportColumn.PATH, ExportColumn.SIZE), "Internal storage", utc)
        assertEquals(
            """
            Internal storage/  1000 B
            ├── DCIM/  950 B
            │   ├── Camera/  900 B
            │   │   ├── a.jpg  600 B
            │   │   └── Raw/  300 B
            │   │       └── b.dng  300 B
            │   └── c.jpg  50 B
            ├── Music/  40 B
            │   └── s.mp3  40 B
            └── note.txt  10 B
            """.trimIndent() + "\n",
            text,
        )
    }

    @Test fun `json nests each folder's rows in its children`() {
        val rows = MapExport.rows(listOf(f("A", "x.bin", 3), f("", "y", 1)), root, 9)
        val json = MapExport.json(rows, setOf(ExportColumn.SIZE), "Internal storage", utc)
        assertEquals(
            """
            {
              "name": "0",
              "type": "folder",
              "bytes": 4,
              "size": "4 B",
              "children": [
                {
                  "name": "A",
                  "type": "folder",
                  "bytes": 3,
                  "size": "3 B",
                  "children": [
                    {
                      "name": "x.bin",
                      "type": "file",
                      "bytes": 3,
                      "size": "3 B"
                    }
                  ]
                },
                {
                  "name": "y",
                  "type": "file",
                  "bytes": 1,
                  "size": "1 B"
                }
              ]
            }
            """.trimIndent() + "\n",
            json,
        )
    }

    @Test fun `json escapes a name it carries`() {
        val rows = MapExport.rows(listOf(f("", "a\"b\\c\u0001", 1)), root, 9)
        assertTrue(MapExport.json(rows, emptySet(), "R", utc).contains("\"name\": \"a\\\"b\\\\c\\u0001\""))
    }

    @Test fun `the file is named for the drive, the folder and the day`() {
        assertEquals("disk-map-internal-2026-12-05.csv", MapExport.fileName("Internal storage", null, ExportFormat.CSV, t, utc))
        assertEquals("disk-map-internal-dcim-2026-12-05.json", MapExport.fileName("Internal storage", "DCIM", ExportFormat.JSON, t, utc))
        assertEquals("disk-map-sd-card-2026-12-05.txt", MapExport.fileName("SD card", null, ExportFormat.TREE, t, utc))
    }

    @Test fun `the depth's caption names what three levels reach and rounds a large count`() {
        val rows = MapExport.rows(files, root, 3)
        assertEquals("DCIM, DCIM/Camera and one level more.", MapExport.depthCaption(ExportDepth.THREE, rows, 0))
        assertEquals("Every folder and file: about 52,000 rows.", MapExport.depthCaption(ExportDepth.ALL, rows, 52_345))
        assertEquals("Every folder and file: 12 rows.", MapExport.depthCaption(ExportDepth.ALL, rows, 12))
        assertEquals("about 1,200 rows", MapExport.about(1_234))
        assertEquals("Internal storage/DCIM/Camera", MapExport.examplePath(rows, "Internal storage"))
        assertEquals("a€".toByteArray().size.toLong(), MapExport.utf8Size("a€"))
        assertEquals(6L, MapExport.utf8Size("é😀"))
    }
}
