package dev.relay.tv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds and resolves other copies of a library film or episode (see [Source]). Only runs when the household set a
 * TorBox key or an add-on, and only for titles the profile may open: the caller checks `Restrictions.allowsTitle`
 * first, so a kids profile makes no calls for titles it can't see.
 */
class SourcesLookup(private val torbox: TorBoxClient, private val addons: AddonClient) {

    data class Query(
        val tv: Boolean,
        /** The library title's name (without provider prefixes) and year, for matching the user's own TorBox files. */
        val title: String,
        val year: String?,
        val imdbId: String?,
        val season: Int? = null,
        val episode: Int? = null,
        /** The library's own copy, always offered. */
        val iptv: Source,
    )

    private val addonNames = ConcurrentHashMap<String, String>()

    /**
     * Every copy found, with the IPTV copy included. [onUpdate] gets the list as each part arrives (IPTV at once, then
     * the user's TorBox files, then add-ons), so the Sources sheet can fill in while slow add-ons answer.
     */
    suspend fun find(q: Query, key: String, addonUrls: List<String>, onUpdate: (List<Source>) -> Unit = {}): List<Source> {
        val found = ArrayList<Source>()
        found += q.iptv
        onUpdate(found.toList())
        coroutineScope {
            val mine = async { if (key.isBlank()) emptyList() else withTimeoutOrNull(8_000) { myTorBox(q, key) }.orEmpty() }
            val fromAddons = addonUrls.map { base ->
                async {
                    if (q.imdbId == null) return@async emptyList()
                    val name = addonNames[base] ?: (addons.manifest(base) as? AddonClient.ManifestCheck.Ok)?.manifest?.name?.also { addonNames[base] = it } ?: "Add-on"
                    withTimeoutOrNull(9_000) { addons.streams(base, name, q.tv, q.imdbId, q.season, q.episode) }.orEmpty()
                }
            }
            mine.await().let { found += it; onUpdate(found.toList()) }
            val raw = fromAddons.awaitAll().flatten()
            found += checkHashes(raw, key, q)
            onUpdate(found.toList())
        }
        return dedupe(found)
    }

    /** Torrent sources become "ready" when TorBox has them cached; without a key they can't play here at all. */
    private suspend fun checkHashes(raw: List<Source>, key: String, q: Query): List<Source> {
        val hashSources = raw.filter { it.kind is Source.Kind.TorBoxHash }
        val direct = raw - hashSources.toSet()
        if (hashSources.isEmpty() || key.isBlank()) return direct
        val hashes = hashSources.map { (it.kind as Source.Kind.TorBoxHash).infoHash }
        val cached = (torbox.checkCached(key, hashes) as? TorBoxClient.Result.Ok)?.value.orEmpty()
        return direct + hashSources.map { s ->
            val k = s.kind as Source.Kind.TorBoxHash
            val c = cached[k.infoHash] ?: return@map s
            val file = TorBoxClient.pickFile(c.files, k.fileName, q.season, q.episode)
            val traits = if (file != null) SourceParser.traits("${s.label} ${file.name}", file.size).let { t -> if (t.height == null) t.copy(height = s.traits.height) else t } else s.traits
            s.copy(origin = Source.Origin.TORBOX, readiness = Source.Readiness.READY, traits = traits)
        }
    }

    /** Films and episodes already in the user's TorBox account, matched by name and year (or season and episode). */
    private suspend fun myTorBox(q: Query, key: String): List<Source> {
        val words = TitleWords.of(q.title)
        if (words.isEmpty()) return emptyList()
        val items = (torbox.searchMine(key, words.joinToString(" ")) as? TorBoxClient.Result.Ok)?.value.orEmpty()
        return items.filter { it.cached }.mapNotNull { d ->
            val file = TorBoxClient.pickFile(d.files, null, q.season, q.episode) ?: return@mapNotNull null
            val text = "${d.name} ${file.name}"
            if (!TitleWords.matches(text, words, if (q.tv) null else q.year)) return@mapNotNull null
            Source(
                id = "mine:${d.id}:${file.id}", origin = Source.Origin.MY_TORBOX, originName = "My TorBox",
                kind = Source.Kind.TorBoxFile(d.id, file.id), traits = SourceParser.traits(text, file.size),
                readiness = Source.Readiness.READY, label = file.name.substringAfterLast('/'),
            )
        }
    }

