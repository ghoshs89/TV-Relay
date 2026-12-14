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
            }).filter { (dismissed[it.dismissal] ?: Long.MIN_VALUE) < it.activity }
                .sortedByDescending { it.activity }.distinctBy { it.key }
        }

        /**
         * Episodes opened for under 30 s (so not "in progress") straight after the series' previous episode was
         * finished: autoplay started the next one and the viewer left. That episode is where the series stands,
         * so Continue watching offers it (from the start) instead of losing the series from both rows.
         */
        internal fun startedAfterFinished(history: List<WatchEntry>): Set<String> =
            history.asSequence()
                .filter { it.kind == "episode" && it.seriesId != null }
                .groupBy { it.seriesId!! }
                .values.mapNotNull { list ->
                    val byTime = list.distinctBy { it.key }.sortedByDescending { it.updated }
                    val newest = byTime.firstOrNull() ?: return@mapNotNull null
                    val before = byTime.getOrNull(1) ?: return@mapNotNull null
                    newest.key.takeIf { !newest.inProgress && !newest.finished && before.finished }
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
