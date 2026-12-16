package dev.relay.tv.player

/** When the end-of-film card appears and what it offers. Pure, so the rules can be tested. */
object UpNextRules {
    sealed interface Offer

    /** The next episode in the queue starts by itself in [secondsLeft] (autoNext); OK starts it now. */
    data class NextEpisode(val secondsLeft: Int) : Offer

    /** Nothing follows (a film, a season or series finale): offer the top recommendation; never start it alone. */
    data object Recommend : Offer

    const val WINDOW_MS = 30_000L
    const val MIN_DURATION_MS = 5 * 60_000L

    fun offer(kind: String, durationMs: Long, positionMs: Long, hasNext: Boolean, autoNext: Boolean, hidden: Boolean): Offer? {
        if (hidden || (kind != "movie" && kind != "episode")) return null
        if (durationMs < MIN_DURATION_MS || positionMs <= 0) return null
        val left = durationMs - positionMs
        if (left <= 0 || left > WINDOW_MS) return null
        return when {
            hasNext -> if (autoNext) NextEpisode(((left + 999) / 1000).toInt()) else null
            else -> Recommend
        }
    }
}
