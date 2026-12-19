package dev.relay.tv.data

/**
 * Other copies of a film or episode that is already in the IPTV library: the library's own copies, files in the
 * user's TorBox account, cached or uncached torrents found through Stremio-style add-ons, and direct links from
 * add-ons. Pure (no Android), so parsing and ranking are tested on the JVM. See docs/PLAN-sources.md.
 *
 * A source never stands on its own: it always belongs to a library title, so a kids profile sees it only when
 * it may open that title (the caller checks `Restrictions.allowsTitle` before looking for any).
 */
data class Source(
    /** Stable within one lookup, for list keys. */
    val id: String,
    val origin: Origin,
    /** Shown on the row: "IPTV", "My TorBox", "TorBox", or the add-on's name. */
    val originName: String,
    val kind: Kind,
    val traits: MediaTraits,
    val readiness: Readiness,
    /** The release name or the add-on's text, for the row's second line. */
    val label: String,
    /** Stremio `behaviorHints.bingeGroup`: the same release group for the next episode. */
    val bingeGroup: String? = null,
    /** Why it has its [readiness] ("TorBox confirmed cached", "add-on marked ⚡", "add-on didn't say"), for the details panel. */
    val why: String? = null,
    /** The debrid service the link plays through (TorBox, Real-Debrid ...) when the add-on says; null when unknown. */
    val service: DebridService? = null,
    val addonId: String? = null,
    val resolvedImdbId: String? = null,
) {
    enum class Origin { IPTV, MY_TORBOX, TORBOX, ADDON }

    /** The legend marks on the Sources sheet. */
    enum class Readiness {
        /** Plays at once (cached on TorBox, a file in the user's account, or a direct link). */
        READY,

        /** TorBox has to download it first, which can take minutes and uses the user's quota. */
        NEEDS_FETCH,

        /** A copy from the IPTV provider. */
        IPTV,

        /**
         * An add-on link that doesn't say whether TorBox has it (or TorBox couldn't be asked). It plays directly and
         * falls back like any copy; it just isn't promised to start at once.
         */
        UNVERIFIED,
    }

    sealed interface Kind {
        /** One of the library's own copies. */
        data class Iptv(val streamId: String) : Kind

        /** An address to play as it is (add-ons that resolve debrid links themselves). Headers from `proxyHeaders`. */
        data class DirectUrl(
            val url: String,
            val headers: Map<String, String> = emptyMap(),
            /** The torrent behind the link when the add-on gives it (field or link path), so TorBox can be asked directly. */
            val infoHash: String? = null,
        ) : Kind

        /** A torrent TorBox may have cached; resolved to a link only when played. */
        data class TorBoxHash(
            val infoHash: String,
            val fileIdx: Int? = null,
            val fileName: String? = null,
            /** Stremio `behaviorHints.videoSize`: the file's exact size, which picks it whatever order TorBox lists files in. */
            val videoSize: Long? = null,
        ) : Kind

        /** A file already in the user's TorBox account: a torrent, a Usenet download or a web download. */
        data class TorBoxFile(val torrentId: Long, val fileId: Long, val type: DownloadType = DownloadType.TORRENT) : Kind
    }

    /** TorBox's three kinds of download; each has its own `requestdl`. */
    enum class DownloadType(val api: String, val idParam: String) {
        TORRENT("torrents", "torrent_id"),
        USENET("usenet", "usenet_id"),
        WEBDL("webdl", "web_id");

        companion object {
            fun of(s: String?): DownloadType = when (s) {
                "usenet" -> USENET
                "webdl", "web_download", "webdownload" -> WEBDL
                else -> TORRENT
            }
        }
    }
}

fun Source.toSavedSource(imdbId: String? = null): SavedSource = when (val k = kind) {
    is Source.Kind.Iptv -> SavedSource(
        kind = "iptv",
        originName = originName,
        label = label,
        sourceLabel = originName.takeIf { it.isNotBlank() },
        addonId = addonId,
        bingeGroup = bingeGroup,
        sizeBytes = traits.sizeBytes,
        height = traits.height,
        service = service?.code,
        imdbId = imdbId ?: resolvedImdbId,
    )
    is Source.Kind.TorBoxFile -> SavedSource(
        kind = "torbox_file",
        originName = originName,
        label = label,
        sourceLabel = originName.takeIf { it.isNotBlank() },
        addonId = addonId,
        bingeGroup = bingeGroup,
        sizeBytes = traits.sizeBytes,
        height = traits.height,
        service = service?.code,
        imdbId = imdbId ?: resolvedImdbId,
        torrentId = k.torrentId,
        fileId = k.fileId,
        downloadType = k.type.api,
    )
    is Source.Kind.TorBoxHash -> SavedSource(
        kind = "torbox_hash",
        originName = originName,
        label = label,
        sourceLabel = originName.takeIf { it.isNotBlank() },
        addonId = addonId,
        infoHash = k.infoHash,
        bingeGroup = bingeGroup,
        sizeBytes = traits.sizeBytes,
        height = traits.height,
        service = service?.code,
        imdbId = imdbId ?: resolvedImdbId,
        fileIdx = k.fileIdx,
        fileName = k.fileName,
        videoSize = k.videoSize,
    )
    is Source.Kind.DirectUrl -> SavedSource(
        kind = "addon",
        originName = originName,
        label = label,
        sourceLabel = originName.takeIf { it.isNotBlank() },
        addonId = addonId,
        infoHash = k.infoHash,
        bingeGroup = bingeGroup,
        sizeBytes = traits.sizeBytes,
        height = traits.height,
        service = service?.code,
        imdbId = imdbId ?: resolvedImdbId,
        urlHash = sha256Hex16(k.url),
    )
}

