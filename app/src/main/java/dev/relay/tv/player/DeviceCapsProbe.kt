package dev.relay.tv.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import dev.relay.tv.data.AudioCodec
import dev.relay.tv.data.DeviceCaps
import dev.relay.tv.data.Hdr
import dev.relay.tv.data.ScreenHdr

/**
 * What this device can play, for ranking other copies of a title (see `data/Sources.kt`) and for Settings →
 * "What this device can play". Decoders are asked once per process (they don't change); the screen's HDR types and
 * the audio route are asked each time, since an HDMI receiver can be switched on while Relay is open.
 */
@OptIn(UnstableApi::class)
object DeviceCapsProbe {
    @Volatile private var decoders: Triple<Boolean, Boolean, Boolean>? = null

    /** Download speed measured by the player this session, or null before anything has played. */
    @Volatile var measuredBandwidthBps: Long? = null

    fun caps(ctx: Context): DeviceCaps {
        val (dv, hevc, av1) = decoders ?: Triple(has(MimeTypes.VIDEO_DOLBY_VISION), has(MimeTypes.VIDEO_H265), has(MimeTypes.VIDEO_AV1))
            .also { decoders = it }
        val audio = audio(ctx)
        return DeviceCaps(
            dolbyVision = dv, hevc = hevc, av1 = av1,
            passthrough = audio.first, bandwidthBps = measuredBandwidthBps,
            screenHdr = screenHdr(ctx), atmosPassthrough = audio.second,
        )
    }

    /**
     * Formats the TV or receiver takes as they are, and whether Atmos (E-AC3 JOC) does, on the route sound takes
     * now (Media3's route-aware check: TV speakers, HDMI, HDMI ARC/eARC).
     */
    private fun audio(ctx: Context): Pair<Set<AudioCodec>, Boolean> {
        val pass = HashSet<AudioCodec>()
        var atmos = false
        try {
            val ac = AudioCapabilities.getCapabilities(ctx, AudioAttributes.DEFAULT, null)
            if (ac.supportsEncoding(C.ENCODING_AC3)) pass += AudioCodec.AC3
            if (ac.supportsEncoding(C.ENCODING_E_AC3) || ac.supportsEncoding(C.ENCODING_E_AC3_JOC)) pass += AudioCodec.EAC3
            atmos = ac.supportsEncoding(C.ENCODING_E_AC3_JOC)
            if (ac.supportsEncoding(C.ENCODING_DTS)) pass += AudioCodec.DTS
            if (ac.supportsEncoding(C.ENCODING_DTS_HD)) pass += AudioCodec.DTS_HD
            if (ac.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) pass += AudioCodec.TRUEHD
        } catch (_: Exception) {
            // Unknown route: Relay's FFmpeg decoder still covers these formats.
        }
        return pass to atmos
    }

    /**
     * HDR types the screen shows, or null when Android doesn't say. Android has three places for this and TVs fill
     * different ones: the display's HDR capabilities (empty on some TVs), the current mode's types (API 34; empty
     * when the menus run in an SDR mode) and every other mode's types. Relay takes all of them together. When all
     * are empty it is treated as unknown, not as an SDR screen, so HDR copies are never ranked down on a guess.
     */
    fun screenHdr(ctx: Context): Set<Hdr>? = ScreenHdr.merge(rawHdr(ctx)?.all())

    /** What Android reports about the screen's HDR, per place, for the log. */
    class RawHdr(val caps: List<Int>?, val mode: List<Int>?, val otherModes: List<Int>?, val isHdr: Boolean?) {
        fun all(): List<Int>? = if (caps == null && mode == null && otherModes == null) null
        else caps.orEmpty() + mode.orEmpty() + otherModes.orEmpty()
        override fun toString() = "caps ${caps ?: "-"}, mode ${mode ?: "-"}, other modes ${otherModes ?: "-"}, isHdr ${isHdr ?: "-"}"
    }

    fun rawHdr(ctx: Context): RawHdr? = try {
        val display = (ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display == null) null else RawHdr(
            caps = runCatching { legacyHdrTypes(display)?.toList() }.getOrNull(),
            mode = if (Build.VERSION.SDK_INT >= 34) runCatching { display.mode.supportedHdrTypes.toList() }.getOrNull() else null,
            otherModes = if (Build.VERSION.SDK_INT >= 34) runCatching {
                display.supportedModes.flatMap { it.supportedHdrTypes.toList() }.distinct()
            }.getOrNull() else null,
            isHdr = if (Build.VERSION.SDK_INT >= 26) runCatching { display.isHdr }.getOrNull() else null,
        )
    } catch (_: Exception) {
        null
    }

    @Suppress("DEPRECATION")
    private fun legacyHdrTypes(display: Display): IntArray? = display.hdrCapabilities?.supportedHdrTypes

