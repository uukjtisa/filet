package dev.niccc2007.filet.handlers

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceView
import android.widget.VideoView

/**
 * What the video viewer asks of whatever plays the video, and nothing more.
 *
 * ## Why there is a seam here
 *
 * The viewer plays through `VideoView`, which plays through `MediaPlayer`, which picks its own
 * decoder and cannot be told otherwise. A file past what the hardware decoder declares - the
 * 2160 x 3402, 60 fps one - plays its sound over a black picture, while the phone's gallery
 * plays it, because the gallery chooses its decoder itself. Media3 can: decoder fallback, and a
 * decoder allowed past its declared limits. It comes in steps, and this is the first: the
 * viewer talks to this interface, today's player sits behind it, and nothing changes.
 *
 * ## Why exactly these
 *
 * It is as wide as the viewer's use of the player, and no wider: what it calls today, read off
 * the screen, so a second engine has a short and complete list to meet. The picture is a
 * [SurfaceView] in both, because three things read it as one - the window picture-in-picture
 * grows from, the still Back leaves behind (`captureStill`), and the frame-step log's print of
 * the picture (`surfacePrint`).
 *
 * Speed can be refused: a rate the phone will not resample is its ceiling, and the sheet backs
 * off to it (see the screen). The engine says so rather than throwing.
 */
internal interface VideoEngine {

    /**
     * Where the picture is drawn: a `SurfaceView`, which costs least for one video over the whole
     * screen, or a `TextureView`, which turns, scales and clips with the layout it is in.
     *
     * Decision: the video player keeps [SURFACE]; Stage asks for [TEXTURE]. A `SurfaceView` is a
     * layer of its own behind the window, so a tile that is turned or zoomed on a Stage would draw
     * its picture unturned and in the wrong place.
     */
    enum class Output { SURFACE, TEXTURE }

    /** The picture's view, to be placed on screen, whichever [Output] it was made with. */
    val picture: android.view.View

    /**
     * The picture as a `SurfaceView`, for the three readers that need one: picture-in-picture's
     * window, the still Back leaves behind, and the frame-step log's print. Null for an engine
     * made with [Output.TEXTURE].
     */
    val surface: SurfaceView?

    /** Fill the view, cropping the picture, rather than fit it with bars. Only a texture can. */
    fun setFill(on: Boolean) {}

    /** Where it is now in ms, or null when it cannot say: not prepared yet, or released. */
    val position: Long?

    /** How much is buffered ahead, as a percentage of the whole. */
    val bufferPercent: Int

    /** Whether it starts over at the end rather than completing. */
    var looping: Boolean

    fun start()
    fun pause()

    /** To [ms] itself, not the keyframe before it. [Events.onSeekDone] when it has landed. */
    fun seekExactly(ms: Long)

    /**
     * To the keyframe nearest [ms], when one is close: a skip or a let-go scrub, where landing at
     * once matters more than the exact frame. Exact where the engine cannot do otherwise.
     */
    fun seekNear(ms: Long) = seekExactly(ms)

    /** Whether FFmpeg is the one drawing the picture now, so stepping down to it would change nothing. */
    val pictureByFfmpeg: Boolean get() = false

    /** Each side's volume, 0 to 1: the level, the mute and 8D's sweep all arrive here. */
    fun setVolume(left: Float, right: Float)

    /**
     * Speed and pitch together: true when set, false when the engine refused the pair, null
     * before it is prepared, when there is nothing to set them on yet.
     */
    fun setSpeed(speed: Float, pitch: Float): Boolean?

    /** Let the decoder and the file go. The engine is not used again. */
    fun release()

    /**
     * What the Playback stats readout shows, read now: the decoder, the format, and running
     * counts of frames shown and dropped. Null where the engine cannot say. On the main thread,
     * about once a second while the readout is up. See [PlaybackStats].
     */
    fun stats(): PlaybackStats.Snapshot? = null

    /** What a prepare found. One per prepare: a prepare is a new player on the session. */
    data class Prepared(
        val width: Int,
        val height: Int,
        val durationMs: Long,
        /** For the video player's own sound - effects are linked to a session. */
        val audioSessionId: Int,
        /** Whether there is a picture to wait for at all. See `PictureWatch`. */
        val hasVideoTrack: Boolean,
    )