    private fun dedupe(list: List<Source>): List<Source> = list.distinctBy { s ->
        when (val k = s.kind) {
            is Source.Kind.TorBoxHash -> "h:${k.infoHash}:${k.fileIdx}"
            is Source.Kind.TorBoxFile -> "f:${k.torrentId}:${k.fileId}"
            is Source.Kind.DirectUrl -> "u:${k.url}"
            is Source.Kind.Iptv -> "i:${k.streamId}"
        }
    }

    // ---------- Playing ----------

    sealed interface Resolved {
        /** An address to play, with headers for it; never logged (see [SourceSecrets]). */
        data class Play(val url: String, val headers: Map<String, String>) : Resolved
        data class Failed(val message: String) : Resolved
    }

    /** The address for a chosen source, asked for just before playing (TorBox links must be started within 3 hours). */
    suspend fun resolve(s: Source, key: String, season: Int?, episode: Int?): Resolved {
        val r = when (val k = s.kind) {
            is Source.Kind.DirectUrl -> Resolved.Play(k.url, k.headers)
            is Source.Kind.Iptv -> Resolved.Failed("IPTV copies play directly")
            is Source.Kind.TorBoxFile -> linkOf(key, k.torrentId, k.fileId)
            is Source.Kind.TorBoxHash -> {
                if (key.isBlank()) return Resolved.Failed("Sign in to TorBox to play this copy")
                when (val added = torbox.add(key, k.infoHash, allowUncached = false)) {
                    is TorBoxClient.Result.Err -> Resolved.Failed(messageFor(added.failure))
                    is TorBoxClient.Result.Ok -> {
                        val files = (torbox.files(key, added.value) as? TorBoxClient.Result.Ok)?.value.orEmpty()
                        val file = TorBoxClient.pickFile(files, k.fileName, season, episode)
                            ?: return Resolved.Failed("TorBox has this torrent but not the right file in it")
                        linkOf(key, added.value, file.id)
                    }
                }
            }
        }
        if (r is Resolved.Play) SourceSecrets.remember(r.url)
        return r
    }

    /** Adds an uncached torrent for TorBox to download (only after the viewer confirmed). */
    suspend fun queue(s: Source, key: String): String {
        val k = s.kind as? Source.Kind.TorBoxHash ?: return "Only torrents can be added to TorBox"
        if (key.isBlank()) return "Sign in to TorBox first"
        return when (val r = torbox.add(key, k.infoHash, allowUncached = true)) {
            is TorBoxClient.Result.Ok -> "Added to TorBox. It is downloading; try this copy again in a few minutes."
            is TorBoxClient.Result.Err -> messageFor(r.failure)
        }
    }

    private suspend fun linkOf(key: String, torrentId: Long, fileId: Long): Resolved {
        if (key.isBlank()) return Resolved.Failed("Sign in to TorBox to play this copy")
        return when (val r = torbox.link(key, torrentId, fileId)) {
            is TorBoxClient.Result.Ok -> if (r.value.startsWith("https://") || r.value.startsWith("http://")) Resolved.Play(r.value, emptyMap()) else Resolved.Failed("TorBox didn't give a link")
            is TorBoxClient.Result.Err -> Resolved.Failed(messageFor(r.failure))
        }
    }

    companion object {
        fun messageFor(f: TorBoxClient.Failure): String = when (f) {
            TorBoxClient.Failure.BadKey -> "TorBox didn't accept the saved key. Sign in again in Settings."
            is TorBoxClient.Failure.NotAllowed -> "Your TorBox plan doesn't allow this: ${f.detail}"
            is TorBoxClient.Failure.RateLimited -> "TorBox is busy. Try again in ${f.retryAfterSec} s."
            TorBoxClient.Failure.NotCached -> "TorBox no longer has this copy ready."
            is TorBoxClient.Failure.Refused -> when (f.code) {
                "ACTIVE_LIMIT" -> "Your TorBox downloads are all busy. Try again later."
                "DOWNLOAD_TOO_LARGE" -> "This copy is too large for your TorBox plan."
                else -> f.detail
            }
            TorBoxClient.Failure.Unreachable -> "Couldn't reach TorBox."
        }
    }
}

/** Matching a library title against file and release names by its words (and year). */
object TitleWords {
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val STOP = setOf("the", "a", "an", "of", "and", "&")

    fun of(title: String): List<String> =
        TitleParts.parse(title).title.lowercase().split(SPLIT).filter { it.isNotEmpty() && it !in STOP }.take(8)

    fun matches(text: String, words: List<String>, year: String?): Boolean {
        val have = text.lowercase().split(SPLIT).filter { it.isNotEmpty() }.toSet()
        if (!words.all { it in have }) return false
        val y = year?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) } ?: return true
        return y in have
    }
}