    /** HDR the hardware video decoders take (from their profiles), whatever the screen does with it. */
    fun decoderHdr(): Set<Hdr> = try {
        val out = LinkedHashSet<Hdr>()
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder || (Build.VERSION.SDK_INT >= 29 && !info.isHardwareAccelerated)) continue
            for (type in info.supportedTypes) {
                val profiles = runCatching { info.getCapabilitiesForType(type).profileLevels.map { it.profile } }.getOrNull() ?: continue
                when {
                    type.equals(MimeTypes.VIDEO_DOLBY_VISION, true) -> out += Hdr.DOLBY_VISION
                    type.equals(MimeTypes.VIDEO_H265, true) -> {
                        if (MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 in profiles) out += Hdr.HDR10
                        if (Build.VERSION.SDK_INT >= 29 && MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus in profiles) out += Hdr.HDR10_PLUS
                    }
                    type.equals(MimeTypes.VIDEO_VP9, true) ->
                        if (MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR in profiles) out += Hdr.HDR10
                    type.equals(MimeTypes.VIDEO_AV1, true) ->
                        if (Build.VERSION.SDK_INT >= 29 && MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 in profiles) out += Hdr.HDR10
                }
            }
        }
        out
    } catch (_: Exception) {
        emptySet()
    }

        /** One video format's decoders: hardware (with the tallest picture it takes) and Relay's own software one. */
    data class VideoSupport(val name: String, val hardwareHeight: Int?, val software: Boolean)

    private val VIDEO = listOf(
        Triple("H.264", MimeTypes.VIDEO_H264, true),
        Triple("HEVC (H.265)", MimeTypes.VIDEO_H265, true),
        Triple("AV1", MimeTypes.VIDEO_AV1, false),
        Triple("VP9", MimeTypes.VIDEO_VP9, true),
        Triple("Dolby Vision", MimeTypes.VIDEO_DOLBY_VISION, false),
        Triple("MPEG-2", MimeTypes.VIDEO_MPEG2, true),
    )

    fun video(): List<VideoSupport> {
        val infos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        } catch (_: Exception) {
            emptyList()
        }
        return VIDEO.map { (name, mime, soft) ->
            val hw = infos.filter { info ->
                info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                    (Build.VERSION.SDK_INT < 29 || info.isHardwareAccelerated)
            }
            val height = hw.mapNotNull { info ->
                runCatching { info.getCapabilitiesForType(mime).videoCapabilities?.supportedHeights?.upper }.getOrNull()
            }.maxOrNull()
            VideoSupport(name, if (hw.isEmpty()) null else height ?: 0, soft)
        }
    }

    /** Where sound goes now: "HDMI ARC", "TV speakers"… */
    fun audioRoute(ctx: Context): String = try {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        when {
            AudioDeviceInfo.TYPE_HDMI_EARC in outs -> "HDMI eARC"
            AudioDeviceInfo.TYPE_HDMI_ARC in outs -> "HDMI ARC"
            AudioDeviceInfo.TYPE_HDMI in outs -> "HDMI"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in outs -> "Bluetooth"
            AudioDeviceInfo.TYPE_USB_DEVICE in outs || AudioDeviceInfo.TYPE_USB_HEADSET in outs -> "USB audio"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES in outs -> "Headphones"
            else -> "Built-in speakers"
        }
    } catch (_: Exception) {
        "Unknown"
    }

    /** The report for Settings and the log, in plain words, row by row. */
    fun report(ctx: Context): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        for (v in video()) {
            val hw = v.hardwareHeight?.let { h -> if (h >= 2160) "Hardware, up to 4K" else if (h > 0) "Hardware, up to ${h}p" else "Hardware" }
            rows += v.name to when {
                hw != null -> hw
                v.software -> "Relay's software decoder, up to 1080p"
                else -> "Not supported"
            }
        }
        val screen = screenHdr(ctx)
        rows += "Screen HDR" to when (screen) {
            null -> "Not reported by Android (HDR copies are ranked as usual)"
            else -> ScreenHdr.names(screen)
        }
        rows += "Decoders take" to decoderHdr().let { if (it.isEmpty()) "SDR only" else ScreenHdr.names(it) }
        val (pass, atmos) = audio(ctx)
        rows += "Sound goes to" to audioRoute(ctx)
        val names = listOf(
            AudioCodec.AC3 to "Dolby Digital", AudioCodec.EAC3 to "Dolby Digital Plus", AudioCodec.TRUEHD to "Dolby TrueHD",
            AudioCodec.DTS to "DTS", AudioCodec.DTS_HD to "DTS-HD",
        )
        val sent = names.filter { it.first in pass }.map { it.second } + listOfNotNull("Dolby Atmos".takeIf { atmos })
        rows += "Passed through untouched" to sent.ifEmpty { listOf("None: Relay decodes surround sound itself") }.joinToString(", ")
        rows += "Relay decodes itself" to "Dolby Digital (Plus), TrueHD, DTS, DTS-HD, Opus, FLAC"
        return rows
    }

    private fun has(mime: String): Boolean = try {
        MediaCodecUtil.getDecoderInfos(mime, false, false).isNotEmpty()
    } catch (_: Exception) {
        false
    }
}