    /** What the engine tells the viewer. On the main thread. */
    interface Events {
        fun onPrepared(prepared: Prepared)

        /** The end, reached with looping off. */
        fun onCompletion()

        /** It cannot play: the platform's own codes, for the message. */
        fun onError(what: Int, extra: Int)

        /** The first frame of the picture is on the screen. */
        fun onFirstFrame()

        /** The last seek has landed. */
        fun onSeekDone()

        /**
         * Playback is waiting for data ([waiting] true) or has it again. Streamed files only in
         * practice: a local file never runs dry. Defaulted, so an engine that cannot tell is
         * simply never shown as waiting.
         */
        fun onBuffering(waiting: Boolean) {}

        /**
         * Frames are being dropped steadily: the phone cannot decode this file as fast as it
         * plays. Said once per engine. Defaulted, so an engine that cannot count is never heavy.
         */
        fun onHeavy() {}
    }
}

/**
 * Today's player behind [VideoEngine]: a `VideoView` and the `MediaPlayer` inside it.
 *
 * Moved here whole from the screen, in the same order, so nothing it did changes - including
 * the two things the screen relied on it for:
 *
 * - It asks for no audio focus of its own. `VideoView` asks every time it opens a URI and asks
 *   with no listener, so nothing it lost would ever pause it; the screen asks instead, through
 *   `VideoFocus`. Set before the URI, which is where it would ask.
 * - The exact seek. `VideoView.seekTo(int)` goes to the keyframe BEHIND the target, so a stream
 *   with a keyframe every five seconds turned a drag to 12.5 s into a jump to 10 s. The player
 *   has taken a mode since API 26, which is where this app starts, so `SEEK_CLOSEST` is asked
 *   for, and the view's own seek is only the fallback.
 */
internal class VideoViewEngine(context: Context, uri: Uri, events: VideoEngine.Events) : VideoEngine {

    private val view = VideoView(context)
    private var player: MediaPlayer? = null

    init {
        view.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
        view.setVideoURI(uri)
        // No setMediaController: the viewer draws its own chrome.
        view.setOnPreparedListener { mp ->
            player = mp
            // VideoView sets no seek listener of its own, so this one is free.
            mp.setOnSeekCompleteListener { events.onSeekDone() }
            events.onPrepared(
                VideoEngine.Prepared(
                    width = mp.videoWidth,
                    height = mp.videoHeight,
                    durationMs = mp.duration.toLong().coerceAtLeast(0L),
                    audioSessionId = mp.audioSessionId,
                    hasVideoTrack = VideoDecode.hasVideoTrack(mp),
                ),
            )
        }
        view.setOnCompletionListener { events.onCompletion() }
        view.setOnErrorListener { _, what, extra ->
            events.onError(what, extra)
            true
        }
        // One info listener, holding every code. Bug identified here: there were two, and a
        // VideoView keeps only the last one set, so the buffering half was silently replaced by
        // the first-frame half and the waiting spinner never showed on this engine. 701 is
        // "stopped for data", 702 "has it again"; returning false leaves VideoView's own handling
        // of the other codes untouched.
        view.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> events.onFirstFrame()
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> events.onBuffering(true)
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> events.onBuffering(false)
            }
            false
        }
    }

    override val surface: SurfaceView get() = view

    override val picture: android.view.View get() = view

    override val position: Long?
        get() = runCatching { player?.currentPosition?.toLong() }.getOrNull()

    override val bufferPercent: Int get() = view.bufferPercentage

    override var looping: Boolean
        get() = runCatching { player?.isLooping }.getOrNull() ?: false
        set(on) {
            runCatching { player?.isLooping = on }
        }

    override fun start() = view.start()

    override fun pause() = view.pause()

    override fun seekExactly(ms: Long) {
        val mp = player
        if (mp != null) {
            // closest frame. not that one. closer
            runCatching { mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }
                .onFailure { view.seekTo(ms.toInt()) }
        } else {
            view.seekTo(ms.toInt())
        }
    }

    override fun setVolume(left: Float, right: Float) {
        runCatching { player?.setVolume(left, right) }
    }

    override fun setSpeed(speed: Float, pitch: Float): Boolean? {
        val mp = player ?: return null
        // Refused rather than muted. Left to the default, a rate the phone cannot stretch the
        // sound to may be played in silence, which reads as the sound being lost; refused, it
        // reopens the player or finds the ceiling, as any refusal does. See SpeedRefusal.
        return runCatching {
            mp.playbackParams = mp.playbackParams.setSpeed(speed).setPitch(pitch)
                .setAudioFallbackMode(android.media.PlaybackParams.AUDIO_FALLBACK_MODE_FAIL)
        }.isSuccess
    }

    override fun release() {
        runCatching { view.stopPlayback() }
        player = null
    }

    /**
     * `MediaPlayer`'s own metrics: the decoder it chose and its frame counts, which is everything
     * needed to set the phone's player beside Filet's on the same file. No buffer figure: it
     * keeps none it will share.
     */
    override fun stats(): PlaybackStats.Snapshot? {
        val mp = player ?: return null
        // metrics, if it's in the mood
        val m = runCatching { mp.metrics }.getOrNull() ?: return null
        val codec = m.getString(MediaPlayer.MetricsConstants.CODEC_VIDEO)?.takeIf { it.isNotBlank() }
        return PlaybackStats.Snapshot(
            atMs = android.os.SystemClock.uptimeMillis(),
            pictureDecoder = codec,
            hardware = codec?.let { hardwareOf(it) },
            soundDecoder = m.getString(MediaPlayer.MetricsConstants.CODEC_AUDIO)?.takeIf { it.isNotBlank() },
            mime = m.getString(MediaPlayer.MetricsConstants.MIME_TYPE_VIDEO),
            width = m.getInt(MediaPlayer.MetricsConstants.WIDTH, mp.videoWidth),
            height = m.getInt(MediaPlayer.MetricsConstants.HEIGHT, mp.videoHeight),
            fps = 0f,
            bitrate = 0,
            shown = m.getInt(MediaPlayer.MetricsConstants.FRAMES, -1).takeIf { it >= 0 }?.toLong(),
            dropped = m.getInt(MediaPlayer.MetricsConstants.FRAMES_DROPPED, -1).takeIf { it >= 0 }?.toLong(),
            bufferedMs = null,
            speed = runCatching { mp.playbackParams.speed }.getOrNull() ?: 1f,
        )
    }
}

