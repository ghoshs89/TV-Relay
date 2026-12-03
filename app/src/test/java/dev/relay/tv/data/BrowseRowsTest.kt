package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseRowsTest {
    private fun m(id: Int, cat: String, added: Long, lang: String = "en", kind: String? = null) = Triple(Movie(id, "T$id", null, cat, 7.0, "mp4", added, null, null), lang, kind)

    private val data = listOf(
        m(1, "c1", 100, "hi"), m(2, "c1", 90), m(3, "adult", 80), m(4, "hid", 70), m(5, "c2", 60, "hi", "action"),
        m(6, "c2", 50, kind = "action"), m(7, "c1", 40, "bn"), m(8, "c1", 30), m(1, "c1", 20, "hi"),
    )
    private val movies = data.map { it.first }
    private val src = object : TitleSource<Movie> {
        override val byAdded = movies.sortedByDescending { it.added }
        override val byRating = movies
        override val byName = movies.sortedBy { it.name }
        override fun inCategory(cat: String) = movies.filter { it.categoryId == cat }
        override fun byId(id: Int) = movies.firstOrNull { it.id == id }
        override fun lang(id: Int) = data.first { it.first.id == id }.second
        override fun kind(t: Movie) = data.first { it.first === t }.third
        override fun minAge(t: Movie) = if (t.id == 2) 0 else 12
        override fun id(t: Movie) = t.id
        override fun category(t: Movie) = t.categoryId
    }

    private fun q(sel: TitleSelection, lang: String? = null, kind: String? = null, kids: Int? = null, order: List<String> = emptyList()) =
        TitleQuery(sel, blockedCats = setOf("adult"), hiddenCats = setOf("hid"), langOrder = order, langFilter = lang, kindFilter = kind, kidsAge = kids)

    @Test
    fun aRowHeadFollowsTheListsRulesAndStopsEarly() {
        // Same titles, same order as the full list for a plain row.
        val full = buildTitleList(src, q(TitleSelection.Recent)).map { it.id }
        assertEquals(full.take(3), buildTitleHead(src, q(TitleSelection.Recent), limit = 3).map { it.id })
        // Adult and hidden categories are left out; each title once.
        val head = buildTitleHead(src, q(TitleSelection.Recent), limit = 30).map { it.id }
        assertTrue(3 !in head && 4 !in head)
        assertEquals(head.distinct(), head)
        // Language, genre and kids age.
        assertEquals(listOf(1, 5), buildTitleHead(src, q(TitleSelection.Recent, lang = "hi")).map { it.id })
        assertEquals(listOf(5, 6), buildTitleHead(src, q(TitleSelection.Recent, kind = "action")).map { it.id })
        assertEquals(listOf(2), buildTitleHead(src, q(TitleSelection.Recent, kids = 8)).map { it.id })
        // It looks at no more than it is allowed to.
        assertEquals(listOf(1), buildTitleHead(src, q(TitleSelection.Recent, lang = "hi"), scanCap = 4).map { it.id })
    }

    @Test
    fun yourLanguagesComeFirstInAMixedRow() {
        val head = buildTitleHead(src, q(TitleSelection.Recent, order = listOf("bn", "en")), limit = 2).map { it.id }
        assertEquals(listOf(7, 2), head)
    }

    @Test
    fun rowsComeInAFixedOrderWithoutRepeats() {
        val rows = BrowseRows.build(
            recent = "__recent", top = "__top", fav = "__fav", hasMyList = true,
            languages = listOf("hi" to "Hindi"), hasDubbed = true,
            kinds = listOf("action" to "Action", "comedy" to "Comedy"),
            lists = listOf(Category("__list:tmdb:top", "Top rated (TMDB)")),
            pinned = listOf(Category("12", "EN - Marvel"), Category("12", "dup")),
        )
        assertEquals(
            listOf("fav", "recent", "top", "cat:12", "lang:hi", "list:__list:tmdb:top"),
            rows.map { it.id },
        )
        val hindi = rows.first { it.id == "lang:hi" }
        assertEquals(BrowseRow("lang:hi", "New in Hindi", "__recent", lang = "hi"), hindi)
        assertEquals("__fav", rows.first().cat)
        assertTrue(BrowseRows.build("r", "t", "f", false, emptyList(), false, emptyList(), emptyList(), emptyList()).none { it.id == "fav" })
        // Adult row cap is 12 and pinned categories stay ahead of automatic curated lists.
        val many = BrowseRows.build(
            "r", "t", "f", true,
            languages = (1..20).map { "l$it" to "L$it" },
            lists = (1..10).map { Category("__list:$it", "List $it") },
            pinned = listOf(Category("p1", "Pinned 1")),
        )
        assertEquals(BrowseRows.ADULT_MAX, many.size)
        assertTrue(many.any { it.id == "cat:p1" })
    }

    @Test
    fun kidsRowsFollowTheChildsAgeGroupsOwnFirst() {
        val rows = BrowseRows.buildKids("__recent", "__again", hasAgain = true, childAge = 8, lists = emptyList())
        assertEquals(listOf("again", "age:kids", "learn", "music", "recent"), rows.map { it.id })
        val kids = rows.first { it.id == "age:kids" }
        assertEquals(0, kids.ageFrom)
        assertEquals(9, kids.ageTo)
        val little = BrowseRows.buildKids("r", "a", hasAgain = false, childAge = 3, lists = emptyList())
        assertEquals(listOf("age:kids", "learn", "music", "recent"), little.map { it.id })
        val tween = BrowseRows.buildKids("r", "a", false, 13, emptyList())
        assertEquals(listOf("age:teens", "age:preteens", "age:kids"), tween.filter { it.id.startsWith("age:") }.map { it.id })
    }

    @Test
    fun anAgeGroupRowKeepsOnlyItsAges() {
        // minAge: id 2 → 0, everything else → 12.
        val q = TitleQuery(TitleSelection.Recent, emptySet(), emptySet(), emptyList(), kidsAge = 12, ageFrom = 6)
        val head = buildTitleHead(src, q).map { it.id }
        assertTrue(2 !in head)
        assertTrue(head.isNotEmpty())
        assertEquals(head, buildTitleList(src, q).map { it.id }.take(head.size))
        val little = TitleQuery(TitleSelection.Recent, emptySet(), emptySet(), emptyList(), kidsAge = 5, ageFrom = 0)
        assertEquals(listOf(2), buildTitleHead(src, little).map { it.id })
    }
}
