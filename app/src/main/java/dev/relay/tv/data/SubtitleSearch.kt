package dev.relay.tv.data

import dev.relay.tv.data.AddonClient.ExternalSubtitle

internal object SubtitleSearch {
    const val PAGE = 12

    fun knownId(item: PlayItem, saved: SavedSource? = null): String? =
        listOf(item.imdbId, item.sourceChoice?.imdbId, item.bingeMatch?.imdbId, saved?.imdbId)
            .filterNotNull().map { it.trim() }.firstOrNull(AddonClient.IMDB::matches)

    fun title(raw: String, year: String?): TitleParts =
        TitleParts.parse(raw, year?.trim()?.take(4)?.takeIf { it.all(Char::isDigit) })

    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private fun tokens(value: String) = value.lowercase().split(separators).filter { it.length >= 2 }.toSet()

    /** Put a small cross-section of the preferred languages on the first TV page. */
    fun ranked(results: List<ExternalSubtitle>, preferred: List<String>, release: String?): List<ExternalSubtitle> {
        val languages = preferred.map(SubtitleFetcher::normalizeLangCode).filter(String::isNotEmpty).distinct()
        val match = tokens(release.orEmpty())
        val sorted = results.distinctBy { it.url }.map { sub ->
            val words = tokens(sub.label)
            val penalty = when {
                "forced" in words -> 2
                "sdh" in words || "hearing" in words || "[HI]" in sub.label.uppercase() -> 1
                else -> 0
            }
            val rank = languages.indexOf(sub.langCode).takeIf { it >= 0 } ?: Int.MAX_VALUE
            Triple(sub, rank, penalty * 1000 - words.count { it in match })
        }.sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
        val preview = languages.flatMap { lang -> sorted.filter { it.langCode == lang }.take(2) }.take(PAGE)
        return preview + (sorted - preview.toSet())
    }
}
