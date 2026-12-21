package dev.relay.tv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Finds and resolves other copies of a library film or episode (see [Source]). Only runs when the household set a
 * TorBox key or an add-on, and only for titles the profile may open: the caller checks `Restrictions.allowsTitle`
 * first, so a kids profile makes no calls for titles it can't see.
 */
class SourcesLookup(
    private val torbox: TorBoxClient,
    private val addons: AddonClient,
    /** Gives an IMDb number when TMDB has none, so add-ons can still be asked; null leaves it out. */
    private val cinemeta: Cinemeta? = null,
    private val maxCacheEntries: Int = MAX_CACHE_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    data class Query(
        val tv: Boolean,
        /** The library title's name (without provider prefixes) and year, for matching the user's own TorBox files. */
        val title: String,
        val year: String?,
        val imdbId: String?,
        val season: Int? = null,
        val episode: Int? = null,
        /** The library's own copy, always offered. */
        val iptv: Source? = null,
        /**
         * Other names for the title (TMDB's title and original title) for matching the user's own TorBox files when
         * the library's name doesn't: Bengali or Hindi library names, dubbed titles.
         */
        val altTitles: List<String> = emptyList(),
    )

    /**
     * What one lookup did, for the log and the line under the Sources legend. Never holds a key, an add-on address
     * or a link: only counts, names and TorBox's error codes.
     */
    data class Report(
        val mine: Int = 0,
        val mineSearched: Int = 0,
        val minePart: Boolean = false,
        /** The words searched for in the user's TorBox (title words, not secret). */
        val mineWords: String = "",
        val addons: Int = 0,
        val addonCopies: Int = 0,
        val hashes: Int = 0,
        val cached: Int = 0,
        val imdb: Boolean = false,
        /** Where the IMDb number came from: "TMDB", "Cinemeta", or null when there is none. */
        val imdbFrom: String? = null,
        val failures: List<String> = emptyList(),
        val ms: Long = 0,
    ) {
        fun logLine(id: String): String = buildString {
            append("Sources $id: IPTV 1")
            append(" · My TorBox $mine")
            if (minePart) append(if (mineSearched == 0) " (no download named \"$mineWords\")" else " ($mineSearched named \"$mineWords\", none matched)".takeIf { mine == 0 } ?: "")
            append(" · add-ons ").append(if (addons == 0) "none" else "$addons gave $addonCopies")
            if (hashes > 0) append(" · TorBox ready $cached of $hashes")
            append(" · IMDb ").append(if (imdb) imdbFrom ?: "yes" else "no")
            if (failures.isNotEmpty()) append(" · failed: ").append(failures.joinToString(", "))
            append(" · $ms ms")
        }
    }

    private data class CacheEntry(val at: Long, val sources: List<Source>)

    private val cacheLock = Any()
    private val addonNames = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_ADDON_NAME_ENTRIES
    }

    /** Bounded LRU add-on cache (successful answers only; expired entries evicted on access/write and cleared on trim or config change). */
    private val streamCache = LinkedHashMap<String, CacheEntry>(16, 0.75f, true)

    fun clearCache() {
        synchronized(cacheLock) {
            streamCache.clear()
            addonNames.clear()
        }
    }

    fun cacheSize(): Int = synchronized(cacheLock) {
        pruneExpiredLocked(clock())
        streamCache.size
    }

    private fun pruneExpiredLocked(now: Long) {
        val it = streamCache.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.at >= STREAM_TTL_MS) it.remove()
        }
    }

    private fun cachedStreams(key: String): List<Source>? = synchronized(cacheLock) {
        val now = clock()
        pruneExpiredLocked(now)
        streamCache[key]?.sources
    }

    private fun cacheStreams(key: String, sources: List<Source>) {
        if (maxCacheEntries <= 0) return
        synchronized(cacheLock) {
            val now = clock()
            pruneExpiredLocked(now)
            streamCache[key] = CacheEntry(now, sources)
            val it = streamCache.entries.iterator()
            while (streamCache.size > maxCacheEntries && it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    /**
     * Every copy found, with the IPTV copy included. [onUpdate] gets the list progressively as each part arrives
     * (IPTV at once, then the user's TorBox files and each add-on independently), so one slow add-on never blocks
     * the rest of the Sources sheet.
     */
    suspend fun find(
        q: Query,
        key: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
        addonMetas: Map<String, AddonMeta> = emptyMap(),
        onUpdate: (List<Source>) -> Unit = {},
    ): List<Source> = findWithReport(q, key, addonUrls, disabledAddonIds, addonMetas, onUpdate).first

    suspend fun findWithReport(
        q: Query,
        key: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
        addonMetas: Map<String, AddonMeta> = emptyMap(),
        onUpdate: (List<Source>) -> Unit = {},
        onMeta: (AddonMeta) -> Unit = {},
    ): Pair<List<Source>, Report> {
        val started = System.nanoTime()
        val failures = java.util.Collections.synchronizedList(ArrayList<String>())
        val lock = Any()
        val found = ArrayList<Source>()
        fun emit(added: List<Source>) {
            val snapshot = synchronized(lock) {
                found += added
                dedupe(found)
            }
            onUpdate(snapshot)
        }
        q.iptv?.let { emit(listOf(it)) }

        var mineSearched = 0
        var mineWords = ""
        val addonCopies = AtomicInteger(0)
        val hashCount = AtomicInteger(0)
        val cachedCount = AtomicInteger(0)

        val streamAddons = addonUrls.filter { base ->
            val id = AddonClient.addonIdentity(base)
            id !in disabledAddonIds && !isNonStreamMeta(addonMetas[id])
        }

        var imdbFrom = if (q.imdbId != null) "TMDB" else null
        val imdb = q.imdbId ?: if (streamAddons.isEmpty() || cinemeta == null) null else
            withTimeoutOrNull(6_000) { cinemeta.imdbId(q.tv, listOf(q.title) + q.altTitles, q.year) }?.also { imdbFrom = "Cinemeta" }
        val qq = q.copy(imdbId = imdb)

        coroutineScope {
            val mineJob = async {
                if (key.isBlank()) return@async
                val hits = withTimeoutOrNull(8_000) { myTorBox(q, key, failures) { n, w -> mineSearched = n; mineWords = w } }
                if (hits == null) failures += "My TorBox: timeout"
                else if (hits.isNotEmpty()) emit(hits)
            }
            val addonJobs = streamAddons.map { base ->
                async {
                    val id = qq.imdbId ?: return@async
                    val addonId = AddonClient.addonIdentity(base)
                    val cachedName = synchronized(cacheLock) { addonNames[base] }
                    val name = if (cachedName != null) {
                        cachedName
                    } else {
                        val checked = addons.manifest(base) as? AddonClient.ManifestCheck.Ok
                        checked?.meta?.let(onMeta)
                        val m = checked?.manifest
                        if (m != null && !m.streams) return@async
                        m?.name?.also { n -> synchronized(cacheLock) { addonNames[base] = n } } ?: "Add-on"
                    }
                    val ck = "$base|${q.tv}|$id|${q.season}|${q.episode}"
                    val raw = cachedStreams(ck)
                        ?: when (val res = withTimeoutOrNull(ADDON_TIMEOUT_MS) { addons.fetchStreams(base, name, q.tv, id, q.season, q.episode, addonId) }) {
                            null -> {
                                failures += "$name: timeout"
                                return@async
                            }
                            is AddonClient.StreamResult.Failed -> {
                                failures += "$name: ${res.reason}"
                                return@async
                            }
                            is AddonClient.StreamResult.Ok -> {
                                cacheStreams(ck, res.sources)
                                res.sources
                            }
                        }
                    if (raw.isEmpty()) return@async
                    addonCopies.addAndGet(raw.size)
                    val hashesInRaw = raw.count { it.kind is Source.Kind.TorBoxHash }
                    hashCount.addAndGet(hashesInRaw)
                    val checked = checkHashes(raw, key, q, failures)
                    // What each add-on copy said and the mark it got (names only, never links), for the detailed log.
                    checked.take(25).forEach { c ->
                        AppLog.d("Sources", "Copy from $name: ${c.label.take(90)} → ${c.readiness.name.lowercase()} (${c.why ?: "-"})")
                    }
                    cachedCount.addAndGet(checked.count { it.kind is Source.Kind.TorBoxHash && it.readiness == Source.Readiness.READY })
                    if (checked.isNotEmpty()) emit(checked.map { it.copy(resolvedImdbId = id) })
                }
            }
            mineJob.await()
            addonJobs.awaitAll()
        }
        val list = synchronized(lock) { dedupe(found) }
        return list to Report(
            mine = list.count { it.origin == Source.Origin.MY_TORBOX }, mineSearched = mineSearched, minePart = key.isNotBlank(), mineWords = mineWords,
            addons = streamAddons.size, addonCopies = addonCopies.get(), hashes = hashCount.get(), cached = cachedCount.get(),
            imdb = imdb != null, imdbFrom = imdbFrom, failures = failures.toList(), ms = (System.nanoTime() - started) / 1_000_000,
        )
    }

    /** True when TorBox's cache answer applies to this copy: it plays through TorBox, or the add-on doesn't say which service. */
    private fun askTorBox(s: Source): Boolean = s.service == null || s.service == DebridService.TORBOX

    /** Torrent sources become "ready" when TorBox has them cached; without a key they can't play here at all. */
    /**
     * Asks TorBox about every copy whose torrent is known: torrent copies, and add-on links that name their torrent
     * (in `infoHash` or the link's path). TorBox's answer wins over what an add-on wrote. Without a key, torrent copies
     * can't play here and are left out; when the check fails they show as unverified, with the reason.
     */
    private suspend fun checkHashes(raw: List<Source>, key: String, q: Query, failures: MutableList<String>): List<Source> {
        val hashSources = raw.filter { it.kind is Source.Kind.TorBoxHash }
        // TorBox can only speak for links that play through TorBox. A Real-Debrid or AllDebrid link keeps what its
        // add-on wrote: TorBox's cache says nothing about another service's.
        val linkHashes = raw.mapNotNull { s -> (s.kind as? Source.Kind.DirectUrl)?.infoHash?.takeIf { askTorBox(s) } }
        if (key.isBlank()) return raw - hashSources.toSet()
        val hashes = (hashSources.map { (it.kind as Source.Kind.TorBoxHash).infoHash } + linkHashes).distinct()
        if (hashes.isEmpty()) return raw
        var failed: String? = null
        val cached = when (val r = torbox.checkCached(key, hashes)) {
            is TorBoxClient.Result.Ok -> r.value
            is TorBoxClient.Result.Err -> emptyMap<String, TorBoxClient.CachedTorrent>().also {
                failed = codeOf(r.failure)
                failures += "TorBox cache check: $failed"
            }
        }
        return raw.map { s ->
            when (val k = s.kind) {
                is Source.Kind.TorBoxHash -> {
                    val c = cached[k.infoHash.lowercase()]
                    when {
                        failed != null -> s.copy(readiness = Source.Readiness.UNVERIFIED, why = "TorBox couldn't be asked ($failed)")
                        c == null -> s.copy(readiness = Source.Readiness.NEEDS_FETCH, why = "TorBox doesn't have it yet")
                        else -> {
                            val file = TorBoxClient.pickFile(c.files, k.fileName, q.season, q.episode, k.videoSize)
                            val traits = if (file != null) SourceParser.traits("${s.label} ${file.name}", file.size).let { t -> if (t.height == null) t.copy(height = s.traits.height) else t } else s.traits
                            s.copy(origin = Source.Origin.TORBOX, readiness = Source.Readiness.READY, traits = traits, why = "TorBox confirmed it is cached")
                        }
                    }
                }
                is Source.Kind.DirectUrl -> {
                    if (!askTorBox(s)) return@map s
                    val h = k.infoHash ?: return@map s
                    when {
                        failed != null -> s
                        cached.containsKey(h) -> s.copy(readiness = Source.Readiness.READY, why = "TorBox confirmed it is cached")
                        else -> s.copy(readiness = Source.Readiness.NEEDS_FETCH, why = "TorBox doesn't have it yet; the add-on will ask TorBox to download it")
                    }
                }
                else -> s
            }
        }
    }

    /**
     * Films and episodes already in the user's TorBox account (torrents, Usenet and web downloads), matched by the
     * title's words in order and the year (or season and episode). Tries TMDB's other titles only when the library's
     * name finds nothing.
     */
    private suspend fun myTorBox(q: Query, key: String, failures: MutableList<String>, searched: (Int, String) -> Unit): List<Source> {
        val titles = (listOf(q.title) + q.altTitles).map { TitleWords.of(it) }.filter { it.isNotEmpty() }.distinct().take(3)
        var total = 0
        for (words in titles) {
            val items = when (val r = torbox.searchMine(key, words.joinToString(" "))) {
                is TorBoxClient.Result.Ok -> r.value
                is TorBoxClient.Result.Err -> {
                    failures += "My TorBox: ${codeOf(r.failure)}"
                    return emptyList()
                }
            }
            total += items.size
            searched(total, words.joinToString(" "))
            // Finished downloads are the ones with files (TorBox leaves `files` empty until then); `download_state`
            // isn't a reliable sign of completion, TorBox's docs say.
            val hits = items.mapNotNull { d ->
                val (file, traitText) = if (q.tv) {
                    val epFile = TorBoxClient.pickFile(d.files, null, q.season, q.episode) ?: return@mapNotNull null
                    val text = "${d.name} ${epFile.name}"
                    if (!TitleWords.matches(text, words, null)) return@mapNotNull null
                    epFile to text
                } else {
                    matchMovieFile(d, words, q.year) ?: return@mapNotNull null
                }
                Source(
                    id = "mine:${d.type.name}:${d.id}:${file.id}", origin = Source.Origin.MY_TORBOX, originName = "My TorBox",
                    kind = Source.Kind.TorBoxFile(d.id, file.id, d.type), traits = SourceParser.traits(traitText, file.size),
                    readiness = Source.Readiness.READY, label = file.name.substringAfterLast('/'), why = "Already in your TorBox",
                )
            }
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    private fun dedupe(list: List<Source>): List<Source> {
        val seenIds = HashSet<String>(list.size)
        return list.distinctBy { s ->
            when (val k = s.kind) {
                is Source.Kind.TorBoxHash -> "h:${k.infoHash}:${k.fileIdx}"
                is Source.Kind.TorBoxFile -> "f:${k.type}:${k.torrentId}:${k.fileId}"
                is Source.Kind.DirectUrl -> "u:${k.url}"
                is Source.Kind.Iptv -> "i:${k.streamId}"
            }
        }.mapIndexed { idx, s ->
            if (seenIds.add(s.id)) s else s.copy(id = "${s.id}#$idx")
        }
    }

    // ---------- Playing ----------

    sealed interface Resolved {
        /** An address to play, with headers for it; never logged (see [SourceSecrets]). */
        data class Play(val url: String, val headers: Map<String, String>) : Resolved
        /** [transient]: TorBox couldn't be reached or asked to wait, so the same copy may open on a later try. */
        data class Failed(val message: String, val transient: Boolean = false) : Resolved
    }

    /**
     * A resolved copy for a saved or matched pick: the address, or null when the copy is really gone (not cached
     * any more, the wrong key or plan, the file missing). A failure that may pass (TorBox unreachable, busy or rate
     * limited) throws [java.io.IOException], so a download waits and tries again instead of giving the copy up.
     */
    private fun playOrNull(r: Resolved): Resolved.Play? = when (r) {
        is Resolved.Play -> r
        is Resolved.Failed -> if (r.transient) throw java.io.IOException(r.message) else null
    }

    /**
     * The IMDb number to ask an add-on with. Null when Cinemeta answered that it doesn't know the title; a lookup
     * that timed out throws [java.io.IOException], since the title may well be found on the next try.
     */
    private suspend fun imdbFor(query: Query, saved: String?): String? {
        query.imdbId?.let { return it }
        saved?.let { return it }
        val c = cinemeta ?: return null
        return when (val result = withTimeoutOrNull(6_000) { c.lookup(query.tv, listOf(query.title) + query.altTitles, query.year) }) {
            is Cinemeta.Outcome.Found -> result.id
            Cinemeta.Outcome.NotFound -> null
            Cinemeta.Outcome.TemporaryFailure, null -> throw java.io.IOException("Could not check the title's IMDb number. Try again.")
        }
    }

    /** The address for a chosen source, asked for just before playing (TorBox links must be started within 3 hours). */
    suspend fun resolve(s: Source, key: String, season: Int?, episode: Int?): Resolved {
        val r = when (val k = s.kind) {
            is Source.Kind.DirectUrl -> Resolved.Play(k.url, k.headers)
            is Source.Kind.Iptv -> Resolved.Failed("IPTV copies play directly")
            is Source.Kind.TorBoxFile -> linkOf(key, k.torrentId, k.fileId, k.type)
            is Source.Kind.TorBoxHash -> {
                if (key.isBlank()) return Resolved.Failed("Sign in to TorBox to play this copy")
                when (val added = torbox.add(key, k.infoHash, allowUncached = false)) {
                    is TorBoxClient.Result.Err -> Resolved.Failed(messageFor(added.failure), isTransient(added.failure))
                    is TorBoxClient.Result.Ok -> {
                        val files = when (val listed = torbox.files(key, added.value)) {
                            is TorBoxClient.Result.Ok -> listed.value.ifEmpty {
                                return Resolved.Failed("TorBox is still preparing the file list. Try again.", true)
                            }
                            is TorBoxClient.Result.Err ->
                                if (isTransient(listed.failure)) return Resolved.Failed(messageFor(listed.failure), true) else emptyList()
                        }
                        val file = TorBoxClient.pickFile(files, k.fileName, season, episode, k.videoSize)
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

    private suspend fun linkOf(key: String, id: Long, fileId: Long, type: Source.DownloadType = Source.DownloadType.TORRENT): Resolved {
        if (key.isBlank()) return Resolved.Failed("Sign in to TorBox to play this copy")
        return when (val r = torbox.link(key, id, fileId, type)) {
            is TorBoxClient.Result.Ok -> if (r.value.startsWith("https://") || r.value.startsWith("http://")) Resolved.Play(r.value, emptyMap()) else Resolved.Failed("TorBox didn't give a link")
            is TorBoxClient.Result.Err -> Resolved.Failed(messageFor(r.failure), isTransient(r.failure))
        }
    }

    /**
     * "Test sources" in Settings: checks the TorBox key and plan, that searching the user's TorBox answers, each
     * add-on's manifest, and a read-only sample stream probe (without adding anything to TorBox). Lines hold names,
     * hosts, counts and TorBox's codes, never a key or an address.
     */
    suspend fun probe(
        key: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
        addonMetas: Map<String, AddonMeta> = emptyMap(),
        onMeta: (AddonMeta) -> Unit = {},
    ): List<String> {
        val out = ArrayList<String>()
        fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
        if (key.isBlank()) out += "TorBox: not signed in"
        else {
            var t0 = System.nanoTime()
            when (val r = torbox.account(key)) {
                is TorBoxClient.Result.Ok -> out += "TorBox: signed in, ${r.value.planName} plan (${ms(t0)} ms)"
                is TorBoxClient.Result.Err -> out += "TorBox: ${messageFor(r.failure)} (${codeOf(r.failure)})"
            }
            t0 = System.nanoTime()
            when (val r = torbox.searchMine(key, "1080p")) {
                is TorBoxClient.Result.Ok -> out += "Your TorBox downloads: searchable, ${r.value.size} named 1080p (${ms(t0)} ms)"
                is TorBoxClient.Result.Err -> out += "Your TorBox downloads: ${codeOf(r.failure)}"
            }
        }
        if (addonUrls.isEmpty()) out += "Add-ons: none. Add AIOStreams, Duck-Tools, or another Stremio add-on to find new copies."
        for (base in addonUrls) {
            val id = AddonClient.addonIdentity(base)
            val host = runCatching { java.net.URI(base).host }.getOrNull() ?: "add-on"
            if (id in disabledAddonIds) {
                val knownName = addonMetas[id]?.name?.takeIf { it.isNotBlank() } ?: "Add-on"
                out += "$knownName · $host: disabled"
                continue
            }
            val t0 = System.nanoTime()
            when (val m = addons.manifest(base)) {
                is AddonClient.ManifestCheck.Rejected -> {
                    val now = System.currentTimeMillis()
                    val prev = addonMetas[id]
                    onMeta(
                        (prev ?: AddonMeta(id = id, name = host)).copy(
                            lastCheckedAt = now,
                            lastError = AddonClient.safeError(m.reason),
                        ),
                    )
                    out += "Add-on · $host: ${m.reason}"
                }
                is AddonClient.ManifestCheck.Ok -> {
                    m.meta?.let(onMeta)
                    if (!m.manifest.streams) {
                        val kindLabel = when {
                            m.manifest.catalogs.isNotEmpty() && m.manifest.subtitles -> "${m.manifest.catalogs.size} catalog(s) + subtitles"
                            m.manifest.catalogs.isNotEmpty() -> "${m.manifest.catalogs.size} catalog(s)"
                            else -> "subtitles only"
                        }
                        out += "${m.manifest.name} · $host: OK, $kindLabel (${ms(t0)} ms)"
                        continue
                    }
                    val types = m.manifest.types
                    val sampleSeries = types.isNotEmpty() && "movie" !in types && "series" in types
                    val sampleId = if (sampleSeries) SAMPLE_SERIES_IMDB else SAMPLE_MOVIE_IMDB
                    val t1 = System.nanoTime()
                    val sampleLine = when (
                        val sr = withTimeoutOrNull(ADDON_TIMEOUT_MS) {
                            addons.fetchStreams(base, m.manifest.name, sampleSeries, sampleId, if (sampleSeries) 1 else null, if (sampleSeries) 1 else null, id)
                        }
                    ) {
                        null -> "sample stream timed out"
                        is AddonClient.StreamResult.Failed -> "sample stream failed (${sr.reason})"
                        is AddonClient.StreamResult.Ok -> {
                            val total = sr.sources.size
                            val ready = sr.sources.count { it.readiness == Source.Readiness.READY }
                            val hashes = sr.sources.count { it.kind is Source.Kind.TorBoxHash }
                            val uncachedDirect = sr.sources.count { it.kind is Source.Kind.DirectUrl && it.readiness == Source.Readiness.NEEDS_FETCH }
                            val extra = buildList {
                                if (ready > 0) add("$ready ready")
                                if (uncachedDirect > 0) add("$uncachedDirect uncached")
                                if (hashes > 0) add("$hashes torrent")
                            }.joinToString(", ")
                            if (total == 0) "0 streams on test title — check your TorBox key and scrapers inside this add-on (${ms(t1)} ms)"
                            else "$total streams on test title${if (extra.isNotEmpty()) " ($extra)" else ""} (${ms(t1)} ms)"
                        }
                    }
                    val typesStr = if (types.isNotEmpty()) ", ${types.joinToString("/")}" else ""
                    out += "${m.manifest.name} · $host: OK$typesStr (${ms(t0)} ms) · $sampleLine"
                }
            }
        }
        if (cinemeta != null && addonUrls.isNotEmpty()) out += "IMDb numbers: from TMDB, else Cinemeta (exact title and year only)"
        return out
    }

    /**
     * The chosen copy, or when it can't be resolved (gone from TorBox's cache, a limit, the right file missing), the
     * next ready copies after it that are no better than it, up to [maxTries] in all; null when none resolved, so the
     * caller plays IPTV. [onSkip] gets each failure's message as the next copy is tried.
     */
    suspend fun resolveFirst(
        chosen: Source,
        ranked: List<Source>,
        key: String,
        season: Int?,
        episode: Int?,
        maxTries: Int = 3,
        onSkip: (Source, String) -> Unit = { _, _ -> },
    ): Pair<Source, Resolved.Play>? {
        val after = ranked.dropWhile { it.id != chosen.id }.drop(1)
            .filter { (it.readiness == Source.Readiness.READY || it.readiness == Source.Readiness.UNVERIFIED) && it.origin != Source.Origin.IPTV && (it.traits.height ?: 0) <= (chosen.traits.height ?: Int.MAX_VALUE) }
        for (s in (listOf(chosen) + after).take(maxTries)) {
            when (val r = resolve(s, key, season, episode)) {
                is Resolved.Play -> return s to r
                is Resolved.Failed -> onSkip(s, r.message)
            }
        }
        return null
    }

    /**
     * Resolves a previously chosen [SavedSource] without running a full fan-out search:
     * - `torbox_file`: direct TorBox download link (1 API call).
     * - `torbox_hash`: direct TorBox cached torrent resolution (`allowUncached = false`).
     * - `addon`: targets ONLY the single enabled add-on matching `saved.addonId` (checking warm `streamCache` first)
     *   and matches the exact stream by `urlHash` -> `infoHash` -> `(label, sizeBytes, height, service, bingeGroup)`.
     *   Returns `null` if missing (never silently picks a different quality).
     */
    suspend fun resolveSavedSource(
        saved: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): Pair<Source, Resolved.Play>? = try {
        resolveSavedSourceChecked(saved, query, torboxKey, addonUrls, disabledAddonIds)
    } catch (_: java.io.IOException) {
        null
    }

    private suspend fun resolveSavedSourceChecked(
        saved: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): Pair<Source, Resolved.Play>? {
        val svc = saved.service?.let { code -> DebridService.entries.firstOrNull { it.code == code } }
        val traits = MediaTraits(height = saved.height, sizeBytes = saved.sizeBytes)
        return when (saved.kind) {
            "torbox_file" -> {
                val tid = saved.torrentId ?: return null
                val fid = saved.fileId ?: return null
                val src = Source(
                    id = "saved:tbfile:$tid:$fid",
                    origin = Source.Origin.MY_TORBOX,
                    originName = saved.originName.ifEmpty { "My TorBox" },
                    kind = Source.Kind.TorBoxFile(tid, fid, Source.DownloadType.of(saved.downloadType)),
                    traits = traits,
                    readiness = Source.Readiness.READY,
                    label = saved.label,
                    bingeGroup = saved.bingeGroup,
                    service = svc,
                    addonId = saved.addonId,
                )
                val r = playOrNull(resolve(src, torboxKey, query.season, query.episode)) ?: return null
                src to r
            }
            "torbox_hash" -> {
                val hash = saved.infoHash?.takeIf { it.isNotBlank() } ?: return null
                val src = Source(
                    id = "saved:tbhash:$hash:${saved.fileIdx ?: -1}",
                    origin = Source.Origin.TORBOX,
                    originName = saved.originName.ifEmpty { "TorBox" },
                    kind = Source.Kind.TorBoxHash(hash, saved.fileIdx, saved.fileName, saved.videoSize),
                    traits = traits,
                    readiness = Source.Readiness.READY,
                    label = saved.label,
                    bingeGroup = saved.bingeGroup,
                    service = svc,
                    addonId = saved.addonId,
                )
                val r = playOrNull(resolve(src, torboxKey, query.season, query.episode)) ?: return null
                src to r
            }
            "addon" -> {
                val targetAddonId = saved.addonId?.takeIf { it.isNotBlank() && it !in disabledAddonIds } ?: return null
                val base = addonUrls.firstOrNull { AddonClient.addonIdentity(it) == targetAddonId } ?: return null
                val imdb = imdbFor(query, saved.imdbId) ?: return null
                val streams = fetchSingleAddonStreams(base, targetAddonId, query, imdb)
                val matched = matchSavedAddonStream(streams, saved) ?: return null
                val r = playOrNull(resolve(matched, torboxKey, query.season, query.episode)) ?: return null
                matched.copy(resolvedImdbId = imdb) to r
            }
            else -> null
        }
    }

    sealed interface ResolveOutcome {
        data class Found(val source: Source, val play: Resolved.Play) : ResolveOutcome
        data class NotFound(val reason: String) : ResolveOutcome
        data class TemporaryFailure(val reason: String) : ResolveOutcome
    }

    suspend fun resolveSavedSourceOutcome(
        saved: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): ResolveOutcome = try {
        val found = resolveSavedSourceChecked(saved, query, torboxKey, addonUrls, disabledAddonIds)
        if (found != null) ResolveOutcome.Found(found.first, found.second)
        else ResolveOutcome.NotFound("This source is no longer available.")
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (e: java.io.IOException) {
        ResolveOutcome.TemporaryFailure(e.message ?: "Network error while looking up source.")
    } catch (e: Exception) {
        ResolveOutcome.TemporaryFailure(e.message ?: "Could not reach source right now.")
    }

    suspend fun resolveBingeNextOutcome(
        prev: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): ResolveOutcome {
        if (prev.bingeGroup.isNullOrBlank() || prev.addonId.isNullOrBlank()) {
            return ResolveOutcome.NotFound("This source does not support episode matching.")
        }
        return try {
            val found = resolveBingeNextChecked(prev, query, torboxKey, addonUrls, disabledAddonIds)
            if (found != null) ResolveOutcome.Found(found.first, found.second)
            else ResolveOutcome.NotFound("No matching copy for this episode.")
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: java.io.IOException) {
            ResolveOutcome.TemporaryFailure(e.message ?: "Network error while looking up matching episode.")
        } catch (e: Exception) {
            ResolveOutcome.TemporaryFailure(e.message ?: "Could not check for a matching episode right now.")
        }
    }

    /** Matches `bingeGroup` + `addonId` for next episodes in a series. */
    suspend fun resolveBingeNext(
        prev: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): Pair<Source, Resolved.Play>? = try {
        resolveBingeNextChecked(prev, query, torboxKey, addonUrls, disabledAddonIds)
    } catch (_: java.io.IOException) {
        null
    }

    private suspend fun resolveBingeNextChecked(
        prev: SavedSource,
        query: Query,
        torboxKey: String,
        addonUrls: List<String>,
        disabledAddonIds: Set<String> = emptySet(),
    ): Pair<Source, Resolved.Play>? {
        val binge = prev.bingeGroup?.takeIf { it.isNotBlank() } ?: return null
        val targetAddonId = prev.addonId?.takeIf { it.isNotBlank() && it !in disabledAddonIds } ?: return null
        val base = addonUrls.firstOrNull { AddonClient.addonIdentity(it) == targetAddonId } ?: return null
        val imdb = imdbFor(query, prev.imdbId) ?: return null
        val streams = fetchSingleAddonStreams(base, targetAddonId, query, imdb)
        val matched = streams.firstOrNull { it.bingeGroup == binge && it.addonId == targetAddonId } ?: return null
        val r = playOrNull(resolve(matched, torboxKey, query.season, query.episode)) ?: return null
        return matched.copy(resolvedImdbId = imdb) to r
    }

    internal data class SubtitleResults(val hits: List<AddonClient.ExternalSubtitle>, val message: String? = null)

    internal suspend fun fetchSubtitles(
        query: Query,
        enabled: List<SubtitleProvider>,
        log: (String) -> Unit = {},
    ): SubtitleResults {
        val type = if (query.tv) "series" else "movie"
        if (enabled.isEmpty()) return SubtitleResults(emptyList(), "Enable a subtitle source in Settings.")
        val imdb = query.imdbId?.takeIf(AddonClient.IMDB::matches) ?: run {
            val lookup = withTimeoutOrNull(6_000) {
                cinemeta?.lookup(query.tv, listOf(query.title) + query.altTitles, query.year)
            }
            if (lookup !is Cinemeta.Outcome.Found) {
                val missing = lookup == Cinemeta.Outcome.NotFound
                log("IMDb identification " + if (missing) "unmatched" else "unavailable")
                return SubtitleResults(emptyList(), if (missing) "No matching IMDb title." else "Title lookup unavailable. Try again.")
            }
            lookup.id
        }
        val target = if (query.tv) "$imdb:${query.season}:${query.episode}" else imdb
        val batches = coroutineScope {
            enabled.map { source ->
                async {
                    val base = source.base
                    val result = withTimeoutOrNull(ADDON_TIMEOUT_MS) {
                        val meta = source.meta ?: (addons.manifest(base) as? AddonClient.ManifestCheck.Ok)?.meta
                        addons.subtitleBatch(base, meta?.name?.ifBlank { null } ?: "Add-on", type, imdb, query.season, query.episode, meta)
                    } ?: AddonClient.SubtitleBatch(error = "timeout")
                    log("source=$source title=$target raw=${result.raw} kept=${result.hits.size} status=${result.error ?: "OK"}")
                    result
                }
            }.awaitAll()
        }
        val hits = batches.flatMap { it.hits }.distinctBy { it.url }
        val message = when {
            hits.isNotEmpty() -> null
            batches.all { it.error == "unsupported" } -> "No enabled source supports this title."
            batches.any { it.error != null && it.error != "unsupported" } -> "Subtitle source unavailable. Try again."
            else -> "No external subtitles found for this title."
        }
        return SubtitleResults(hits, message)
    }

    private suspend fun fetchSingleAddonStreams(base: String, addonId: String, query: Query, imdbId: String): List<Source> {
        val ck = "$base|${query.tv}|$imdbId|${query.season}|${query.episode}"
        cachedStreams(ck)?.let { return it }
        val cachedName = synchronized(cacheLock) { addonNames[base] }
        val name = cachedName ?: (addons.manifest(base) as? AddonClient.ManifestCheck.Ok)?.manifest?.name?.also { n ->
            synchronized(cacheLock) { addonNames[base] = n }
        } ?: "Add-on"
        return when (val res = withTimeoutOrNull(ADDON_TIMEOUT_MS) {
            addons.fetchStreams(base, name, query.tv, imdbId, query.season, query.episode, addonId)
        }) {
            is AddonClient.StreamResult.Ok -> {
                cacheStreams(ck, res.sources)
                res.sources
            }
            is AddonClient.StreamResult.Failed -> throw java.io.IOException("Could not reach the add-on. Try again.")
            null -> throw java.io.IOException("The add-on timed out. Try again.")
        }
    }

    private fun matchSavedAddonStream(streams: List<Source>, saved: SavedSource): Source? {
        if (streams.isEmpty()) return null
        if (!saved.urlHash.isNullOrBlank()) {
            streams.firstOrNull { s ->
                val url = (s.kind as? Source.Kind.DirectUrl)?.url ?: return@firstOrNull false
                urlHash16(url) == saved.urlHash
            }?.let { return it }
        }
        if (!saved.infoHash.isNullOrBlank()) {
            streams.firstOrNull { s ->
                val h = when (val k = s.kind) {
                    is Source.Kind.DirectUrl -> k.infoHash
                    is Source.Kind.TorBoxHash -> k.infoHash
                    else -> null
                }
                h != null && h.equals(saved.infoHash, ignoreCase = true)
            }?.let { return it }
        }
        return streams.firstOrNull { s ->
            s.label == saved.label &&
                s.traits.sizeBytes == saved.sizeBytes &&
                s.traits.height == saved.height &&
                s.service?.code == saved.service &&
                s.bingeGroup == saved.bingeGroup
        }
    }

    private fun urlHash16(text: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) sb.append("%02x".format(java.util.Locale.ROOT, bytes[i]))
        return sb.toString()
    }

    private fun isNonStreamMeta(meta: AddonMeta?): Boolean =
        meta != null && meta.resources.isNotEmpty() && "stream" !in meta.resources

    companion object {
        const val STREAM_TTL_MS = 10 * 60_000L
        const val MAX_CACHE_ENTRIES = 32
        private const val MAX_ADDON_NAME_ENTRIES = 32
        const val ADDON_TIMEOUT_MS = 20_000L
        const val SAMPLE_MOVIE_IMDB = "tt0133093"
        const val SAMPLE_SERIES_IMDB = "tt0944947"

        /**
         * Matches a movie download safely: when there is a single non-sample video file, matching against the
         * download name + filename is unambiguous; when a download holds multiple video files (such as a double
         * feature or movie pack), every file's own name is checked individually and the pack is omitted unless
         * there is one unambiguous match.
         */
        internal fun matchMovieFile(
            download: TorBoxClient.MyDownload,
            words: List<String>,
            year: String?,
        ): Pair<TorBoxClient.TbFile, String>? {
            val videos = download.files.filter { TorBoxClient.isVideo(it) && !it.name.contains("sample", ignoreCase = true) }
            if (videos.isEmpty()) return null
            if (videos.size == 1) {
                val f = videos.single()
                val text = "${download.name} ${f.name}"
                return if (TitleWords.matches(text, words, year)) f to text else null
            }
            val matched = videos.mapNotNull { f ->
                val base = f.name.substringAfterLast('/')
                if (TitleWords.matches(base, words, year)) f to base else null
            }
            return matched.singleOrNull()
        }

        /** TorBox's error code, or the kind of failure, for the log. */
        fun codeOf(f: TorBoxClient.Failure): String = when (f) {
            TorBoxClient.Failure.BadKey -> "BAD_TOKEN"
            is TorBoxClient.Failure.NotAllowed -> "PLAN_RESTRICTED"
            is TorBoxClient.Failure.RateLimited -> "RATE_LIMIT ${f.retryAfterSec}s"
            TorBoxClient.Failure.NotCached -> "DOWNLOAD_NOT_CACHED"
            is TorBoxClient.Failure.Refused -> f.code ?: "refused"
            TorBoxClient.Failure.Unreachable -> "unreachable"
        }

        /**
         * Whether a TorBox refusal may pass by itself: TorBox unreachable, busy, rate limited or briefly unable to
         * fetch. A bad key, a plan limit, a copy no longer cached or a size limit stays until the viewer acts.
         */
        fun isTransient(f: TorBoxClient.Failure): Boolean = when (f) {
            TorBoxClient.Failure.Unreachable, is TorBoxClient.Failure.RateLimited -> true
            is TorBoxClient.Failure.Refused -> when {
                // A server error or a timeout passes by itself, whatever code TorBox put in the body.
                f.httpStatus == 408 || f.httpStatus in 500..599 -> true
                // 429 carries an account limit: busy (ACTIVE_LIMIT, COOLDOWN_LIMIT) passes, the daily or monthly
                // quota doesn't.
                else -> f.code == "BAD_RESPONSE" || f.code in TRANSIENT_CODES || f.code == "HTTP 408" || f.code?.startsWith("HTTP 5") == true
            }
            else -> false
        }

        private val TRANSIENT_CODES = setOf("ACTIVE_LIMIT", "COOLDOWN_LIMIT", "DOWNLOAD_METADATA_ERROR", "DOWNLOAD_SERVER_OFFLINE")

        fun messageFor(f: TorBoxClient.Failure): String = when (f) {
            TorBoxClient.Failure.BadKey -> "TorBox didn't accept the saved key. Sign in again in Settings."
            is TorBoxClient.Failure.NotAllowed -> "Your TorBox plan doesn't include this."
            is TorBoxClient.Failure.RateLimited -> "TorBox is busy. Try again in ${f.retryAfterSec} s."
            TorBoxClient.Failure.NotCached -> "TorBox no longer has this copy ready."
            is TorBoxClient.Failure.Refused -> when (f.code) {
                "ACTIVE_LIMIT" -> "Your TorBox downloads are all busy. Try again later."
                "MONTHLY_LIMIT", "DAILY_BANDWIDTH_LIMIT_EXCEEDED" -> "You've reached TorBox's daily or monthly limit."
                "COOLDOWN_LIMIT" -> "TorBox asks to wait a little before adding more."
                "DOWNLOAD_TOO_LARGE" -> "This copy is too large for your TorBox plan (Free 10 GB, Essential and Standard 200 GB, Pro 1 TB)."
                "DOWNLOAD_METADATA_ERROR", "DOWNLOAD_SERVER_OFFLINE" -> "TorBox couldn't get this copy just now. Try again in a minute."
                else -> f.detail.ifBlank { "TorBox refused this copy." }
            }
            TorBoxClient.Failure.Unreachable -> "Couldn't reach TorBox."
        }
    }
}

/**
 * Matching a library title against file and release names: the title's words must appear in order and next to
 * each other, at the start of a name or just before its year or season ("Pick.Up.Lines" isn't "Up"), and the year
 * when there is one. Apostrophes are dropped before splitting
 * ("Schindler's" is "schindlers", as release names write it); single letters other than numbers are dropped.
 */
object TitleWords {
    // Letters, numbers and combining marks (Bengali and Hindi vowel signs are marks, not letters).
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val APOS = Regex("[\'\u2019`]")
    private val STOP = setOf("the", "a", "an", "of", "and", "&")
    private val AFTER_TITLE = Regex("(19|20)\\d{2}|s\\d{1,2}(e\\d{1,3})?|\\d{1,2}x\\d{2,3}|season")

    fun of(title: String): List<String> = significant(tokens(TitleParts.parse(title).title)).take(8)

    private fun significant(t: List<String>) = t.filter { it !in STOP && (it.length > 1 || it.all(Char::isDigit)) }

    private fun tokens(text: String): List<String> = APOS.replace(text.lowercase(), "").split(SPLIT).filter { it.isNotEmpty() }

    fun matches(text: String, words: List<String>, year: String?): Boolean {
        if (words.isEmpty()) return false
        // Stop words are dropped from both sides, so "The Lord of the Rings" matches "Lord.of.the.Rings".
        val have = significant(tokens(text))
        // Release names start with the title and put the year or season right after it, so a run counts at the start
        // of a name or when the year, a season or an episode follows it ("Up.2009", not "Pick.Up.Lines.2009").
        val run = (0..have.size - words.size).any { i ->
            words.indices.all { j -> have[i + j] == words[j] } && (i == 0 || have.getOrNull(i + words.size)?.let { AFTER_TITLE.matches(it) } == true)
        }
        if (!run) return false
        val y = year?.trim()?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) } ?: return true
        return y in have
    }
}