private fun sha256Hex16(text: String): String {
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(16)
    for (i in 0 until 8) sb.append("%02x".format(java.util.Locale.ROOT, bytes[i]))
    return sb.toString()
}

/** The debrid services add-ons resolve links through; each has its own cache, so one's answer says nothing about another's. */
enum class DebridService(val code: String, val label: String) {
    TORBOX("TB", "TorBox"),
    REAL_DEBRID("RD", "Real-Debrid"),
    ALL_DEBRID("AD", "AllDebrid"),
    PREMIUMIZE("PM", "Premiumize"),
    DEBRID_LINK("DL", "Debrid-Link"),
    ;

    companion object {
        private val NAMES = listOf(
            TORBOX to Regex("(?i)\\btorbox\\b"),
            REAL_DEBRID to Regex("(?i)\\breal[ -]?debrid\\b"),
            ALL_DEBRID to Regex("(?i)\\ball[ -]?debrid\\b"),
            PREMIUMIZE to Regex("(?i)\\bpremiumize\\b"),
            DEBRID_LINK to Regex("(?i)\\bdebrid[ -]?link\\b"),
        )

        /** Two-letter codes are read only in capitals and on their own ("Torrentio RD", "[RD+]", "TB⚡"), so "ad" in a word never counts. */
        private val CODES = listOf(
            TORBOX to Regex("(?<![A-Za-z0-9])(?:TB|TRB)(?![A-Za-z0-9])"),
            REAL_DEBRID to Regex("(?<![A-Za-z0-9])RD(?![A-Za-z0-9])"),
            ALL_DEBRID to Regex("(?<![A-Za-z0-9])AD(?![A-Za-z0-9])"),
            PREMIUMIZE to Regex("(?<![A-Za-z0-9])PM(?![A-Za-z0-9])"),
            DEBRID_LINK to Regex("(?<![A-Za-z0-9])DL(?![A-Za-z0-9])"),
        )

        /** The service named by the first of [texts] (the add-on's name, then the stream's name) that names one. */
        fun detect(vararg texts: String?): DebridService? {
            for (t in texts) {
                if (t.isNullOrBlank()) continue
                NAMES.firstOrNull { it.second.containsMatchIn(t) }?.let { return it.first }
                CODES.firstOrNull { it.second.containsMatchIn(t) }?.let { return it.first }
            }
            return null
        }
    }
}

/**
 * The legends on Choose a source: the three coloured states and the places the copies come from, with how many
 * copies each has, and the filters they apply. IPTV copies count as Ready (they play at once).
 */
object SourceGroups {
    enum class Dot { READY, NEEDS_FETCH, UNVERIFIED }

    /** The state a copy is drawn with. */
    fun dot(r: Source.Readiness): Dot = when (r) {
        Source.Readiness.READY, Source.Readiness.IPTV -> Dot.READY
        Source.Readiness.NEEDS_FETCH -> Dot.NEEDS_FETCH
        Source.Readiness.UNVERIFIED -> Dot.UNVERIFIED
    }

    /** Where a copy comes from, as the legend names it: "IPTV", "My TorBox", or the add-on's name. */
    fun place(s: Source): String = s.originName

    enum class QualityChip { ALL, UHD_4K, FHD_1080, HD_720, HDR }

    data class Filter(
        val dot: Dot? = null,
        val place: String? = null,
        val quality: QualityChip = QualityChip.ALL,
        val lang: String? = null,
    ) {
        val active: Boolean get() = dot != null || place != null || quality != QualityChip.ALL || lang != null
    }

    private fun matchesQuality(s: Source, q: QualityChip): Boolean = when (q) {
        QualityChip.ALL -> true
        QualityChip.UHD_4K -> (s.traits.height ?: 0) >= 2160
        QualityChip.FHD_1080 -> s.traits.height == 1080
        QualityChip.HD_720 -> s.traits.height == 720
        QualityChip.HDR -> s.traits.hdr != Hdr.SDR
    }

