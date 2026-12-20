package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSearchTest {
    @Test fun identifiesDirectAndChosenCopiesWithoutRequiringAnAddonStream() {
        val direct = PlayItem("movie:1", "movie", "BN - পথের পাঁচালী (1955) (IN)", streamId = "1", ext = "mp4")
        val parts = SubtitleSearch.title(direct.title, null)
        assertEquals("পথের পাঁচালী", parts.title)
        assertEquals("1955", parts.year)
        assertNull(SubtitleSearch.knownId(direct))
        assertEquals("tt0048473", SubtitleSearch.knownId(direct.copy(imdbId = "tt0048473")))
        assertEquals("tt0048473", SubtitleSearch.knownId(direct.copy(imdbId = "", sourceChoice = SavedSource("addon", imdbId = "tt0048473"))))
    }

    @Test fun firstPageCoversPreferredLanguagesAndPromotesMatchingReleases() {
        fun sub(lang: String, name: String) = AddonClient.ExternalSubtitle(name, name, lang, lang, name, "Subs")
        val many = List(90) { sub("en", "Other $it") } + listOf(sub("bn", "First"), sub("hi", "Hindi"),
            sub("en", "BluRay [Forced]"), sub("en", "BluRay"), sub("en", "BluRay [HI]"))
        val sorted = SubtitleSearch.ranked(many + many, listOf("eng", "hin", "ben"), "Movie.BluRay.mkv")
        assertEquals(many.size, sorted.size)
        assertEquals("BluRay", sorted.first().label)
        assertEquals(setOf("en", "bn", "hi"), sorted.take(SubtitleSearch.PAGE).map { it.langCode }.toSet())
        assertTrue(SubtitleSearch.PAGE <= 12)
    }

    @Test fun objectResourceOverridesGenericManifestCapabilities() {
        val manifest = requireNotNull(AddonClient.parseManifest(Jsons.json.parseToJsonElement(
            """{"id":"mixed","name":"Mixed","types":["movie"],"resources":["stream",{"name":"subtitles","types":["series"],"idPrefixes":["tt"]}]}"""
        )))
        assertEquals(listOf("series"), manifest.subtitleTypes)
        assertEquals(listOf("tt"), manifest.subtitlePrefixes)
        assertTrue(manifest.subtitles)
    }
}
