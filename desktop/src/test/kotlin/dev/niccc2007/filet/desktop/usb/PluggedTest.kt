package dev.niccc2007.filet.desktop.usb

import dev.niccc2007.filet.desktop.Config
import dev.niccc2007.filet.desktop.ConfigCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluggedTest {
    @Test
    fun `a phone is called by its own name, else the maker's, else maker and model`() {
        assertEquals("HUAWEI nova 10", PhoneFacts.nameOf("NCO-LX1", listOf("HUAWEI nova 10"), "HUAWEI", "NCO-LX1"))
        assertEquals("Kitchen phone", PhoneFacts.nameOf("Kitchen phone", listOf("HUAWEI nova 10"), "HUAWEI", "NCO-LX1"))
        assertEquals("Galaxy S23", PhoneFacts.nameOf("Galaxy S23", emptyList(), "samsung", "SM-S911B"))
        assertEquals("Motorola moto g54", PhoneFacts.nameOf(null, emptyList(), "motorola", "moto g54"))
    }

    @Test
    fun `the phone's facts come from one line`() {
        val f = PhoneFacts.parse("NCO-LX1|HUAWEI nova 10|||null|HUAWEI|NCO-LX1|12")!!
        assertEquals("HUAWEI nova 10", f.name)
        assertEquals("NCO-LX1", f.model)
        assertEquals("12", f.android)
    }

    @Test
    fun `Filet's packages are found, release first`() {
        val listing = "package:dev.niccc2007.filet.debug versionCode:900\npackage:dev.niccc2007.filet versionCode:82\n"
        assertEquals(listOf("dev.niccc2007.filet", "dev.niccc2007.filet.debug"), PhoneFacts.filetPackages(listing))
        assertTrue(PhoneFacts.filetPackages("").isEmpty())
    }

    @Test
    fun `the installed version reads out of dumpsys`() {
        assertEquals("0.8.2", PhoneFacts.versionName("    versionName=0.8.2"))
        assertEquals(null, PhoneFacts.versionName(""))
    }

    @Test
    fun `adb's device list reads`() {
        val d = AdbHost.parseDevices("9PE0222816001902       device product:NCO-LX1 model:NCO_LX1 device:HWNCO transport_id:3\nABC unauthorized usb:1-1 transport_id:4\n")
        assertEquals(2, d.size)
        assertEquals("device", d[0].state)
        assertEquals("NCO LX1", d[0].model)
        assertEquals("unauthorized", d[1].state)
    }

    @Test
    fun `Windows' device list tells files only from a missing driver`() {
        fun entry(type: String, problem: Int = 0, vararg ids: String) = UsbDevices.Entry("Phone", "Maker", type, ids.toList(), problem)
        val adb = "USB\\Class_FF&SubClass_42&Prot_01"
        fun kinds(vararg e: UsbDevices.Entry) = UsbDevices.phones(e.toList()).map { it.kind }
        assertEquals(listOf(UsbDevices.Kind.FILES_ONLY), kinds(entry("WPD", 0, "USB\\MS_COMP_MTP")))
        assertEquals(listOf(UsbDevices.Kind.NO_DRIVER, UsbDevices.Kind.ADB), kinds(entry("", 28, adb), entry("AndroidUsbDeviceClass", 0, adb)))
        assertTrue("a mouse and a hub are no phones", kinds(entry("HIDClass"), entry("USB", 0, "USB\\Class_09")).isEmpty())
        // Whatever is plugged in here, Windows' own list reads without a fault.
        UsbDevices.read()
    }

    @Test
    fun `phones that start by themselves are kept in the config`() {
        val c = Config.fresh().copy(elevatedAuto = setOf("9PE0222816001902"))
        val back = ConfigCodec.decode(ConfigCodec.encode(c)).config
        assertEquals(setOf("9PE0222816001902"), back.elevatedAuto)
        assertTrue(ConfigCodec.decode(ConfigCodec.encode(Config.fresh())).config.elevatedAuto.isEmpty())
    }
}
