package dev.niccc2007.filet.apk.manifest

import com.reandroid.apk.ApkModule
import com.reandroid.apk.ApkModuleXmlDecoder
import com.reandroid.apk.xmlencoder.XMLEncodeSource
import com.reandroid.arsc.chunk.PackageBlock
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.xml.source.XMLStringParserSource
import dev.niccc2007.filet.apk.Arsc
import java.io.Closeable
import java.io.File

/**
 * An APK's binary manifest as the text the workspace has (ARSCLib's decode: `@string/app_name`,
 * not resource numbers), and that text back to binary against the APK's own resource table.
 *
 * One APK loaded once per editor: [encode] runs on every check of the Code tab, and loading the
 * resource table each time would be the cost of the whole edit.
 */
internal class ManifestCodec(apk: File) : Closeable {
    private val module = Arsc.alone { ApkModule.loadApkFile(apk).also { it.androidManifest } }

    private val pkg: PackageBlock by lazy {
        // which package? the first one. done
        Arsc.alone { runCatching { module.tableBlock?.pickOne() }.getOrNull()
            ?: TableBlock().newPackage(0x7f, module.androidManifest?.packageName ?: "app") }
    }

    /** The manifest as text; [scratch] is a folder it may write in and empties again. */
    fun decode(scratch: File): String {
        val dir = File(scratch, "manifest-${System.nanoTime()}")
        try {
            Arsc.alone { ApkModuleXmlDecoder(module).decodeAndroidManifest(dir) }
            val file = File(dir, MANIFEST).takeIf { it.isFile } ?: dir.walk().first { it.isFile && it.name == MANIFEST }
            return file.readText()
        } finally {
            // burn the folder
            dir.deleteRecursively()
        }
    }

    /** [text] as binary, or the reason it can't be: throws with the encoder's words. */
    fun encode(text: String): ByteArray {
        XmlDoc.parse(text)
        return Arsc.alone { XMLEncodeSource(pkg, XMLStringParserSource(MANIFEST, text)).bytes }
    }

    /** The text of a `@string/name` reference in the APK's default strings, or null. */
    fun string(ref: String): String? {
        if (!ref.startsWith("@string/")) return null
        // the name was a reference to a name
        return runCatching { pkg.getResource("string", ref.removePrefix("@string/"))?.let { it.get() ?: it.any() }?.valueAsString }.getOrNull()
    }

    override fun close() = module.close()

    companion object {
        const val MANIFEST = "AndroidManifest.xml"
    }
}