/**
 * Whether the decoder called [name] is hardware: asked of the phone where it can answer (Android
 * 10 and later), read from the name before that. See [PlaybackStats.softwareByName].
 */
internal fun hardwareOf(name: String): Boolean {
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val info = runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }
        }.getOrNull()
        if (info != null) return info.isHardwareAccelerated
    }
    return !PlaybackStats.softwareByName(name)
}

// ── the parity list ───────────────────────────────────────────────────────────────

/**
 * Everything the viewer does that a player behind it must keep doing.
 *
 * Written down as a check rather than remembered, because the step that makes Media3 the
 * default is the one that would lose a feature quietly: an engine that plays a file the old one
 * could not is an obvious win, and the speed sheet that no longer moves the pitch is found a week
 * later. Media3 became the default before passing every one (see [VideoParity.DEFAULT]), so the
 * list is now what is left to bring it level, with the phone's player a menu tap away meanwhile.
 */
internal enum class VideoFeature(val label: String) {
    SEEK("seek"),
    SPEED("speed"),
    FRAME_STEP("frame step"),
    DOUBLE_TAP_SKIP("double-tap skip"),
    SOUND_EFFECTS("the sound effects"),
    PAN_8D("8D pan"),
    RATE_EFFECTS("nightcore and vaporwave rate"),
    PICTURE_IN_PICTURE("picture-in-picture"),
    TAP_TO_PLAY_PREVIEW("the tap-to-play preview"),
    RESUME_POINTS("resume points"),
}

/** The players the viewer can run on. */
internal enum class EngineKind {
    /** `MediaPlayer`, in a `VideoView`. See [VideoViewEngine]. */
    PLATFORM,

    /** Media3's player, which chooses its own decoder. See [Media3Engine]. */
    MEDIA3,
}

internal object VideoParity {

