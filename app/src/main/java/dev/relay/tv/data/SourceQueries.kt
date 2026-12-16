package dev.relay.tv.data

import dev.relay.tv.RelayApp

/**
 * The query that finds a title's copies again later: what same-source resume and a download from a chosen source
 * both need, built the same way (title, year, IMDb id from TMDB, other titles, season and episode).
 */
object SourceQueries {
    suspend fun forTitle(
        app: RelayApp,
        tv: Boolean,
        title: String,
        year: String?,
        tmdbId: String?,
        season: Int?,
        episode: Int?,
        knownImdbId: String? = null,
    ): SourcesLookup.Query {
        val tmdbKey = app.store.settings.tmdbKey
        val info = app.tmdb.cachedOrDisk(tv, tmdbId, title, year)
            ?: tmdbKey.takeIf { it.isNotBlank() }?.let { app.tmdb.lookup(it, tv, tmdbId, title, year) }
        val imdbId = knownImdbId ?: app.tmdb.imdbId(tmdbKey, tv, info)
        return SourcesLookup.Query(
            tv = tv,
            title = title,
            year = year,
            imdbId = imdbId,
            season = season,
            episode = episode,
            altTitles = app.tmdb.titles(tmdbKey, tv, info),
        )
    }

    /** A stable name for a chosen copy, so a download can continue when the copy's link is renewed. */
    fun identity(saved: SavedSource): String = "src:" + when {
        saved.torrentId != null && saved.fileId != null -> "tb:${saved.torrentId}:${saved.fileId}"
        !saved.infoHash.isNullOrBlank() -> "hash:${saved.infoHash.lowercase()}:${saved.fileIdx ?: 0}"
        !saved.urlHash.isNullOrBlank() -> "url:${saved.urlHash}"
        else -> "label:${saved.addonId}:${saved.label}:${saved.sizeBytes}"
    }
}
