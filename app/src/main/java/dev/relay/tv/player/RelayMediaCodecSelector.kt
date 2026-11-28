package dev.relay.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/** The decoder choices, apart from Media3 so they can be tested. */
object DecoderChoice {
    const val DV_AUTO = "auto"
    const val DV_HEVC = "hevc"
    const val DV_OFF = "off"

    /**
     * Which decoder types to ask for a Dolby Vision stream: its own; HEVC (the HDR10 base layer) when
     * there is no Dolby Vision decoder (auto); or HEVC first, for TVs whose Dolby Vision decoder fails (hevc).
     */
    fun dolbyVisionMimes(mode: String, hasDolbyVisionDecoder: Boolean): List<String> = when (mode) {
        DV_HEVC -> listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_DOLBY_VISION)
        DV_OFF -> listOf(MimeTypes.VIDEO_DOLBY_VISION)
        else -> if (hasDolbyVisionDecoder) listOf(MimeTypes.VIDEO_DOLBY_VISION) else listOf(MimeTypes.VIDEO_H265)
    }

    /** Hardware decoders before software-only ones, otherwise in the order Android gave. */
    fun <T> hardwareFirst(list: List<T>, isHardware: (T) -> Boolean): List<T> =
        list.withIndex().sortedWith(compareBy({ if (isHardware(it.value)) 0 else 1 }, { it.index })).map { it.value }
}

/**
 * Media3 decoder lookup with two changes: hardware decoders always come first (so a 4K stream never
 * lands on a slow software decoder by accident), and Dolby Vision can fall back to HEVC (see [DecoderChoice]).
 */
@OptIn(UnstableApi::class)
class RelayMediaCodecSelector(private val dvMode: String) : MediaCodecSelector {
    private val base = MediaCodecSelector.DEFAULT

    override fun getDecoderInfos(mimeType: String, requiresSecureDecoder: Boolean, requiresTunnelingDecoder: Boolean): List<MediaCodecInfo> {
        val infos = if (mimeType == MimeTypes.VIDEO_DOLBY_VISION) {
            val own = base.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            DecoderChoice.dolbyVisionMimes(dvMode, own.isNotEmpty()).flatMap { m ->
                if (m == mimeType) own else base.getDecoderInfos(m, requiresSecureDecoder, requiresTunnelingDecoder)
            }.distinctBy { it.name }
        } else {
            base.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        }
        return DecoderChoice.hardwareFirst(infos) { it.hardwareAccelerated && !it.softwareOnly }
    }
}
