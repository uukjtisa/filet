package dev.niccc2007.filet.qr

import android.graphics.Bitmap
import androidx.camera.core.ImageProxy
import dev.niccc2007.filet.log.FiletLog
import zxingcpp.BarcodeReader

/**
 * The QR reader that does the real work: zxing-cpp, the C++ port of zxing.
 *
 * ## Why a second reader
 *
 * Bug identified here: zxing's Java QR detector finds a code by its three corner squares and then
 * assumes the code is a flat square facing the camera. Tilted past about 30 degrees, held at an
 * angle on a tablet, or slightly creased, the squares no longer line up with what it predicts and
 * nothing is found, however long the phone is held there. zxing-cpp's detector follows the code's
 * edges and alignment patterns through the perspective, reads inverted (light on dark) codes, and
 * tries a second way of separating black from white when glare washes out one half of the code.
 * It is also several times faster, which is what pays for reading a full-HD frame instead of 720p,
 * so a code across the room still has enough pixels per square.
 *
 * Binary Eye, the open-source scanner that leads on F-Droid, moved to it for the same reasons.
 * Apache-2.0, from Maven Central. Encoding stays on zxing's Java core (`QrEncode`), which is fine
 * at drawing a code; only reading moved.
 *
 * ## When it is missing
 *
 * The x86 copies of its library are not packaged (see app/build.gradle.kts, next to FFmpeg's), so
 * on an emulator or a Chromebook the class fails to load. That is caught once, remembered, and the
 * scanner carries on with the Java ladder ([QrLadder]) as it did before.
 */
object QrNative {

    @Volatile
    private var broken = false

    /** Whether the native reader loaded. False after the first failure, for the rest of the run. */
    val available: Boolean get() = !broken && camera != null

    private val QR_FAMILY by lazy {
        setOf(BarcodeReader.Format.QR_CODE, BarcodeReader.Format.MICRO_QR_CODE, BarcodeReader.Format.RMQR_CODE)
    }

    /** Every frame: perspective, rotation, inverted codes, and a smaller copy for big codes close up. */
    private val camera: BarcodeReader? by lazy {
        make {
            tryHarder = true
            tryRotate = true
            tryInvert = true
            tryDownscale = true
        }
    }

    /**
     * Every third frame, the other way of telling black from white. Local averaging (the default)
     * copes with uneven light across a code; a global histogram copes with a code washed out by a
     * reflection, which local averaging reads as noise. Alternating costs nothing per frame.
     */
    private val cameraAlt: BarcodeReader? by lazy {
        make {
            tryHarder = true
            tryRotate = true
            tryInvert = true
            tryDownscale = true
            binarizer = BarcodeReader.Binarizer.GLOBAL_HISTOGRAM
        }
    }

    /** A picture is read once, so it gets everything, denoising included (a screenshot of a printout). */
    private fun photo(binarizer: BarcodeReader.Binarizer): BarcodeReader? = make {
        tryHarder = true
        tryRotate = true
        tryInvert = true
        tryDownscale = true
        tryDenoise = true
        this.binarizer = binarizer
    }

    private fun make(set: BarcodeReader.Options.() -> Unit): BarcodeReader? {
        // native reader died once. never ask it again
        if (broken) return null
        return try {
            BarcodeReader(
                BarcodeReader.Options().apply {
                    formats = QR_FAMILY
                    maxNumberOfSymbols = 1
                    set()
                },
            )
        } catch (t: Throwable) {
            fail(t)
            null
        }
    }

    /** The text of the code in a camera frame, or null. [frame] counts frames, for the alternation. */
    fun fromFrame(image: ImageProxy, frame: Long): String? {
        val reader = (if (frame % 3 == 2L) cameraAlt else camera) ?: return null
        val results = try {
            reader.read(image)
        } catch (t: Throwable) {
            fail(t)
            return null
        }
        return results.firstOrNull { !it.text.isNullOrEmpty() }?.text
    }

    /**
     * The text of the code in [bitmap], or null. Each way of separating black from white is tried
     * in turn, and a small code is tried again at twice the size, since a code only a few dozen
     * pixels across in a screenshot has squares too small to find.
     *
     * @param keepGoing asked between attempts.
     */
    fun fromBitmap(bitmap: Bitmap, keepGoing: () -> Boolean = { true }): String? {
        for (b in BINARIZERS) {
            if (!keepGoing()) return null
            read(bitmap, photo(b) ?: return null)?.let { return it }
        }
        if (maxOf(bitmap.width, bitmap.height) <= UPSCALE_BELOW && keepGoing()) {
            // twice the size. now can you see it
            val big = runCatching { Bitmap.createScaledBitmap(bitmap, bitmap.width * 2, bitmap.height * 2, false) }.getOrNull()
            if (big != null) {
                try {
                    read(big, photo(BarcodeReader.Binarizer.LOCAL_AVERAGE) ?: return null)?.let { return it }
                } finally {
                    if (big !== bitmap) big.recycle()
                }
            }
        }
        return null
    }

    private fun read(bitmap: Bitmap, reader: BarcodeReader): String? = try {
        reader.read(bitmap, android.graphics.Rect(0, 0, bitmap.width, bitmap.height), 0)
            .firstOrNull { !it.text.isNullOrEmpty() }?.text
    } catch (t: Throwable) {
        fail(t)
        null
    }

    private fun fail(t: Throwable) {
        if (!broken) FiletLog.w("scan", "native QR reader unavailable, using the Java one: $t")
        broken = true
    }

    private val BINARIZERS by lazy {
        listOf(BarcodeReader.Binarizer.LOCAL_AVERAGE, BarcodeReader.Binarizer.GLOBAL_HISTOGRAM, BarcodeReader.Binarizer.FIXED_THRESHOLD)
    }

    /** A picture this small on its longest side is also tried at twice the size. */
    private const val UPSCALE_BELOW = 900
}