    private fun matchesLang(s: Source, lang: String?): Boolean =
        lang == null || lang in s.traits.languages

    fun apply(list: List<Source>, f: Filter): List<Source> = list.filter { s ->
        (f.dot == null || dot(s.readiness) == f.dot) &&
            (f.place == null || place(s) == f.place) &&
            matchesQuality(s, f.quality) &&
            matchesLang(s, f.lang)
    }

    /** How many copies each state has among those the chosen place allows (all, when none is chosen). */
    fun dotCounts(list: List<Source>, f: Filter): Map<Dot, Int> {
        val within = list.filter {
            (f.place == null || place(it) == f.place) &&
                matchesQuality(it, f.quality) &&
                matchesLang(it, f.lang)
        }
        return Dot.entries.associateWith { d -> within.count { dot(it.readiness) == d } }
    }

    /** The places in order (IPTV first, then in the order the add-ons answered) with their counts among the chosen state. */
    fun placeCounts(list: List<Source>, f: Filter): List<Pair<String, Int>> {
        val within = list.filter {
            (f.dot == null || dot(it.readiness) == f.dot) &&
                matchesQuality(it, f.quality) &&
                matchesLang(it, f.lang)
        }
        val order = list.map { place(it) }.distinct().sortedBy { if (it == "IPTV") 0 else 1 }
        return order.map { p -> p to within.count { place(it) == p } }
    }

    fun qualityCounts(list: List<Source>, f: Filter): Map<QualityChip, Int> {
        val within = list.filter {
            (f.dot == null || dot(it.readiness) == f.dot) &&
                (f.place == null || place(it) == f.place) &&
                matchesLang(it, f.lang)
        }
        return QualityChip.entries.associateWith { q -> within.count { matchesQuality(it, q) } }
    }

    fun langCounts(list: List<Source>, f: Filter): List<Pair<String, Int>> {
        val within = list.filter {
            (f.dot == null || dot(it.readiness) == f.dot) &&
                (f.place == null || place(it) == f.place) &&
                matchesQuality(it, f.quality)
        }
        val order = list.flatMap { it.traits.languages }.distinct()
        return order.map { l -> l to within.count { l in it.traits.languages } }
    }
}

enum class Hdr { DOLBY_VISION, HDR10_PLUS, HDR10, HLG, SDR }

enum class VideoCodec { HEVC, AV1, H264, OTHER }

enum class AudioCodec { TRUEHD, DTS_HD, DTS, EAC3, AC3, AAC, OPUS, OTHER }

/** What a release was made from, as its name says. */
enum class Medium { REMUX, BLURAY, WEB_DL, WEB_RIP, HDTV, DVD_RIP, DVD_SCR, CAM }

/** What a release name and an add-on's hints say about a copy. Unknown parts are null. */
data class MediaTraits(
    /** Vertical resolution: 2160, 1440, 1080, 720, 576, 480. */
    val height: Int? = null,
    val hdr: Hdr = Hdr.SDR,
    /** Dolby Vision profile when the name says (5, 7, 8); null when unknown. */
    val dvProfile: Int? = null,
    val video: VideoCodec? = null,
    val audio: AudioCodec? = null,
    val atmos: Boolean = false,
    /** 2, 6 (5.1) or 8 (7.1) when the name says. */
    val channels: Int? = null,
    val sizeBytes: Long? = null,
    /** A remux (the disc's streams, very large). */
    val remux: Boolean = false,
    /** Audio languages the release name gives ("ENG", "HIN", "MULTI"), for display only. */
    val languages: List<String> = emptyList(),
    /** DTS:X, and DTS-HD Master Audio, when the name says so (both also count as [AudioCodec.DTS_HD]). */
    val dtsX: Boolean = false,
    val dtsMa: Boolean = false,
    val imax: Boolean = false,
    val imaxEnhanced: Boolean = false,
    /** The name says plain "HDR", not "HDR10". */
    val hdrPlain: Boolean = false,
    val medium: Medium? = null,
)

