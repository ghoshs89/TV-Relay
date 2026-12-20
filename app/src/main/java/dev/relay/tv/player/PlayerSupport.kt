package dev.relay.tv.player

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import dev.relay.tv.data.AppLog
import kotlin.math.abs
import kotlin.math.roundToInt

/** Settings → Advanced playback → Match TV refresh rate. */
object FrameRateMode {
    const val OFF = "off"
    const val SEAMLESS = "seamless"
    const val ALWAYS = "always"

    /** The screen's choice; before it existed, the old on/off setting meant always or seamless. */
    fun of(s: dev.relay.tv.data.Settings): String = when (s.frameRateMode) {
        OFF, SEAMLESS, ALWAYS -> s.frameRateMode
        else -> if (s.matchFrameRate) ALWAYS else SEAMLESS
    }

    fun next(mode: String): String = when (mode) {
        OFF -> SEAMLESS
        SEAMLESS -> ALWAYS
        else -> OFF
    }

    fun label(mode: String): String = when (mode) {
        OFF -> "Off"
        SEAMLESS -> "Seamless only (no blank screen)"
        else -> "Always (switch display mode)"
    }
}

/** How decoded sound leaves the player (Settings → Advanced playback → Audio output). */
object AudioOutput {
    /** Dolby and DTS go to a receiver that takes them; otherwise the TV decodes (FFmpeg only when it can't). */
    const val AUTO = "auto"
    /** Relay's own decoders (FFmpeg) first, for TVs whose built-in AC3/DTS decoding is broken. */
    const val FFMPEG = "ffmpeg"
    /** Decoded and mixed down to two channels, for speakers and sound bars that drop surround channels. */
    const val STEREO = "stereo"

    fun extensionMode(mode: String): Int =
        if (mode == FFMPEG || mode == STEREO) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
        else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
}

/**
 * Renderers with Relay's audio choices: an optional lip-sync offset (the audio clock drives video
 * timing, so reporting the audio position [audioDelayMs] earlier makes video wait for sound that arrives
 * late; a negative value does the opposite), volume boost and night mode ([BoostNightProcessor]), a
 * stereo mix-down ([StereoDownmix]) and the decoder order ([RelayMediaCodecSelector]).
 */
@OptIn(UnstableApi::class)
class RelayRenderersFactory(
    context: Context,
    private val audioDelayMs: Int,
    private val audioOutput: String = AudioOutput.AUTO,
    private val boostDb: Int = 0,
    private val nightMode: Boolean = false,
    dvMode: String = DecoderChoice.DV_AUTO,
) : io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory(context) {
    init {
        setMediaCodecSelector(RelayMediaCodecSelector(dvMode))
    }

    /**
     * Software video decoders (FFmpeg: H.264, HEVC, MPEG-2, VP8, VP9) only ever come after the device's own: a copy
     * the TV can't decode itself still plays, but "Relay's decoders first" (an audio setting, which shares this
     * mode) never puts a 4K picture on a slow software decoder.
     */
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: android.os.Handler,
        eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
    ) {
        val videoMode = if (extensionRendererMode == EXTENSION_RENDERER_MODE_OFF) EXTENSION_RENDERER_MODE_OFF else EXTENSION_RENDERER_MODE_ON
        super.buildVideoRenderers(context, videoMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
        // FFmpeg says "handled" for any picture size, which beats the device decoder's "beyond its stated limits"
        // (common for 4K cinema crops, high HEVC levels and H.264 High 10 that TVs play fine): Media3 would pick
        // software decoding for 4K. Above 1080p it now says "beyond limits" too, so the device decoder (listed
        // first) wins; a format the device can't decode at all still falls back to FFmpeg.
        for (i in out.indices) {
            val r = out[i]
            if (r is io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer) out[i] = SoftwareVideoCapped(r)
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink? {
        val stereo = audioOutput == AudioOutput.STEREO
        val dsp = boostDb != 0 || nightMode
        val sink = if (!stereo && !dsp) {
            super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams) ?: return null
        } else {
            val processors = buildList<androidx.media3.common.audio.AudioProcessor> {
                if (stereo) add(StereoDownmix.processor())
                if (dsp) add(BoostNightProcessor(boostDb, nightMode))
            }
            val b = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                // The processors work on 16-bit sound; float output would skip them.
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(processors.toTypedArray())
            // Stereo: never pass Dolby or DTS through; decode and mix down instead.
            @Suppress("DEPRECATION")
            if (stereo) b.setAudioCapabilities(androidx.media3.exoplayer.audio.AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
            b.build()
        }
        return if (audioDelayMs == 0) sink else DelayedAudioSink(sink, audioDelayMs * 1000L)
    }
}

@OptIn(UnstableApi::class)
private class DelayedAudioSink(sink: AudioSink, private val delayUs: Long) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val p = super.getCurrentPositionUs(sourceEnded)
        return if (p == AudioSink.CURRENT_POSITION_NOT_SET) p else (p - delayUs).coerceAtLeast(0L)
    }
}

