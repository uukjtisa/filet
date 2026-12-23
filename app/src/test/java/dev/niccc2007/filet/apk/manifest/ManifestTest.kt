package dev.niccc2007.filet.apk.manifest

import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ManifestTest {
    @get:Rule val tmp = TemporaryFolder()

    private val text = """
        <?xml version="1.0" encoding="utf-8"?>
        <!-- kept -->
        <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.argus.app"
            android:versionCode="1"
            android:versionName="0.0.1">
          <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
          <permission android:name="dev.argus.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" android:protectionLevel="signature"/>
          <uses-permission android:name="android.permission.INTERNET"/>
          <uses-permission android:name="android.permission.CAMERA"/>
          <uses-permission android:name="dev.argus.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"/>
          <uses-feature android:name="android.hardware.camera"/>
          <application android:label="@string/app_name" android:debuggable="false">
            <activity android:name=".MainActivity" android:exported="true">
              <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
              </intent-filter>
            </activity>
            <activity android:name="dev.argus.app.Settings"/>
            <service android:name="Sync" android:enabled="false"/>
            <provider android:name="androidx.startup.InitializationProvider" android:authorities="dev.argus.app.androidx-startup;other.auth" android:exported="false"/>
          </application>
        </manifest>
    """.trimIndent()

    @Test fun reads_what_the_form_shows() {
        val m = Manifest.of(text)
        assertEquals("dev.argus.app", m.packageName)
        assertEquals("0.0.1", m.versionName)
        assertEquals(26, m.sdkOf(Manifest.Sdk.MIN))
        assertNull(m.sdkOf(Manifest.Sdk.MAX))
        assertEquals("@string/app_name", m.label)
        assertFalse(m.flag(Manifest.Flag.DEBUGGABLE))
        assertTrue(m.flag(Manifest.Flag.ALLOW_BACKUP))
        assertFalse("cleartext is off by default from 28", m.flag(Manifest.Flag.CLEARTEXT))
        assertEquals(Manifest.Install.PHONE, m.installLocation)
        assertEquals(listOf("android.permission.INTERNET", "android.permission.CAMERA", "dev.argus.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"), m.permissions.map { it.name })
        assertTrue(m.features.single().required)
        val c = m.components
        assertEquals(4, c.size)
        assertTrue(c[0].launches && c[0].exported)
        assertFalse(c[1].launches || c[1].exported)
        assertFalse(c[2].enabled)
    }

    @Test fun an_edit_changes_only_its_own_characters() {
        val out = ManifestEdits.setVersionName(text, "0.0.2")
        assertEquals(text.replace("android:versionName=\"0.0.1\"", "android:versionName=\"0.0.2\""), out)
        val flag = ManifestEdits.setFlag(text, Manifest.Flag.LARGE_HEAP, true)
        assertTrue(flag.contains("android:debuggable=\"false\" android:largeHeap=\"true\">"))
        assertTrue("the comment stays", flag.contains("<!-- kept -->"))
        // An attribute added to an element with one per line goes on its own line, indented alike.
        val install = ManifestEdits.setInstall(text, Manifest.Install.AUTO)
        assertTrue(install.contains("android:versionName=\"0.0.1\"\n    android:installLocation=\"auto\">"))
        assertEquals(text, ManifestEdits.setInstall(install, Manifest.Install.PHONE))
    }

    @Test fun permissions_come_and_go() {
        val gone = ManifestEdits.removePermission(text, "android.permission.CAMERA")
        assertFalse(gone.contains("permission.CAMERA"))
        assertFalse("its line goes with it", gone.contains("\n\n"))
        val source = Manifest.of(text).permissions.first { it.name == "android.permission.CAMERA" }.el.let { text.substring(it.start, it.end) }
        val back = ManifestEdits.restorePermission(gone, source)
        assertEquals(3, Manifest.of(back).permissions.size)
        val added = ManifestEdits.addPermissions(text, listOf("android.permission.VIBRATE", "android.permission.INTERNET"))
        assertEquals(4, Manifest.of(added).permissions.size)
        assertTrue(added.contains("NOT_EXPORTED_PERMISSION\"/>\n  <uses-permission android:name=\"android.permission.VIBRATE\"/>"))
        val capped = ManifestEdits.setPermissionMax(text, "android.permission.CAMERA", 32)
        assertEquals(32, Manifest.of(capped).permissions[1].maxSdk)
        assertEquals(text, ManifestEdits.setPermissionMax(capped, "android.permission.CAMERA", null))
    }

    @Test fun sdk_features_and_components() {
        val noSdk = text.replace(Regex("\\s*<uses-sdk[^>]*/>"), "")
        val made = ManifestEdits.setSdk(noSdk, Manifest.Sdk.MIN, 21)
        assertEquals(21, Manifest.of(made).sdkOf(Manifest.Sdk.MIN))
        assertEquals(30, Manifest.of(ManifestEdits.setSdk(text, Manifest.Sdk.MAX, 30)).sdkOf(Manifest.Sdk.MAX))
        assertFalse(Manifest.of(ManifestEdits.setFeatureRequired(text, "android.hardware.camera", false)).features.single().required)
        val a = Manifest.Component.Kind.ACTIVITY
        val off = ManifestEdits.setLaunches(text, a, ".MainActivity", false)
        assertFalse(off.contains("intent-filter"))
        val on = ManifestEdits.setLaunches(off, a, "dev.argus.app.Settings", true)
        val m = Manifest.of(on)
        assertTrue("a self-closing activity is opened for its filter", m.components.first { it.name == "dev.argus.app.Settings" }.launches)
        assertTrue(Manifest.of(ManifestEdits.setExported(text, a, "dev.argus.app.Settings", true)).components[1].exported)
        assertEquals("portrait", Manifest.of(ManifestEdits.setOrientation(text, a, ".MainActivity", "portrait")).components[0].orientation)
    }

    @Test fun a_new_package_takes_what_must_match_with_it() {
        assertEquals(PackageChange.Plan(authorities = 1, permissions = 1), PackageChange.plan(text, "dev.argus.two"))
        val out = PackageChange.apply(text, "dev.argus.two", "Argus 2")
        val m = Manifest.of(out)
        assertEquals("dev.argus.two", m.packageName)
        assertEquals("Argus 2", m.label)
        assertEquals("dev.argus.app.MainActivity", m.components[0].name)
        // component number three. you know the one
        assertEquals("dev.argus.app.Sync", m.components[2].name)
        assertTrue(out.contains("android:authorities=\"dev.argus.two.androidx-startup;other.auth\""))
        assertTrue(m.permissions.any { it.name == "dev.argus.two.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" })
        assertTrue(out.contains("<permission android:name=\"dev.argus.two.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION\""))
        assertTrue("Android's own stay", m.permissions.any { it.name == "android.permission.INTERNET" })
        assertNull(PackageChange.refuse("dev.argus.two"))
        assertNotNull(PackageChange.refuse("argus"))
        assertNotNull(PackageChange.refuse("dev.2argus"))
    }

    @Test fun the_form_counts_and_undoes_its_changes() {
        val st = ManifestFormState(text)
        st.edit("vname") { ManifestEdits.setVersionName(it, "0.0") }
        st.edit("vname") { ManifestEdits.setVersionName(it, "0.0.2") }
        st.edit { ManifestEdits.setFlag(it, Manifest.Flag.DEBUGGABLE, true) }
        st.edit { ManifestEdits.removePermission(it, "android.permission.CAMERA") }
        assertEquals(3, st.changes)
        st.undo()
        st.undo()
        assertEquals("typing in one field is one step", 1, st.changes)
        st.undo()
        assertFalse(st.dirty)
        st.redo()
        assertEquals("0.0.2", st.read.getOrThrow().versionName)
        st.typed(st.text.replace("0.0.2", "0.0.3"))
        assertFalse("typing ends the form's undo", st.canUndo)
        st.reset()
        assertFalse(st.dirty)
    }

    @Test fun a_label_reads_from_strings() {
        val strings = "<resources>\n  <string name=\"app_name\">Argus &amp; Co</string>\n  <string name=\"other\">x</string>\n</resources>"
        assertEquals("Argus & Co", Manifest.stringIn(strings, "@string/app_name"))
        assertNull(Manifest.stringIn(strings, "@string/missing"))
        assertNull(Manifest.stringIn(strings, "Argus"))
    }

    @Test fun the_picker_takes_a_typed_name_and_sections_by_group() {
        assertEquals("android.permission.CAMERA", PhonePermissions.typedName("CAMERA"))
        assertEquals("com.x.permission.Y", PhonePermissions.typedName(" com.x.permission.Y "))
        assertNull(PhonePermissions.typedName("camera"))
        assertNull(PhonePermissions.typedName("a b"))
        assertNull(PhonePermissions.typedName("com..x"))
        val a = PhonePermissions.ANDROID
        val items = PhonePermissions.ordered(
            listOf(
                PhonePermissions.Item("android.permission.INTERNET", null, PhonePermissions.Level.NORMAL, a, 90),
                PhonePermissions.Item("android.permission.CAMERA", null, PhonePermissions.Level.DANGEROUS, a, 31, "Camera"),
                PhonePermissions.Item("android.permission.ACCESS_FINE_LOCATION", null, PhonePermissions.Level.DANGEROUS, a, 44, "Location"),
                PhonePermissions.Item("com.x.READ", null, PhonePermissions.Level.SIGNATURE, "X", 3),
            ),
        )
        assertEquals(listOf("Camera", "Location", a, "From apps on this phone"), PhonePermissions.sections(items).map { it.first })
    }

    @Test fun broken_text_says_where() {
        try {
            XmlDoc.parse("<manifest>\n  <application>\n</manifest>")
            fail()
        } catch (e: XmlError) {
            assertEquals(3, e.line)
        }
        assertEquals("a<b>&c", XmlDoc.unescape("a&lt;b&gt;&amp;c"))
    }

    @Test fun crlf_text_keeps_crlf() {
        val crlf = text.replace("\n", "\r\n")
        val out = ManifestEdits.addPermissions(crlf, listOf("android.permission.VIBRATE"))
        assertFalse(out.replace("\r\n", "").contains("\n"))
    }

    @Test fun an_apk_goes_to_text_and_back() {
        val apk = apk()
        ManifestCodec(apk).use { codec ->
            val decoded = codec.decode(tmp.newFolder())
            val m = Manifest.of(decoded)
            assertEquals("com.example.app", m.packageName)
            assertEquals("@string/app_name", m.label)
            var edited = ManifestEdits.setVersionName(decoded, "2.0")
            edited = ManifestEdits.setFlag(edited, Manifest.Flag.DEBUGGABLE, true)
            edited = ManifestEdits.addPermissions(edited, listOf("android.permission.CAMERA"))
            edited = ManifestEdits.setPermissionMax(edited, "android.permission.CAMERA", 32)
            val back = AndroidManifestBlock.load(codec.encode(edited).inputStream())
            assertEquals("2.0", back.versionName)
            assertTrue(back.isDebuggable)
            assertTrue(back.usesPermissions.contains("android.permission.CAMERA"))
            assertEquals(0x7f010000, back.applicationLabelReference)
            try {
                codec.encode(edited.replace("android:debuggable", "android:debugable"))
                fail("an attribute Android doesn't know is refused")
            } catch (e: Exception) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().isNotEmpty())
            }
        }
    }

    private fun apk(): File {
        val t = TableBlock()
        t.newPackage(0x7f, "com.example.app").getOrCreate("", "string", "app_name").setValueAsString("Hello")
        t.refreshFull()
        val m = AndroidManifestBlock()
        m.packageName = "com.example.app"
        m.versionName = "1.0"
        m.setVersionCode(1)
        m.setMinSdkVersion(21)
        m.getOrCreateApplicationElement()
        m.setApplicationLabel(0x7f010000)
        m.addUsesPermission("android.permission.INTERNET")
        m.refresh()
        val f = tmp.newFile("in.apk")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("AndroidManifest.xml")); z.write(ByteArrayOutputStream().also { m.writeBytes(it) }.toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("resources.arsc")); z.write(t.bytes); z.closeEntry()
        }
        return f
    }
}
