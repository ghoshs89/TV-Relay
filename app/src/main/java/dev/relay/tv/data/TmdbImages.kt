package dev.relay.tv.data

/**
 * TMDB image addresses at the size they are shown. Providers often send `original` or `w500`
 * posters for cards a few hundred pixels wide; the artwork cache then keeps the large file.
 */
object TmdbImages {
    private val sized = Regex("""^(https?://image\.tmdb\.org/t/p/)(original|w\d+)(/.+)$""")
    private val posterWidths = intArrayOf(185, 342, 500, 780)

    /**
     * [url] at the smallest TMDB poster width that still covers [px] pixels, when it is a TMDB
     * address larger than that; any other address is returned as it is. Never makes an image larger.
     */
    fun poster(url: String?, px: Int): String? {
        if (url == null) return null
        val m = sized.matchEntire(url) ?: return url
        val now = m.groupValues[2].removePrefix("w").toIntOrNull() ?: Int.MAX_VALUE
        val want = posterWidths.firstOrNull { it >= px } ?: return url
        if (want >= now) return url
        return m.groupValues[1] + "w" + want + m.groupValues[3]
    }

    /** A TMDB poster at [width] ("w780"), whatever size it was asked at; other addresses as they are. */
    fun posterAt(url: String, width: String): String {
        val m = sized.matchEntire(url) ?: return url
        return m.groupValues[1] + width + m.groupValues[3]
    }
}
