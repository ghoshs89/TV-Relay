package dev.relay.tv.data

/** What a Movies or Series list is showing. Carries the ids it needs so equal queries mean equal lists. */
sealed interface TitleSelection {
    data object Recent : TitleSelection
    data object Top : TitleSelection
    data object All : TitleSelection
    data class Favourites(val ids: List<Int>) : TitleSelection
    data class Language(val key: String) : TitleSelection
    data class Category(val id: String) : TitleSelection
    /** A list from MDBList or TMDB ([CuratedLists]): the provider's titles on it, in the list's order. */
    data class Ids(val listKey: String, val ids: List<Int>) : TitleSelection
}

/** Sort order inside a Movies or Series grid. [DEFAULT] keeps the category or preset's own order. */
enum class TitleSort(val label: String) {
    DEFAULT("Default"),
    RECENT("Recently added"),
    TOP("Top rated"),
    NAME("A–Z"),
}

/**
 * Everything that decides which titles a Movies or Series list shows and in what order. A data
 * class so that unrelated changes (progress saved, a favourite elsewhere) leave it equal and the
 * list is not built again.
 */
data class TitleQuery(
    val selection: TitleSelection,
    /** Categories this profile can't see (adult, when restricted). */
    val blockedCats: Set<String>,
    /** Categories hidden in settings (ids for this kind only). Applied to the mixed lists. */
    val hiddenCats: Set<String>,
    val langOrder: List<String>,
    /** Optional language filter ("en", "hi"...). Applied consistently across mixed and category lists. */
    val langFilter: String? = null,
    /** Optional content-type filter ("sports", "docs", "comedy"...). */
    val kindFilter: String? = null,
    /** Filter to dubbed titles (e.g. Hindi dubbed Hollywood/South films). */
    val dubbedOnly: Boolean = false,
    /** On a kids profile, the child's age: only titles suited to it are kept ([KidsAge.BLOCKED] keeps none). */
    val kidsAge: Int? = null,
    /** With [kidsAge]: only titles for this age and up (an age-group row such as "For kids", 0 to 9). */
    val ageFrom: Int? = null,
    /** Separates grids for children with different permissions, including children of the same age. */
    val kidsProfileId: String? = null,
    val kidsApprovals: Set<String> = emptySet(),
    /** Optional sort applied within the selected list or category. */
    val sort: TitleSort = TitleSort.DEFAULT,
)

/** What [buildTitleList] reads from the library. Implemented by [Catalog] for movies and for series; fakes in tests. */
interface TitleSource<T> {
    val byAdded: List<T>
    val byRating: List<T>
    val byName: List<T>
    fun inCategory(cat: String): List<T>
    fun byId(id: Int): T?
    fun lang(id: Int): String?
    fun kind(t: T): String? = null
    fun apiGenres(t: T): List<String> = emptyList()
    fun isDubbed(t: T): Boolean = false
    /** The youngest age the title suits, or null when no child may see it (see [KidsAge.minAge]). */
    fun minAge(t: T): Int? = null
    fun id(t: T): Int
    fun category(t: T): String
    fun addedAt(t: T): Long = 0L
    fun rating(t: T): Double = 0.0
    fun titleName(t: T): String = ""
}

/**
 * Builds a Movies or Series list. Runs off the screen thread. The mixed lists (Recently added,
 * Top rated, All A to Z) leave out hidden categories and put your languages first; the others
 * are shown as they are, minus categories this profile can't see.
 */
fun <T> buildTitleList(src: TitleSource<T>, q: TitleQuery, check: () -> Unit = {}): List<T> {
    val base: List<T> = when (val s = q.selection) {
        TitleSelection.Recent -> src.byAdded
        TitleSelection.Top -> src.byRating
        TitleSelection.All -> src.byName
        is TitleSelection.Favourites -> s.ids.mapNotNull { src.byId(it) }
        is TitleSelection.Language -> src.byAdded.filterChecked(check) { src.lang(src.id(it)) == s.key }
        is TitleSelection.Category -> src.inCategory(s.id)
        is TitleSelection.Ids -> s.ids.mapNotNull { src.byId(it) }
    }
    var allowed = if (q.blockedCats.isEmpty()) base else base.filterChecked(check) { src.category(it) !in q.blockedCats }
    q.kidsAge?.let { age -> allowed = allowed.filterChecked(check) { t -> src.minAge(t)?.let { it <= age && it >= (q.ageFrom ?: 0) } == true } }
    if (q.langFilter != null) allowed = allowed.filterChecked(check) { src.lang(src.id(it)) == q.langFilter }
    if (q.kindFilter != null) {
        allowed = allowed.filterChecked(check) {
            src.kind(it) == q.kindFilter || ContentKinds.matchesApiGenres(src.apiGenres(it), q.kindFilter)
        }
    }
    if (q.dubbedOnly) allowed = allowed.filterChecked(check) { src.isDubbed(it) }
    // Lists keep their own order but leave out categories hidden in settings, like the mixed lists.
    if (q.selection is TitleSelection.Ids && q.hiddenCats.isNotEmpty()) allowed = allowed.filterChecked(check) { src.category(it) !in q.hiddenCats }
    val mixed = q.selection == TitleSelection.Recent || q.selection == TitleSelection.Top || q.selection == TitleSelection.All
    val ranked = if (!mixed) {
        allowed
    } else {
        val visible = if (q.hiddenCats.isEmpty()) allowed else allowed.filterChecked(check) { src.category(it) !in q.hiddenCats }
        if (q.langFilter != null || q.sort != TitleSort.DEFAULT) visible
        else {
            val rank = LangRank(q.langOrder)
            rankSorted(visible, q.langOrder.size + 1, check) { rank.rank(src.lang(src.id(it))) }
        }
    }
    val sorted = when (q.sort) {
        TitleSort.DEFAULT -> ranked
        TitleSort.RECENT -> ranked.sortedByDescending { src.addedAt(it) }
        TitleSort.TOP -> ranked.sortedByDescending { src.rating(it) }
        TitleSort.NAME -> sortedByLowerName(ranked) { src.titleName(it) }
    }
    // Each title once (a provider can list an id twice, a favourite can be saved twice), so grids can key their cells by id.
    return uniqueById(sorted, src)
}

