package dev.relay.tv.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object Jsons {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
    }
}

// ---------- Persisted ----------

/** Which network one of the provider's servers is meant for. */
enum class HostNet(val code: String, val label: String) {
    ANY("any", "any network"),
    NO_VPN("no_vpn", "without VPN"),
    VPN("vpn", "with VPN");

    /** The next mark when a server's row is pressed in Settings → Servers. */
    fun next(): HostNet = entries[(ordinal + 1) % entries.size]

    companion object {
        /** Unknown or missing codes (a newer Relay's, say) read as [ANY]. */
        fun of(code: String?): HostNet = entries.firstOrNull { it.code == code } ?: ANY
    }
}

@Serializable
data class Account(
    val name: String,
    val hosts: List<String>,
    val username: String,
    val password: String,
    /**
     * Server → [HostNet.code] for servers meant only for use with or without a VPN. Missing means
     * any network. Plain strings rather than the enum, so a value from a newer Relay can never make
     * the whole account unreadable; older Relays ignore the field (Jsons has ignoreUnknownKeys).
     * Left out of the JSON when empty, so an account without marks saves and syncs exactly as before.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val hostNets: Map<String, String> = emptyMap(),
) {
    fun netOf(host: String): HostNet = HostNet.of(hostNets[host])

    /** Same login and the same servers; only the server marks (or the name) may differ. */
    fun sameLogin(o: Account?): Boolean =
        o != null && username == o.username && password == o.password && hosts.toSet() == o.hosts.toSet()

    companion object {
        /** The marks worth keeping for [hosts]: only those servers, and only marks other than "any". */
        fun netsFor(hosts: List<String>, nets: Map<String, HostNet>): Map<String, String> =
            hosts.mapNotNull { h -> nets[h]?.takeIf { it != HostNet.ANY }?.let { h to it.code } }.toMap()
    }
}

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val pin: String? = null,
    val kids: Boolean = false,
    val color: Int = 0,
    // Batch 5: per-profile language order (null = household default) and Home layout.
    val langOrder: List<String>? = null,
    val langFeatured: List<String>? = null,
    val combineContinue: Boolean? = null,
    val homeRows: List<String>? = null,
    // Batch 7: kids viewing limits. 0 / "" = no limit.
    val dailyLimitMin: Int = 0,
    val bedtime: String = "",
    val wakeTime: String = "",
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val kidsMaxAge: Int = 0,
    /** Kids profiles: year of birth; the age is this year minus it and goes up every 1 January. 0 = not set. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val birthYear: Int = 0,
    /**
     * Kids profiles: what a parent approved that has no age certificate ("t:<title group>" for one film or
     * series, "c:vod:<id>" / "c:series:<id>" for a whole category). Everything else without one stays hidden.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val kidsApproved: List<String> = emptyList(),
    /** Kids profiles: the live channels a parent allowed ([KidsChannels.keysOf]); no others are shown. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val kidsChannels: List<String> = emptyList(),
) {
    /** The old age tier (before a year of birth existed). Kept so older data still reads. */

    /** This kids profile's age now, or null when it has no year of birth (or is not a kids profile). */
    fun kidsAge(year: Int = KidsAge.currentYear()): Int? = if (kids) KidsAge.ageFromBirthYear(birthYear, year) else null
}

@Serializable
data class FavItem(
    val kind: String, // live | movie | series
    val id: Int,
    val name: String,
    val image: String? = null,
    /** When it was added (ms); 0 for favourites from before sync existed. Lets screens merge additions. */
    val at: Long = 0L,
)

@Serializable
data class SavedSource(
    val kind: String, // "iptv" | "torbox_file" | "torbox_hash" | "addon"
    val originName: String = "",
    val label: String = "",
    val sourceLabel: String? = null,
    val addonId: String? = null,
    val infoHash: String? = null,
    val bingeGroup: String? = null,
    val sizeBytes: Long? = null,
    val height: Int? = null,
    val service: String? = null,
    val imdbId: String? = null,
    val urlHash: String? = null,
    val torrentId: Long? = null,
    val fileId: Long? = null,
    val downloadType: String? = null,
    val fileIdx: Int? = null,
    val fileName: String? = null,
    val videoSize: Long? = null,
)

