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
        assertEquals(KidsAge.Rating.Age(0), KidsAge.ratingOf("G"))
        assertEquals(KidsAge.Rating.Age(0), KidsAge.ratingOf("U"))
        assertEquals(KidsAge.Rating.Age(7), KidsAge.ratingOf("TV-Y7"))
        assertEquals(KidsAge.Rating.Age(9), KidsAge.ratingOf("PG"))
        assertEquals(KidsAge.Rating.Age(12), KidsAge.ratingOf("12A"))
        assertEquals(KidsAge.Rating.Age(13), KidsAge.ratingOf("PG-13"))
        assertEquals(KidsAge.Rating.Age(14), KidsAge.ratingOf("TV-14"))
        assertEquals(KidsAge.Rating.Age(16), KidsAge.ratingOf("UA16+"))
        assertEquals(KidsAge.Rating.Age(18), KidsAge.ratingOf("R"))
        assertEquals(KidsAge.Rating.Age(18), KidsAge.ratingOf("A"))
        assertEquals(KidsAge.Rating.Unrated, KidsAge.ratingOf("NR"))
        assertEquals(KidsAge.Rating.Age(11), KidsAge.ratingOf("11+"))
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
    fun unratedTitlesStayHiddenUntilAParentApproves() {
        // Fail-closed: no certificate means hidden, whatever the category says.
        assertNull(KidsAge.minAge("Unknown Film", "English Movies"))
        assertNull(KidsAge.minAge("Unknown Cartoon", "Kids Movies"))
        assertNull(KidsAge.minAge("Peppa Pig Festival", "Kids Movies"))
        // Approved: a whole category lets its titles through, but not one with a blocked word.
        assertEquals(0, KidsAge.minAge("Unknown Cartoon", "Kids Movies", approvedCategory = true))
        assertNull(KidsAge.minAge("Night of Horror", "Kids Movies", approvedCategory = true))
        // One title the parent picked is let through even past a blocked word.
        assertEquals(0, KidsAge.minAge("Star Wars: Clone Wars", "Animation", approvedTitle = true))
        assertEquals(0, KidsAge.minAge("Some Anime", "Anime", approvedTitle = true))
        // The age suggested to the parent reviewing it.
        assertEquals(0, KidsAge.suggestedAge("Peppa Pig Festival", "Kids Movies"))
        assertEquals(6, KidsAge.suggestedAge("Unknown Cartoon", "Kids Movies"))
        assertEquals(9, KidsAge.suggestedAge("Unknown", "Family Movies"))
        assertNull(KidsAge.suggestedAge("Night of Horror", "Kids Movies"))
    }

    @Test
    fun tvPgIsForElevenAndUp() {
        assertEquals(KidsAge.Rating.Age(11), KidsAge.ratingOf("TV-PG"))
        assertEquals(KidsAge.Rating.Age(9), KidsAge.ratingOf("PG"))
    }

    @Test
    fun knownChildrensChannelsAreSuggestedWithAnAge() {
        assertEquals(0, KidsChannels.suggestedAge("UK: Nick Jr HD"))
        assertEquals(6, KidsChannels.suggestedAge("US| Cartoon Network"))
        assertEquals(11, KidsChannels.suggestedAge("Disney XD"))
        assertEquals(0, KidsChannels.suggestedAge("CBeebies"))
        assertNull(KidsChannels.suggestedAge("BBC News"))
        assertEquals(listOf("v:k1", "n:" + ChannelKeys.sortKey("Nick Jr HD")), KidsChannels.keysOf("Nick Jr HD", "k1"))
        assertEquals("Kids", KidsChannels.ageLabel(6))
    }

    @Test
    fun ownAgeBandComesFirst() {
        for (age in listOf(0, 5, 6, 9, 10, 12, 13, 17)) {
            val order = when (age) {
                in 0..9 -> listOf("kids")
                in 10..12 -> listOf("preteens", "kids")
                else -> listOf("teens", "preteens", "kids")
            }
            assertEquals(order, KidsAge.groupsFor(age).map { it.id })
            assertEquals(order.first(), KidsAge.groupOf(age)?.id)
        }
    }

    @Test
    fun preschoolNamesNeverLowerExplicitRatings() {
        for (name in listOf("Junior Film", "Junior Series")) {
            for ((rating, floor) in listOf("3+" to 3, "6+" to 6, "G" to 0, "TV-Y" to 0)) {
                assertEquals(floor, KidsAge.minAge(name, "Disney Junior", rating))
            }
        }
    }

    @Test
    fun approvalsDistinguishAbsentUnratedAndUnknownRatings() {
        for (rating in listOf(null, "", "NR", "UNRATED", "Not rated", "N/A", "NONE")) {
            assertNull(KidsAge.minAge("Film", "Kids", rating))
            assertEquals(0, KidsAge.minAge("Film", "Kids", rating, approvedTitle = true))
            assertEquals(0, KidsAge.minAge("Film", "Kids", rating, approvedCategory = true))
        }
        assertEquals(KidsAge.Rating.Unknown, KidsAge.ratingOf("ZZ"))
        assertNull(KidsAge.minAge("Film", "Kids", "ZZ", approvedCategory = true))
        assertEquals(0, KidsAge.minAge("Film", "Kids", "ZZ", approvedTitle = true))
        assertNull(KidsAge.minAge("Film", "Kids", "18+", approvedTitle = true))
        assertNull(KidsAge.minAge("Film", "Kids", "ZZ", adult = true, approvedTitle = true))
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
