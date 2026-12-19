package dev.niccc2007.filet.pick

import dev.niccc2007.filet.pick.PickSpec.Want
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filet standing in for Android's file picker: which app that is, and what each kind of ask says. */
class SystemPickerTest {
    private val filet = "dev.niccc2007.filet"
    private fun app(pkg: String, system: Boolean = false, documents: Boolean = false, enabled: Boolean = true) =
        SystemPicker.Answers(pkg, system, documents, enabled)

    private val androids = app("com.google.android.documentsui", system = true, documents = true)

    @Test
    fun `only the phone's own picker is one, never a file manager that also answers`() {
        val found = listOf(
            androids, androids,
            app("com.mixplorer"),
            app("com.maker.files", system = true),
            app(filet, system = true, documents = true),
        )
        assertEquals(listOf(androids), SystemPicker.pickersIn(found, filet))
    }

    @Test
    fun `Filet stands in only when it answers and the phone's picker is off`() {
        val off = androids.copy(enabled = false)
        assertTrue(SystemPicker.standsIn(alias = true, pickers = listOf(off)))
        assertFalse(SystemPicker.standsIn(alias = true, pickers = listOf(androids)))
        assertFalse(SystemPicker.standsIn(alias = false, pickers = listOf(off)))
        assertTrue(SystemPicker.standsIn(alias = true, pickers = emptyList()))
    }

    @Test
    fun `each ask has its own sentence and button`() {
        val save = PickSentence.of(Want.SAVE, "", "report-final.pdf", "Chrome", "")
        assertEquals("Choose where to save report-final.pdf \u2014 Chrome", save.headline)
        assertEquals("Save here", save.confirm)
        val folder = PickSentence.of(Want.FOLDER, "", "", "Obsidian", "")
        assertEquals("Choose a folder for Obsidian", folder.headline)
        assertEquals("Use this folder", folder.confirm)
        assertEquals("Choose a folder", PickSentence.of(Want.FOLDER, "", "", null, "").headline)
        assertEquals("Choose where to save a.txt", PickSentence.of(Want.SAVE, "", "a.txt", null, "").headline)
    }

    @Test
    fun `an ask for a place is one whatever else it carries`() {
        val ask = PickRequest.of("application/pdf", null, allowMultiple = true, localOnly = false, openable = true)
        assertEquals(Want.FILES, ask.want)
        assertEquals(Want.SAVE, ask.copy(place = Want.SAVE).want)
        assertEquals(Want.FILE, ask.copy(allowMultiple = false).want)
    }

    @Test
    fun `a save keeps an ending the phone knows, and takes the type's only without one`() {
        val known = setOf("csv", "json", "zip")
        fun ending(name: String, type: String?) =
            PickRequest.endingFor(name, type, { it in known }) { mapOf("text/plain" to "txt", "application/json" to "json")[it] }
        assertEquals("csv", ending("data.csv", "text/plain"))
        assertEquals("json", ending("backup", "application/json"))
        assertEquals("txt", ending("report v1.2", "text/plain"))
        assertEquals("zip", ending("backup.ZIP", "application/octet-stream"))
        assertEquals("", ending("backup", "application/octet-stream"))
        assertEquals("", ending("backup", null))
        assertEquals("", ending("backup", "image/*"))
    }

    @Test
    fun `the folder an app asks to open in is found on this phone's storage`() {
        assertEquals(VPath.of("local", "/storage/emulated/0/Download/a"), PickStart.onPhone("primary:Download/a"))
        assertEquals(VPath.of("local", "/storage/emulated/0"), PickStart.onPhone("primary:"))
        assertEquals(VPath.of("local", "/storage/1A2B-3C4D/Music"), PickStart.onPhone("1A2B-3C4D:Music"))
        assertEquals(VPath.of("local", "/storage/emulated/0/Documents"), PickStart.onPhone("home:"))
        assertNull(PickStart.onPhone("primary:../../data"))
        assertNull(PickStart.onPhone("nonsense"))
    }
}
