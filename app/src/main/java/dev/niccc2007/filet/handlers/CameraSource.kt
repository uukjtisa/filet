package dev.niccc2007.filet.handlers

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.ConcurrentHashMap

/** [CameraReader] as Media3 reads a file: over [from], which opens it wherever it is. */
@OptIn(UnstableApi::class)
internal class CameraSource(private val from: DataSource, known: MutableMap<String, CameraReader.Kind>) : DataSource {

    /** One for each player, so a jump finds what the start of the file showed. */
    class Factory(private val from: DataSource.Factory) : DataSource.Factory {
        private val known = ConcurrentHashMap<String, CameraReader.Kind>()
        override fun createDataSource(): DataSource = CameraSource(from.createDataSource(), known)
    }

    private lateinit var asked: DataSpec
    private var most = C.LENGTH_UNSET.toLong()

    private val reader = CameraReader(
        object : CameraReader.File {
            override fun open(at: Long): Long = from.open(asked.buildUpon().setPosition(at).setLength(C.LENGTH_UNSET.toLong()).build())
            override fun read(into: ByteArray, from: Int, most: Int): Int = this@CameraSource.from.read(into, from, most)
        },
        known,
    )

    override fun open(dataSpec: DataSpec): Long {
        asked = dataSpec
        val there = try {
            reader.open(dataSpec.uri.toString(), dataSpec.position)
        } catch (e: CameraReader.PastEnd) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        val wanted = dataSpec.length
        most = when {
            wanted == C.LENGTH_UNSET.toLong() -> there
            there < 0 -> wanted
            else -> minOf(wanted, there)
        }
        return most
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (most == 0L) return C.RESULT_END_OF_INPUT
        // sip, don't gulp
        val n = reader.read(buffer, offset, if (most > 0) minOf(length.toLong(), most).toInt() else length)
        if (n > 0 && most > 0) most -= n
        return if (n < 0) C.RESULT_END_OF_INPUT else n
    }

    override fun getUri(): Uri? = from.uri
    override fun getResponseHeaders(): Map<String, List<String>> = from.responseHeaders
    override fun addTransferListener(transferListener: TransferListener) = from.addTransferListener(transferListener)
    override fun close() = from.close()
}