@Serializable
data class WatchEntry(
    val key: String,
    val kind: String, // live | movie | episode
    val title: String,
    val subtitle: String? = null,
    val image: String? = null,
    val streamId: String,
    val ext: String,
    val seriesId: Int? = null,
    val position: Long = 0,
    val duration: Long = 0,
    val updated: Long = 0,
    val source: SavedSource? = null,
    val playbackStartedAt: Long = 0,
) {
    val inProgress: Boolean
        get() = duration > 0 && position > 30_000 && position < duration * 0.95
    val finished: Boolean
        get() = duration > 0 && position >= duration * 0.95
}

@Serializable
data class Settings(
    val tmdbKey: String = "",
    val audioLang: String = "en",
    val subtitleLang: String = "",
    val autoNext: Boolean = true,
    val rotateFeatured: Boolean = true,
    val liveExt: String = "ts",
    val hideAdult: Boolean = false,
    val userAgent: String = "RelayTV/1.0",
    val logUntil: Long = 0L,
    // Batch 1
    val matchFrameRate: Boolean = false,
    /** Advanced playback (per screen): "auto" passthrough, "ffmpeg" Relay's decoders first, "stereo" mix-down. */
    val audioOutput: String = "auto",
    /** Night mode: compress loud sounds and lift quiet dialogue. */
    val nightMode: Boolean = false,
    /** Volume boost in dB: 0, 3, 6 or 9. */
    val volumeBoostDb: Int = 0,
    /** Dolby Vision: "auto" (HEVC when there is no Dolby Vision decoder), "hevc" (always HEVC), "off". */
    val dolbyVision: String = "auto",
    /** Hardware video tunneling (TVs only; off when lip-sync, boost, night mode or stereo is on). */
    val tunneling: Boolean = false,
    /** Refresh rate: "" follows [matchFrameRate]; "off", "seamless" (only when the TV can do it without blanking), "always" (switch modes). */
    val frameRateMode: String = "",
    val showStreamInfo: Boolean = true,
    val audioDelayMs: Int = 0,
    val subSize: Int = 1, // 0 small, 1 medium, 2 large, 3 extra large
    val subYellow: Boolean = false,
    val subBox: Boolean = true,
    val neutralTheme: Boolean = false,
    val startOnLastChannel: Boolean = false,
    val xmltvUrl: String = "",
    val epgOffsetMin: Int = 0,
    // Batch 2
    val keyboard: String = "auto", // auto | relay | system
    val timeshift: Boolean = true,
    val timeshiftMinutes: Int = 30,
    // Batch 3
    val ratingsKey: String = "", // MDBList, for Rotten Tomatoes scores
    /** TorBox API key (household), for other copies of library titles; see data/Sources.kt. Never logged or backed up. */
    val torboxKey: String = "",
    /** Stremio-style add-on base addresses (household, at most 10). They can hold account keys: never logged or backed up. */
    val addonUrls: List<String> = emptyList(),
    val posterScores: Boolean = true,
    // Batch 5: household language defaults, library setup, hidden categories ("live:12", "vod:7",
    // "series:3", or "livegroup:IN" for a whole country), ordered audio and subtitle languages.
    val langOrder: List<String> = listOf("en", "hi", "bn", "south", "bd"),
    val langFeatured: List<String> = listOf("en", "hi", "bn"),
    val setupDone: Boolean = false,
    val hiddenCats: Set<String> = emptySet(),
    val audioLangs: String = "", // "" = follow my languages
    val pinnedVod: List<String> = emptyList(),
    val pinnedSeries: List<String> = emptyList(),
    // Batch 6
    val mergeVariants: Boolean = true,
    /** Chosen version per channel, by version key. */
    val preferredVersions: Map<String, Int> = emptyMap(),
    val startScreen: String = "home", // home | live | guide
    val fullGuideSearch: Boolean = false,
    // Batch 7
    /** Movies and episodes in progress on the Google TV home screen. */
    val watchNext: Boolean = true,
    // Batch 8: how far Left and Right jump while watching, in seconds (see player/SkipSizes).
    val skipBackSec: Int = 10,
    val skipForwardSec: Int = 30,
    // Batch 9: stop playing after this many minutes (0 = off), and ask "Are you still watching?" (see player/WatchBreaks).
    val sleepMinutes: Int = 0,
    val askStillWatching: Boolean = true,
    /** Anonymous usage stats rollup toggle (see About & diagnostics for what is sent vs never sent). */
    val shareUsageStats: Boolean = true,
    /** When true on this screen, in-app update checks include GitHub pre-releases. */
    val includePrereleases: Boolean = false,
    /**
     * Which profile's watched marks and thumbs go to the MDBList account: "" = the first profile that isn't
     * a kids profile, "off" = none, otherwise a profile id. Needs an MDBList key.
     */
    val mdbSyncProfile: String = "",
    // Downloads (per screen: they live on this device).
    /** The folder's path, one of the places offered in Settings; "" = this device's own storage. */
    val downloadDir: String = "",
    /** Hold downloads still while a film or channel is playing. */
    val downloadPauseWhileWatching: Boolean = true,
    /** Download only on a connection that isn't metered (phones on mobile data wait for Wi-Fi). */
    val downloadWifiOnly: Boolean = false,
    /** Delete a download once it has been watched to the end. */
    val downloadDeleteWatched: Boolean = false,
    val cacheProfile: String = "auto",
    val timeshiftMaxMb: Int = 256,
    val disabledAddonIds: Set<String> = emptySet(),
    val sourcePlayPolicy: String = "smart",
    val sourceMaxHeight: Int = 0,
    val sourcePrefer: String = "quality",
    val openSubtitlesV3: Boolean = true,
)

