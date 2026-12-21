package dev.relay.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One external recommendation or catalog rail matched against the local IPTV library. */
data class ExternalRail(
    val key: String,
    val title: String,
    val addonName: String,
    val items: List<TitleRef>,
)

/**
 * Clean provider boundary for external recommendation / catalog rails (Stremio catalog add-ons such as Recommendr,
 * AIOMetadata, and AIOLists; future REST providers with watch-history feedback can plug in here without changing
 * Home or Suggestions).
 */
interface ExternalRailProvider {
    val id: String
    suspend fun loadRails(
        addonUrls: List<String>,
        disabledAddonIds: Set<String>,
        addonMetas: Map<String, AddonMeta>,
        movies: List<Movie>,
        series: List<Series>,
        movieRef: (Movie) -> TitleRef,
        seriesRef: (Series) -> TitleRef,
        imdbToTmdb: Map<Pair<Boolean, String>, String>,
        allowed: (TitleRef) -> Boolean,
        dismissed: Map<String, Long>,
        langs: LangRank,
    ): List<ExternalRail>

    fun clearCache()
}

/**
 * Fetches `/catalog/{type}/{id}.json` from enabled Stremio catalog add-ons with bounded concurrency, strict timeouts,
 * and short-lived in-memory caching suitable for 32-bit Android TVs (384 MB heap).
 *
 * Library matching uses ONLY in-memory TMDB IMDb->TMDB mappings plus a single-pass `tmdbId` + normalized title/year
 * scan—zero disk I/O during matching.
 */