/** Reads quality from release names such as "Movie.2019.2160p.UHD.BluRay.REMUX.DV.HDR10.TrueHD.7.1.Atmos-GRP". */
object SourceParser {
    private val HEIGHT = listOf(
        Regex("(?i)\\b(2160p|4k|uhd)\\b") to 2160,
        Regex("(?i)\\b1440p\\b") to 1440,
        Regex("(?i)\\b(1080p|1080i|fhd)\\b") to 1080,
        Regex("(?i)\\b(720p)\\b") to 720,
        Regex("(?i)\\b576p\\b") to 576,
        Regex("(?i)\\b(480p|sd)\\b") to 480,
    )
    private val DV = Regex("(?i)\\b(dv|dovi|dolby[ ._-]?vision)\\b")
    private val DV_PROFILE = Regex("(?i)\\b(?:dv|dovi)[ ._-]?p?(?:rofile)?[ ._-]?([578])(?:\\.\\d)?\\b|\\bp([578])\\b")
    private val HDR10P = Regex("(?i)\\bhdr10(\\+|plus|p)")
    private val HDR = Regex("(?i)\\bhdr(10)?\\b")
    private val HLG = Regex("(?i)\\bhlg\\b")
    private val HEVC = Regex("(?i)\\b(x265|h\\.?265|hevc)\\b")
    private val AV1 = Regex("(?i)\\bav1\\b")
    private val H264 = Regex("(?i)\\b(x264|h\\.?264|avc)\\b")
    private val TRUEHD = Regex("(?i)\\btrue[ ._-]?hd\\b")
    private val DTSHD = Regex("(?i)\\bdts[ ._-]?(hd|x|ma)\\b")
    private val DTS = Regex("(?i)\\bdts\\b")
    private val EAC3 = Regex("(?i)\\b(e-?ac-?3|ddp|dd\\+|ddp5|ddp7)")
    private val AC3 = Regex("(?i)\\b(ac-?3|dd5|dd2|dd)\\b|\\bdd[ ._]?5[ ._]1\\b")
    private val AAC = Regex("(?i)\\baac\\b")
    private val OPUS = Regex("(?i)\\bopus\\b")
    private val ATMOS = Regex("(?i)\\batmos\\b")
    private val CH = Regex("(?<![0-9])([257])[ ._]([01])(?![0-9])")
    private val REMUX = Regex("(?i)\\bremux\\b")
    private val DTSX = Regex("(?i)\\bdts[ ._:-]?x\\b")
    private val DTSMA = Regex("(?i)\\bdts[ ._-]?(hd[ ._-]?)?ma\\b")
    private val IMAX = Regex("(?i)\\bimax\\b")
    private val IMAX_E = Regex("(?i)\\bimax[ ._-]?enhanced\\b")
    private val HDR10_ANY = Regex("(?i)hdr10")
    private val BLURAY = Regex("(?i)\\b(blu[ ._-]?ray|bd[ ._-]?rip|br[ ._-]?rip|bdmux)\\b")
    private val WEBDL = Regex("(?i)\\bweb[ ._-]?dl\\b|\\bweb\\b")
    private val WEBRIP = Regex("(?i)\\bweb[ ._-]?rip\\b")
    private val HDTV = Regex("(?i)\\bhdtv\\b")
    private val DVDRIP = Regex("(?i)\\bdvd[ ._-]?rip\\b")
    private val DVDSCR = Regex("(?i)\\bdvd[ ._-]?scr(eener)?\\b")
    /** "CAM" only in capitals: "Cam" is also a film title. */
    private val CAM = Regex("\\bCAM\\b|(?i:\\b(hd[ ._-]?cam|cam[ ._-]?rip|telesync|hd[ ._-]?ts)\\b)")
    /**
     * Language tags in release names, two- and three-letter forms and the usual spellings ("iTALiAN", "TRUEFRENCH").
     * Three-letter codes matter: a parser that only knew two-letter ones dropped "ITA" and "ENG" (NuvioTV #4230).
     */
    private val LANGS: List<Pair<String, Regex>> = listOf(
        "ENG" to "english", "HIN" to "hindi", "BEN" to "bengali|bangla", "TAM" to "tamil", "TEL" to "telugu",
        "MAL" to "malayalam", "KAN" to "kannada", "MAR" to "marathi", "PUN" to "punjabi", "URD" to "urdu",
        "SPA" to "spanish|castellano|latino", "FRE" to "french|truefrench", "GER" to "german", "ITA" to "italian",
        "POR" to "portuguese", "RUS" to "russian", "JPN" to "japanese", "KOR" to "korean",
        "CHI" to "chinese|mandarin|cantonese", "ARA" to "arabic", "TUR" to "turkish", "MULTI" to "multi|dual[ ._-]?audio",
    ).map { (code, names) ->
        // Codes only in capitals ("BEN", not the "Ben" in "Ben-Hur"); full names in any case.
        code to Regex("\\b$code\\b|(?i:\\b(?:$names)\\b)")
    }
    private val SIZE = Regex("(?i)(\\d+(?:[.,]\\d+)?)\\s?(tb|gb|mb|gib|mib)\\b")

