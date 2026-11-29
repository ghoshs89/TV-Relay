package dev.relay.tv.data

import dev.relay.tv.ui.castKey
import dev.relay.tv.ui.castList
import dev.relay.tv.ui.libraryRow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fixes from the last review before the stable release (docs/PLAN-stable.md). */
class StableFixesTest {
    @Test fun castRowHasEachPersonOnce() {
        // TMDB lists an actor once per role (Dr. Strangelove), and provider text can repeat a name.
        val tmdb = listOf(
            Tmdb.Person("Peter Sellers", "Mandrake", id = "1"),
            Tmdb.Person("Peter Sellers", "Muffley", id = "1"),
            Tmdb.Person("George C. Scott", id = "2"),
            Tmdb.Person("Peter Sellers", "Strangelove", id = "1"),
        )
        val list = castList(tmdb, null)
        assertEquals(listOf("1", "2"), list.map { it.id })
        assertEquals(list.size, list.map(::castKey).toSet().size)

        val provider = castList(emptyList(), "Anne Hathaway, anne hathaway , Jim Carrey,,Jim Carrey")
        assertEquals(listOf("Anne Hathaway", "Jim Carrey"), provider.map { it.name })
    }

    private fun hit(id: String, date: String?, tv: Boolean = false) = JsonObject(
        buildMap {
            put("id", JsonPrimitive(id))
            if (date != null) put(if (tv) "first_air_date" else "release_date", JsonPrimitive(date))
        },
    )

    @Test fun searchHitMustAgreeOnTheYear() {
        val results = listOf(hit("10", "1994-06-24"), hit("20", "2019-07-19"))
        assertEquals("20", Tmdb.pickSearchHit(results, "2019", tv = false))
        assertEquals("20", Tmdb.pickSearchHit(results, "2020", tv = false))
        // No result from that year: no answer, rather than another film's certificate.
        assertNull(Tmdb.pickSearchHit(results, "2005", tv = false))
        // Without a year, the first result, as before.
        assertEquals("10", Tmdb.pickSearchHit(results, null, tv = false))
        assertEquals("7", Tmdb.pickSearchHit(listOf(hit("7", "2008-01-20", tv = true)), "2008", tv = true))
    }

    @Test fun yearsAreReadFromProviderFields() {
        assertEquals("2019", Tmdb.cleanYear("2019"))
        assertEquals("2019", Tmdb.cleanYear(" 2019-05-02"))
        assertNull(Tmdb.cleanYear(""))
        assertNull(Tmdb.cleanYear("N/A"))
        assertNull(Tmdb.cleanYear("0"))
    }

    @Test fun homeLibraryRowsStopAndKeepEachIdOnce() {
        // A provider listing an id twice must not give a row two cards with the same key.
        val ids = listOf(1, 2, 2, 3, 1, 4)
        assertEquals(listOf(1, 2, 3, 4), libraryRow(ids, { it }) { true })
        // At most 30 titles, and no more than the scan limit looked at (a kids profile passes few).
        assertEquals(30, libraryRow((1..100).toList(), { it }) { true }.size)
        var looked = 0
        val kept = libraryRow((1..166_000).toList(), { it }, scanCap = 20_000) { looked++; it % 50_000 == 0 }
        assertEquals(20_000, looked)
        assertEquals(emptyList<Int>(), kept)
    }
}
