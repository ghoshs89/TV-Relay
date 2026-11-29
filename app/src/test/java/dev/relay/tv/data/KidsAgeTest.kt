package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidsAgeTest {

    @Test
    fun matureGenresAndUnratedAdultCategoriesNeverLeak() {
        assertNull(KidsAge.minAge("Oppenheimer", "ENGLISH MOVIES"))
        assertNull(KidsAge.minAge("The Conjuring", "HORROR", certification = "G"))
        assertNull(KidsAge.minAge("Crime Patrol", "KIDS & FAMILY", genres = listOf("Crime", "Documentary")))
        assertNull(KidsAge.minAge("Scooby Horror Special", "CARTOON", genreIds = listOf(16, 27)))
        assertNull(KidsAge.minAge("Attack on Titan", "ANIME"))
        // Certified safe anime with Kids/Family cert is allowed.
        assertEquals(0, KidsAge.minAge("My Neighbor Totoro", "ANIME", certification = "G", genres = listOf("Animation", "Family")))
        assertFalse(KidsAge.isTmdbRecAllowedForKids(Tmdb.Rec("1", false, "Adult Film", adult = true)))
        assertFalse(KidsAge.isTmdbRecAllowedForKids(Tmdb.Rec("2", false, "Slasher", genreIds = listOf(27))))
        assertTrue(KidsAge.isTmdbRecAllowedForKids(Tmdb.Rec("3", false, "Pixar Film", genreIds = listOf(16, 10751))))
    }

}
