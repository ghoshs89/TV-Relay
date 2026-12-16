package dev.relay.tv.player

/** Episode labels in playback requests are written by Relay, before the episode title. */
internal fun episodeCoordinates(subtitle: String?): Pair<Int, Int>? = dev.relay.tv.data.EpisodeOrder.of(subtitle)
