package dev.relay.tv.data

/** Turns Android's HDR type numbers (Display.HdrCapabilities.HDR_TYPE_*) into Relay's [Hdr], kept pure for tests. */
object ScreenHdr {
    const val DOLBY_VISION = 1
    const val HDR10 = 2
    const val HLG = 3
    const val HDR10_PLUS = 4

    /** Every place's types together; null when Android reported nothing anywhere (unknown, not SDR). */
    fun merge(types: List<Int>?): Set<Hdr>? {
        val out = types.orEmpty().mapNotNull {
            when (it) {
                DOLBY_VISION -> Hdr.DOLBY_VISION
                HDR10 -> Hdr.HDR10
                HLG -> Hdr.HLG
                HDR10_PLUS -> Hdr.HDR10_PLUS
                else -> null
            }
        }.toSet()
        return out.ifEmpty { null }
    }

    fun names(set: Set<Hdr>): String =
        listOf(Hdr.DOLBY_VISION to "Dolby Vision", Hdr.HDR10_PLUS to "HDR10+", Hdr.HDR10 to "HDR10", Hdr.HLG to "HLG")
            .filter { it.first in set }.joinToString(", ") { it.second }
}
