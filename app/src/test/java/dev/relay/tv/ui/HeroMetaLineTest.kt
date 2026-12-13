package dev.relay.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HeroMetaLineTest {
    private fun lines(
        year: String? = "2021",
        language: String? = null,
        tag: String? = null,
        subtitle: String? = null,
        cert: String? = null,
        status: String? = null,
    ) = heroMetaLine("Movie", "Drama, Crime", 128, year, cert, status, language, tag, subtitle)

    @Test
    fun theFirstLineHoldsKindGenresLengthAndYear() {
        assertEquals("Movie  ·  Drama, Crime  ·  128m  ·  2021", lines().first)
        assertEquals("", lines().second)
    }

    @Test
    fun theYearIsNotRepeatedOnTheSecondLine() {
        assertEquals("", lines(subtitle = "2021").second)
        assertEquals("Hindi", lines(language = "Hindi", subtitle = "2021").second)
        assertEquals("Extended cut", lines(subtitle = "2021 · Extended cut").second)
    }

    @Test
    fun aProviderTagIsLeftOutWhenALanguageIsShown() {
        assertEquals("U/A 13+  ·  Hindi", lines(cert = "U/A 13+", language = "Hindi", tag = "HIN").second)
        assertEquals("Hindi", lines(language = "Hindi", tag = "HIN", subtitle = "HIN").second)
        // With no language label, the tag is all there is.
        assertEquals("EN", lines(tag = "EN").second)
    }

    @Test
    fun repeatedPartsAreDroppedIgnoringCase() {
        assertEquals("Ended  ·  EN", lines(status = "Ended", language = "EN", subtitle = "en").second)
        assertEquals("Returning Series", lines(status = "Returning Series", cert = " ").second)
    }

    @Test
    fun missingPartsAreSkipped() {
        val l = heroMetaLine(null, " ", null, " ", null, null, null, null, null)
        assertEquals("", l.first)
        assertEquals("", l.second)
        assertEquals("Series  ·  2019", heroMetaLine("Series", null, 0, "2019", null, null, null, null, null).first)
    }
}
