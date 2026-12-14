package dev.relay.tv.ui

import dev.relay.tv.data.Movie
import dev.relay.tv.data.Series
import dev.relay.tv.data.Tmdb
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The back stack is saved as serialized routes; each must survive the round trip that process death puts it through. */
class NavFocusTest {

    private val movie = Movie(5, "Film", null, "c", 7.0, "mp4", 0, null, "2020")
    private val series = Series(9, "Show", null, "c", 8.0, "2021", 0, null)

    @Test
    fun everyRouteSurvivesSerialization() {
        val routes = listOf(
            Route.Login, Route.Profiles, Route.Home, Route.Setup,
            Route.MovieDetail(movie), Route.SeriesDetail(series),
            Route.PersonDetail(Tmdb.Person("Ada", "Herself", null, "42")),
            Route.PersonDetail(Tmdb.Person("No Id")),
        )
        for (r in routes) {
            val text = Json.encodeToString(Route.serializer(), r)
            assertEquals(r, Json.decodeFromString(Route.serializer(), text))
        }
    }

    @Test
    fun detailRoutesCarryIdsNotObjects() {
        assertEquals(Route.MovieDetail(5), Route.MovieDetail(movie))
        assertEquals(Route.SeriesDetail(9), Route.SeriesDetail(series))
        val p = Tmdb.Person("Ada", "Herself", "/a.jpg", "42")
        assertEquals(p, Route.PersonDetail(p).person)
    }

    @Test
    fun onlySignInAndProfilesWorkWithoutAProfile() {
        assertFalse(Route.Login.needsProfile)
        assertFalse(Route.Profiles.needsProfile)
        assertTrue(Route.Home.needsProfile)
        assertTrue(Route.MovieDetail(1).needsProfile)
    }

    @Test
    fun withoutAControllerResetStillSetsTheStack() {
        val nav = Nav(Route.Profiles)
        nav.reset(Route.Home)
        assertEquals(listOf<Route>(Route.Home), nav.stack)
        val home = FocusMemory()
        assertEquals(home, nav.topMemory(home))
    }
}
