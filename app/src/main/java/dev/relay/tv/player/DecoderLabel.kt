package dev.relay.tv.player

/**
 * Names the decoders playing a stream, for the stream info shown when playback starts: the platform's
 * hardware or software decoder for the picture, and for the sound FFmpeg, the platform's decoder, or
 * the receiver itself when Dolby or DTS goes out undecoded. Pure, so it can be tested without a device.
 */
object DecoderLabel {
    enum class Kind { HARDWARE, SOFTWARE, UNKNOWN }

    /** Codecs a receiver can be sent undecoded ("passthrough"). */
    private val PASSTHROUGH = setOf("audio/ac3", "audio/eac3", "audio/eac3-joc", "audio/ac4", "audio/vnd.dts", "audio/vnd.dts.hd", "audio/true-hd")

    fun isFfmpeg(name: String): Boolean = name.lowercase().startsWith("ffmpeg")

    /**
     * Hardware or software from the decoder's name alone, for when Android can't say (before Android 10):
     * Google's own decoders and FFmpeg are software; other `OMX.` and `c2.` decoders come from the chip maker.
     */
    fun kindByName(name: String): Kind {
        val n = name.lowercase()
        return when {
            isFfmpeg(n) || n.startsWith("omx.google.") || n.startsWith("c2.android.") || ".sw." in n || n.endsWith(".sw") -> Kind.SOFTWARE
            n.startsWith("omx.") || n.startsWith("c2.") -> Kind.HARDWARE
            else -> Kind.UNKNOWN
        }
    }

    fun describe(name: String, kind: Kind): String {
        val label = if (isFfmpeg(name)) "FFmpeg " + name.substringAfterLast('-', "").ifBlank { "" } else name
        val how = when (if (isFfmpeg(name)) Kind.SOFTWARE else kind) {
            Kind.HARDWARE -> " (hardware)"
            Kind.SOFTWARE -> " (software)"
            Kind.UNKNOWN -> ""
        }
        return label.trim() + how
    }

    /**
     * The "Decoders: …" line, or null when nothing is known. [audioMime] tells passthrough apart: a
     * Dolby or DTS track with no audio decoder started goes to the receiver as it is.
     */
    fun line(video: String?, videoKind: Kind, audio: String?, audioKind: Kind, audioMime: String?): String? {
        val parts = mutableListOf<String>()
        if (video != null) parts += "video " + describe(video, videoKind)
        when {
            audio != null -> parts += "audio " + describe(audio, audioKind)
            audioMime != null && audioMime.lowercase() in PASSTHROUGH -> parts += "audio passthrough to receiver"
        }
        return if (parts.isEmpty()) null else "Decoders: " + parts.joinToString("  ·  ")
    }
}