@Serializable
data class AddonCatalogSummary(
    val type: String,
    val id: String,
    val name: String = "",
    val requiresSearch: Boolean = false,
)

@Serializable
data class AddonMeta(
    val id: String,
    val name: String = "",
    val version: String = "",
    val description: String = "",
    val logo: String = "",
    val resources: List<String> = emptyList(),
    val types: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList(),
    val configurable: Boolean = false,
    val configurationRequired: Boolean = false,
    val compatible: Boolean = true,
    val compatibilityNote: String = "",
    val lastCheckedAt: Long = 0L,
    val lastOkAt: Long = 0L,
    val lastError: String = "",
    val subtitleTypes: List<String>? = null,
    val subtitlePrefixes: List<String>? = null,
    val manifestId: String = "",
    val catalogs: List<AddonCatalogSummary> = emptyList(),
)

/** A programme the viewer wants to be told about when it starts. Times are as shown in the guide. */
@Serializable
data class Reminder(
    val channelId: Int,
    val channelName: String,
    val title: String,
    val start: Long,
    val end: Long,
)

/** Audio and subtitle choice remembered per series. */
@Serializable
data class TrackPref(
    val audio: String? = null,
    val text: String? = null,
    val textOff: Boolean = false,
)

@Serializable
data class ChannelGroup(
    val id: String,
    val name: String,
    val channelIds: List<Int> = emptyList(),
)

/** Device-wide channel customisation: renames and the user's own ordered groups. */
@Serializable
data class ChannelCustom(
    val renames: Map<Int, String> = emptyMap(),
    val groups: List<ChannelGroup> = emptyList(),
)

// ---------- Domain ----------

data class Category(val id: String, val name: String, val adult: Boolean = false)

data class Channel(
    val id: Int,
    val num: Int,
    val name: String,
    val logo: String?,
    val categoryId: String,
    val epgId: String?,
    val archiveDays: Int,
) {
    val hasArchive: Boolean get() = archiveDays > 0
}

data class Movie(
    val id: Int,
    val name: String,
    val poster: String?,
    val categoryId: String,
    val rating: Double,
    val ext: String,
    val added: Long,
    val tmdbId: String?,
    val year: String?,
)

data class Series(
    val id: Int,
    val name: String,
    val cover: String?,
    val categoryId: String,
    val rating: Double,
    val year: String?,
    val added: Long,
    val tmdbId: String?,
)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val ext: String,
    val plot: String?,
    val image: String?,
    val durationSecs: Int?,
)

