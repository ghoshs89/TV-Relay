package dev.relay.tv.data

/**
 * Which quality badges a copy gets, as label IDs, in the order
 * they are drawn: resolution, source, HDR, audio, channels, IMAX. Pure so it can be tested.
 */
object QualityBadges {
    fun of(t: MediaTraits): List<String> = buildList {
        when (t.height) {
            2160 -> add("4k")
            1440 -> add("1440p")
            1080 -> add("1080p")
            720 -> add("720p")
            480 -> add("480p")
        }
        when (t.medium) {
            Medium.REMUX -> add("remux")
            Medium.BLURAY -> add("bluray")
            Medium.WEB_DL -> add("webdl")
            Medium.WEB_RIP -> add("webrip")
            Medium.HDTV -> add("hdtv")
            Medium.DVD_RIP -> add("dvdrip")
            Medium.DVD_SCR -> add("dvdscr")
            Medium.CAM -> add("cam")
            null -> if (t.remux) add("remux")
        }
        when (t.hdr) {
            Hdr.DOLBY_VISION -> add("dv")
            Hdr.HDR10_PLUS -> add("hdr10p")
            Hdr.HDR10 -> add(if (t.hdrPlain) "hdr" else "hdr10")
            Hdr.HLG -> add("hlg")
            Hdr.SDR -> Unit
        }
        // Atmos is the headline when a name has it; the codec underneath (TrueHD, DD+) is implied.
        if (t.atmos) add("atmos") else when (t.audio) {
            AudioCodec.TRUEHD -> add("truehd")
            AudioCodec.DTS_HD -> add(if (t.dtsX) "dtsx" else if (t.dtsMa) "dtshdma" else "dtshd")
            AudioCodec.DTS -> add("dts")
            AudioCodec.EAC3 -> add("ddp")
            AudioCodec.AC3 -> add("dd")
            AudioCodec.AAC -> add("aac")
            AudioCodec.OPUS -> add("opus")
            AudioCodec.OTHER, null -> Unit
        }
        when (t.channels) {
            8 -> add("71")
            6 -> add("51")
            2 -> add("20")
            1 -> add("10")
        }
        if (t.imaxEnhanced) add("imax-e") else if (t.imax) add("imax")
    }

    /** Display label for each quality badge. */
    fun text(name: String): String = when (name) {
        "480p", "720p", "1080p", "1440p" -> name
        "ac4" -> "AC-4"
        "dv" -> "DV"
        "hdr10p" -> "HDR10+"
        "hdr10" -> "HDR10"
        "hdr" -> "HDR"
        "hlg" -> "HLG"
        "atmos" -> "Atmos"
        "truehd" -> "TrueHD"
        "ddp" -> "DD+"
        "dd" -> "DD"
        "dtsx" -> "DTS:X"
        "dtshdma" -> "DTS-HD MA"
        "dtshd" -> "DTS-HD"
        "dts" -> "DTS"
        "aac" -> "AAC"
        "opus" -> "Opus"
        "71" -> "7.1"
        "51" -> "5.1"
        "20" -> "2.0"
        "10" -> "1.0"
        "remux" -> "Remux"
        "bluray" -> "BluRay"
        "webdl" -> "WEB-DL"
        "webrip" -> "WEBRip"
        "hdtv" -> "HDTV"
        "dvdrip" -> "DVDRip"
        "dvdscr" -> "DVDScr"
        "cam" -> "CAM"
        "imax" -> "IMAX"
        "imax-e" -> "IMAX Enhanced"
        else -> name.uppercase()
    }
}
