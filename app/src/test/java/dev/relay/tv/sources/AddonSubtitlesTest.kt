package dev.relay.tv.sources

import androidx.media3.common.MimeTypes
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AddonMeta
import dev.relay.tv.data.SubtitleFetcher
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.charset.Charset
import java.util.zip.GZIPOutputStream

class AddonSubtitlesTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun localDnsClient(): OkHttpClient = OkHttpClient.Builder()
        .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) })
        .build()

    @Test
    fun iso6392AndEnglishNamesNormalizeToIso6391() {
        assertEquals("en", SubtitleFetcher.normalizeLangCode("eng"))
        assertEquals("bn", SubtitleFetcher.normalizeLangCode("ben"))
        assertEquals("bn", SubtitleFetcher.normalizeLangCode("Bengali"))
        assertEquals("bn", SubtitleFetcher.normalizeLangCode("Bangla"))
        assertEquals("hi", SubtitleFetcher.normalizeLangCode("hin"))
        assertEquals("hi", SubtitleFetcher.normalizeLangCode("Hindi"))
        assertEquals("fr", SubtitleFetcher.normalizeLangCode("fre"))
        assertEquals("fr", SubtitleFetcher.normalizeLangCode("fra"))
        assertEquals("de", SubtitleFetcher.normalizeLangCode("ger"))
        assertEquals("de", SubtitleFetcher.normalizeLangCode("deu"))
        assertEquals("en", SubtitleFetcher.normalizeLangCode("en-US"))
        assertEquals("", SubtitleFetcher.normalizeLangCode("   "))
    }

    @Test
    fun fetchSubtitlesFiltersUnsafeUrlsAndChecksMetaCapabilities() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/subtitles/movie/tt0111161.json" -> MockResponse().setBody(
                    """{"subtitles":[
                      {"id":"s1","url":"https://subs.example/en.srt","lang":"eng","name":"English"},
                      {"id":"s2","url":"http://subs.local:8080/bn.vtt","lang":"ben","name":"Bengali"},
                      {"id":"s3","url":"http://127.0.0.1/local.srt","lang":"eng"},
                      {"id":"s4","url":"http://169.254.169.254/meta.srt","lang":"eng"},
                      {"id":"s5","url":"http://public.example/insecure.srt","lang":"eng"},
                      {"id":"s6","url":"file:///etc/passwd","lang":"eng"},
                      {"id":"dup","url":"https://subs.example/en.srt","lang":"eng"}
                    ]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = AddonClient(localDnsClient())
            val base = "http://addon.example.test:${server.port}"
            val validMeta = AddonMeta(
                id = "sub1",
                name = "Subs",
                resources = listOf("subtitles"),
                types = listOf("movie"),
                idPrefixes = listOf("tt"),
            )
            val subs = client.fetchSubtitles(base, "Subs", "movie", "tt0111161", meta = validMeta)
            assertEquals(2, subs.size)
            assertEquals("en", subs[0].langCode)
            assertEquals("bn", subs[1].langCode)

            // Meta without subtitles resource or mismatched type/prefix short-circuits to empty.
            assertTrue(client.fetchSubtitles(base, "Subs", "movie", "tt0111161", meta = validMeta.copy(resources = listOf("stream"))).isEmpty())
            assertTrue(client.fetchSubtitles(base, "Subs", "series", "tt0111161", meta = validMeta).isEmpty())
            assertTrue(client.fetchSubtitles(base, "Subs", "movie", "tt0111161", meta = validMeta.copy(idPrefixes = listOf("kitsu"))).isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun subtitleFetcherSniffsFormatsDecodesCharsetsAndRejectsHtmlZipAndSsrf() = runBlocking {
        val srtContent = "1\n00:00:01,000 --> 00:00:02,000\nHello world\n"
        val vttContent = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello VTT\n"
        val assContent = "[Script Info]\nTitle: Test\n\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi\n"
        val ttmlContent = """<?xml version="1.0" encoding="utf-8"?><tt xmlns="http://www.w3.org/ns/ttml"><body><div><p>Hi</p></div></body></tt>"""
        val indicSrt = "1\n00:00:01,000 --> 00:00:03,000\nनमस्ते दुनिया · হ্যালো বিশ্ব\n"
        val win1252Srt = "1\n00:00:01,000 --> 00:00:02,000\nCaf\u00e9\n".toByteArray(Charset.forName("windows-1252"))
        val utf16LeSrt = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + srtContent.toByteArray(Charsets.UTF_16LE)
        val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        val gzBytes = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { it.write(srtContent.toByteArray(Charsets.UTF_8)) }
            bos.toByteArray()
        }

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/extless-srt" -> MockResponse().setBody(srtContent)
                "/extless-vtt" -> MockResponse().setBody(vttContent)
                "/extless-ass" -> MockResponse().setBody(assContent)
                "/extless-ttml" -> MockResponse().setBody(ttmlContent)
                "/indic-utf8" -> MockResponse().setBody(indicSrt)
                "/win1252" -> MockResponse().setBody(Buffer().write(win1252Srt))
                "/utf16le" -> MockResponse().setBody(Buffer().write(utf16LeSrt))
                "/gzipped" -> MockResponse().addHeader("Content-Encoding", "gzip").setBody(Buffer().write(gzBytes))
                "/html" -> MockResponse().setBody("<!DOCTYPE html><html><body>Login</body></html>")
                "/zip" -> MockResponse().setBody(Buffer().write(zipBytes))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val fetcher = SubtitleFetcher(localDnsClient())
            val cache = tmp.newFolder("cache")
            val base = "http://subs.local:${server.port}"

            val srt = fetcher.fetch("$base/extless-srt", cache, "eng")
            assertNotNull(srt)
            assertEquals(MimeTypes.APPLICATION_SUBRIP, srt!!.mimeType)
            assertEquals("srt", srt.extension)
            assertEquals("en", srt.langCode)

            val vtt = fetcher.fetch("$base/extless-vtt", cache, "ben")
            assertNotNull(vtt)
            assertEquals(MimeTypes.TEXT_VTT, vtt!!.mimeType)
            assertEquals("vtt", vtt.extension)
            assertEquals("bn", vtt.langCode)

            val ass = fetcher.fetch("$base/extless-ass", cache, "hin")
            assertNotNull(ass)
            assertEquals(MimeTypes.TEXT_SSA, ass!!.mimeType)
            assertEquals("ass", ass.extension)

            val ttml = fetcher.fetch("$base/extless-ttml", cache, "en")
            assertNotNull(ttml)
            assertEquals(MimeTypes.APPLICATION_TTML, ttml!!.mimeType)
            assertEquals("ttml", ttml.extension)

            val indic = fetcher.fetch("$base/indic-utf8", cache, "hi")
            assertNotNull(indic)
            val indicText = indic!!.file.readText(Charsets.UTF_8)
            assertTrue(indicText.contains("नमस्ते दुनिया"))
            assertTrue(indicText.contains("হ্যালো বিশ্ব"))

            val w1252 = fetcher.fetch("$base/win1252", cache, "fr")
            assertNotNull(w1252)
            assertTrue(w1252!!.file.readText(Charsets.UTF_8).contains("Café"))

            val u16 = fetcher.fetch("$base/utf16le", cache, "en")
            assertNotNull(u16)
            assertTrue(u16!!.file.readText(Charsets.UTF_8).contains("Hello world"))

            val gz = fetcher.fetch("$base/gzipped", cache, "en")
            assertNotNull(gz)
            assertEquals("srt", gz!!.extension)

            assertNull(fetcher.fetch("$base/html", cache, "en"))
            assertNull(fetcher.fetch("$base/zip", cache, "en"))
            assertNull(fetcher.fetch("http://127.0.0.1:${server.port}/extless-srt", cache, "en"))
            assertNull(fetcher.fetch("http://169.254.169.254/extless-srt", cache, "en"))
            assertNull(fetcher.fetch("http://public.example.com/extless-srt", cache, "en"))
        } finally {
            server.shutdown()
        }
    }
}