class StremioCatalogRailProvider(
    private val addons: AddonClient,
    private val clock: () -> Long = System::currentTimeMillis,
) : ExternalRailProvider {
    override val id: String = "stremio-catalogs"

    private data class CacheEntry(val at: Long, val items: List<AddonClient.CatalogItem>)

    private val lock = Any()
    private val rawCache = object : LinkedHashMap<String, CacheEntry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > MAX_CACHED_CATALOGS
    }
    private val gate = Semaphore(CONCURRENCY)

    override fun clearCache() {
        synchronized(lock) { rawCache.clear() }
    }

    private fun cachedRaw(key: String): List<AddonClient.CatalogItem>? = synchronized(lock) {
        val now = clock()
        val entry = rawCache[key] ?: return null
        if (now - entry.at >= CATALOG_TTL_MS) {
            rawCache.remove(key)
            return null
        }
        entry.items
    }

    private fun cacheRaw(key: String, items: List<AddonClient.CatalogItem>) = synchronized(lock) {
        rawCache[key] = CacheEntry(clock(), items)
    }

    override suspend fun loadRails(
        addonUrls: List<String>,
        disabledAddonIds: Set<String>,
        addonMetas: Map<String, AddonMeta>,
        movies: List<Movie>,
        series: List<Series>,
        movieRef: (Movie) -> TitleRef,
        seriesRef: (Series) -> TitleRef,
        imdbToTmdb: Map<Pair<Boolean, String>, String>,
        allowed: (TitleRef) -> Boolean,
        dismissed: Map<String, Long>,
        langs: LangRank,
    ): List<ExternalRail> {
        if (addonUrls.isEmpty() || (movies.isEmpty() && series.isEmpty())) return emptyList()
        val targets = selectTargets(addonUrls, disabledAddonIds, addonMetas)
        if (targets.isEmpty()) return emptyList()

        val fetched: List<Pair<CatalogTarget, List<AddonClient.CatalogItem>>> =
            withTimeoutOrNull(TOTAL_BUDGET_MS) {
                coroutineScope {
                    targets.map { target ->
                        async {
                            val ck = "${target.addonId}:${target.catalog.type}:${target.catalog.id}"
                            val cached = cachedRaw(ck)
                            val items = cached ?: gate.withPermit {
                                cachedRaw(ck) ?: try {
                                    when (
                                        val res = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                                            addons.fetchCatalog(target.base, target.catalog.type, target.catalog.id)
                                        }
                                    ) {
                                        is AddonClient.CatalogResult.Ok -> {
                                            cacheRaw(ck, res.items)
                                            res.items
                                        }
                                        else -> emptyList()
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Exception) {
                                    emptyList()
                                }
                            }
                            target to items
                        }
                    }.awaitAll()
                }
            } ?: emptyList()

        val nonEmpty = fetched.filter { it.second.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()

        return withContext(Dispatchers.Default) {
            matchAllRails(nonEmpty, movies, series, movieRef, seriesRef, imdbToTmdb, allowed, dismissed, langs)
        }
    }

    internal data class CatalogTarget(
        val base: String,
        val addonId: String,
        val addonName: String,
        val catalog: AddonCatalogSummary,
    )

    companion object {
        const val MAX_RAILS_TOTAL = 4
        const val MAX_RAILS_PER_ADDON = 2
        const val CATALOG_TTL_MS = 30 * 60_000L
        const val FETCH_TIMEOUT_MS = 6_000L
        const val TOTAL_BUDGET_MS = 10_000L
        private const val CONCURRENCY = 2
        private const val MAX_CACHED_CATALOGS = 16

        /** Selects up to [MAX_RAILS_TOTAL] browsable (non-search-required) catalogs across enabled add-ons. */
        internal fun selectTargets(
            addonUrls: List<String>,
            disabledAddonIds: Set<String>,
            addonMetas: Map<String, AddonMeta>,
        ): List<CatalogTarget> {
            val out = ArrayList<CatalogTarget>(MAX_RAILS_TOTAL)
            for (base in addonUrls) {
                if (out.size >= MAX_RAILS_TOTAL) break
                val id = AddonClient.addonIdentity(base)
                if (id in disabledAddonIds) continue
                val meta = addonMetas[id] ?: continue
                if (meta.configurationRequired || "catalog" !in meta.resources) continue
                val browsable = meta.catalogs.filter { !it.requiresSearch && (it.type == "movie" || it.type == "series") }
                if (browsable.isEmpty()) continue
                val addonName = meta.name.ifBlank { AddonClient.displayName("", base).removePrefix(" · ") }
                var addedForAddon = 0
                for (cat in browsable) {
                    if (addedForAddon >= MAX_RAILS_PER_ADDON || out.size >= MAX_RAILS_TOTAL) break
                    out += CatalogTarget(base = base, addonId = id, addonName = addonName, catalog = cat)
                    addedForAddon++
                }
            }
            return out
        }

        /**
         * Single-pass library scan matching all fetched catalogs at once (zero disk I/O):
         * matches `tmdb:<id>` directly, `tt<id>` via in-memory [imdbToTmdb] map, and falls back to normalized
         * `cleanTitle` + `year`. Preserves upstream catalog order and drops rails with 0 matches.
         */
        internal fun matchAllRails(
            fetched: List<Pair<CatalogTarget, List<AddonClient.CatalogItem>>>,
            movies: List<Movie>,
            series: List<Series>,
            movieRef: (Movie) -> TitleRef,
            seriesRef: (Series) -> TitleRef,
            imdbToTmdb: Map<Pair<Boolean, String>, String>,
            allowed: (TitleRef) -> Boolean,
            dismissed: Map<String, Long>,
            langs: LangRank,
        ): List<ExternalRail> {
            val allItems = fetched.flatMap { it.second }
            if (allItems.isEmpty()) return emptyList()

            val byTmdb = HashMap<String, MutableList<TitleRef>>()
            val byName = HashMap<String, MutableList<TitleRef>>()

            fun scanKind(tv: Boolean, kindItems: List<AddonClient.CatalogItem>) {
                if (kindItems.isEmpty()) return
                val prefix = if (tv) "s" else "m"
                val wantTmdb = HashSet<String>(kindItems.size * 2)
                val wantNames = HashSet<String>(kindItems.size * 2)
                val anchors = HashSet<String>(kindItems.size * 2)
                for (item in kindItems) {
                    item.tmdbId?.let { wantTmdb += it }
                    item.imdbId?.let { imdb -> imdbToTmdb[tv to imdb]?.let { wantTmdb += it } }
                    val clean = SearchText.norm(Tmdb.cleanTitle(item.name))
                    if (clean.length >= 3) {
                        wantNames += clean
                        val anchor = clean.split(' ').maxByOrNull { it.length }
                        if (anchor != null && anchor.length >= 2) anchors += anchor
                    }
                }
                val minLen = anchors.minOfOrNull { it.length } ?: 0
                val maxLen = anchors.maxOfOrNull { it.length } ?: 0
                val buf = StringBuilder(32)
                if (tv) {
                    for (sr in series) {
                        val tmdb = Tmdb.validTmdbId(sr.tmdbId)
                        if (tmdb != null && tmdb in wantTmdb) {
                            byTmdb.getOrPut("$prefix:$tmdb") { ArrayList() }.add(seriesRef(sr))
                            continue
                        }
                        if (anchors.isNotEmpty() && SearchText.containsAnyWord(sr.name, anchors, minLen, maxLen, buf)) {
                            val clean = SearchText.norm(Tmdb.cleanTitle(sr.name))
                            if (clean in wantNames) byName.getOrPut("$prefix:$clean") { ArrayList() }.add(seriesRef(sr))
                        }
                    }
                } else {
                    for (m in movies) {
                        val tmdb = Tmdb.validTmdbId(m.tmdbId)
                        if (tmdb != null && tmdb in wantTmdb) {
                            byTmdb.getOrPut("$prefix:$tmdb") { ArrayList() }.add(movieRef(m))
                            continue
                        }
                        if (anchors.isNotEmpty() && SearchText.containsAnyWord(m.name, anchors, minLen, maxLen, buf)) {
                            val clean = SearchText.norm(Tmdb.cleanTitle(m.name))
                            if (clean in wantNames) byName.getOrPut("$prefix:$clean") { ArrayList() }.add(movieRef(m))
                        }
                    }
                }
            }

            scanKind(false, allItems.filter { it.type == "movie" })
            scanKind(true, allItems.filter { it.type == "series" })

            val rails = ArrayList<ExternalRail>(fetched.size)
            for ((target, items) in fetched) {
                val seenGroups = HashSet<String>()
                val matched = ArrayList<TitleRef>(Recommendations.ROW)
                for (item in items) {
                    if (matched.size >= Recommendations.ROW) break
                    val tv = item.type == "series"
                    val prefix = if (tv) "s" else "m"
                    val resolvedTmdb = item.tmdbId ?: item.imdbId?.let { imdbToTmdb[tv to it] }
                    val idHits = resolvedTmdb?.let { byTmdb["$prefix:$it"] }.orEmpty()
                    val nameHits = if (idHits.isNotEmpty() || item.name.isBlank()) {
                        emptyList()
                    } else {
                        val clean = SearchText.norm(Tmdb.cleanTitle(item.name))
                        byName["$prefix:$clean"].orEmpty().filter { t ->
                            item.year == null || t.year == null || t.year.take(4) == item.year
                        }
                    }
                    val copies = if (idHits.isNotEmpty()) idHits else nameHits
                    if (copies.isEmpty()) continue
                    val pick = TitleVersions.collapse(copies, langs).firstOrNull() ?: continue
                    val group = TitleVersions.groupKey(pick)
                    if (!seenGroups.add(group)) continue
                    if (Dismissals.isNotInterested(dismissed, group) || !allowed(pick)) continue
                    matched += pick
                }
                if (matched.isNotEmpty()) {
                    val label = railTitle(target.addonName, target.catalog)
                    rails += ExternalRail(
                        key = "${target.addonId}:${target.catalog.type}:${target.catalog.id}",
                        title = label,
                        addonName = target.addonName,
                        items = matched,
                    )
                }
            }
            return rails
        }

        internal fun railTitle(addonName: String, catalog: AddonCatalogSummary): String {
            val base = catalog.name.ifBlank {
                catalog.id.replace('_', ' ').replace('-', ' ').trim()
                    .replaceFirstChar { it.uppercaseChar() }
            }
            val typeSuffix = if (catalog.type == "series" && "series" !in base.lowercase() && "tv" !in base.lowercase() && "show" !in base.lowercase()) {
                " · Series"
            } else if (catalog.type == "movie" && "movie" !in base.lowercase() && "film" !in base.lowercase()) {
                " · Movies"
            } else {
                ""
            }
            val title = (base + typeSuffix).take(48)
            return if (addonName.isNotBlank() && addonName.lowercase() !in title.lowercase()) {
                "$title · $addonName".take(64)
            } else {
                title
            }
        }
    }
}
