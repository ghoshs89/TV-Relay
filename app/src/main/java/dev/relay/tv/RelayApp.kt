package dev.relay.tv

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.CacheTier
import dev.relay.tv.data.Catalog
import dev.relay.tv.data.Channel
import dev.relay.tv.data.StallWatch
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.Ratings
import dev.relay.tv.data.Store
import dev.relay.tv.data.TempFileCleanup
import dev.relay.tv.data.Tmdb
import dev.relay.tv.data.XtreamApi
import dev.relay.tv.data.XmltvGuide
import dev.relay.tv.ui.Palette
import dev.relay.tv.ui.ReminderCenter
import dev.relay.tv.ui.Session
import dev.relay.tv.ui.UiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class RelayApp : Application(), ImageLoaderFactory {
    lateinit var http: OkHttpClient
    lateinit var store: Store
    lateinit var api: XtreamApi
    lateinit var vpnWatch: dev.relay.tv.net.VpnWatch
    lateinit var catalog: Catalog
    lateinit var tmdb: Tmdb

    /** TorBox and Stremio-style add-ons, used only when the household set a key or an add-on (data/Sources.kt). */
    val torbox: dev.relay.tv.data.TorBoxClient by lazy { dev.relay.tv.data.TorBoxClient(http) }
    val addons: dev.relay.tv.data.AddonClient by lazy { dev.relay.tv.data.AddonClient(http) }
    val stremioImport: dev.relay.tv.data.StremioImport by lazy { dev.relay.tv.data.StremioImport(http) }
    val nuvioImport: dev.relay.tv.data.NuvioImport by lazy { dev.relay.tv.data.NuvioImport(http) }
    /** Where title numbers come from when TMDB has none. Device tests point it at the fake provider, before first use. */
    @androidx.annotation.VisibleForTesting
    var cinemetaBase: okhttp3.HttpUrl = dev.relay.tv.data.Cinemeta.DEFAULT_BASE
    private val sourcesLookupDelegate = lazy { dev.relay.tv.data.SourcesLookup(torbox, addons, dev.relay.tv.data.Cinemeta(http, cinemetaBase)) }
    val sourcesLookup: dev.relay.tv.data.SourcesLookup by sourcesLookupDelegate
    private val addonCatalogsDelegate = lazy { dev.relay.tv.data.StremioCatalogRailProvider(addons) }
    val addonCatalogs: dev.relay.tv.data.StremioCatalogRailProvider by addonCatalogsDelegate
    lateinit var ratings: Ratings
    lateinit var mdbSync: dev.relay.tv.data.MdbSync
    lateinit var enricher: dev.relay.tv.data.MetadataEnricher
    lateinit var sync: dev.relay.tv.sync.SyncRunner

    /** "Play on TV": on a TV that syncs, receives what a phone of the household asks it to play. */
    lateinit var playReceiver: dev.relay.tv.sync.PlayReceiver

    /** Anonymous usage rollup tracker and crash/diagnostic upload helper state. */
    lateinit var telemetry: dev.relay.tv.telemetry.TelemetryTracker

    val session = Session()


    /** Watch next: Up next and recommendations for the profile on screen. */
    private val suggestionsDelegate = lazy { dev.relay.tv.ui.Suggestions(this) }
    val suggestions by suggestionsDelegate
    val lists by lazy { dev.relay.tv.lists.CuratedListsService(this) }

    /** Outlives any screen; used for work that must not be cancelled by navigation. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var ui by mutableStateOf(UiState())

    /** Handed to PlayerActivity in memory; channel lists can be too big for an Intent. */
    var pendingPlay: PlayRequest? = null

    /** A relay://resume link from the home screen: (profile id, history key), handled by Home. */
    var pendingResume by mutableStateOf<Pair<String, String>?>(null)

    /** A stremio:// or add-on install link received by MainActivity; never logged raw. */
    val pendingSourcesSetup = MutableStateFlow<dev.relay.tv.sync.WaitingScreen?>(null)
    val pendingAddonInstall = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        instance = this
        http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
        store = Store(this)
        store.onSourcesConfigChanged = {
            if (sourcesLookupDelegate.isInitialized()) sourcesLookup.clearCache()
            if (addonCatalogsDelegate.isInitialized()) addonCatalogs.clearCache()
        }
        registerActivityLifecycleCallbacks(dev.relay.tv.data.FlushOnStop(store))
        store.addWatchNextRows()
        store.settleKidsSetup()
        store.purgeTrakt()
        AppLog.secrets = {
            val stremio = dev.relay.tv.data.StremioImport.inFlight.toList()
            val nuvio = dev.relay.tv.data.NuvioImport.inFlight.toList()
            val acc = store.account
            val liveAcc = if (::api.isInitialized) api.account else null
            val s = store.settings
            listOfNotNull(
                acc?.username, acc?.password,
                liveAcc?.username, liveAcc?.password,
                BuildConfig.UPDATE_TOKEN.ifBlank { null },
                s.tmdbKey.ifBlank { null }, s.ratingsKey.ifBlank { null }, s.torboxKey.ifBlank { null },
            ).distinct() + dev.relay.tv.data.SourceSecrets.of(s.addonUrls + listOfNotNull(pendingAddonInstall.value)) +
                (if (::sync.isInitialized) sync.settings.secrets() else emptyList()) + stremio + nuvio
        }
        AppLog.saveUntil = store.settings.logUntil
        AppLog.init(this)
        // Why did the last run end? Android knows even when no crash was caught (memory, native code).
        appScope.launch(Dispatchers.IO) { dev.relay.tv.data.ExitReasons.logNew(this@RelayApp) }
        dev.relay.tv.player.TimeshiftBuffer.cleanLeftovers(cacheDir)
        dev.relay.tv.update.Updater.cleanStaging(this)
        TempFileCleanup.clean(cacheDir, filesDir)
        if (store.lastCleanedVersionCode < BuildConfig.VERSION_CODE) {
            appScope.launch(Dispatchers.IO) {
                TempFileCleanup.clean(cacheDir, filesDir, clearLogsShare = true)
                runCatching { coil.Coil.imageLoader(this@RelayApp).diskCache?.size }
                store.setLastCleanedVersionCode(BuildConfig.VERSION_CODE)
            }
        }
        dev.relay.tv.data.DeviceTier.current = deviceTier()
        api = XtreamApi(http) { store.settings.userAgent.ifBlank { "RelayTV/1.0" } }
        api.account = store.account
        api.host = store.activeHost
        api.onHostChanged = { h ->
            store.activeHost = h
            AppLog.i("Api", "Now using server $h (${store.account?.netOf(h)?.label ?: "any network"})")
        }
        vpnWatch = dev.relay.tv.net.VpnWatch(this) { on ->
            AppLog.i("Network", if (on) "VPN on: servers for use with a VPN go first" else "VPN off: servers for use without a VPN go first")
            // Connections opened on the old network are no use on the new one.
            http.connectionPool.evictAll()
        }
        api.vpnOn = { vpnWatch.vpnOn }
        vpnWatch.start()
        catalog = Catalog(this, api)
        catalog.custom = { store.channelCustom }
        catalog.appScope = appScope
        // Saved title languages and certificates are read here, not by whichever screen asks first.
        appScope.launch(Dispatchers.IO) { catalog.warmLearned() }
        catalog.preferredVersions = { store.settings.preferredVersions }
        catalog.guideSearchScope = {
            val s = store.settings
            val featured = session.langFeatured(s).toSet()
            val favs = store.favs(session.profileId).filter { it.kind == "live" }.map { it.id }.toSet()
            val hidden = s.hiddenCats
            val pick: (Channel) -> Boolean = { ch ->
                ch.id in favs || (catalog.channelLang(ch.id) in featured && "live:${ch.categoryId}" !in hidden)
            }
            pick
        }
        catalog.settings = { store.settings }
        // Kids profiles: the age gate follows the profile on screen and its year of birth.
        catalog.kidsGate = { dev.relay.tv.data.KidsAge.gateOf(session.profile) }
        // A kids profile's approvals and allowed channels, as sets made once per change of the list.
        val approvalsCache = java.util.concurrent.atomic.AtomicReference<Pair<List<String>, Set<String>>?>()
        catalog.kidsApprovals = {
            val approvals = session.profile?.takeIf { it.kids }?.kidsApproved.orEmpty()
            val cached = approvalsCache.get()
            if (cached?.first === approvals) cached.second
            else approvals.toSet().also { approvalsCache.set(approvals to it) }
        }
        // One holder, so a thread can never pair one child's list with another child's set.
        val channelsCache = java.util.concurrent.atomic.AtomicReference<Pair<List<String>, Set<String>>?>()
        catalog.kidsChannels = {
            val channels = session.profile?.takeIf { it.kids }?.kidsChannels.orEmpty()
            val cached = channelsCache.get()
            if (cached?.first === channels) cached.second
            else channels.toHashSet().also { channelsCache.set(channels to it) }
        }
        catalog.titleInfo = { tv, id, name, year -> if (::tmdb.isInitialized) tmdb.cached(tv, id, name, year) else null }
        catalog.guide = XmltvGuide(this, http)
        Palette.neutral = store.settings.neutralTheme
        ReminderCenter.start(appScope)
        sync = dev.relay.tv.sync.SyncRunner(this)
        tmdb = Tmdb(http, java.io.File(cacheDir, "tmdb"))
        applyCacheProfile(resolveCacheTier())
        // A certificate arriving in memory can let a title into a kids profile: drop the remembered answers.
        tmdb.onCertificate = { catalog.certificateSeen() }
        ratings = Ratings(http, java.io.File(filesDir, "ratings.json"))
        mdbSync = dev.relay.tv.data.MdbSync(http, ratings.cache)
        dev.relay.tv.data.DownloadCenter.init(this)
        store.onDownloadAccountChanged = {
            if (suggestionsDelegate.isInitialized()) suggestions.clearProvider()
            dev.relay.tv.data.DownloadCenter.accountChanged()
            appScope.launch { dev.relay.tv.player.PlayerActivity.current?.get()?.onProviderAccountChanged() }
        }
        // Changes made while offline (or before the app was closed) are sent shortly after start.
        store.onMdbConsentChanged = dev.relay.tv.data.MarkActions::consentChanged
        store.mdbOutbox() // Discard unstamped operations before scheduling a send.
        dev.relay.tv.data.MarkActions.kick(30_000L)
        enricher = dev.relay.tv.data.MetadataEnricher(catalog, tmdb, ratings, { store.settings }, appScope)
        ratings.onMeta = { key, found -> enricher.onRatingsMeta(key, found) }
        AppLog.stateDump = { stateDump() }
        AppLog.i("App", deviceLine())
        AppLog.i("App", dev.relay.tv.data.DeviceTier.current.describe())
        StallWatch.start()
        sync.start()
        playReceiver = dev.relay.tv.sync.PlayReceiver(this)
        registerActivityLifecycleCallbacks(playReceiver)
        telemetry = dev.relay.tv.telemetry.TelemetryTracker(this)
        registerActivityLifecycleCallbacks(telemetry)
        if (BuildConfig.BENCH) {
            // The benchmark build ships dev.relay.tv.bench.BenchSetup (src/benchmark); it is looked up by
            // name so the release build, which has no such class, compiles and never reaches this.
            runCatching {
                Class.forName("dev.relay.tv.bench.BenchSetup").getMethod("run", RelayApp::class.java).invoke(null, this)
            }.onFailure { AppLog.e("Bench", "Setup failed", it) }
        }
    }

    private fun refreshHz(): Float = try {
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
    } catch (e: Exception) {
        60f
    }

    /** True on Android TV and Google TV. */
    fun isTv(): Boolean =
        (getSystemService(UI_MODE_SERVICE) as android.app.UiModeManager).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)

    /** Decided once, before anything that reads it is built (the catalog's request limits, the image loader). */
    private fun deviceTier(): dev.relay.tv.data.DeviceTier {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        return dev.relay.tv.data.DeviceTier.of(
            cores = Runtime.getRuntime().availableProcessors(),
            memoryLimitMb = Runtime.getRuntime().maxMemory() / 1_048_576,
            lowRam = am.isLowRamDevice,
            tv = isTv(),
            refreshHz = refreshHz(),
            totalRamMb = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem / 1_048_576,
            is32Bit = !android.os.Process.is64Bit(),
        )
    }

    /** Memory and processor facts that explain why a TV behaves differently from a phone. */
    private fun deviceLine(): String {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val dm = resources.displayMetrics
        return "Device: ${Runtime.getRuntime().availableProcessors()} cores, RAM ${mi.totalMem / 1_048_576} MB " +
            "(${mi.availMem / 1_048_576} MB free${if (am.isLowRamDevice) ", low-RAM device" else ""}), " +
            "app memory limit ${Runtime.getRuntime().maxMemory() / 1_048_576} MB, " +
            "screen ${dm.widthPixels}x${dm.heightPixels} at ${dm.densityDpi} dpi, ${"%.0f".format(refreshHz())} Hz, " +
            (if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) "TV" else "phone or tablet")
    }

    /** Added to shared logs. No logins, keys or PINs. */
    private fun stateDump(): String = buildString {
        appendLine(deviceLine())
        appendLine(dev.relay.tv.data.DeviceTier.current.describe())
        appendLine(catalog.loadSummary())
        appendLine("Loading now: ${if (catalog.loading) catalog.progress?.text ?: "yes" else "no"}; last error: ${catalog.error ?: "none"}")
        appendLine("Library saved: ${if (catalog.updatedAt > 0) java.util.Date(catalog.updatedAt) else "never"}")
        appendLine("Library snapshot: ${catalog.snapshotStatus}")
        appendLine("Channels with several versions: ${catalog.versionGroupCount}")
        val s = store.settings
        appendLine(
            "Settings: languages ${session.langOrder(s).joinToString(",")}, show each channel once ${s.mergeVariants}, " +
                "whole-guide search ${s.fullGuideSearch}, external guide ${if (s.xmltvUrl.isBlank()) "no" else "yes"}, " +
                "live format ${s.liveExt}, hidden categories ${s.hiddenCats.size}, setup done ${s.setupDone}",
        )
        appendLine(
            "Sources: TorBox key ${if (s.torboxKey.isNotBlank()) "set" else "not set"}, add-ons ${s.addonUrls.size}" +
                (if (s.disabledAddonIds.isNotEmpty()) " (${s.disabledAddonIds.size} off)" else "") +
                ", offered on this profile ${dev.relay.tv.ui.sourcesOffered()}, usable ${dev.relay.tv.ui.sourcesEnabled()}",
        )
        appendLine(
            "Playback prefs: audio=${s.audioOutput}, dv=${s.dolbyVision}, tunneling=${s.tunneling}, " +
                "refresh=${dev.relay.tv.player.FrameRateMode.label(dev.relay.tv.player.FrameRateMode.of(s))}, " +
                "boost=${s.volumeBoostDb}dB, night=${s.nightMode}, delay=${s.audioDelayMs}ms, streamInfo=${s.showStreamInfo}",
        )
        appendLine("ABIs: ${android.os.Build.SUPPORTED_ABIS.joinToString(",")}")
        appendLine(
            "Plays: " + runCatching {
                dev.relay.tv.player.DeviceCapsProbe.report(this@RelayApp).joinToString("; ") { (k, v) -> "$k: $v" } +
                    "; Audio route: ${dev.relay.tv.player.DeviceCapsProbe.audioRoute(this@RelayApp)}" +
                    "; Decoder HDR: ${dev.relay.tv.player.DeviceCapsProbe.decoderHdr().joinToString(",") { it.name }.ifBlank { "none" }}" +
                    "; Screen HDR as Android reports it: ${dev.relay.tv.player.DeviceCapsProbe.rawHdr(this@RelayApp) ?: "no display"}"
            }.getOrDefault("unknown"),
        )
        appendLine("Profiles: ${store.profiles.size} (${store.profiles.count { it.kids }} kids); current ${if (session.profile?.kids == true) "kids" else "grown-up"}")
        val acc = store.account
        val hosts = acc?.hosts.orEmpty()
        val withVpn = hosts.count { acc?.netOf(it) == dev.relay.tv.data.HostNet.VPN }
        val withoutVpn = hosts.count { acc?.netOf(it) == dev.relay.tv.data.HostNet.NO_VPN }
        appendLine(
            "Servers saved: ${hosts.size} ($withoutVpn without VPN, $withVpn with VPN); " +
                "VPN: ${dev.relay.tv.net.VpnWatch.describe(vpnWatch.vpnOn)}; in use ${api.host ?: "none"}",
        )
        val now = api.health.clock()
        for (st in api.health.snapshot(api.hostsOrdered())) {
            appendLine("  ${st.host} [${acc?.netOf(st.host)?.label ?: "any network"}] ${dev.relay.tv.data.ServerText.status(st, now)}")
        }
    }

    /**
     * Images load through their own request queue (8 at a time, 4 per server; more on fast devices) built from the same
     * client, so connections, timeouts and the user agent are shared but a screenful of posters can't
     * crowd out the playlist and guide requests, or open dozens of connections to one provider.
     * No fade-in by default on TVs: a fade per poster costs frames while scrolling; the large backdrops ask for one.
     * Channel logos never fade (see LogoImage).
     */
    fun resolveCacheTier(): CacheTier {
        val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager
        val lowRam = am?.isLowRamDevice == true
        val lowStorage = cacheDir.usableSpace < 512L * 1024 * 1024
        val setting = if (::store.isInitialized) store.settings.cacheProfile else "auto"
        return CacheTier.resolve(setting, lowRam, lowStorage)
    }

    fun applyCacheProfile(tier: CacheTier) {
        appScope.launch(Dispatchers.IO) {
            if (::tmdb.isInitialized) tmdb.diskCache?.setMaxBytes(tier.metadataBytes)
            lists.diskCache.setMaxBytes(tier.discoveryBytes)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val tier = dev.relay.tv.data.DeviceTier.current
        val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager
        val memPct = dev.relay.tv.data.MemoryTrim.coilMemoryPercent(tier, am?.isLowRamDevice == true)
        val cacheTier = resolveCacheTier()
        val imageHttp = http.newBuilder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequests = tier.imageRequests; maxRequestsPerHost = tier.imageRequestsPerHost })
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttp)
            .memoryCache {
                val builder = MemoryCache.Builder(this)
                if (tier.constrained) builder.maxSizeBytes(32 * 1_048_576) else builder.maxSizePercent(memPct)
                builder.build()
            }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(cacheTier.artworkBytes).build() }
            .crossfade(tier.posterFade)
            .build()
    }

    /**
     * The player is opening over Home: let go of what Home can rebuild, so the library, the player's buffer and
     * the decoders fit together. Decoded pictures (up to the image cache's share) are read back from disk when
     * Home shows again; for a film or episode the guide caches go too (live TV's channel list uses them).
     */
    fun shedForPlayback(live: Boolean) {
        val before = AppLog.memoryNow()
        runCatching { coil.Coil.imageLoader(this).memoryCache?.clear() }
        if (!live && ::catalog.isInitialized) catalog.clearGuideCache()
        AppLog.i("Memory", "Player opening: freed pictures${if (live) "" else " and guide caches"}; was $before, now ${AppLog.memoryNow()}")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val action = dev.relay.tv.data.MemoryTrim.apply(
            level = level,
            clearCheap = {
                if (::catalog.isInitialized) catalog.clearGuideCache()
                if (suggestionsDelegate.isInitialized()) suggestions.trimEpisodes()
                if (sourcesLookupDelegate.isInitialized()) sourcesLookup.clearCache()
                if (addonCatalogsDelegate.isInitialized()) addonCatalogs.clearCache()
                ui.homeLibraryRows.clear()
            },
            clearHeavy = {
                ui.browseHeads.clear()
                ui.homeLangRows.clear()
                ui.movieLists.clear()
                ui.seriesLists.clear()
            },
        )
        if (action != dev.relay.tv.data.MemoryTrim.Action.NONE) {
            AppLog.i("Memory", "onTrimMemory($level): $action")
        }
    }

    companion object {
        lateinit var instance: RelayApp
            private set
    }
}
