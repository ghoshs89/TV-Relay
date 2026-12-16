package dev.relay.tv.data

/**
 * Where an episode sits in its series, read from the label Relay writes before its title ("S1 E8 · …" in watch
 * history and play requests). Null when the label doesn't start that way (older entries, other apps' data).
 */
object EpisodeOrder {
    private val prefix = Regex("""^S(\d+)\s+E(\d+)(?=\s|$)""", RegexOption.IGNORE_CASE)

    fun of(subtitle: String?): Pair<Int, Int>? {
        val match = prefix.find(subtitle.orEmpty()) ?: return null
        val season = match.groupValues[1].toIntOrNull() ?: return null
        val episode = match.groupValues[2].toIntOrNull() ?: return null
        return season to episode
    }

    /** True when [a] comes after [b] in watching order (a later season, or a later episode of the same one). */
    fun isAfter(a: Pair<Int, Int>, b: Pair<Int, Int>): Boolean =
        a.first > b.first || (a.first == b.first && a.second > b.second)
}
