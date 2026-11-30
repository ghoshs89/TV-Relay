package dev.relay.tv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.relay.tv.data.AudioCodec
import dev.relay.tv.data.DeviceCaps

/**
 * What this TV can play, for ranking other copies of a title (see `data/Sources.kt`). Asked once per process: the
 * decoders don't change, and the HDMI sink rarely does while Relay is open.
 */
@OptIn(UnstableApi::class)
object DeviceCapsProbe {
    @Volatile private var decoders: Triple<Boolean, Boolean, Boolean>? = null

    /** Download speed measured by the player this session, or null before anything has played. */
    @Volatile var measuredBandwidthBps: Long? = null

    fun caps(ctx: Context): DeviceCaps {
        val (dv, hevc, av1) = decoders ?: Triple(has(MimeTypes.VIDEO_DOLBY_VISION), has(MimeTypes.VIDEO_H265), has(MimeTypes.VIDEO_AV1))
            .also { decoders = it }
        val pass = HashSet<AudioCodec>()
        try {
            @Suppress("DEPRECATION")
            val ac = AudioCapabilities.getCapabilities(ctx)
            if (ac.supportsEncoding(C.ENCODING_AC3)) pass += AudioCodec.AC3
            if (ac.supportsEncoding(C.ENCODING_E_AC3) || ac.supportsEncoding(C.ENCODING_E_AC3_JOC)) pass += AudioCodec.EAC3
            if (ac.supportsEncoding(C.ENCODING_DTS)) pass += AudioCodec.DTS
            if (ac.supportsEncoding(C.ENCODING_DTS_HD)) pass += AudioCodec.DTS_HD
            if (ac.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) pass += AudioCodec.TRUEHD
        } catch (_: Exception) {
            // Unknown sink: Relay's FFmpeg decoder still covers these formats.
        }
        return DeviceCaps(dolbyVision = dv, hevc = hevc, av1 = av1, passthrough = pass, bandwidthBps = measuredBandwidthBps)
    }

    private fun has(mime: String): Boolean = try {
        MediaCodecUtil.getDecoderInfos(mime, false, false).isNotEmpty()
    } catch (_: Exception) {
        false
    }
}