/**
 * The first [limit] titles of a list, for a browse row: the same rules as [buildTitleList], but it stops as
 * soon as it has enough (looking at no more than [scanCap] titles), so a row over a library of 166,000
 * films costs little. Mixed lists put your languages first among the titles it found.
 */
fun <T> buildTitleHead(src: TitleSource<T>, q: TitleQuery, limit: Int = 30, scanCap: Int = 20_000, check: () -> Unit = {}): List<T> {
    val mixed = q.selection == TitleSelection.Recent || q.selection == TitleSelection.Top || q.selection == TitleSelection.All
    val base: Sequence<T> = when (val s = q.selection) {
        TitleSelection.Recent -> src.byAdded.asSequence()
        TitleSelection.Top -> src.byRating.asSequence()
        TitleSelection.All -> src.byName.asSequence()
        is TitleSelection.Favourites -> s.ids.asSequence().mapNotNull { src.byId(it) }
        is TitleSelection.Language -> src.byAdded.asSequence().filter { src.lang(src.id(it)) == s.key }
        is TitleSelection.Category -> src.inCategory(s.id).asSequence()
        is TitleSelection.Ids -> s.ids.asSequence().mapNotNull { src.byId(it) }
    }
    val hideCats = (mixed || q.selection is TitleSelection.Ids) && q.hiddenCats.isNotEmpty()
    // Mixed lists gather a few more than needed, so your languages can come first among them.
    val want = if (mixed && q.langFilter == null && q.langOrder.isNotEmpty()) limit * 3 else limit
    val seen = HashSet<Int>()
    val found = ArrayList<T>(want)
    var scanned = 0
    for (t in base) {
        if (++scanned > scanCap || found.size >= want) break
        if (scanned % 512 == 0) check()
        val cat = src.category(t)
        if (cat in q.blockedCats) continue
        if (hideCats && cat in q.hiddenCats) continue
        if (q.kidsAge != null && src.minAge(t)?.let { it <= q.kidsAge && it >= (q.ageFrom ?: 0) } != true) continue
        if (q.langFilter != null && src.lang(src.id(t)) != q.langFilter) continue
        if (q.kindFilter != null && src.kind(t) != q.kindFilter && !ContentKinds.matchesApiGenres(src.apiGenres(t), q.kindFilter)) continue
        if (q.dubbedOnly && !src.isDubbed(t)) continue
        if (!seen.add(src.id(t))) continue
        found += t
    }
    if (want == limit) return found
    val rank = LangRank(q.langOrder)
    return rankSorted(found, q.langOrder.size + 1) { rank.rank(src.lang(src.id(it))) }.take(limit)
}

private fun <T> uniqueById(list: List<T>, src: TitleSource<T>): List<T> {
    val seen = HashSet<Int>(list.size * 2)
    var clean = true
    for (t in list) if (!seen.add(src.id(t))) { clean = false; break }
    if (clean) return list
    seen.clear()
    return list.filter { seen.add(src.id(it)) }
}

/** Stable sort by name that lower-cases each name once instead of twice per comparison. */
fun <T> sortedByLowerName(list: List<T>, name: (T) -> String): List<T> =
    list.mapTo(ArrayList(list.size)) { it to name(it).lowercase() }.sortedBy { it.second }.map { it.first }

/**
 * The last few lists that were built, so going back to a category is instant. Everything is
 * dropped when the library or the language guesses change ([generation]).
 */
class TitleListCache<T>(private val max: Int = 6) {
    private var generation = Long.MIN_VALUE
    private val map = object : LinkedHashMap<TitleQuery, List<T>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TitleQuery, List<T>>): Boolean = size > max
    }

    @Synchronized
    fun get(generation: Long, q: TitleQuery): List<T>? = if (generation == this.generation) map[q] else null

    @Synchronized
    fun put(generation: Long, q: TitleQuery, items: List<T>) {
        if (generation != this.generation) {
            map.clear()
            this.generation = generation
        }
        map[q] = items
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}
