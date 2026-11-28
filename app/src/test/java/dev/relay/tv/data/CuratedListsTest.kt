package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CuratedListsTest {
    private fun json(s: String) = Jsons.json.parseToJsonElement(s)

    private fun ref(id: Int, name: String, year: String?, tv: Boolean = false, tmdb: String? = null, cat: String = "c1", lang: String? = "en") =
        TitleRef(tv, id, name, year, tmdb, cat, 7.0, 0, lang)

    @Test
    fun mdbListsAreReadFromEitherShape() {
        val own = CuratedLists.parseMdbLists(json("""[{"id":12,"name":"Weekend","items":30,"mediatype":"movie"},{"name":"no id"}]"""), external = false)
        assertEquals(listOf(CuratedLists.MdbListInfo("12", "Weekend", 30, false)), own)
        val wrapped = CuratedLists.parseMdbLists(json("""{"lists":[{"id":"7","title":"Imported","item_count":4}]}"""), external = true)
        assertEquals(listOf(CuratedLists.MdbListInfo("7", "Imported", 4, true)), wrapped)
    }

    @Test
    fun mdbItemsTrustOnlyFieldsThatNameTmdb() {
        val split = CuratedLists.parseMdbItems(json(
            """{"movies":[{"id":550,"title":"Fight Club","release_year":1999,"imdb_id":"tt0137523","mediatype":"movie"}],
                "shows":[{"title":"Dark","release_year":2017,"ids":{"tmdb":70523}}]}""",
        ))
        assertEquals(2, split.size)
        val film = split[0]
        assertFalse(film.tv)
        assertEquals("550", film.tmdbId)
        assertFalse("a bare id is only a hint", film.sureId)
        val show = split[1]
        assertTrue(show.tv)
        assertEquals("70523", show.tmdbId)
        assertTrue(show.sureId)
        val flat = CuratedLists.parseMdbItems(json(
            """[{"title":"Heat","year":1995,"tmdb_id":949,"mediatype":"movie"},{"title":"Odd","mediatype":"person"},{"mediatype":"movie"}]""",
        ))
        assertEquals(listOf(ListEntry(false, "Heat", "1995", "949", sureId = true)), flat)
    }

    @Test
    fun aCopyFoundByAnUnsureNumberMustAgreeOnYearAndTitle() {
        val e = ListEntry(false, "Fight Club", "1999", "550", sureId = false)
        assertTrue(CuratedLists.plausible(e, ref(1, "EN - Fight Club (1999)", "1999")))
        assertFalse(CuratedLists.plausible(e, ref(2, "Toy Story", "1995")))
        assertFalse(CuratedLists.plausible(e, ref(3, "Fight Club", "2015")))
        assertFalse(CuratedLists.plausible(e, ref(4, "Fight Club", null)))
    }

    @Test
    fun listsAreMatchedInOrderOnceEachAndEmptyOnesAreLeftOut() {
        val heat = ref(1, "Heat", "1995", tmdb = "949")
        val heatHindi = ref(2, "Heat", "1995", tmdb = "949", lang = "hi")
        val dark = ref(3, "Dark", "2017", tv = true, tmdb = "70523")
        val wrong = ref(4, "Toy Story", "1995", tmdb = "550")
        val library = listOf(heat, heatHindi, dark, wrong)
        val match: (Tmdb.Rec) -> List<TitleRef> = { r ->
            library.filter { it.tv == r.tv && ((r.id.isNotEmpty() && it.tmdbId == r.id) || (it.name == r.title && it.year == r.year)) }
        }
        val lists = listOf(
            SourceList("a", "A", listOf(
                ListEntry(true, "Dark", "2017", "70523"),
                ListEntry(false, "Heat", "1995", "949"),
                ListEntry(false, "Heat", "1995", null),
                ListEntry(false, "Fight Club", "1999", "550", sureId = false),
                ListEntry(false, "Not here", "2001", "1"),
            )),
            SourceList("b", "Nothing we have", listOf(ListEntry(false, "Missing", "2020", "2"))),
        )
        val learned = ArrayList<String>()
        val out = CuratedLists.match(lists, match, pick = { hits -> hits.firstOrNull { it.lang == "en" } ?: hits.firstOrNull() }) { e, t ->
            learned += "${e.title}->${t.id}"
        }
        assertEquals(listOf("a"), out.map { it.key })
        assertEquals(listOf(3, 1), out[0].titles.map { it.id })
        assertEquals(listOf(1), out[0].movieIds)
        assertEquals(listOf(3), out[0].seriesIds)
        assertTrue("Dark->3" in learned)
    }

    @Test
    fun theProfilesRulesDecideWhatAListShows() {
        val ok = ref(1, "Bluey", "2018", tv = true, tmdb = "82728", cat = "kids")
        val blocked = ref(2, "Saw", "2004", tmdb = "176", cat = "horror")
        val lists = listOf(SourceList("k", "K", listOf(ListEntry(true, "Bluey", "2018", "82728"), ListEntry(false, "Saw", "2004", "176"))))
        val out = CuratedLists.match(lists, { r -> listOf(ok, blocked).filter { it.tmdbId == r.id } }, pick = { hits -> hits.firstOrNull { it.categoryId != "horror" } })
        assertEquals(listOf(1), out.single().titles.map { it.id })
    }

    @Test
    fun traktAndTmdbItemsBecomeEntries() {
        val e = CuratedLists.fromTrakt(listOf(Trakt.Item(true, "Bluey", "2018", tmdbId = "0", certification = "TV-Y", genres = listOf("family"))))
        assertNull("a placeholder TMDB number is dropped", e.single().tmdbId)
        assertEquals("TV-Y", e.single().certification)
        val t = CuratedLists.fromTmdb(listOf(Tmdb.Rec("1", false, "A", "2020"), Tmdb.Rec("2", false, "B", adult = true)))
        assertEquals(listOf("A"), t.map { it.title })
        assertEquals(Tmdb.Rec("", true, "X", "2019"), CuratedLists.toRec(ListEntry(true, "X", "2019-05-01")))
    }

    @Test
    fun traktHistoryKeepsFilmsAndTheShowsOfEpisodesOnce() {
        val h = Trakt.parseHistory(json(
            """[{"type":"episode","episode":{"season":1,"number":2},"show":{"title":"Dark","ids":{"tmdb":70523}}},
               {"type":"episode","episode":{"season":1,"number":1},"show":{"title":"Dark","ids":{"tmdb":70523}}},
               {"type":"movie","movie":{"title":"Heat","ids":{"tmdb":949}}}]""",
        ))
        assertEquals(listOf("Dark" to true, "Heat" to false), h.map { it.title to it.tv })
    }

    // ---------- Lists in Movies and Series ----------

    private val movies = listOf(
        Movie(1, "One", null, "c1", 7.0, "mp4", 0, null, null),
        Movie(2, "Two", null, "adult", 7.0, "mp4", 0, null, null),
        Movie(3, "Three", null, "hid", 7.0, "mp4", 0, null, null),
        Movie(4, "Four", null, "c1", 7.0, "mp4", 0, null, null),
    )
    private val src = object : TitleSource<Movie> {
        override val byAdded = movies
        override val byRating = movies
        override val byName = movies
        override fun inCategory(cat: String) = movies.filter { it.categoryId == cat }
        override fun byId(id: Int) = movies.firstOrNull { it.id == id }
        override fun lang(id: Int) = "en"
        override fun minAge(t: Movie) = if (t.id == 4) 12 else 0
        override fun id(t: Movie) = t.id
        override fun category(t: Movie) = t.categoryId
    }

    @Test
    fun aListKeepsItsOrderAndObeysAdultHiddenAndAgeRules() {
        val sel = TitleSelection.Ids("__list:x", listOf(4, 3, 2, 1, 99))
        assertEquals(listOf(4, 3, 2, 1), buildTitleList(src, TitleQuery(sel, emptySet(), emptySet(), emptyList())).map { it.id })
        assertEquals(listOf(4, 1), buildTitleList(src, TitleQuery(sel, setOf("adult"), setOf("hid"), emptyList())).map { it.id })
        assertEquals(listOf(1), buildTitleList(src, TitleQuery(sel, setOf("adult"), setOf("hid"), emptyList(), kidsAge = 8)).map { it.id })
    }

    @Test
    fun theTraktWatchlistRowIsAddedOnceAfterMyList() {
        val saved = listOf(HomeLayout.CONTINUE, HomeLayout.MY_LIST, HomeLayout.NEW_MOVIES)
        val next = HomeLayout.withTraktWatchlist(saved)
        assertEquals(listOf(HomeLayout.CONTINUE, HomeLayout.MY_LIST, HomeLayout.TRAKT_WATCHLIST, HomeLayout.NEW_MOVIES), next)
        assertEquals(next, HomeLayout.withTraktWatchlist(next))
        assertEquals(listOf(HomeLayout.CONTINUE, HomeLayout.TRAKT_WATCHLIST), HomeLayout.withTraktWatchlist(listOf(HomeLayout.CONTINUE)))
        assertTrue(HomeLayout.TRAKT_WATCHLIST in HomeLayout.defaults(emptyList()))
        assertEquals("From your Trakt watchlist", HomeLayout.label(HomeLayout.TRAKT_WATCHLIST))
    }
}
