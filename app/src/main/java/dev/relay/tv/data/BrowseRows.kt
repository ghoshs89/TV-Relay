package dev.relay.tv.data

/**
 * One row of the Movies or Series page: what it shows is the list a category id and filters give in
 * the grid ([cat], [lang], [kind], [dubbed]), so "See all" opens exactly that list.
 */
data class BrowseRow(
    val id: String,
    val label: String,
    val cat: String,
    val lang: String? = null,
    val kind: String? = null,
    val dubbed: Boolean = false,
    /** Kids profiles: an age-group row shows titles from [ageFrom] up to [ageTo] (no older than the child). */
    val ageFrom: Int? = null,
    val ageTo: Int? = null,
)

/**
 * The rows of the Movies and Series pages, top to bottom: My list, Recently added, Top rated, New in each
 * of your Home languages, Dubbed, one per genre, your MDBList and TMDB lists, and pinned categories. Every
 * other category stays one press away under Browse ▾. Rows with nothing in them are left out where they
 * are drawn; this only decides which exist and in what order.
 */
object BrowseRows {
    const val MAX = 24

    fun build(
        recent: String,
        top: String,
        fav: String,
        hasMyList: Boolean,
        languages: List<Pair<String, String>>,
        hasDubbed: Boolean,
        kinds: List<Pair<String, String>>,
        lists: List<Category>,
        pinned: List<Category>,
    ): List<BrowseRow> {
        val out = ArrayList<BrowseRow>()
        if (hasMyList) out += BrowseRow("fav", "My list", fav)
        out += BrowseRow("recent", "Recently added", recent)
        out += BrowseRow("top", "Top rated", top)
        for ((code, label) in languages) out += BrowseRow("lang:$code", "New in $label", recent, lang = code)
        if (hasDubbed) out += BrowseRow("dubbed", "Dubbed", recent, dubbed = true)
        for ((kind, label) in kinds) out += BrowseRow("kind:$kind", label, recent, kind = kind)
        for (l in lists) out += BrowseRow("list:${l.id}", l.name, l.id)
        for (c in pinned) out += BrowseRow("cat:${c.id}", ProviderNames.clean(c.name), c.id)
        return out.distinctBy { it.id }.take(MAX)
    }

    /** Age groups for kids profiles, as in the parent's guide: little ones, kids, tweens. */
    data class AgeGroup(val id: String, val label: String, val from: Int, val to: Int)

    val AGE_GROUPS = listOf(
        AgeGroup("little", "For little ones", 0, 5),
        AgeGroup("kids", "For kids", 6, 10),
        AgeGroup("tweens", "For tweens", 11, KidsAge.MAX_KID_AGE),
    )

    /**
     * The rows of a kids profile's Movies or Series page: Watch again, the child's own age group then the
     * younger ones, Learn & discover, Music, Recently added, and the parent's TMDB/MDBList lists. Titles
     * still pass the child's age and the parent's approvals.
     */
    fun buildKids(
        recent: String,
        again: String,
        hasAgain: Boolean,
        childAge: Int,
        lists: List<Category>,
    ): List<BrowseRow> {
        val out = ArrayList<BrowseRow>()
        if (hasAgain) out += BrowseRow("again", "Watch again", again)
        val groups = AGE_GROUPS.filter { it.from <= childAge }
        for (g in groups.reversed()) out += BrowseRow("age:${g.id}", g.label, recent, ageFrom = g.from, ageTo = g.to)
        out += BrowseRow("learn", "Learn & discover", recent, kind = ContentKinds.DOCS)
        out += BrowseRow("music", "Music", recent, kind = ContentKinds.MUSIC)
        out += BrowseRow("recent", "Recently added", recent)
        for (l in lists) out += BrowseRow("list:${l.id}", l.name, l.id)
        return out.distinctBy { it.id }.take(MAX)
    }
}
