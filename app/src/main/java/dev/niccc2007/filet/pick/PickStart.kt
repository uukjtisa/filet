package dev.niccc2007.filet.pick

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.niccc2007.filet.vfs.VPath

/**
 * Where an app asked its pick to open (`EXTRA_INITIAL_URI`): the folder it saved into last time,
 * usually, so a second export starts where the first one went.
 */
object PickStart {
    private const val PHONE = "com.android.externalstorage.documents"

    /** The place [uri] names, when it is one of Filet's or this phone's storage; null for another app's. */
    fun of(context: Context, uri: Uri?): VPath? {
        if (uri == null) return null
        // guess where the other app wants to start
        val id = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri) else DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull() ?: return null
        return when (uri.authority) {
            FiletDocuments.authority(context) -> DocId.read(id)?.path
            PHONE -> onPhone(id)
            else -> null
        }
    }

    /** `primary:Download/a` or `1A2B-3C4D:Music`, as Android's own storage names its files. */
    fun onPhone(id: String): VPath? {
        val drive = id.substringBefore(':', "")
        val rest = id.substringAfter(':', "").trim('/')
        val top = when {
            drive.isEmpty() || '/' in drive || ".." in rest.split('/') -> return null
            drive == "primary" -> "/storage/emulated/0"
            drive == "home" -> "/storage/emulated/0/Documents"
            drive == "raw" -> return null
            else -> "/storage/$drive"
        }
        return VPath.of("local", if (rest.isEmpty()) top else "$top/$rest")
    }
}