    /**
     * The engine every video opens in until another is chosen: Filet's player.
     *
     * Decision: Media3 is the default before it passes every row below, because the phone's player
     * is the weaker of the two where it shows - it plays fewer formats, cannot hand the picture to
     * FFmpeg, and loads and seeks slower - and the rows it still misses are ones the player menu
     * answers. The phone's player is one tap away in that menu, at the same position, and the
     * choice is kept. The list stays: it is what is left to bring Filet's player level, and the
     * menu row under the phone's player is how it is reached meanwhile.
     */
    val DEFAULT = EngineKind.MEDIA3

    /**
     * Whether [engine] does [feature], as tested on a phone - not as hoped. Exhaustive, so a new
     * engine has to answer for every feature before it compiles.
     */
    fun passes(engine: EngineKind, feature: VideoFeature): Boolean = when (engine) {
        // The player all of them were built on.
        EngineKind.PLATFORM -> when (feature) {
            VideoFeature.SEEK, VideoFeature.SPEED, VideoFeature.FRAME_STEP,
            VideoFeature.DOUBLE_TAP_SKIP, VideoFeature.SOUND_EFFECTS, VideoFeature.PAN_8D,
            VideoFeature.RATE_EFFECTS, VideoFeature.PICTURE_IN_PICTURE,
            VideoFeature.TAP_TO_PLAY_PREVIEW, VideoFeature.RESUME_POINTS,
            -> true
        }
        // Nothing yet: each is true once it has been tried on a phone and holds. 8D pan is not
        // yet even in the code - this player has one volume for both sides, and the split goes
        // through an audio processor in its renderer chain - but it is a "not yet", not a "no".
        EngineKind.MEDIA3 -> when (feature) {
            VideoFeature.SEEK, VideoFeature.SPEED, VideoFeature.FRAME_STEP,
            VideoFeature.DOUBLE_TAP_SKIP, VideoFeature.SOUND_EFFECTS, VideoFeature.PAN_8D,
            VideoFeature.RATE_EFFECTS, VideoFeature.PICTURE_IN_PICTURE,
            VideoFeature.TAP_TO_PLAY_PREVIEW, VideoFeature.RESUME_POINTS,
            -> false
        }
    }

    /** What [engine] still lacks. */
    fun missing(engine: EngineKind): List<VideoFeature> = VideoFeature.entries.filterNot { passes(engine, it) }

    /** Only an engine that misses nothing may be the one every video opens in. */
    fun canBeDefault(engine: EngineKind): Boolean = missing(engine).isEmpty()
}

// ── which engine a video opens in ─────────────────────────────────────────────────

/**
 * Which engine a video opens in: the one chosen in the player menu or in Settings › Video, else
 * [VideoParity.DEFAULT]. Read in every build.
 *
 * The stored value is the debug-only Developer toggle's, kept under the same file and key, so a
 * debug build that had picked a player keeps it.
 */
internal object VideoEngines {
    private const val FILE = "filet.videoengine"
    private const val KEY = "engine"

    fun chosen(context: Context): EngineKind {
        val name = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        return EngineKind.entries.firstOrNull { it.name == name } ?: VideoParity.DEFAULT
    }

    fun choose(context: Context, kind: EngineKind) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, kind.name).apply()
    }

    /** The rung a video starts on: the chosen engine's. See [VideoLadder]. */
    fun firstRung(context: Context): VideoRung = VideoLadder.first(chosen(context))

    /**
     * The engine for one video on [rung]. On the main thread, where both players want to be made.
     * A [VideoEngine.Output.TEXTURE] engine is never the phone's own player, which draws only to a
     * `SurfaceView`: the platform rung is Filet's player for it.
     */
    fun open(
        context: Context,
        uri: Uri,
        events: VideoEngine.Events,
        rung: VideoRung,
        output: VideoEngine.Output = VideoEngine.Output.SURFACE,
    ): VideoEngine {
        dev.niccc2007.filet.log.FiletLog.i("video") { "opened on $rung" + if (output == VideoEngine.Output.TEXTURE) ", to a texture" else "" }
        return when (rung) {
            VideoRung.PLATFORM ->
                if (output == VideoEngine.Output.TEXTURE) Media3Engine(context, uri, events, forcePicture = false, output = output)
                else VideoViewEngine(context, uri, events)
            VideoRung.MEDIA3 -> Media3Engine(context, uri, events, forcePicture = false, output = output)
            VideoRung.FFMPEG -> Media3Engine(context, uri, events, forcePicture = true, output = output)
        }
    }
}
