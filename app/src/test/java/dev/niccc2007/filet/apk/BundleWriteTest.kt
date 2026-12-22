package dev.niccc2007.filet.apk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a bundle Filet writes says about itself. */
class BundleWriteTest {

    private val app = BundleWrite.App(
        "com.example.app", "Maps \"Go\"\n2", "11.4", 1140, 26, 35,
        listOf(BundleWrite.Apk("base.apk", null, 40), BundleWrite.Apk("split_config.en.apk", "config.en", 2)),
        listOf(BundleWrite.Obb("main.1140.com.example.app.obb", "Android/obb/com.example.app/main.1140.com.example.app.obb", 100)),
    )

    @Test fun `an app is saved as the type that suits it`() {
        assertEquals("apk", BundleWrite.type(1, gameData = false))
        assertEquals("apks", BundleWrite.type(5, gameData = false))
        assertEquals("one APK with game data still needs the data beside it", "xapk", BundleWrite.type(1, gameData = true))
        assertEquals("xapk", BundleWrite.type(5, gameData = true))
        assertTrue(BundleWrite.details(app, "apk", 0).isEmpty())
    }

    @Test fun `an apks is described as its maker's readers expect`() {
        val d = BundleWrite.details(app, "apks", 1_700_000_000_000)
        assertEquals(setOf("meta.sai_v1.json", "meta.sai_v2.json"), d.keys)
        assertEquals(
            """{"meta_version":2,"package":"com.example.app","label":"Maps \"Go\"\n2","version_name":"11.4","version_code":1140,"export_timestamp":1700000000000,"min_sdk":26,"target_sdk":35,"split_apk":true,"backup_components":[{"type":"apk_files","size":42}]}""",
            d["meta.sai_v2.json"],
        )
    }

    @Test fun `an xapk names every piece and where its game data goes`() {
        val m = BundleWrite.details(app, "xapk", 0).getValue("manifest.json")
        assertTrue(m, """"split_apks":[{"file":"base.apk","id":"base"},{"file":"split_config.en.apk","id":"config.en"}]""" in m)
        assertTrue(m, """"install_path":"Android/obb/com.example.app/main.1140.com.example.app.obb"""" in m)
        assertTrue("version codes are text in this format", """"version_code":"1140"""" in m)
        assertTrue(""""total_size":142""" in m)
    }
}
