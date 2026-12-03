package dev.niccc2007.filet.settings

import dev.niccc2007.filet.data.PrefKeys
import dev.niccc2007.filet.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Settings search finds every setting, by what it is called and by its key.
 *
 * The index is generated from the page (see `tools/make-settings-index.mjs`), so this is the
 * other half: what the generator wrote, the search actually answers - and every key a row on
 * the page names is in it.
 */
class SettingsIndexTest {

    @Test
    fun `every setting is found by its own name`() {
        for (e in SETTINGS_INDEX) {
            assertTrue("${e.title} (${e.key})", SettingsSearch.find(e.title).any { it.key == e.key })
        }
    }

    @Test
    fun `every setting is found by its key`() {
        for (e in SETTINGS_INDEX) {
            assertTrue(e.key, SettingsSearch.find(e.key).any { it.key == e.key })
        }
    }

    @Test
    fun `everyday words find the setting they mean`() {
        assertEquals(Prefs.K_THEME, SettingsSearch.find("dark").first().key)
        assertTrue(SettingsSearch.find("cache").any { it.key == PrefKeys.CACHE_LOCATION })
        assertTrue(SettingsSearch.find("beat").any { it.key == Prefs.K_PULSE_DEPTH })
    }

    @Test
    fun `a title match comes before a match deeper in the text`() {
        val hits = SettingsSearch.find("glow")
        val firstDeep = hits.indexOfFirst { !it.title.contains("glow", ignoreCase = true) }
        val lastTitle = hits.indexOfLast { it.title.contains("glow", ignoreCase = true) }
        assertTrue("title hits $lastTitle before deep hits $firstDeep", firstDeep < 0 || lastTitle < firstDeep)
    }

    @Test
    fun `a result says where it lives`() {
        val theme = SETTINGS_INDEX.first { it.key == Prefs.K_THEME }
        // The Appearance section of the Appearance tab: said once, not "Appearance · Appearance".
        assertEquals("Appearance", SettingsSearch.pathOf(theme))
        val disc = SETTINGS_INDEX.first { it.key == Prefs.K_DISC_GLOW }
        assertEquals("Music · Viewers", SettingsSearch.pathOf(disc))
        val docs = SETTINGS_INDEX.first { it.key == Prefs.K_READ_SIZE }
        assertEquals("Documents · Viewers", SettingsSearch.pathOf(docs))
    }

    @Test
    fun `a tab kept from before the regroup opens the tab it moved into`() {
        assertEquals(SettingsGroup.VIEWERS, SettingsGroup.kept("PLAYBACK"))
        assertEquals(SettingsGroup.VIEWERS, SettingsGroup.kept("READING"))
        assertEquals(SettingsGroup.BROWSING, SettingsGroup.kept("SEARCH"))
        assertEquals(SettingsGroup.MAINTENANCE, SettingsGroup.kept("ACTIVITY"))
        assertEquals(SettingsGroup.STORAGE, SettingsGroup.kept("STORAGE"))
        assertEquals(null, SettingsGroup.kept("NOT_A_TAB"))
    }

    @Test
    fun `moved rows land in their new tabs`() {
        fun tabOf(key: String) = SETTINGS_INDEX.first { it.key == key }.tab
        assertEquals(SettingsGroup.BROWSING, tabOf(Prefs.K_INDEX))
        assertEquals(SettingsGroup.VIEWERS, tabOf(Prefs.K_READ_SIZE))
        assertEquals(SettingsGroup.MAINTENANCE, tabOf(Prefs.K_JOBS_KEEP_DAYS))
        assertEquals(SettingsGroup.NETWORK, tabOf(dev.niccc2007.filet.nearby.PushInbox.KEY_POPUPS))
        assertEquals(SettingsGroup.NETWORK, tabOf(dev.niccc2007.filet.nearby.IncomingStore.KEY_READY))
    }

    @Test
    fun `a row in a part of a tab opens that part, and its path says it`() {
        fun entry(key: String) = SETTINGS_INDEX.first { it.key == key }
        assertEquals(SettingsPart.MUSIC, entry(Prefs.K_SOUND_MUSIC_VOLUME).part)
        assertEquals(SettingsPart.VIDEO, entry(Prefs.K_SOUND_VIDEO_BASS).part)
        assertEquals(SettingsPart.GENERAL, entry(Prefs.K_RESUME).part)
        assertEquals(null, entry(Prefs.K_THEME).part)
        // Every row of a tab with parts is on one of them.
        assertTrue(SETTINGS_INDEX.filter { SettingsPart.of(it.tab).isNotEmpty() }.all { it.part != null })
        assertEquals("Sound · Video · Viewers", SettingsSearch.pathOf(entry(Prefs.K_SOUND_VIDEO_BASS)))
        // A part kept from another tab gives way to the tab's first; a tab of one page has none.
        assertEquals(SettingsPart.GENERAL, SettingsPart.shown(SettingsGroup.VIEWERS, SettingsPart.GENERAL))
        assertEquals(null, SettingsPart.shown(SettingsGroup.APPEARANCE, SettingsPart.MUSIC))
    }

    @Test
    fun `nothing typed finds nothing`() = assertTrue(SettingsSearch.find("  ").isEmpty())

    @Test
    fun `every key a row on the page names is in the index`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { File(it, "dev/niccc2007/filet").isDirectory }
        val page = File(root, "dev/niccc2007/filet/settings/SettingsPage.kt").readText()
        val index = File(root, "dev/niccc2007/filet/settings/SettingsIndex.kt").readText()
        // `key = null` is a row that writes no preference: there is nothing to search for.
        val named = Regex("""(?:^|[\s,(])key\s*=\s*([A-Za-z_][\w.]*)""").findAll(page).map { it.groupValues[1] }.toSet() - "null"
        val indexed = Regex("""key = ([A-Za-z_][\w.]*),""").findAll(index).map { it.groupValues[1] }.toSet()
        assertTrue("named on the page but not searchable: ${named - indexed}", (named - indexed).isEmpty())
    }
}
