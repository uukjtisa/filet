package dev.niccc2007.filet.desktop.usb

import com.sun.jna.Callback
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.LinkedBlockingQueue

/**
 * Phones Windows sees on USB without adb's help: plugged in for files only (a portable device, so
 * USB debugging is off), or with USB debugging on and no driver for it (the adb interface with a
 * device error). Read through Windows' own device list; nothing on other systems.
 *
 * Asked of Windows in this process. Bug identified here: the list was read by a PowerShell kept open
 * for as long as the tool ran, 73 MB and 30 threads of it, to hear of a change a callback brings for nothing.
 */
object UsbDevices {
    data class Seen(val name: String, val maker: String, val kind: Kind)

    enum class Kind { FILES_ONLY, NO_DRIVER, ADB }

    /** One device as Windows lists it. */
    internal data class Entry(val name: String, val maker: String, val type: String, val compatible: List<String>, val problem: Int)

    private const val ADB = "Class_FF&SubClass_42&Prot_01"

    /** The phones among [entries]. Pure. */
    internal fun phones(entries: List<Entry>): List<Seen> = entries.mapNotNull { e ->
        val adb = e.compatible.any { it.contains(ADB, ignoreCase = true) }
        val kind = when {
            adb && e.problem != 0 -> Kind.NO_DRIVER
            adb -> Kind.ADB
            e.type.equals("WPD", ignoreCase = true) -> Kind.FILES_ONLY
            else -> return@mapNotNull null
        }
        Seen(e.name, e.maker, kind)
    }

    /**
     * Calls [onChange] with the list now, and again after every USB change, so a phone switched to
     * Transfer files shows at once. Returns when it is ended through what [opened] was given.
     */
    fun watch(opened: (AutoCloseable) -> Unit = {}, onChange: (List<Seen>) -> Unit) {
        val cfg = Cfg.lib ?: return
        val events = LinkedBlockingQueue<Boolean>()
        opened(AutoCloseable { events.offer(false) })
        // Held here for as long as Windows may call it: JNA frees a callback nothing refers to.
        val heard = Cfg.Heard { _, _, _, _, _ -> events.offer(true); 0 }
        val filter = Memory(FILTER_BYTES.toLong()).apply {
            clear()
            setInt(0, FILTER_BYTES)
            setInt(4, ALL_DEVICES)
            setInt(8, DEVICE_INSTANCE)
        }
        val handle = PointerByReference()
        if (cfg.CM_Register_Notification(filter, null, heard, handle) != 0) return
        try {
            while (true) {
                onChange(read())
                if (!events.take()) return
                // One plug is a dozen changes over a moment: one look after they settle.
                Thread.sleep(SETTLE_MS)
                while (true) if (!(events.poll() ?: break)) return
            }
        } finally {
            // Waits for a call that is under way, so none can arrive after.
            cfg.CM_Unregister_Notification(handle.value)
        }
    }

    fun read(): List<Seen> = phones(entries())

    private fun entries(): List<Entry> {
        val setup = Setup.lib ?: return emptyList()
        val cfg = Cfg.lib ?: return emptyList()
        val set = setup.SetupDiGetClassDevsW(null, WString("USB"), null, PRESENT or ALL_CLASSES) ?: return emptyList()
        if (Pointer.nativeValue(set) == -1L) return emptyList()
        try {
            val out = ArrayList<Entry>()
            // SP_DEVINFO_DATA: its size, the class, the device's own handle, and a reserved pointer.
            val size = if (Native.POINTER_SIZE == 8) 32 else 28
            val info = Memory(size.toLong())
            var i = 0
            while (true) {
                info.clear()
                info.setInt(0, size)
                if (!setup.SetupDiEnumDeviceInfo(set, i++, info)) break
                fun text(what: Int): List<String> {
                    val need = IntByReference()
                    val buf = Memory(4096)
                    if (!setup.SetupDiGetDeviceRegistryPropertyW(set, info, what, null, buf, buf.size().toInt(), need)) return emptyList()
                    // One string, or several with an empty one at the end.
                    return String(buf.getCharArray(0, need.value / 2)).split('\u0000').filter { it.isNotEmpty() }
                }
                val status = IntByReference()
                val problem = IntByReference()
                val known = cfg.CM_Get_DevNode_Status(status, problem, info.getInt(20), 0) == 0
                out += Entry(
                    name = (text(FRIENDLY_NAME).ifEmpty { text(DESCRIPTION) }).firstOrNull().orEmpty(),
                    maker = text(MAKER).firstOrNull().orEmpty(),
                    type = text(CLASS).firstOrNull().orEmpty(),
                    compatible = text(COMPATIBLE_IDS),
                    problem = if (known && status.value and HAS_PROBLEM != 0) problem.value else 0,
                )
            }
            return out
        } finally {
            setup.SetupDiDestroyDeviceInfoList(set)
        }
    }

    // usb connects like five times. let it finish
    private const val SETTLE_MS = 400L
    private const val PRESENT = 0x2
    private const val ALL_CLASSES = 0x4
    private const val DESCRIPTION = 0x0
    private const val COMPATIBLE_IDS = 0x2
    private const val CLASS = 0x7
    private const val MAKER = 0xB
    private const val FRIENDLY_NAME = 0xC
    private const val HAS_PROBLEM = 0x400

    /** CM_NOTIFY_FILTER: four numbers, then room for the longest device id. */
    private const val FILTER_BYTES = 16 + 200 * 2
    private const val ALL_DEVICES = 0x2
    private const val DEVICE_INSTANCE = 2

    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Suppress("FunctionName")
    private interface Setup : StdCallLibrary {
        fun SetupDiGetClassDevsW(type: Pointer?, enumerator: WString?, parent: Pointer?, flags: Int): Pointer?
        fun SetupDiEnumDeviceInfo(set: Pointer, index: Int, info: Pointer): Boolean
        fun SetupDiGetDeviceRegistryPropertyW(set: Pointer, info: Pointer, what: Int, type: IntByReference?, buf: Pointer, size: Int, need: IntByReference): Boolean
        fun SetupDiDestroyDeviceInfoList(set: Pointer): Boolean

        companion object {
            val lib: Setup? by lazy { if (windows) runCatching { Native.load("setupapi", Setup::class.java) }.getOrNull() else null }
        }
    }

    @Suppress("FunctionName")
    private interface Cfg : StdCallLibrary {
        fun interface Heard : StdCallLibrary.StdCallCallback, Callback {
            fun changed(handle: Pointer?, context: Pointer?, action: Int, data: Pointer?, size: Int): Int
        }

        fun CM_Get_DevNode_Status(status: IntByReference, problem: IntByReference, device: Int, flags: Int): Int
        fun CM_Register_Notification(filter: Pointer, context: Pointer?, heard: Heard, handle: PointerByReference): Int
        fun CM_Unregister_Notification(handle: Pointer): Int

        companion object {
            val lib: Cfg? by lazy { if (windows) runCatching { Native.load("cfgmgr32", Cfg::class.java) }.getOrNull() else null }
        }
    }
}
