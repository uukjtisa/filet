package dev.niccc2007.filet.stage

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.TextureView
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.handlers.VideoEngine

/**
 * How many videos this phone decodes at once: the fewest instances any of its hardware H.264 and
 * H.265 decoders allows, between two and six. Read once per system build and kept, because the
 * answer is the phone's and only a system update changes it. See [StageRules.decoderLimit].
 */
internal object StageLimit {
    /** "<build fingerprint>|<limit>". Never exported: it is this phone's decoders. */
    const val KEY_LIMIT = "stage.decoderLimit"

    fun of(prefs: Prefs): Int {
        val build = Build.FINGERPRINT.orEmpty()
        prefs.getString(KEY_LIMIT)?.let { kept ->
            val n = kept.substringAfterLast('|').toIntOrNull()
            if (kept.substringBeforeLast('|') == build && n != null) return n
        }
        val n = StageRules.decoderLimit(instances())
        prefs.putString(KEY_LIMIT, "$build|$n")
        return n
    }

    // how many videos can this phone take before it dies
    private fun instances(): List<Int> = runCatching {
        val out = ArrayList<Int>()
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder || !hardware(info)) continue
            for (type in info.supportedTypes) {
                if (!type.equals("video/avc", ignoreCase = true) && !type.equals("video/hevc", ignoreCase = true)) continue
                runCatching { out += info.getCapabilitiesForType(type).maxSupportedInstances }
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun hardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated && !info.isAlias
        else !info.name.startsWith("OMX.google.", ignoreCase = true) && !info.name.startsWith("c2.android.", ignoreCase = true)
}

/**
 * The engines behind the open Stage's video tiles, and what each tile was last doing. One per
 * open Stage, made and dropped with its screen.
 *
 * A tile holds an engine only while [StageRules.budget] lets it play. When it has to stop, its
 * last frame is kept as a picture and its engine is released at once, rather than after a grace:
 * a decoder still held past the limit is exactly what makes the next video fail to start.
 */
internal class StagePlayers {

    /** Live engines, by tile id. */
    val engines = HashMap<String, VideoEngine>()

    /** When each tile was last touched, for which videos wait when there are too many. */
    val lastTouched = mutableStateMapOf<String, Long>()

    /** The last frame of a video that had to stop, shown until it plays again. */
    val frames = mutableStateMapOf<String, ImageBitmap>()

    /** Where a video had got to when its engine was released. */
    val positions = HashMap<String, Long>()

    /** How long each video and song is, from its engine. */
    val durations = mutableStateMapOf<String, Long>()

    /** Moves [id] to [ms]: its engine when it has one, else where it starts next time. */
    fun seek(id: String, ms: Long) {
        val e = engines[id]
        if (e != null) runCatching { e.seekNear(ms) } else positions[id] = ms
    }

    /** Every video and song back to its start, as Restart together and Stop all ask. */
    fun rewindAll() {
        // everybody back to the start
        for (e in engines.values) runCatching { e.seekExactly(0L) }
        positions.clear()
        frames.clear()
    }

    fun touch(id: String) {
        lastTouched[id] = System.currentTimeMillis()
    }

    /** Where [id] is now: its live engine's position, else where it stopped. */
    fun position(id: String): Long? = engines[id]?.position ?: positions[id]

    /** Keeps the frame on screen and the position, then lets the decoder go. On the main thread. */
    fun release(id: String, view: TextureView?) {
        val engine = engines.remove(id) ?: return
        engine.position?.let { positions[id] = it }
        view?.takeIf { it.isAvailable && it.width > 0 && it.height > 0 }?.let { v ->
            val scale = minOf(1f, FRAME_EDGE / maxOf(v.width, v.height).toFloat())
            runCatching { v.getBitmap((v.width * scale).toInt().coerceAtLeast(1), (v.height * scale).toInt().coerceAtLeast(1)) }
                .getOrNull()?.let { frames[id] = it.asImageBitmap() }
        }
        runCatching { engine.release() }
    }

    /** Every engine let go, as the Stage is left. Positions are kept for the save that follows. */
    fun releaseAll() {
        for ((id, e) in engines) {
            e.position?.let { positions[id] = it }
            runCatching { e.release() }
        }
        engines.clear()
    }

    private companion object {
        /** The longest edge a kept frame is held at: a tile's picture, not the video's. */
        const val FRAME_EDGE = 640f
    }
}