    fun traits(text: String, sizeHint: Long? = null): MediaTraits {
        val t = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC).replace('_', ' ')
        val height = HEIGHT.firstOrNull { it.first.containsMatchIn(t) }?.second
        val dv = DV.containsMatchIn(t)
        val dvProfile = if (dv) DV_PROFILE.find(t)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull() else null
        val hdr = when {
            dv -> Hdr.DOLBY_VISION
            HDR10P.containsMatchIn(t) -> Hdr.HDR10_PLUS
            HDR.containsMatchIn(t) -> Hdr.HDR10
            HLG.containsMatchIn(t) -> Hdr.HLG
            else -> Hdr.SDR
        }
        val video = when {
            AV1.containsMatchIn(t) -> VideoCodec.AV1
            HEVC.containsMatchIn(t) -> VideoCodec.HEVC
            H264.containsMatchIn(t) -> VideoCodec.H264
            else -> null
        }
        val audio = when {
            TRUEHD.containsMatchIn(t) -> AudioCodec.TRUEHD
            DTSHD.containsMatchIn(t) -> AudioCodec.DTS_HD
            DTS.containsMatchIn(t) -> AudioCodec.DTS
            EAC3.containsMatchIn(t) -> AudioCodec.EAC3
            AC3.containsMatchIn(t) -> AudioCodec.AC3
            OPUS.containsMatchIn(t) -> AudioCodec.OPUS
            AAC.containsMatchIn(t) -> AudioCodec.AAC
            else -> null
        }
        val channels = CH.find(t)?.let { m -> m.groupValues[1].toInt() + m.groupValues[2].toInt() }
        return MediaTraits(
            height = height, hdr = hdr, dvProfile = dvProfile, video = video, audio = audio,
            atmos = ATMOS.containsMatchIn(t), channels = channels,
            sizeBytes = sizeHint?.takeIf { it > 0 } ?: sizeIn(t), remux = REMUX.containsMatchIn(t),
            languages = languagesIn(t),
            dtsX = DTSX.containsMatchIn(t), dtsMa = DTSMA.containsMatchIn(t),
            imax = IMAX.containsMatchIn(t), imaxEnhanced = IMAX_E.containsMatchIn(t),
            hdrPlain = hdr == Hdr.HDR10 && !HDR10_ANY.containsMatchIn(t),
            medium = when {
                REMUX.containsMatchIn(t) -> Medium.REMUX
                CAM.containsMatchIn(t) -> Medium.CAM
                DVDSCR.containsMatchIn(t) -> Medium.DVD_SCR
                DVDRIP.containsMatchIn(t) -> Medium.DVD_RIP
                WEBRIP.containsMatchIn(t) -> Medium.WEB_RIP
                BLURAY.containsMatchIn(t) -> Medium.BLURAY
                WEBDL.containsMatchIn(t) -> Medium.WEB_DL
                HDTV.containsMatchIn(t) -> Medium.HDTV
                else -> null
            },
        )
    }

    /** Language tags in a release name; separators are word breaks ("Film.2024.HINDI.ENG.1080p"). */
    fun languagesIn(text: String): List<String> {
        val t = text.replace('.', ' ').replace('_', ' ')
        return LANGS.filter { it.second.containsMatchIn(t) }.map { it.first }.take(4)
    }

    /** "💾 12.4 GB" in an add-on's text. */
    fun sizeIn(text: String): Long? {
        val m = SIZE.find(text) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2].lowercase()) {
            "tb" -> 1e12
            "gb", "gib" -> 1e9
            else -> 1e6
        }
        return (n * mult).toLong()
    }

    /** "1080p", "4K DV", "4K HDR10+" for the badge. */
    fun badge(t: MediaTraits): String {
        val res = when (t.height) {
            null -> "?"
            2160 -> "4K"
            else -> "${t.height}p"
        }
        val hdr = when (t.hdr) {
            Hdr.DOLBY_VISION -> " DV"
            Hdr.HDR10_PLUS -> " HDR10+"
            Hdr.HDR10 -> " HDR"
            Hdr.HLG -> " HLG"
            Hdr.SDR -> ""
        }
        return res + hdr
    }
}

/** What this TV can play, worked out once per session by the player code (see `player/DeviceCapsProbe.kt`). */
data class DeviceCaps(
    val dolbyVision: Boolean,
    val hevc: Boolean,
    val av1: Boolean,
    /** Formats the TV or receiver takes as they are (HDMI passthrough). */
    val passthrough: Set<AudioCodec> = emptySet(),
    /** Relay's FFmpeg decoder can turn these into PCM itself (Dolby, DTS, TrueHD), at some cost. */
    val softwareAudio: Set<AudioCodec> = setOf(AudioCodec.AC3, AudioCodec.EAC3, AudioCodec.DTS, AudioCodec.DTS_HD, AudioCodec.TRUEHD),
    /** Measured download speed, or null before anything has been measured this session. */
    val bandwidthBps: Long? = null,
    /** The HDR types the screen itself shows; null when unknown (then every copy is judged as before). */
    val screenHdr: Set<Hdr>? = null,
    /** Dolby Atmos (E-AC3 JOC) reaches the TV or receiver untouched; otherwise Atmos is decoded to plain sound. */
    val atmosPassthrough: Boolean = false,
    /** Video Relay can decode itself (FFmpeg) when the device has no decoder of its own; fine up to 1080p. */
    val softwareVideo: Set<VideoCodec> = setOf(VideoCodec.HEVC, VideoCodec.H264),
)