data class MovieInfo(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val director: String?,
    val durationSecs: Int?,
    val backdrop: String?,
    val year: String?,
    val rating: Double?,
    val tmdbId: String?,
    val ext: String?,
    /** The provider's `youtube_trailer`: an id, an address or junk; see [Trailers.youtubeId]. */
    val trailer: String? = null,
)

data class SeriesInfo(
    val plot: String?,
    val genre: String?,
    val cast: String?,
    val backdrop: String?,
    val rating: Double?,
    val year: String?,
    val tmdbId: String?,
    val seasons: Map<Int, List<Episode>>,
    val trailer: String? = null,
)

data class EpgEntry(
    val title: String,
    val description: String,
    val start: Long, // epoch seconds, as displayed (after any guide offset)
    val end: Long,
    val hasArchive: Boolean,
    // Provider's original times; catch-up URLs must use these, not the displayed ones.
    val rawStart: Long = start,
    val rawEnd: Long = end,
)

data class AccountInfo(
    val status: String?,
    val expires: Long?,
    val maxConnections: Int?,
    val activeConnections: Int?,
)

data class PlayItem(
    val key: String,
    val kind: String, // live | movie | episode | catchup
    val title: String,
    val subtitle: String? = null,
    val image: String? = null,
    val streamId: String,
    val ext: String,
    val seriesId: Int? = null,
    val resumeMs: Long = 0,
    val urls: List<String> = emptyList(),
    /** Live: stream ids of other versions of this channel, tried in order if this one fails. */
    val alternates: List<String> = emptyList(),
    /**
     * False when [alternates] hasn't been worked out yet (long channel lists build entries lazily);
     * the player then asks [PlayRequest.fallbacks] the first time the channel fails.
     */
    val alternatesKnown: Boolean = true,
    /** Catch-up: the programme's start and end in the provider's own time (seconds), for "Play on TV". */
    val catchupStart: Long = 0,
    val catchupEnd: Long = 0,
    /**
     * Films and episodes played from another source (TorBox, an add-on): how many of the first [urls] are that source
     * (the rest are the library's own IPTV addresses, tried next if it fails), and its label for the stream info.
     * The addresses are in memory only: history, sync and Play on TV keep the library's own ids.
     */
    val externalUrls: Int = 0,
    val sourceLabel: String? = null,
    /** Request headers an add-on asked for, per address (`behaviorHints.proxyHeaders`). */
    val urlHeaders: Map<String, Map<String, String>> = emptyMap(),
    val downloadId: String? = null,
    val sourceChoice: SavedSource? = null,
    val bingeMatch: SavedSource? = null,
    val imdbId: String? = null,
) {
    override fun toString(): String =
        "PlayItem(key=$key, kind=$kind, title=$title, streamId=$streamId, urls=${urls.size}, externalUrls=$externalUrls, sourceLabel=$sourceLabel)"
}

data class PlayRequest(
    val profileId: String,
    val items: List<PlayItem>,
    val index: Int,
    val live: Boolean = false,
    /** True when the caller already removed what this profile may not play; [Restrictions.admit] then only checks the chosen item. */
    val vetted: Boolean = false,
    /** Live: other versions (HD, FHD, backup) of a channel by stream id, best first; null when versions aren't merged. */
    val fallbacks: ((Int) -> List<String>)? = null,
    val downloadAccountId: String? = null,
)

// ---------- Tolerant JSON access (providers mix strings, numbers and nulls) ----------

fun JsonElement?.str(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    val c = p.content.trim()
    return if (c.isEmpty() || c == "null") null else c
}

fun JsonElement?.int(): Int? = str()?.toDoubleOrNull()?.toInt()
fun JsonElement?.long(): Long? = str()?.toDoubleOrNull()?.toLong()
fun JsonElement?.dbl(): Double? = str()?.toDoubleOrNull()
fun JsonElement?.flag(): Boolean = str()?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false
fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
fun JsonElement?.arr(): JsonArray? = this as? JsonArray
