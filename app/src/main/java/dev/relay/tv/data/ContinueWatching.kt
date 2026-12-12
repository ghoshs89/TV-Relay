package dev.relay.tv.data

/** Keep the playback target separate from the last activity that put it on Home. */
data class ContinueItem(val entry: WatchEntry, val next: UpNext.Item? = null) {
    val key get() = entry.seriesId?.let { "series:$it" } ?: entry.key
    val activity get() = next?.after ?: entry.updated
    val dismissal get() = next?.let { Dismissals.upNext(it.seriesId) } ?: "continue:$key"

    companion object {
        fun build(history: List<WatchEntry>, upcoming: List<ContinueItem>, dismissed: Map<String, Long>): List<ContinueItem> {
            val latest = history.asSequence().filter { it.kind == "movie" || it.kind == "episode" }
                .filter { it.inProgress || it.finished }.map { ContinueItem(it) }
                .sortedByDescending { it.activity }.distinctBy { it.key }.toList()
            val last = latest.associateBy { it.key }
            return (latest.filter { it.entry.inProgress } + upcoming.filter {
                last[it.key]?.let { prior -> prior.entry.finished && prior.activity == it.activity } == true
            }).filter { (dismissed[it.dismissal] ?: Long.MIN_VALUE) < it.activity }
                .sortedByDescending { it.activity }.distinctBy { it.key }
        }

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
