package dev.niccc2007.filet.desktop

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * The picture Windows itself shows for a file, for a phone looking at this PC as a drive. Windows
 * keeps the ones it has made, so a folder already seen in Explorer costs nothing to send.
 *
 * Only a real picture: asked without `THUMBNAILONLY` Windows answers with the file type's icon,
 * and a player's logo on every video is worse than letting the phone read a frame itself.
 */
internal object ShellPicture {
    private interface Shell : StdCallLibrary {
        fun SHCreateItemFromParsingName(path: WString, context: Pointer?, id: Guid.GUID.ByReference, out: PointerByReference): Int
    }

    private val shell: Shell? by lazy {
        // 64-bit only: the size below is passed as the one register the 64-bit convention puts it in.
        if (!System.getProperty("os.name").startsWith("Windows") || Native.POINTER_SIZE != 8) null
        else runCatching { Native.load("shell32", Shell::class.java) }.getOrNull()
    }

    val available: Boolean get() = shell != null

    /**
     * Two at a time, on threads of their own. Windows makes a picture with whatever codec the PC
     * has installed, and one that hangs would otherwise keep the connection that asked for ever.
     */
    private val workers = java.util.concurrent.Executors.newFixedThreadPool(2) { r -> Thread(r, "shell-picture").apply { isDaemon = true } }

    /**
     * A JPEG of the file at [path], about [px] on its long edge, or null when Windows has no
     * picture of it within [LIMIT_MS], which is before the phone stops waiting for one.
     */
    fun jpeg(path: String, px: Int): ByteArray? {
        val task = workers.submit(java.util.concurrent.Callable { make(path, px) })
        return try {
            // ask windows for an icon. bring snacks
            task.get(LIMIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            // Taken out of the line if it never began. One that hangs in Windows cannot be stopped.
            task.cancel(false)
            null
        }
    }

    private fun make(path: String, px: Int): ByteArray? {
        val api = shell ?: return null
        val started = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).toInt() >= 0
        try {
            val found = PointerByReference()
            val name = WString(File(path).absolutePath)
            if (api.SHCreateItemFromParsingName(name, null, Guid.GUID.ByReference(Guid.GUID(IMAGE_FACTORY)), found) < 0) return null
            val item = found.value ?: return null
            try {
                val bitmap = PointerByReference()
                val size = (px.toLong() shl 32) or px.toLong()
                if (method(item, GET_IMAGE).invokeInt(arrayOf(item, size, THUMBNAILONLY, bitmap)) < 0) return null
                val handle = WinDef.HBITMAP(bitmap.value ?: return null)
                try {
                    val image = read(handle) ?: return null
                    val out = ByteArrayOutputStream(64 * 1024)
                    return if (ImageIO.write(image, "jpg", out)) out.toByteArray() else null
                } finally {
                    GDI32.INSTANCE.DeleteObject(handle)
                }
            } finally {
                method(item, RELEASE).invokeInt(arrayOf(item))
            }
        } finally {
            if (started) Ole32.INSTANCE.CoUninitialize()
        }
    }

    private fun method(item: Pointer, index: Int): Function =
        Function.getFunction(item.getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION)

    private fun read(handle: WinDef.HBITMAP): BufferedImage? {
        val about = WinGDI.BITMAP()
        if (GDI32.INSTANCE.GetObject(handle, about.size(), about.pointer) == 0) return null
        about.read()
        val w = about.bmWidth.toInt()
        val h = about.bmHeight.toInt()
        if (w <= 0 || h <= 0) return null
        val info = WinGDI.BITMAPINFO()
        info.bmiHeader.biWidth = w
        info.bmiHeader.biHeight = -h // rows from the top
        info.bmiHeader.biPlanes = 1
        info.bmiHeader.biBitCount = 32
        info.bmiHeader.biCompression = WinGDI.BI_RGB
        val pixels = Memory(w.toLong() * h * 4)
        val dc = GDI32.INSTANCE.CreateCompatibleDC(null) ?: return null
        try {
            if (GDI32.INSTANCE.GetDIBits(dc, handle, 0, h, pixels, info, WinGDI.DIB_RGB_COLORS) == 0) return null
        } finally {
            GDI32.INSTANCE.DeleteDC(dc)
        }
        // Without the alpha it may carry: a JPEG has none, and writing one with it fails.
        return BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, w, h, pixels.getIntArray(0, w * h), 0, w) }
    }

    /** IShellItemImageFactory, and where its two methods sit after IUnknown's. */
    private const val IMAGE_FACTORY = "{BCC18B79-BA16-442F-80C4-8A59C30C463B}"
    private const val RELEASE = 2
    private const val GET_IMAGE = 3
    private const val THUMBNAILONLY = 0x8
    private const val LIMIT_MS = 5_000L
}
