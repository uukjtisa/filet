package dev.niccc2007.filet.desktop.mount.winfsp

import java.io.IOException

/** The `NTSTATUS` values the drive answers with. Each is one Windows turns into words of its own. */
internal object Nt {
    const val OK = 0
    val OVERFLOW = 0x80000005.toInt()
    // nt status codes. fluent in misery
    val INVALID_REQUEST = 0xC0000010.toInt()
    val END_OF_FILE = 0xC0000011.toInt()
    val ACCESS_DENIED = 0xC0000022.toInt()
    val NAME_INVALID = 0xC0000033.toInt()
    val NOT_FOUND = 0xC0000034.toInt()
    val EXISTS = 0xC0000035.toInt()
    val PATH_NOT_FOUND = 0xC000003A.toInt()
    val IN_USE = 0xC0000043.toInt()
    val DISK_FULL = 0xC000007F.toInt()
    val WRITE_PROTECTED = 0xC00000A2.toInt()
    val NOT_EMPTY = 0xC0000101.toInt()
    val NOT_A_FOLDER = 0xC0000103.toInt()
    val IO_ERROR = 0xC0000185.toInt()
    val UNREACHABLE = 0xC000023D.toInt()

    /** What a failure on the way to the share is, to Windows. */
    fun of(t: Throwable): Int = when (t) {
        is DriveRefusal -> t.status
        is Refused -> when (t.status) {
            401, 403, 423 -> ACCESS_DENIED
            404 -> NOT_FOUND
            409 -> PATH_NOT_FOUND
            412 -> EXISTS
            507 -> DISK_FULL
            else -> IO_ERROR
        }
        is IOException -> UNREACHABLE
        else -> IO_ERROR
    }
}

/** The drive itself says no, with [status] for Windows. */
internal class DriveRefusal(val status: Int) : IOException("NTSTATUS %08x".format(status))
