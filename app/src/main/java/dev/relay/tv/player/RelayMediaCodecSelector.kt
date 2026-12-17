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
     * Which decoder types to ask for a Dolby Vision stream: its own; or HEVC first, for TVs whose Dolby
     * Vision decoder fails (hevc).
     *
     * On a TV without a Dolby Vision decoder (auto) nothing is substituted here. Media3 itself adds the HEVC
     * (or AVC) decoder for the profiles whose base layer is plain HDR10 or SDR (8.x, 4, 9), judged from the
     * stream's codec string. Profile 5 has no such base layer: an HEVC decoder shows it in pink and green, so
     * it must fail with a clear message instead.
     */
    fun dolbyVisionMimes(mode: String, hasDolbyVisionDecoder: Boolean): List<String> = when (mode) {
        DV_HEVC -> listOf(MimeTypes.VIDEO_H265, MimeTypes.VIDEO_DOLBY_VISION)
        else -> listOf(MimeTypes.VIDEO_DOLBY_VISION)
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
    private val logged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    override fun getDecoderInfos(mimeType: String, requiresSecureDecoder: Boolean, requiresTunnelingDecoder: Boolean): List<MediaCodecInfo> {
        val infos = if (mimeType == MimeTypes.VIDEO_DOLBY_VISION) {
            val own = base.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            DecoderChoice.dolbyVisionMimes(dvMode, own.isNotEmpty()).flatMap { m ->
                if (m == mimeType) own else base.getDecoderInfos(m, requiresSecureDecoder, requiresTunnelingDecoder)
            }.distinctBy { it.name }
        } else {
            base.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        }
        // Video only: Media3 orders some audio decoders on purpose (Google's raw decoder before vendors' ones,
        // which decode inconsistently; a faulty FLAC decoder last), and vendor audio decoders report hardware.
        if (!MimeTypes.isVideo(mimeType)) return infos
        val sorted = DecoderChoice.hardwareFirst(infos) { it.hardwareAccelerated && !it.softwareOnly }
        if (logged.add("$mimeType|$dvMode|$requiresSecureDecoder|$requiresTunnelingDecoder")) {
            val desc = sorted.joinToString(", ") {
                val hw = it.hardwareAccelerated && !it.softwareOnly
                "${it.name}(${if (hw) "hw" else "sw"})"
            }.ifBlank { "none" }
            dev.relay.tv.data.AppLog.i("Decoder", "Candidates for $mimeType (dv=$dvMode): $desc")
        }
        return sorted
    }
}
