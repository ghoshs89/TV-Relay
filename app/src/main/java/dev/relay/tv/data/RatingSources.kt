package dev.relay.tv.data

import kotlin.math.roundToInt

/**
 * The rating sources Relay can show beside a title, in the order they are drawn.
 *
 * Rotten Tomatoes critics, Rotten Tomatoes audience and IMDb live in their own fields on [Score];
 * every other source is kept in [Score.others] on a 0 to 100 scale and turned back into the source's
 * own style (Letterboxd 3.7, Metacritic 79, Trakt 75%) only when it is drawn.
 */
enum class RatingSource(
    /** Key in [Score.others] and the name used for the logo file. */
    val key: String,
    val label: String,
    /** What 100% is in the source's own numbers; used to read a value that is not already a percentage. */
    val nativeMax: Double,
    /** MDBList names this source goes by in a title's `ratings` array. */
    val aliases: Set<String>,
) {
    Imdb("imdb", "IMDb", 10.0, setOf("imdb")),
    Tmdb("tmdb", "TMDB", 100.0, setOf("tmdb")),
    Trakt("trakt", "Trakt", 100.0, setOf("trakt")),
    Letterboxd("letterboxd", "Letterboxd", 5.0, setOf("letterboxd")),
    Tomatoes("tomatoes", "Rotten Tomatoes critics", 100.0, setOf("tomatoes", "rottentomatoes")),
    Popcorn("popcorn", "Rotten Tomatoes audience", 100.0, setOf("popcorn", "tomatoesaudience", "audience", "popcornmeter", "rottentomatoesaudience", "tomatoes_audience")),
    Metacritic("metacritic", "Metacritic", 100.0, setOf("metacritic")),
    MetacriticUser("metacriticuser", "Metacritic users", 10.0, setOf("metacriticuser", "metacritic_user", "metacriticuserscore")),
    RogerEbert("rogerebert", "Roger Ebert", 4.0, setOf("rogerebert")),
    MyAnimeList("myanimelist", "MyAnimeList", 10.0, setOf("myanimelist", "mal")),
    ;

    /** True for the sources kept in [Score.others]. */
    val inOthers: Boolean get() = this != Imdb && this != Tomatoes && this != Popcorn

    /** The score as the source writes it: "3.7", "79", "75%". */
    fun text(percent: Int): String = when (this) {
        Imdb, MetacriticUser, MyAnimeList -> one(percent / 10.0)
        Letterboxd -> one(percent / 20.0)
        RogerEbert -> one(percent / 25.0)
        Metacritic -> percent.toString()
        Tmdb, Trakt, Tomatoes, Popcorn -> "$percent%"
    }

    companion object {
        /** One decimal place with a point, whatever language the device is set to ("7.4", never "7,4"). */
        private fun one(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)

        private val byAlias = entries.flatMap { s -> s.aliases.map { it to s } }.toMap()

        fun of(name: String?): RatingSource? = name?.lowercase()?.trim()?.let { byAlias[it] }

        /**
         * One rating from MDBList as a percentage. [value] is read in the source's own range first
         * (7.4 of 10, 3.7 of 5) and, when it is larger than that, as a percentage already; [score]
         * is MDBList's own 0 to 100 reading, used only when the value is missing or unusable.
         */
        fun percent(source: RatingSource, value: Double?, score: Double?): Int? {
            val v = value?.takeIf { it > 0.0 }
            val pct = when {
                v == null -> score
                v <= source.nativeMax -> v / source.nativeMax * 100.0
                v <= 100.0 -> v
                else -> score
            }
            return pct?.roundToInt()?.takeIf { it in 1..100 }
        }
    }
}
