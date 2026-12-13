package dev.relay.tv.player

private val episodePrefix = Regex("""^S(\d+)\s+E(\d+)(?=\s|$)""", RegexOption.IGNORE_CASE)

/** Episode labels in playback requests are written by Relay, before the episode title. */
internal fun episodeCoordinates(subtitle: String?): Pair<Int, Int>? {
    val match = episodePrefix.find(subtitle.orEmpty()) ?: return null
    val season = match.groupValues[1].toIntOrNull() ?: return null
    val episode = match.groupValues[2].toIntOrNull() ?: return null
    return season to episode
}