data class SourcePolicy(
    val playPolicy: String = "smart",
    val maxHeight: Int = 0,
    val prefer: String = "quality",
    val preferredLangs: List<String> = emptyList(),
    val failedHosts: Set<String> = emptySet(),
)

object SourceRank {
    /** Whether the TV can show this copy as it is. Unknown traits count as playable (the player still falls back). */
    fun playable(t: MediaTraits, caps: DeviceCaps): Boolean {
        when (t.video) {
            VideoCodec.HEVC -> if (!caps.hevc && !caps.dolbyVision && !softwareCanDo(t, caps)) return false
            VideoCodec.AV1 -> if (!caps.av1) return false
            else -> Unit
        }
        if (t.hdr == Hdr.DOLBY_VISION && !caps.dolbyVision) {
            // Profiles 7 and 8 carry an HDR10 base layer an HEVC decoder can show; profile 5 doesn't.
            if (t.dvProfile == 5) return false
            if (!caps.hevc) return false
        }
        val a = t.audio
        if (a != null && a in setOf(AudioCodec.TRUEHD, AudioCodec.DTS_HD, AudioCodec.DTS, AudioCodec.EAC3, AudioCodec.AC3)) {
            if (a !in caps.passthrough && a !in caps.softwareAudio) return false
        }
        return true
    }

    /** Why this TV may not show the copy as it is, or null when it should. Same rules as [playable]. */
    fun whyNotPlayable(t: MediaTraits, caps: DeviceCaps): String? {
        if (t.video == VideoCodec.HEVC && !caps.hevc && !caps.dolbyVision && !softwareCanDo(t, caps)) return "No HEVC decoder"
        if (t.video == VideoCodec.AV1 && !caps.av1) return "No AV1 decoder"
        if (t.hdr == Hdr.DOLBY_VISION && !caps.dolbyVision) {
            if (t.dvProfile == 5) return "Dolby Vision profile 5 needs a Dolby Vision TV"
            if (!caps.hevc) return "No HEVC decoder for the Dolby Vision base layer"
        }
        val a = t.audio
        if (a != null && a in setOf(AudioCodec.TRUEHD, AudioCodec.DTS_HD, AudioCodec.DTS, AudioCodec.EAC3, AudioCodec.AC3) &&
            a !in caps.passthrough && a !in caps.softwareAudio
        ) return "Can't decode its audio"
        return null
    }

    /**
     * True when the copy's average bitrate would not keep up with the measured connection. Needs a measured speed,
     * a size and a running time; otherwise nothing is held against the copy (the first film of the night isn't
     * penalised for an unmeasured connection).
     */
    fun tooBigFor(t: MediaTraits, caps: DeviceCaps, runtimeSec: Int?): Boolean {
        val bw = caps.bandwidthBps ?: return false
        val size = t.sizeBytes ?: return false
        val secs = runtimeSec?.takeIf { it > 60 } ?: return false
        val bitrate = size * 8.0 / secs
        return bitrate > bw * 0.8
    }

    /** Relay's own (FFmpeg) decoder can show this copy: a codec it has, at 1080p or below. */
    private fun softwareCanDo(t: MediaTraits, caps: DeviceCaps): Boolean =
        t.video != null && t.video in caps.softwareVideo && (t.height ?: 0) <= 1080

    /** The copy plays only through Relay's software decoder (no hardware one for its codec): ranked after the rest. */
    fun needsSoftwareVideo(t: MediaTraits, caps: DeviceCaps): Boolean = when (t.video) {
        VideoCodec.HEVC -> !caps.hevc && !caps.dolbyVision
        else -> false
    }

    /**
     * What the screen actually shows of a copy's HDR: Dolby Vision needs a DV decoder and screen (else its HDR10
     * base layer counts), HDR10+ falls back to HDR10. Null when the screen shows none of it, so the picture is
     * tone-mapped to SDR and usually looks washed out: such copies rank below plain SDR ones.
     */
    fun shownHdr(h: Hdr, caps: DeviceCaps): Hdr? {
        val screen = caps.screenHdr ?: return if (h == Hdr.DOLBY_VISION && !caps.dolbyVision) Hdr.HDR10 else h
        return when (h) {
            Hdr.SDR -> Hdr.SDR
            Hdr.DOLBY_VISION -> when {
                caps.dolbyVision && Hdr.DOLBY_VISION in screen -> Hdr.DOLBY_VISION
                Hdr.HDR10 in screen -> Hdr.HDR10
                else -> null
            }
            Hdr.HDR10_PLUS -> when {
                Hdr.HDR10_PLUS in screen -> Hdr.HDR10_PLUS
                Hdr.HDR10 in screen -> Hdr.HDR10
                else -> null
            }
            Hdr.HDR10 -> if (Hdr.HDR10 in screen) Hdr.HDR10 else null
            Hdr.HLG -> if (Hdr.HLG in screen) Hdr.HLG else null
        }
    }

