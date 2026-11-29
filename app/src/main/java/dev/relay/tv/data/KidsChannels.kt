package dev.relay.tv.data

/**
 * Live TV on kids profiles: only channels a parent allowed. To make choosing quick, well-known children's
 * channels are recognised by name and suggested with a starting age (little ones from 0, kids from 6,
 * tweens from 11). Nothing is allowed until a parent confirms it.
 */
object KidsChannels {
    /** Name fragments (lower case, letters and digits only) and the age a channel suits. */
    private val KNOWN: List<Pair<String, Int>> = listOf(
        // Little ones
        "babytv" to 0, "babyfirst" to 0, "nickjr" to 0, "nickjunior" to 0, "disneyjunior" to 0, "disneyjr" to 0,
        "cbeebies" to 0, "treehouse" to 0, "tinypop" to 0, "ducktv" to 0, "zoomoo" to 0, "cartoonito" to 0,
        "kidsnplay" to 0, "babybus" to 0, "cocomelon" to 0, "minimini" to 0, "boing" to 6,
        // Kids
        "cartoonnetwork" to 6, "nickelodeon" to 6, "disneychannel" to 6, "pbskids" to 6, "cbbc" to 6,
        "boomerang" to 6, "popkids" to 6, "pop" to 6, "kidsco" to 6, "discoverykids" to 6, "natgeokids" to 6,
        "pogo" to 6, "hungama" to 6, "sonyyay" to 6, "nickindia" to 6, "chuttitv" to 6, "kochutv" to 6,
        "gubbare" to 6, "duronto" to 6, "superkids" to 6, "kidstv" to 6, "kids" to 6, "jimjam" to 0,
        "teletoon" to 6, "ytv" to 6, "familyjr" to 0, "universalkids" to 6, "toonami" to 11,
        // Tweens
        "nicktoons" to 11, "disneyxd" to 11, "teennick" to 11, "cartoonnetworkhd" to 6,
    )

    private val NON_ALNUM = Regex("[^a-z0-9]")

    private fun squash(s: String): String = s.lowercase().replace(NON_ALNUM, "")

    /** The age a recognised children's channel suits, or null when the name isn't one Relay knows. */
    fun suggestedAge(channelName: String): Int? {
        val n = squash(ChannelKeys.split(channelName).second)
        if (n.isEmpty()) return null
        // Longest match first, so "Nick Jr" isn't taken for "Nick".
        return KNOWN.filter { (k, _) -> n.contains(k) }.maxByOrNull { it.first.length }?.second
    }

    /** The keys a channel is remembered by: its versions' shared key (when it has versions) and its name. */
    fun keysOf(channelName: String, versionKey: String?): List<String> = keysFrom(versionKey, ChannelKeys.sortKey(channelName))

    /** [keysOf] with the name's sort key ([ChannelKeys.sortKey]) already worked out. */
    fun keysFrom(versionKey: String?, sortKey: String): List<String> =
        listOfNotNull(versionKey?.let { "v:$it" }, "n:$sortKey")

    fun ageLabel(age: Int): String = when {
        age < 6 -> "Little ones"
        age < 11 -> "Kids"
        else -> "Tweens"
    }
}
