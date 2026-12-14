package dev.relay.tv.sources

import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.BackupFile
import dev.relay.tv.data.Backups
import dev.relay.tv.data.DebridService
import dev.relay.tv.data.Jsons
import dev.relay.tv.data.MediaTraits
import dev.relay.tv.data.Profile
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourcesLookup
import dev.relay.tv.data.SyncCodec
import dev.relay.tv.data.SyncData
import dev.relay.tv.data.SyncRec
import dev.relay.tv.data.TorBoxClient
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.data.toSavedSource
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class ResumeSourceTest {

    private fun localDnsClient(): OkHttpClient = OkHttpClient.Builder()
        .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) })
        .build()

    @Test
    fun savedSourceOmitsNullsAndWatchEntryDecodesLegacyJson() {
        val saved = SavedSource(kind = "torbox_file", originName = "My TorBox", label = "Film.mkv", torrentId = 9L, fileId = 1L)
        val encoded = Jsons.json.encodeToString(SavedSource.serializer(), saved)
        assertFalse("null fields must be omitted", encoded.contains("infoHash"))
        assertFalse("null fields must be omitted", encoded.contains("urlHash"))
        assertFalse("null fields must be omitted", encoded.contains("addonId"))

        // Legacy WatchEntry JSON without `source` field still decodes cleanly.
        val legacyJson = """{"key":"movie:42","kind":"movie","title":"Old Film","streamId":"42","ext":"mp4","position":120000,"duration":600000,"updated":999}"""
        val legacy = Jsons.json.decodeFromString(WatchEntry.serializer(), legacyJson)
        assertNull(legacy.source)
        assertEquals("Old Film", legacy.title)
        assertEquals(120_000L, legacy.position)
    }

    @Test
    fun syncCodecAndBackupsRoundTripWatchEntryWithSavedSource() {
        val saved = SavedSource(
            kind = "addon",
            originName = "AIOStreams",
            label = "Film.2024.2160p.mkv",
            sourceLabel = "AIOStreams",
            addonId = "deadbeef1234",
            infoHash = "a".repeat(40),
            bingeGroup = "grp-4k",
            sizeBytes = 12_000_000_000L,
            height = 2160,
            service = "TB",
            imdbId = "tt0111161",
            urlHash = "0123456789abcdef",
        )
        val entry = WatchEntry(
            key = "movie:42",
            kind = "movie",
            title = "Film",
            streamId = "42",
            ext = "mkv",
            position = 90_000L,
            duration = 600_000L,
            updated = 5_000L,
            source = saved,
        )
        val profile = Profile(id = "p1", name = "Main")
        val data = SyncData(profiles = listOf(profile), history = mapOf("p1" to listOf(entry)))
        val records = SyncCodec.toRecords(data, dev = "tv1", today = "2026-12-14", now = 10_000L)
        val syncRecs = records.mapValues { (_, v) -> SyncRec(at = 10_000L, dev = "tv1", v = v) }
        val restoredSync = SyncCodec.fromRecords(syncRecs, SyncData(profiles = listOf(profile)), dev = "tv2", today = "2026-12-14")
        assertEquals(entry, restoredSync.history["p1"]?.single())

        val backup = BackupFile(profiles = listOf(profile), history = mapOf("p1" to listOf(entry)))
        val backupText = Backups.encode(backup)
        val decodedBackup = Backups.decode(backupText)
        assertEquals(entry, decodedBackup.history["p1"]?.single())
    }

    @Test
    fun zeroSecretsInvariantHoldsAcrossWatchEntryBackupSyncAndAppLog() {
        val secretToken = "tb-secret-token-xyz987"
        val secretUrl = "https://debrid.example.com/dl/$secretToken/secret_file.mkv?api_key=mysecretapikey"
        val authHeader = "Bearer super-secret-bearer-token"
        val relayHeader = "relay-auth-secret-999"

        val source = Source(
            id = "addon:a1:0",
            origin = Source.Origin.ADDON,
            originName = "AIOStreams",
            kind = Source.Kind.DirectUrl(
                url = secretUrl,
                headers = mapOf("X-Relay-Auth" to relayHeader, "Authorization" to authHeader),
                infoHash = "b".repeat(40),
            ),
            traits = MediaTraits(height = 2160, sizeBytes = 10_000_000_000L),
            readiness = Source.Readiness.READY,
            label = "Film.2160p.mkv",
            bingeGroup = "grp",
            service = DebridService.TORBOX,
            addonId = "a1b2c3d4e5f6",
        )

        val saved = source.toSavedSource(imdbId = "tt0111161")
        val entry = WatchEntry(
            key = "movie:1",
            kind = "movie",
            title = "Film",
            streamId = "1",
            ext = "mkv",
            position = 60_000L,
            duration = 600_000L,
            updated = 1234L,
            source = saved,
        )

        val entryJson = Jsons.json.encodeToString(WatchEntry.serializer(), entry)
        val backupJson = Backups.encode(BackupFile(profiles = listOf(Profile("p1", "Main")), history = mapOf("p1" to listOf(entry))))
        val syncJson = SyncCodec.toRecords(
            SyncData(profiles = listOf(Profile("p1", "Main")), history = mapOf("p1" to listOf(entry))),
            dev = "tv1",
            today = "2026-12-14",
            now = 2000L,
        ).toString()
        for (blob in listOf(entryJson, backupJson, syncJson)) {
            assertFalse("secretUrl leaked", blob.contains(secretUrl))
            assertFalse("secretToken leaked", blob.contains(secretToken))
            assertFalse("relayHeader leaked", blob.contains(relayHeader))
            assertFalse("authHeader leaked", blob.contains(authHeader))
            assertFalse("mysecretapikey leaked", blob.contains("mysecretapikey"))
        }
        val redactedLog = AppLog.redact("WatchEntry=$entryJson url=https://debrid.example.com/dl/file.mkv?api_key=mysecretapikey Authorization: $authHeader")
        assertFalse("authHeader leaked in log", redactedLog.contains(authHeader))
        assertFalse("mysecretapikey leaked in log", redactedLog.contains("mysecretapikey"))
    }

    @Test
    fun resolveSavedSourceHandlesTorBoxFileHashReorderedAddonAndBingeNext() = runBlocking {
        val hashCached = "a".repeat(40)
        val hashMissing = "f".repeat(40)
        val requests = mutableListOf<String>()
        var createTorrentBody = ""

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                synchronized(requests) { requests += p }
                return when {
                    p == "/addon1/manifest.json" ->
                        MockResponse().setBody("""{"id":"a1","name":"Addon One","resources":["stream"],"types":["movie","series"]}""")
                    p == "/addon1/stream/movie/tt0111161.json" ->
                        // Streams intentionally in reverse order compared to initial lookup
                        MockResponse().setBody(
                            """{"streams":[
                              {"name":"1080p","title":"Film.1994.1080p.WEB.mkv","url":"https://cdn.example/1080p.mkv"},
                              {"name":"4K","title":"Film.1994.2160p.HDR.mkv","url":"https://cdn.example/2160p-target.mkv","behaviorHints":{"bingeGroup":"bg-4k","videoSize":15000000000}}
                            ]}""",
                        )
                    p == "/addon1/stream/series/tt0944947:1:2.json" ->
                        MockResponse().setBody(
                            """{"streams":[
                              {"name":"1080p","title":"Show.S01E02.1080p.mkv","url":"https://cdn.example/e2-other.mkv","behaviorHints":{"bingeGroup":"bg-1080"}},
                              {"name":"4K","title":"Show.S01E02.2160p.mkv","url":"https://cdn.example/e2-4k.mkv","behaviorHints":{"bingeGroup":"bg-4k"}}
                            ]}""",
                        )
                    p.startsWith("/v1/api/torrents/requestdl") ->
                        MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":"https://cdn.example/tb-stream.mkv"}""")
                    p.startsWith("/v1/api/torrents/createtorrent") -> {
                        createTorrentBody = request.body.readUtf8()
                        MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":{"torrent_id":77}}""")
                    }
                    p.startsWith("/v1/api/torrents/mylist") ->
                        MockResponse().setBody("""{"success":true,"error":null,"detail":"ok","data":{"id":77,"files":[{"id":4,"short_name":"Film.1994.2160p.mkv","size":30000000000,"mimetype":"video/x-matroska"}]}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val port = server.port
            val baseApi = okhttp3.HttpUrl.Builder().scheme("http").host("tb.example.test").port(port).build()
            val addon1Base = "http://addon.example.test:$port/addon1"
            val addon1Id = AddonClient.addonIdentity(addon1Base)
            val http = localDnsClient()
            val lookup = SourcesLookup(TorBoxClient(http, baseApi), AddonClient(http))

            // 1. TorBoxFile -> 1 TorBox call (requestdl)
            requests.clear()
            val tbFileSaved = SavedSource(
                kind = "torbox_file",
                originName = "My TorBox",
                label = "Film.mkv",
                torrentId = 9L,
                fileId = 1L,
                downloadType = "torrents",
            )
            val tbFileRes = lookup.resolveSavedSource(
                tbFileSaved,
                SourcesLookup.Query(tv = false, title = "Film", year = "1994", imdbId = "tt0111161"),
                torboxKey = "key",
                addonUrls = listOf(addon1Base),
            )
            assertNotNull(tbFileRes)
            assertEquals("https://cdn.example/tb-stream.mkv", tbFileRes!!.second.url)
            assertEquals(1, requests.count { it.startsWith("/v1/api/") })

            // 2. TorBoxHash -> add_only_if_cached=true
            requests.clear()
            val tbHashSaved = SavedSource(
                kind = "torbox_hash",
                originName = "TorBox",
                label = "Film.1994.2160p.mkv",
                infoHash = hashCached,
                fileName = "Film.1994.2160p.mkv",
            )
            val tbHashRes = lookup.resolveSavedSource(
                tbHashSaved,
                SourcesLookup.Query(tv = false, title = "Film", year = "1994", imdbId = "tt0111161"),
                torboxKey = "key",
                addonUrls = listOf(addon1Base),
            )
            assertNotNull(tbHashRes)
            assertTrue(createTorrentBody.contains("add_only_if_cached"))
            assertTrue(createTorrentBody.contains("true"))

            // 3. Reordered DirectUrl matched by addonId + traits/urlHash
            val targetSource = Source(
                id = "addon:$addon1Id:0",
                origin = Source.Origin.ADDON,
                originName = "Addon One",
                kind = Source.Kind.DirectUrl("https://cdn.example/2160p-target.mkv"),
                traits = MediaTraits(height = 2160, sizeBytes = 15_000_000_000L),
                readiness = Source.Readiness.UNVERIFIED,
                label = "Film.1994.2160p.HDR.mkv",
                bingeGroup = "bg-4k",
                addonId = addon1Id,
            )
            val addonSaved = targetSource.toSavedSource(imdbId = "tt0111161")
            val addonRes = lookup.resolveSavedSource(
                addonSaved,
                SourcesLookup.Query(tv = false, title = "Film", year = "1994", imdbId = "tt0111161"),
                torboxKey = "",
                addonUrls = listOf(addon1Base),
            )
            assertNotNull(addonRes)
            assertEquals("https://cdn.example/2160p-target.mkv", addonRes!!.second.url)

            // 4. resolveBingeNext matching bingeGroup + addonId
            val bingeRes = lookup.resolveBingeNext(
                addonSaved,
                SourcesLookup.Query(tv = true, title = "Show", year = null, imdbId = "tt0944947", season = 1, episode = 2),
                torboxKey = "",
                addonUrls = listOf(addon1Base),
            )
            assertNotNull(bingeRes)
            assertEquals("https://cdn.example/e2-4k.mkv", bingeRes!!.second.url)

            // 5. Missing stream returns null (no silent downgrade)
            val missingSaved = addonSaved.copy(
                urlHash = "ffffffffffffffff",
                infoHash = hashMissing,
                label = "NonExistent.Release.mkv",
                height = 720,
            )
            val missingRes = lookup.resolveSavedSource(
                missingSaved,
                SourcesLookup.Query(tv = false, title = "Film", year = "1994", imdbId = "tt0111161"),
                torboxKey = "",
                addonUrls = listOf(addon1Base),
            )
            assertNull(missingRes)
        } finally {
            server.shutdown()
        }
    }
}