    private fun hdrScore(h: Hdr, caps: DeviceCaps) = when (shownHdr(h, caps)) {
        Hdr.DOLBY_VISION -> 4
        Hdr.HDR10_PLUS -> 3
        Hdr.HDR10 -> 2
        Hdr.HLG -> 1
        Hdr.SDR -> 0
        null -> -1
    }

    private fun audioScore(t: MediaTraits, caps: DeviceCaps): Int {
        val base = when (t.audio) {
            AudioCodec.TRUEHD -> 6
            AudioCodec.DTS_HD -> 5
            AudioCodec.EAC3 -> 4
            AudioCodec.DTS -> 3
            AudioCodec.AC3 -> 2
            AudioCodec.AAC, AudioCodec.OPUS -> 1
            AudioCodec.OTHER, null -> 0
        }
        // Atmos counts only when it reaches the receiver as Atmos; decoded, it is plain surround.
        return base * 10 + (if (t.atmos && caps.atmosPassthrough) 5 else 0) + (t.channels ?: 0)
    }

    private fun readinessScore(r: Source.Readiness) = when (r) {
        Source.Readiness.READY -> 3
        Source.Readiness.IPTV -> 2
        Source.Readiness.UNVERIFIED -> 1
        Source.Readiness.NEEDS_FETCH -> 0
    }

    private fun directHost(s: Source): String? {
        val k = s.kind as? Source.Kind.DirectUrl ?: return null
        return (runCatching { java.net.URI(k.url).host }.getOrNull()
            ?: k.url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':'))
            .lowercase(java.util.Locale.ROOT)
            .takeIf { it.isNotBlank() }
    }

    private fun langScore(s: Source, preferredLangs: List<String>): Int {
        if (preferredLangs.isEmpty() || s.traits.languages.isEmpty()) return 0
        val idx = preferredLangs.indexOfFirst { pref ->
            s.traits.languages.any { it.equals(pref, ignoreCase = true) }
        }
        return if (idx >= 0) preferredLangs.size - idx else 0
    }

    /**
     * Best first: playable on this TV, not on a recently failed host, within maxHeight, fits the connection,
     * preferred languages, then quality/reliability/size order per [policy].
     */
    fun rank(
        sources: List<Source>,
        caps: DeviceCaps,
        runtimeSec: Int? = null,
        policy: SourcePolicy = SourcePolicy(),
    ): List<Source> {
        val failed = policy.failedHosts.map { it.lowercase(java.util.Locale.ROOT) }.toSet()
        val base = compareByDescending<Source> { playable(it.traits, caps) }
            .thenBy { needsSoftwareVideo(it.traits, caps) }
            .thenBy { failed.isNotEmpty() && directHost(it) in failed }
            .thenBy { policy.maxHeight > 0 && (it.traits.height ?: 0) > policy.maxHeight }
            .thenBy { tooBigFor(it.traits, caps, runtimeSec) }
            .thenByDescending { langScore(it, policy.preferredLangs) }

        val cmp = when (policy.prefer) {
            "reliability", "speed" -> base
                .thenByDescending { readinessScore(it.readiness) }
                .thenByDescending { it.traits.height ?: 0 }
                .thenByDescending { hdrScore(it.traits.hdr, caps) }
                .thenByDescending { audioScore(it.traits, caps) }
                .thenBy { it.traits.sizeBytes ?: Long.MAX_VALUE }
            "smaller", "data" -> base
                .thenBy { it.traits.sizeBytes ?: Long.MAX_VALUE }
                .thenByDescending { readinessScore(it.readiness) }
                .thenByDescending { it.traits.height ?: 0 }
                .thenByDescending { hdrScore(it.traits.hdr, caps) }
                .thenByDescending { audioScore(it.traits, caps) }
            else -> base
                .thenByDescending { it.traits.height ?: 0 }
                .thenByDescending { hdrScore(it.traits.hdr, caps) }
                .thenByDescending { readinessScore(it.readiness) }
                .thenByDescending { audioScore(it.traits, caps) }
                .thenBy { it.traits.sizeBytes ?: Long.MAX_VALUE }
        }
        return sources.sortedWith(cmp)
    }

    /** What Play does: start the IPTV copy straight away when it ranks best (unless policy asks); otherwise let the viewer choose. */
    fun playDecision(ranked: List<Source>, policy: SourcePolicy = SourcePolicy()): PlayDecision {
        if (policy.playPolicy == "ask" || policy.playPolicy == "always_ask") return PlayDecision.ChooseSource
        val top = ranked.firstOrNull() ?: return PlayDecision.ChooseSource
        return if (top.origin == Source.Origin.IPTV) PlayDecision.PlayIptv(top) else PlayDecision.ChooseSource
    }

    fun recommendedIndex(ranked: List<Source>, caps: DeviceCaps): Int {
        val top = ranked.firstOrNull() ?: return -1
        val ready = top.readiness == Source.Readiness.READY || top.readiness == Source.Readiness.IPTV
        return if (ready && playable(top.traits, caps)) 0 else -1
    }

    sealed interface PlayDecision {
        data class PlayIptv(val source: Source) : PlayDecision
        data object ChooseSource : PlayDecision
    }
}