/**
 * Switches the TV's output refresh rate to a whole multiple of the video's frame rate
 * (23.976 fps -> 23.976 Hz, 25 -> 50 Hz) at the same resolution, and restores it on exit.
 * The screen may blank for a second while the TV changes mode, as with any player doing this.
 */
class FrameRateMatcher(private val activity: Activity) {
    private var changed = false
    private var lastFps = 0f

    fun match(fps: Float) {
        if (fps <= 1f || abs(fps - lastFps) < 0.01f) return
        lastFps = fps
        val display = currentDisplay() ?: return
        val cur = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .mapNotNull { m ->
                val ratio = m.refreshRate / fps
                val whole = ratio.roundToInt()
                val err = abs(ratio - whole)
                if (whole >= 1 && err < 0.01f * whole) Triple(m, whole, err) else null
            }
            .sortedWith(compareBy({ it.second }, { it.third }))
            .firstOrNull()?.first
        if (best == null) {
            AppLog.d("Player", "No display mode matches %.3f fps".format(fps))
            return
        }
        if (best.modeId == cur.modeId) return
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = best.modeId
        activity.window.attributes = lp
        changed = true
        AppLog.i("Player", "Refresh rate %.3f Hz for %.3f fps".format(best.refreshRate, fps))
    }

    fun restore() {
        if (!changed) return
        val lp = activity.window.attributes
        lp.preferredDisplayModeId = 0
        activity.window.attributes = lp
        changed = false
        lastFps = 0f
    }

    private fun currentDisplay(): Display? =
        if (Build.VERSION.SDK_INT >= 30) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }
}

/** One or two short lines describing what's actually playing. */
@OptIn(UnstableApi::class)
object StreamInfo {
    fun describe(video: Format?, audio: Format?, networkBps: Long): String {
        val v = mutableListOf<String>()
        if (video != null && video.height > 0) {
            val h = video.height
            v += when {
                h >= 2100 -> "4K"
                h >= 1400 -> "1440p"
                h >= 1000 -> "1080p"
                h >= 700 -> "720p"
                else -> "${h}p"
            } + " (${video.width}×$h)"
            v += hdr(video)
            codec(video.sampleMimeType)?.let { v += it }
            if (video.frameRate > 0f) v += "%.3g fps".format(video.frameRate)
            if (video.bitrate > 0) v += "%.1f Mbps".format(video.bitrate / 1_000_000f)
        }
        val a = mutableListOf<String>()
        if (audio != null) {
            audioCodec(audio.sampleMimeType)?.let { a += it }
            if (audio.channelCount > 0) {
                a += when (audio.channelCount) {
                    1 -> "mono"
                    2 -> "stereo"
                    6 -> "5.1"
                    8 -> "7.1"
                    else -> "${audio.channelCount} ch"
                }
            }
            audio.language?.takeIf { it != "und" }?.let { a += it }
        }
        if (networkBps > 0) a += "network %.0f Mbps".format(networkBps / 1_000_000f)
        return listOf(v.joinToString("  ·  "), a.joinToString("  ·  ")).filter { it.isNotBlank() }.joinToString("\n")
    }

    internal fun hdr(f: Format): String = when {
        f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
        else -> "SDR"
    }

    internal fun codec(mime: String?): String? = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
        MimeTypes.VIDEO_DOLBY_VISION -> "HEVC"
        null -> null
        else -> mime.substringAfter('/').uppercase()
    }

    internal fun audioCodec(mime: String?): String? = when (mime) {
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
        MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
        MimeTypes.AUDIO_AC4 -> "AC-4"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG audio"
        MimeTypes.AUDIO_OPUS -> "Opus"
        null -> null
        else -> mime.substringAfter('/').uppercase()
    }
}

