package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsBirthYearTest {
    private fun kid(year: Int) = Profile("k", "Ana", kids = true, birthYear = year)

    @Test
    fun theAgeGoesUpOnTheFirstOfJanuary() {
        assertEquals(8, kid(2018).kidsAge(2026))
        assertEquals(9, kid(2018).kidsAge(2027))
        assertEquals(0, kid(2026).kidsAge(2026))
        assertEquals(17, kid(2001).kidsAge(2026))
    }

    @Test
    fun aKidsProfileWithoutAYearOfBirthIsBlocked() {
        assertEquals(KidsAge.BLOCKED, KidsAge.gateOf(kid(0), 2026))
        assertEquals(KidsAge.BLOCKED, KidsAge.gateOf(kid(2030), 2026))
        assertNull(KidsAge.gateOf(Profile("a", "Adult"), 2026))
        assertEquals(8, KidsAge.gateOf(kid(2018), 2026))
    }

    @Test
    fun yearChoicesCoverEighteenYears() {
        val years = KidsAge.birthYearChoices(2026)
        assertEquals(2026, years.first())
        assertEquals(2009, years.last())
        assertEquals("Born 2018 · age 8, goes up on 1 January", KidsAge.birthYearLabel(2018, 2026))
    }

    @Test
    fun certificatesSetTheYoungestAge() {
        assertEquals(0, KidsAge.certAge("G"))
        assertEquals(0, KidsAge.certAge("U"))
        assertEquals(7, KidsAge.certAge("TV-Y7"))
        assertEquals(9, KidsAge.certAge("PG"))
        assertEquals(12, KidsAge.certAge("12A"))
        assertEquals(13, KidsAge.certAge("PG-13"))
        assertEquals(14, KidsAge.certAge("TV-14"))
        assertEquals(16, KidsAge.certAge("UA16+"))
        assertEquals(18, KidsAge.certAge("R"))
        assertEquals(18, KidsAge.certAge("A"))
        assertNull(KidsAge.certAge("NR"))
        assertEquals(11, KidsAge.certAge("11+"))
    }

    @Test
    fun certifiedTitlesPassAtTheirAge() {
        val pg13 = KidsAge.minAge("Spider-Man", "English Movies", certification = "PG-13", genres = listOf("Action", "Adventure"))
        assertEquals(13, pg13)
        assertNull(KidsAge.minAge("Saw", "English Movies", certification = "R"))
        assertEquals(0, KidsAge.minAge("Bluey", "Kids", certification = "TV-Y"))
        // A PG film whose genres don't suit children waits until 13.
        assertEquals(13, KidsAge.minAge("Something", "English Movies", certification = "PG", genres = listOf("Romance")))
    }

    @Test
    fun unratedTitlesNeedAChildrensCue() {
        assertNull(KidsAge.minAge("Unknown Film", "English Movies"))
        assertEquals(6, KidsAge.minAge("Unknown Cartoon", "Kids Movies"))
        assertEquals(0, KidsAge.minAge("Peppa Pig Festival", "Kids Movies"))
        assertEquals(9, KidsAge.minAge("Unknown", "Family Movies"))
        assertNull(KidsAge.minAge("Night of Horror", "Kids Movies"))
        assertNull(KidsAge.minAge("Some Anime", "Anime"))
    }

    @Test
    fun liveChannelsFollowTheirTypeAndAge() {
        assertEquals(0, KidsAge.channelMinAge("Cartoon Network", "Kids", ContentKinds.KIDS))
        assertEquals(9, KidsAge.channelMinAge("Nat Geo", "Documentary", ContentKinds.DOCS))
        assertEquals(9, KidsAge.channelMinAge("Star Sports 1", "Sports", ContentKinds.SPORTS))
        assertEquals(13, KidsAge.channelMinAge("BBC News", "News", ContentKinds.NEWS))
        assertEquals(16, KidsAge.channelMinAge("Movies Now", "Movies", ContentKinds.MOVIES))
        assertEquals(16, KidsAge.channelMinAge("Random TV", "General", null))
        assertNull(KidsAge.channelMinAge("Horror Channel", "Movies", ContentKinds.MOVIES))
    }

    @Test
    fun ownAgeBandComesFirst() {
        assertEquals(listOf("7-9", "0-6"), KidsAge.bandsFor(8))
        assertEquals(listOf("13-17", "10-12", "7-9", "0-6"), KidsAge.bandsFor(15))
        assertEquals(listOf("0-6"), KidsAge.bandsFor(2))
    }

    private val movies = mapOf(1 to ("m1" to 0), 2 to ("m2" to 13), 3 to ("m3" to null))

    private fun gate(age: Int?) = Restrictions(
        true, setOf("adult"),
        channelCat = { if (it == 99) "adult" else "c" },
        movieCat = { "m" }, seriesCat = { "s" },
        kidsAge = age,
        titleAge = { tv, id -> if (tv) 9 else movies[id]?.second },
        channelAge = { if (it == 5) 0 else 13 },
    )

    @Test
    fun restrictionsApplyTheAgeToFilmsSeriesAndChannels() {
        val r = gate(8)
        assertTrue(r.allowsTitle(false, 1))
        assertFalse(r.allowsTitle(false, 2))
        assertFalse(r.allowsTitle(false, 3))
        assertFalse(r.allowsTitle(true, 7))
        assertTrue(gate(9).allowsTitle(true, 7))
        assertTrue(r.allowsChannel(5))
        assertFalse(r.allowsChannel(6))
        assertFalse(gate(17).allowsChannel(99))
        val ep = PlayItem("ep:1", "episode", "Show", streamId = "1", ext = "mkv", seriesId = 7)
        assertFalse(r.allows(ep))
        assertTrue(gate(10).allows(ep))
    }

    @Test
    fun aBlockedKidsProfileIsAllowedNothing() {
        val r = gate(KidsAge.BLOCKED)
        assertTrue(r.kidsBlocked)
        assertFalse(r.allowsTitle(false, 1))
        assertFalse(r.allowsChannel(5))
        val req = PlayRequest("k", listOf(PlayItem("live:5", "live", "x", streamId = "5", ext = "ts")), 0, live = true)
        assertNull(r.admit(req))
    }

    @Test
    fun adultsAreNotAgeGated() {
        val r = gate(null)
        assertTrue(r.allowsTitle(false, 3))
        assertTrue(r.allowsChannel(6))
        assertFalse(r.allowsChannel(99))
    }

    @Test
    fun theYearOfBirthIsLeftOutOfOlderProfilesAndKeptWhenSet() {
        val plain = Jsons.json.encodeToString(Profile.serializer(), Profile("p", "Me"))
        assertFalse("birthYear" in plain)
        val withYear = Jsons.json.encodeToString(Profile.serializer(), kid(2018))
        assertEquals(2018, Jsons.json.decodeFromString(Profile.serializer(), withYear).birthYear)
    }
}
