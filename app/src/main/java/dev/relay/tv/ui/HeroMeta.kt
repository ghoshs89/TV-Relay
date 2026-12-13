package dev.relay.tv.ui

/** The hero's two lines of details under the title: [first] (kind, genres, length, year) and [second]. */
data class HeroMetaLines(val first: String, val second: String)

private const val SEP = "  ·  "

/**
 * Builds the hero's detail lines so nothing is said twice:
 * - the year is not repeated on the second line (a card subtitle is often just the year);
 * - a raw provider tag ("EN", "[HIN]") is left out when a language label is already shown;
 * - repeated parts are dropped, ignoring case.
 */
fun heroMetaLine(
    kind: String?,
    genres: String?,
    minutes: Int?,
    year: String?,
    certification: String?,
    status: String?,
    /** A readable language label ("Hindi dubbed", "Hindi", "EN" from TMDB), if any. */
    language: String?,
    /** The provider's tag from the title ("EN", "4K-HIN"), used only when there is no [language]. */
    tag: String?,
    subtitle: String?,
): HeroMetaLines {
    val y = year?.trim()?.takeIf { it.isNotEmpty() }
    val first = listOfNotNull(
        kind?.takeIf { it.isNotBlank() },
        genres?.takeIf { it.isNotBlank() },
        minutes?.takeIf { it > 0 }?.let { "${it}m" },
        y,
    )
    val lang = language?.takeIf { it.isNotBlank() } ?: tag?.trim()?.takeIf { it.isNotEmpty() }
    val shown = first.map { it.lowercase() }.toMutableSet()
    val tagWord = tag?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    // A subtitle can itself be a list ("2021 · EN"): keep only the parts not said already.
    val sub = subtitle?.split('·')?.map { it.trim() }?.filter { part ->
        val p = part.lowercase()
        part.isNotEmpty() && p !in shown && p != lang?.lowercase() && p != tagWord
    }?.joinToString(SEP)?.takeIf { it.isNotEmpty() }
    val second = mutableListOf<String>()
    for (part in listOfNotNull(certification, status, lang, sub)) {
        val p = part.trim()
        if (p.isEmpty() || p.lowercase() in shown) continue
        shown += p.lowercase()
        second += p
    }
    return HeroMetaLines(first.joinToString(SEP), second.joinToString(SEP))
}
