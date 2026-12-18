package dev.relay.tv.data

/** Keep the playback target separate from the last activity that put it on Home. */
data class ContinueItem(val entry: WatchEntry, val next: UpNext.Item? = null) {
    val key get() = entry.seriesId?.let { "series:$it" } ?: entry.key
    val activity get() = next?.after ?: entry.updated
    val dismissal get() = next?.let { Dismissals.upNext(it.seriesId) } ?: "continue:$key"

    companion object {
        fun build(history: List<WatchEntry>, upcoming: List<ContinueItem>, dismissed: Map<String, Long>): List<ContinueItem> {
            val next = startedAfterFinished(history)
            val latest = history.asSequence().filter { it.kind == "movie" || it.kind == "episode" }
                .filter { it.inProgress || it.finished || it.key in next }.map { ContinueItem(it) }
                .sortedByDescending { it.activity }.distinctBy { it.key }.toList()
            val last = latest.associateBy { it.key }
            return (latest.filter { it.entry.inProgress || it.entry.key in next } + upcoming.filter {
                last[it.key]?.let { prior -> prior.entry.finished && prior.activity == it.activity } == true
            }).filter {
                val began = it.entry.playbackStartedAt
                val dismissalOrder = if (it.next == null && began > 0) began else it.activity
                (dismissed[it.dismissal] ?: Long.MIN_VALUE) < dismissalOrder
            }
                .sortedByDescending { it.activity }.distinctBy { it.key }
        }

        /** Without season and episode numbers, a started episode counts only if it began this soon after the finish. */
        internal const val AUTOPLAY_WINDOW_MS = 10 * 60_000L

        /**
         * Episodes opened for under 30 s (so not "in progress") right after the series' previous episode was
         * finished: autoplay started the next one and the viewer left. That episode is where the series stands,
         * so Continue watching offers it (from the start) instead of losing the series from both rows.
         *
         * A quick look at another episode must not take its place: when both entries carry their season and
         * episode ("S1 E8 · …"), the started one has to be the very next episode after the finished one (the next
         * in the season, or the first of the next season), at any distance in time, because that is where the
         * series stands. Without those numbers, it has to have started within [AUTOPLAY_WINDOW_MS] of the finish,
         * as autoplay does. (Watch history keeps no play-queue position, so there is no third signal.)
         */
        internal fun startedAfterFinished(history: List<WatchEntry>): Set<String> =
            history.asSequence()
                .filter { it.kind == "episode" && it.seriesId != null }
                .groupBy { it.seriesId!! }
                .values.mapNotNull { list ->
                    val byTime = list.distinctBy { it.key }.sortedByDescending { it.updated }
                    val newest = byTime.firstOrNull() ?: return@mapNotNull null
                    val before = byTime.getOrNull(1) ?: return@mapNotNull null
                    if (newest.inProgress || newest.finished || !before.finished) return@mapNotNull null
                    val newestAt = EpisodeOrder.of(newest.subtitle)
                    val beforeAt = EpisodeOrder.of(before.subtitle)
                    val follows = if (newestAt != null && beforeAt != null) EpisodeOrder.isNext(newestAt, beforeAt)
                    else newest.updated - before.updated in 0..AUTOPLAY_WINDOW_MS
                    newest.key.takeIf { follows }
                }.toSet()

        fun remaining(duration: Long, position: Long): String? {
            if (duration <= 0 || position < 0 || position >= duration) return null
            val minutes = (duration - position) / 60_000
            return when {
                minutes == 0L -> "<1m left"
                minutes < 60 -> "${minutes}m left"
                minutes % 60 == 0L -> "${minutes / 60}h left"
                else -> "${minutes / 60}h ${minutes % 60}m left"
            }
        }
    }
}