/** The lines of a copy's details panel ("Stats for nerds" before playing), as label and value. Pure, for tests. */
object SourceFacts {
    fun lines(s: Source, caps: DeviceCaps?, runtimeSec: Int?): List<Pair<String, String>> {
        val t = s.traits
        val out = ArrayList<Pair<String, String>>()
        out += "Release" to s.label.ifBlank { "-" }
        out += "From" to when (s.origin) {
            Source.Origin.IPTV -> "Your IPTV provider"
            Source.Origin.MY_TORBOX -> "Your TorBox downloads"
            Source.Origin.TORBOX -> "TorBox (found by ${s.originName.takeIf { it != "TorBox" } ?: "an add-on"})"
            Source.Origin.ADDON -> "Add-on: ${s.originName}" + (s.service?.let { " · ${it.label}" } ?: "")
        }
        out += "State" to (s.why ?: when (s.readiness) {
            Source.Readiness.IPTV -> "Plays from your provider"
            Source.Readiness.READY -> "Plays at once"
            Source.Readiness.NEEDS_FETCH -> "TorBox downloads it first"
            Source.Readiness.UNVERIFIED -> "Not known whether it is cached"
        })
        when (val k = s.kind) {
            is Source.Kind.TorBoxHash -> out += "Torrent" to k.infoHash.take(12) + "…"
            is Source.Kind.DirectUrl -> {
                k.infoHash?.let { out += "Torrent" to it.take(12) + "…" }
                (runCatching { java.net.URI(k.url).host }.getOrNull()
                    ?: k.url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':'))
                    .takeIf { it.isNotBlank() }?.let { out += "Host" to it }
            }
            else -> Unit
        }
        val video = listOfNotNull(
            t.height?.let { if (it == 2160) "2160p (4K)" else "${it}p" },
            when (t.hdr) {
                Hdr.DOLBY_VISION -> "Dolby Vision" + (t.dvProfile?.let { " profile $it" } ?: "")
                Hdr.HDR10_PLUS -> "HDR10+"
                Hdr.HDR10 -> "HDR10"
                Hdr.HLG -> "HLG"
                Hdr.SDR -> null
            },
            when (t.video) {
                VideoCodec.HEVC -> "HEVC"
                VideoCodec.AV1 -> "AV1"
                VideoCodec.H264 -> "H.264"
                VideoCodec.OTHER, null -> null
            },
            if (t.remux) "Remux" else null,
        )
        out += "Video" to video.joinToString(" · ").ifEmpty { "Not stated" }
        val audio = listOfNotNull(
            when (t.audio) {
                AudioCodec.TRUEHD -> "TrueHD"
                AudioCodec.DTS_HD -> "DTS-HD"
                AudioCodec.DTS -> "DTS"
                AudioCodec.EAC3 -> "Dolby Digital+"
                AudioCodec.AC3 -> "Dolby Digital"
                AudioCodec.AAC -> "AAC"
                AudioCodec.OPUS -> "Opus"
                AudioCodec.OTHER, null -> null
            },
            when (t.channels) {
                2 -> "2.0"
                6 -> "5.1"
                8 -> "7.1"
                else -> null
            },
            if (t.atmos) "Atmos" else null,
        )
        out += "Audio" to audio.joinToString(" · ").ifEmpty { "Not stated" }
        if (t.languages.isNotEmpty()) out += "Languages" to t.languages.joinToString(", ")
        t.sizeBytes?.let { b ->
            out += "Size" to (if (b >= 1_000_000_000L) "%.1f GB".format(b / 1e9) else "${b / 1_000_000} MB")
            runtimeSec?.takeIf { it > 60 }?.let { secs -> out += "Average bitrate" to "%.1f Mbps".format(b * 8.0 / secs / 1e6) }
        }
        if (caps != null) {
            caps.bandwidthBps?.let { bw ->
                out += "Your connection" to "%.0f Mbps measured".format(bw / 1e6) +
                    if (SourceRank.tooBigFor(t, caps, runtimeSec)) " · this copy may not keep up" else ""
            }
            out += "On this TV" to (SourceRank.whyNotPlayable(t, caps) ?: "Should play")
        }
        return out
    }
}