/**
 * A size that was chosen in pixels on a 1080p TV (where one dp is two pixels), as pixels on this screen.
 * On a TV it gives back the same number; on a phone, whose screen packs more pixels into the same space,
 * margins and padding keep their size instead of shrinking.
 */
fun android.content.Context.tvPx(px: Int): Int = Math.round(px * resources.displayMetrics.density / 2f)

/**
 * What the player reads from. Web addresses (http and https) go through [http], with a source's scoped headers
 * added where [headersFor] gives some; file addresses (a finished download) are read from the device's storage.
 * Without the file part, OkHttp can't open a `file:` address, so a downloaded film would quietly stream from the
 * provider instead, and fail with no connection.
 */
@OptIn(UnstableApi::class)
object PlaybackSources {
    fun factory(
        context: Context, http: DataSource.Factory, headersFor: ((String) -> Map<String, String>)?,
        downloads: SmbPlayback? = null,
    ): DataSource.Factory {
        val web = if (headersFor == null) http else ResolvingDataSource.Factory(http) { spec ->
            val headers = headersFor(spec.uri.toString())
            if (headers.isEmpty()) spec else spec.withAdditionalHeaders(headers)
        }
        val openReader = downloads?.let { it::open }
        val routed = DataSource.Factory { SmbRoutingSource(web.createDataSource(), openReader) }
        return DefaultDataSource.Factory(context.applicationContext, routed)
    }

    /** True for an address on this device's own storage. */
    fun isLocal(url: String?): Boolean = url != null && (url.startsWith("relay-smb:") || url.startsWith("file:", ignoreCase = true) || url.startsWith("content:", ignoreCase = true))
}


/** Picture sizes Relay's software (FFmpeg) video decoder is offered for; see [RelayRenderersFactory.buildVideoRenderers]. */
object SoftwareVideoCap {
    const val MAX_WIDTH = 1920
    const val MAX_HEIGHT = 1088

    /** Larger than 1080p in either direction (portrait video too); an unknown size isn't. */
    fun exceeds(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val long = maxOf(width, height)
        val short = minOf(width, height)
        return long > MAX_WIDTH || short > MAX_HEIGHT
    }

    /** [support] with its format part lowered to "exceeds capabilities" when it said "handled" for a picture over 1080p. */
    @OptIn(UnstableApi::class)
    fun cap(support: Int, width: Int, height: Int): Int {
        if (!exceeds(width, height)) return support
        if (androidx.media3.exoplayer.RendererCapabilities.getFormatSupport(support) != androidx.media3.common.C.FORMAT_HANDLED) return support
        return androidx.media3.exoplayer.RendererCapabilities.create(
            androidx.media3.common.C.FORMAT_EXCEEDS_CAPABILITIES,
            androidx.media3.exoplayer.RendererCapabilities.getAdaptiveSupport(support),
            androidx.media3.exoplayer.RendererCapabilities.getTunnelingSupport(support),
        )
    }
}

/** The FFmpeg video renderer, reporting pictures over 1080p as beyond its limits (see [SoftwareVideoCap]). */
@OptIn(UnstableApi::class)
private class SoftwareVideoCapped(inner: androidx.media3.exoplayer.Renderer) : androidx.media3.exoplayer.ForwardingRenderer(inner) {
    private val innerCaps = inner.capabilities
    private val caps = object : androidx.media3.exoplayer.RendererCapabilities {
        override fun getName(): String = innerCaps.name
        override fun getTrackType(): Int = innerCaps.trackType
        override fun supportsFormat(format: androidx.media3.common.Format): Int =
            SoftwareVideoCap.cap(innerCaps.supportsFormat(format), format.width, format.height)
        override fun supportsMixedMimeTypeAdaptation(): Int = innerCaps.supportsMixedMimeTypeAdaptation()
        override fun setListener(listener: androidx.media3.exoplayer.RendererCapabilities.Listener) = innerCaps.setListener(listener)
        override fun clearListener() = innerCaps.clearListener()
    }

    override fun getCapabilities(): androidx.media3.exoplayer.RendererCapabilities = caps
}
