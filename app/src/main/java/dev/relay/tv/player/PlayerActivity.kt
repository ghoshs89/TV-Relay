package dev.relay.tv.player

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.Toast
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import dev.relay.tv.ui.ReminderCenter
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.compose.runtime.snapshotFlow
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.activity.viewModels
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import dev.relay.tv.data.Favourites
import dev.relay.tv.data.PlaybackDiagnosis
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.PlayerView
import dev.relay.tv.RelayApp
import dev.relay.tv.data.AddonClient
import dev.relay.tv.data.AppLog
import dev.relay.tv.data.SubtitleSearch
import dev.relay.tv.data.DeviceTier
import dev.relay.tv.data.PlayItem
import dev.relay.tv.data.PlayRequest
import dev.relay.tv.data.SavedSource
import dev.relay.tv.data.Source
import dev.relay.tv.data.SourceParser
import dev.relay.tv.data.SubtitleFetcher
import dev.relay.tv.data.WatchEntry
import dev.relay.tv.data.LazyItems
import dev.relay.tv.data.toSavedSource
import dev.relay.tv.tv.WatchNext
import kotlinx.coroutines.Dispatchers
import dev.relay.tv.ui.RelayTheme
import dev.relay.tv.ui.SourcesSheet
import dev.relay.tv.ui.iptvSource
import dev.relay.tv.ui.rememberSources
import dev.relay.tv.data.SourcesLookup
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import dev.relay.tv.ui.Palette
import androidx.compose.ui.graphics.toArgb

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private val app get() = RelayApp.instance
    private lateinit var req: PlayRequest

    /** The request this player was opened with, so closing can release it (it can hold a whole channel list). */
    private var openedWith: PlayRequest? = null
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var overlay: TextView
    /** The seek bar shown while Left/Right seek with the controls hidden. Never takes focus. */
    private lateinit var seekHud: LinearLayout
    private lateinit var seekHudText: TextView
    private lateinit var seekHudBar: android.widget.ProgressBar
    private val seekRun = PlayerKeys.SeekRun()

    /** Films and episodes: the playback speed chosen in Options (Media3's own settings menu is no longer shown). */
    private var playbackSpeed by mutableFloatStateOf(1f)

    private fun pickSpeed(speed: Float) {
        playbackSpeed = speed
        player.setPlaybackSpeed(speed)
        AppLog.i("Player", "Playback speed ${speed}×")
    }

    /** When this player was opened, and whether a picture has been drawn since: for the "closed before" log line. */
    private var openedAt = 0L
    private var firstFrameSeen = false
    private var pictureItemId: String? = null
    private val hideSeekHud = Runnable {
        if (::seekHud.isInitialized) seekHud.visibility = View.GONE
        seekRun.end()
    }
    private lateinit var pauseTitle: TextView
    private var pausedItemKey: String? = null
    private var pausedAtSec: Long? = null
    private var pauseGuideJob: Job? = null
    private lateinit var infoView: TextView

    /** Centred prompt shown after the first Back: says what a second one will do. */
    private lateinit var channelsView: ComposeView

    /** Phones only: the "Play on TV" dialog, which hands what is playing to a TV of the household. */
    private var playOnTvOpen by mutableStateOf(false)

    /**
     * Everything drawn around the video outside Media3's controls (top bar, failure panel, timeshift bar,
     * Up next, reminder), and its rules. One ComposeView ([chromeView]) draws it over the PlayerView.
     */
    private val vm: PlayerViewModel by viewModels()
    private val chrome: PlayerChromeState get() = vm.chrome
    private lateinit var chromeView: ComposeView
    private lateinit var bandwidth: DefaultBandwidthMeter
    private lateinit var frameRate: FrameRateMatcher

    private var liveIndex = 0
    private var bufferCapBytes = BufferPlan.UNBOUNDED_BYTES
    private var bufferMaxMs = 0
    private var bufferCapLogged = false
    @Volatile private var videoDecoder: String? = null
    @Volatile private var audioDecoder: String? = null
    @Volatile private var audioPassthrough = false
    private val decoderKinds = HashMap<String, DecoderLabel.Kind>()
    private var previousLiveIndex: Int? = null
    private var hostAttempt = 0
    private var liveRetries = 0
    private var behindLiveRetries = 0
    private var lastItem: PlayItem? = null
    private var lastDuration = 0L

    // Back: second press within this window exits.

    // Number keys typed on the remote, applied after a short pause.
    private val digits = ChannelDigits()

    // Stream info shows once per new item, when it first becomes ready.
    private var infoPending = false

    // When the current channel or video was asked for, to log how long the first picture took.
    private var tuneStartedAt = 0L
    private var skipBackSec = SkipSizes.DEFAULT_BACK
    private var skipForwardSec = SkipSizes.DEFAULT_FORWARD
    private var recordLiveWatch = Runnable { }
    private val retryLiveRunnable = Runnable { if (!failing && !stoppedInBackground) reconnectLive() }
    private val clearLiveRetries = Runnable { liveRetries = 0 }

    // Audio and subtitle languages, and the per-series memory of what the viewer picked.
    private val trackPrefs by lazy { PlayerTracks(app) }

    private var channelOverlayOpen by mutableStateOf(false)

    // Player options (audio tracks, Stats for nerds), the stats overlay and the poster shown while loading.
    private lateinit var optionsView: ComposeView
    private lateinit var statsView: TextView
    private lateinit var statsBadges: ComposeView
    private var statsBadgeNames by androidx.compose.runtime.mutableStateOf(emptyList<String>())
    private var optionsOpen by mutableStateOf(false)
    private var sourceTarget by mutableStateOf<SourceTarget?>(null)
    private data class SourceTarget(val index: Int, val item: PlayItem) {
        override fun toString(): String = "SourceTarget(index=$index, key=${item.key})"
    }
    private data class PreviousSource(val target: SourceTarget, val attempt: Int, val position: Long, val playing: Boolean)
    private var previousSource: PreviousSource? = null
    private var audioOptions by mutableStateOf<List<AudioTracks.Option>>(emptyList())
    private val subtitleFetcher by lazy { SubtitleFetcher(app.http) }
    private var subtitleOptions by mutableStateOf<List<SubtitleTracks.Option>>(emptyList())
    private var subtitlesDisabled by mutableStateOf(false)
    private var externalSubtitles by mutableStateOf<List<AddonClient.ExternalSubtitle>>(emptyList())
    private var externalSubtitlesLoading by mutableStateOf(false)
    private var externalSubtitlesError by mutableStateOf<String?>(null)
    private var externalSubtitlesForKey by mutableStateOf<String?>(null)
    private var activeExternalSubtitle by mutableStateOf<AddonClient.ExternalSubtitle?>(null)
    private var activeSubtitleConfig by mutableStateOf<MediaItem.SubtitleConfiguration?>(null)
    private var subtitleSearchJob: Job? = null
    private var subtitleFetchJob: Job? = null
    private data class SubtitleAttempt(
        val item: PlayItem, val index: Int, val media: MediaItem, val parameters: TrackSelectionParameters,
        val previous: AddonClient.ExternalSubtitle?, val config: MediaItem.SubtitleConfiguration?,
        val id: String, val position: Long,
    )
    private var attaching: SubtitleAttempt? = null
    private var replacingSubtitle = false
    private val subtitleTimeout = Runnable { restoreSubtitle("track not selected") }
    private var statsOn by mutableStateOf(statsOnThisSession)
    @Volatile private var droppedFrames = 0L
    private val backdropState = mutableStateOf(false)
    /** The loading poster's view: GONE whenever the poster is off, so it can never linger over the picture. */
    private var backdropView: View? = null
    private var backdropOn: Boolean
        get() = backdropState.value
        set(on) {
            backdropState.value = on
            backdropView?.visibility = if (on) View.VISIBLE else View.GONE
            handler.removeCallbacks(backdropWatch)
            if (on) handler.postDelayed(backdropWatch, 500)
        }
    /**
     * With tunnelled playback on some TVs the first-frame callback never comes, and the poster stayed over
     * the film (also when paused). Once the player is READY and has played past half a second, it goes.
     */
    private val backdropWatch: Runnable = object : Runnable {
        override fun run() {
            if (!backdropState.value || !::player.isInitialized) return
            if (player.playbackState == Player.STATE_READY && player.currentPosition > 500 &&
                player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            ) backdropOn = false
            else handler.postDelayed(this, 500)
        }
    }
    private var backdropItem by mutableStateOf<PlayItem?>(null)
    private val statsTick = object : Runnable {
        override fun run() {
            if (!statsOn) return
            updateStats()
            handler.postDelayed(this, 1_000)
        }
    }

    // Pause and rewind for live TV.
    private var timeshift: TimeshiftBuffer? = null
    private var tsOffset = 0L
    private val tsDisabled = mutableSetOf<String>()
    private val playlistSources = mutableSetOf<String>()
    private var liveUrls = emptyList<String>()
    @Volatile private var probeLiveUrl: String? = null
    @Volatile private var activeHeaderScope: SourceHeaders.Scope? = null

    private class LivePlaylist : IOException("Live source returned an HLS playlist")
    private var stoppedInBackground = false
    private var resumeVodAfterStop: Boolean? = null
    private lateinit var tsSource: ProgressiveMediaSource.Factory
    private lateinit var hlsSource: HlsMediaSource.Factory
    private val tsTicker = object : Runnable {
        override fun run() {
            updateTsBar()
            handler.postDelayed(this, 500)
        }
    }

    // Stuck-buffering recovery, and the panel shown when a stream can't be recovered.
    private val liveWatch = StallWatchdog({ StallWatchdog.liveLimit(liveStalls) }) { SystemClock.elapsedRealtime() }
    /** Live: a picture that stopped while the player says it is playing. */
    private val frozenWatch = FrozenPictureWatch { SystemClock.elapsedRealtime() }
    /** Live: freezes on the channel being watched, to move to another version after the second in a minute. */
    private val liveFreezes = LiveFreezes { SystemClock.elapsedRealtime() }
    /** When the current live freeze began and why, for one log line when it is over. */
    private var freezeStartedAt = 0L
    private var freezeCause = ""
    /** The viewer paused or went back in the live pause buffer, so being behind live is on purpose. */
    private var viewerShifted = false
    private val vodWatch = StallWatchdog(StallWatchdog.VOD_MS) { SystemClock.elapsedRealtime() }
    private var liveStalls = 0
    /** This channel version has played at least once since it was tuned. */
    private var liveReady = false
    private var vodStalls = 0
    private var failPos = 0L
    private var lastHttp: Int? = null
    private var lastErrorName = "STALL"
    private var diagnoseJob: kotlinx.coroutines.Job? = null
    private var lastSyncCheckpoint = SystemClock.elapsedRealtime()
    private val playbackStartedAt = mutableMapOf<String, Long>()
    private val watchdog = object : Runnable {
        override fun run() {
            checkStall()
            val playing = ::player.isInitialized && player.isPlaying
            if (::limits.isInitialized) limits.tick(SystemClock.elapsedRealtime(), playing)
            if (playing) {
                app.telemetry.onPlaybackSecond(req.live)
                val now = SystemClock.elapsedRealtime()
                if (app.sync.enabled && !req.live && now - lastSyncCheckpoint >= 60_000L) {
                    lastSyncCheckpoint = now
                    saveProgress(finished = false)
                    app.sync.afterPlayback()
                }
            }
            watchBreaks()
            updateUpNext()
            handler.postDelayed(this, 1_000)
        }
    }

    // ---------- Sleep timer and "Are you still watching?" ----------

    private lateinit var sleepTimer: SleepTimer
    private lateinit var stillWatching: StillWatching
    private var sleepMinutes = 0

    /** Once a second: the sleep timer's warning and stop, and the still-watching question. */
    private fun watchBreaks() {
        if (!::sleepTimer.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        when (sleepTimer.tick(now)) {
            SleepTimer.Event.Warn -> showOverlay("Sleep timer: stopping in 1 minute\nPress any key to keep watching", 15_000)
            SleepTimer.Event.Stop -> {
                AppLog.i("Player", "Sleep timer ended playback after $sleepMinutes minutes")
                saveProgress(finished = false)
                Toast.makeText(this, "Sleep timer: playback stopped", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            SleepTimer.Event.None -> Unit
        }
        when (stillWatching.tick(now, req.live, ::player.isInitialized && player.isPlaying)) {
            StillWatching.Event.Ask -> askStillWatching()
            StillWatching.Event.Stop -> {
                AppLog.i("Player", "Nobody answered \"Are you still watching?\"; closing the player")
                saveProgress(finished = false)
                finish()
            }
            StillWatching.Event.None -> Unit
        }
    }

    /** Pauses and asks. Keep watching resumes (live goes back to the live edge). */
    private fun askStillWatching() {
        AppLog.i("Player", "Asking whether anyone is still watching")
        handler.removeCallbacks(retryLiveRunnable)
        saveProgress(finished = false)
        player.pause()
        backdropOn = false
        overlay.visibility = View.GONE
        view.hideController()
        pauseTitle.visibility = View.GONE
        vm.showStillWatching()
    }

    /** Keep watching on the still-watching question: resumes (live goes back to the live edge). */
    private fun keepWatching() {
        vm.hideFailure()
        stillWatching.answered(SystemClock.elapsedRealtime())
        stoppedInBackground = false
        if (req.live) playLive(liveIndex) else player.play()
        view.requestFocus()
    }

    /** A key press or touch: restarts the still-watching clocks and extends a sleep timer that is about to end. */
    private fun noteInput() {
        if (!::sleepTimer.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        stillWatching.onInput(now)
        if (sleepTimer.keepWatching(now)) {
            showOverlay("Sleep timer: another ${SleepTimer.label(sleepMinutes)}", 4_000)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        noteInput()
    }

    // ---------- Kids viewing limits ----------

    /** Counts time actually playing on kids profiles and stops at the daily limit or bedtime. */
    private lateinit var limits: KidsLimitTracker

    private fun stopForLimit(reason: String) {
        AppLog.i("Access", "Viewing limit reached while playing: $reason")
        handler.removeCallbacks(retryLiveRunnable)
        handler.removeCallbacks(clearLiveRetries)
        saveProgress(finished = false)
        player.stop()
        stopTimeshift()
        diagnoseJob?.cancel()
        overlay.visibility = View.GONE
        view.hideController()
        vm.showTimesUp(reason)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }
    private val hideInfo = Runnable { infoView.visibility = View.GONE }
    private val applyDigits = Runnable { jumpToNumber() }

    private val isTv: Boolean by lazy {
        (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = java.lang.ref.WeakReference(this)
        app.shedForPlayback(live = app.pendingPlay?.live == true)
        val r = app.pendingPlay
        val lock = app.session.profileSwitchLock(app.store)
        if (r == null || r.items.isEmpty() || app.api.account == null ||
            (lock != null && r.profileId != lock.profileId) ||
            (r.downloadAccountId != null && r.downloadAccountId != dev.relay.tv.data.DownloadCenter.accountId())
        ) {
            finish()
            return
        }
        req = r
        openedWith = r
        limits = KidsLimitTracker(
            enabled = app.store.profiles.firstOrNull { it.id == r.profileId }?.kids == true,
            addUsage = { app.store.addUsage(req.profileId, it) },
            verdict = { app.store.viewingVerdict(req.profileId) },
            warn = { showOverlay(it, 6_000) },
            onLimit = ::stopForLimit,
        )
        val startedAt = SystemClock.elapsedRealtime()
        sleepMinutes = SleepTimer.clean(app.store.settings.sleepMinutes)
        sleepTimer = SleepTimer(sleepMinutes * 60_000L, startedAt)
        stillWatching = StillWatching(app.store.settings.askStillWatching, startedAt)
        openedAt = startedAt
        AppLog.i("Player", "Open ${if (r.live) "live" else r.items[r.index].kind}: ${r.items[r.index].title} (${r.items.size} in queue)")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        frameRate = FrameRateMatcher(this)
        buildPlayer()
        buildViews()
        if (req.live) playLive(req.index) else startVod()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })

        lifecycleScope.launch {
            while (isActive) {
                delay(10_000)
                saveProgress(finished = false)
            }
        }
        lifecycleScope.launch {
            snapshotFlow { ReminderCenter.due }.collect { r -> if (r != null && r != chrome.reminder) vm.showReminder(r) }
        }
        handler.post(tsTicker)
        handler.post(watchdog)
    }

    // ---------- Setup ----------

    private fun buildPlayer() {
        val s = app.store.settings
        skipBackSec = SkipSizes.clean(s.skipBackSec, SkipSizes.DEFAULT_BACK)
        skipForwardSec = SkipSizes.clean(s.skipForwardSec, SkipSizes.DEFAULT_FORWARD)
        // Streams give up after 15 s without data (menus keep the longer default) so recovery starts sooner.
        val installHeaderScope = !req.live
        // Live gives up on a silent connection after 6 s: a frozen channel reconnects sooner than a film, which has
        // a large read-ahead to play from meanwhile.
        val streamHttp = app.http.newBuilder()
            .readTimeout(if (req.live) 6L else 15L, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val response = chain.proceed(chain.request())
                if (url != probeLiveUrl || !response.isSuccessful) return@addInterceptor response
                try {
                    val head = response.peekBody(TimeshiftSupport.PLAYLIST_PREFIX_BYTES).bytes()
                    if (TimeshiftSupport.looksLikePlaylist(head, head.size)) throw LivePlaylist()
                    response
                } catch (e: IOException) {
                    response.close()
                    throw e
                }
            }
            .apply {
                if (installHeaderScope) {
                    addNetworkInterceptor { chain ->
                        val request = chain.request()
                        val scope = activeHeaderScope
                        if (scope != null && scope.headers.isNotEmpty() &&
                            SourceHeaders.originOf(request.url.toString()) != scope.origin
                        ) {
                            val b = request.newBuilder()
                            for (key in scope.headers.keys) b.removeHeader(key)
                            chain.proceed(b.build())
                        } else {
                            chain.proceed(request)
                        }
                    }
                }
            }
            .build()
        val httpSource = OkHttpDataSource.Factory(streamHttp).setUserAgent(s.userAgent.ifBlank { "RelayTV/1.0" })
        // Scope add-on headers strictly to the active external source and its trusted origin (covering HLS
        // variant playlists, keys, and segments) so IPTV fallbacks and cross-origin hosts never receive them.
        val dataSource: androidx.media3.datasource.DataSource.Factory = PlaybackSources.factory(
            this, httpSource,
            if (installHeaderScope) { url -> SourceHeaders.headersForRequest(activeHeaderScope, url) } else null,
        )
        val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
            DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS
        // Constant-bitrate seeking lets films in formats without an index (MP3, ADTS audio) seek at all.
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(tsFlags).setConstantBitrateSeekingEnabled(true)
        val errorPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                if (isPlaylistError(info.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
        val mediaSources = DefaultMediaSourceFactory(dataSource, extractors)
            .setLoadErrorHandlingPolicy(errorPolicy)
        // Chunkless preparation starts HLS channels from the playlist alone, without first downloading a segment.
        hlsSource = HlsMediaSource.Factory(dataSource)
            .setAllowChunklessPreparation(true)
            .setExtractorFactory(DefaultHlsExtractorFactory(tsFlags, true))
            .setLoadErrorHandlingPolicy(errorPolicy)
        tsSource = ProgressiveMediaSource.Factory(
            TimeshiftDataSource.Factory { timeshift },
            DefaultExtractorsFactory().setTsExtractorFlags(tsFlags),
        )
        // Auto = use FFmpeg only when the device can't decode a format itself (keeps AC3 passthrough);
        // the other audio outputs prefer Relay's own decoders (see AudioOutput).
        val renderers = RelayRenderersFactory(
            this, s.audioDelayMs, s.audioOutput, s.volumeBoostDb, s.nightMode, s.dolbyVision,
        )
            .setExtensionRendererMode(AudioOutput.extensionMode(s.audioOutput))
            .setEnableDecoderFallback(true)
        // Tunneling hands video and sound to the TV's hardware together; it can't run Relay's own audio processing.
        val tunnel = isTv && s.tunneling && s.audioDelayMs == 0 && s.volumeBoostDb == 0 && !s.nightMode && s.audioOutput == AudioOutput.AUTO
        val selector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setPreferredAudioLanguages(*trackPrefs.audioOrder().toTypedArray())
                    .setPreferredTextLanguages(*trackPrefs.textOrder().toTypedArray())
                    .setTunnelingEnabled(tunnel),
            )
        }
        AppLog.i(
            "Player",
            "Player config: audio=${s.audioOutput}, dv=${s.dolbyVision}, tunneling=$tunnel (pref=${s.tunneling}), " +
                "refresh=${FrameRateMode.label(FrameRateMode.of(s))}, boost=${s.volumeBoostDb}dB, " +
                "night=${s.nightMode}, delay=${s.audioDelayMs}ms",
        )
        val plan = BufferPlan.forLive(req.live)
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true
        val totalRamMb = am?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo).totalMem shr 20 } ?: Long.MAX_VALUE
        val capBytes = BufferPlan.targetBytes(DeviceTier.current, lowRam, totalRamMb)
        val loadBuilder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(plan.minMs, plan.maxMs, plan.startMs, plan.afterStallMs)
        if (capBytes > 0) {
            loadBuilder
                .setTargetBufferBytes(capBytes)
                .setPrioritizeTimeOverSizeThresholds(false)
        }
        // Passed to ExoPlayer as it is: a Kotlin wrapper ("by delegate") doesn't forward LoadControl's Java
        // default methods, and Media3 1.8's getBackBufferDurationUs(PlayerId) default throws, which stopped
        // every movie and channel from starting on TVs. The "cap reached" line is logged from the analytics
        // listener below instead.
        val load = loadBuilder.build()
        bufferCapBytes = capBytes
        bufferMaxMs = plan.maxMs
        bufferCapLogged = false
        AppLog.d(
            "Player",
            "Buffer plan: ${plan.minMs}/${plan.maxMs} ms, cap ${if (capBytes > 0) "${capBytes / (1024 * 1024)} MB" else "default"}",
        )
        bandwidth = DefaultBandwidthMeter.getSingletonInstance(this)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(mediaSources)
            .setTrackSelector(selector)
            .setLoadControl(load)
            .setBandwidthMeter(bandwidth)
            .setSeekBackIncrementMs(skipBackSec * 1_000L)
            .setSeekForwardIncrementMs(skipForwardSec * 1_000L)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            // Phones: headphones pulled out or a Bluetooth speaker dropping pauses instead of carrying on through the
            // speaker. Not on TVs, where a sound bar switching inputs can look the same and would pause live TV.
            .setHandleAudioBecomingNoisy(!isTv)
            .build()
        player.addListener(listener)
        // Which decoders play the stream, for the stream info (a decoder that is reused keeps its name).
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                videoDecoder = decoderName
                val kind = decoderKind(decoderName).name.lowercase()
                AppLog.i("Decoder", "Video decoder: $decoderName ($kind) in ${initializationDurationMs}ms")
            }

            override fun onDroppedVideoFrames(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long,
            ) { this@PlayerActivity.droppedFrames += droppedFrames }

            override fun onAudioDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                audioDecoder = decoderName
                val kind = decoderKind(decoderName).name.lowercase()
                AppLog.i("Decoder", "Audio decoder: $decoderName ($kind) in ${initializationDurationMs}ms")
            }

            override fun onAudioTrackInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig,
            ) {
                val pcm = androidx.media3.common.util.Util.isEncodingLinearPcm(audioTrackConfig.encoding)
                audioPassthrough = !pcm
                val mode = if (pcm) "pcm" else "passthrough"
                val route = DeviceCapsProbe.audioRoute(this@PlayerActivity)
                AppLog.i(
                    "Player",
                    "AudioTrack: $mode (enc=${audioTrackConfig.encoding}, rate=${audioTrackConfig.sampleRate}Hz, " +
                        "tunnel=${audioTrackConfig.tunneling}, offload=${audioTrackConfig.offload}, route=$route)",
                )
            }

            override fun onVideoInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                AppLog.d(
                    "Player",
                    "Video format: ${format.sampleMimeType ?: "?"}(${format.codecs ?: "?"}) " +
                        "${format.width}x${format.height}@${format.frameRate} color=${format.colorInfo?.toLogString() ?: "sdr"}",
                )
            }

            override fun onAudioInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                AppLog.d(
                    "Player",
                    "Audio format: ${format.sampleMimeType ?: "?"}(${format.codecs ?: "?"}) ${format.channelCount}ch ${format.sampleRate}Hz lang=${format.language ?: "und"}",
                )
            }

            // A decoder let go (for example, a channel whose sound now goes straight to the receiver) stops being named.
            override fun onVideoDecoderReleased(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String,
            ) { if (videoDecoder == decoderName) videoDecoder = null }

            override fun onAudioDecoderReleased(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String,
            ) { if (audioDecoder == decoderName) audioDecoder = null }

            // Loading paused: say so once when the byte cap, not the time limit, stopped it (benchmark and diagnostics).
            override fun onIsLoadingChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, isLoading: Boolean,
            ) {
                if (isLoading) return
                val allocated = load.allocator.totalBytesAllocated
                val bufferedUs = player.totalBufferedDuration * 1_000L
                if (!bufferCapLogged && BufferPlan.capLimited(false, allocated, bufferCapBytes, bufferedUs, bufferMaxMs)) {
                    bufferCapLogged = true
                    AppLog.i(
                        "Player",
                        "Buffer byte cap reached (${allocated / (1024 * 1024)} MB / ${bufferCapBytes / (1024 * 1024)} MB at ${bufferedUs / 1_000_000} s buffered)",
                    )
                }
            }
        })
        // Refresh rate: "seamless" is Media3's own (Surface.setFrameRate only when the TV can switch without blanking);
        // "off" stops even that; "always" also switches the display mode (FrameRateMatcher, once the video is ready).
        if (FrameRateMode.of(s) == FrameRateMode.OFF) player.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        if (s.audioDelayMs != 0) AppLog.i("Player", "Lip-sync offset ${s.audioDelayMs} ms")
    }

    /**
     * Text over the picture with no box: a fade from the left (where the text starts) to clear, and a dark shadow
     * under every character, so it reads on a bright scene and hides less of a dark one.
     */
    private fun readableOverVideo(t: TextView) {
        t.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Palette.scrim.toArgb(), Palette.scrimSoft.toArgb(), Color.TRANSPARENT),
        ).apply { cornerRadius = tvPx(10).toFloat() }
        val d = resources.displayMetrics.density
        t.setShadowLayer(2.5f * d, 0f, 1f * d, Color.BLACK)
    }

    private fun buildViews() {
        val multi = !req.live && req.items.size > 1
        // Relay's own controls (layout/relay_player_controls.xml): no settings or subtitles button, so "Options"
        // at the top right is the one place for those. A controller layout can only be set from XML.
        view = (layoutInflater.inflate(dev.relay.tv.R.layout.relay_player_view, FrameLayout(this), false) as PlayerView).apply {
            player = this@PlayerActivity.player
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            controllerShowTimeoutMs = 4_000
            setShowNextButton(multi)
            setShowPreviousButton(multi)
            setShowFastForwardButton(!req.live)
            setShowRewindButton(!req.live)
            // On a TV the controls appear and go in one step, so "controls up" is never half true while they
            // fade (a Left/Right in the fade-out used to move through them instead of seeking).
            if (isTv) setControllerAnimationEnabled(false)
            keepScreenOn = true
            setBackgroundColor(Color.BLACK)
        }
        trackPrefs.styleSubtitles(view)

        overlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(tvPx(36), tvPx(18), tvPx(36), tvPx(18))
            setBackgroundColor(Palette.overlay.toArgb())
            visibility = View.GONE
        }
        pauseTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = if (isTv) 23f else 18f
            setPadding(tvPx(20), tvPx(12), tvPx(20), tvPx(12))
            maxWidth = (resources.displayMetrics.widthPixels * 0.66f).toInt()
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Palette.overlay.toArgb())
                cornerRadius = tvPx(8).toFloat()
            }
            visibility = View.GONE
        }
        infoView = TextView(this).apply {
            setTextColor(Palette.text.toArgb())
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setPadding(tvPx(28), tvPx(14), tvPx(28), tvPx(14))
            readableOverVideo(this)
            visibility = View.GONE
        }
        channelsView = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                RelayTheme {
                    if (channelOverlayOpen) {
                        ChannelOverlay(
                            items = req.items,
                            current = liveIndex,
                            profileId = req.profileId,
                            onPrevious = if (previousAllowedChannel() != null) {
                                {
                                    previousAllowedChannel()?.let { previous ->
                                        closeChannelOverlay()
                                        switchLive(previous)
                                    }
                                }
                            } else null,
                            onClose = { closeChannelOverlay() },
                            onPick = { i ->
                                closeChannelOverlay()
                                switchLive(i)
                            },
                        )
                    }
                }
            }
        }

        optionsView = ComposeView(this).apply {
            visibility = View.GONE
            setContent {
                RelayTheme {
                    val target = sourceTarget
                    if (target != null) PlayerSourcePicker(target)
                    else if (optionsOpen) {
                        val item = currentItem()
                        PlayerOptionsPanel(
                            audio = audioOptions,
                            statsOn = statsOn,
                            onPickAudio = ::pickAudio,
                            onToggleStats = ::toggleStats,
                            onDismiss = ::closeOptions,
                            onChooseSource = if (sourceTarget == null && canSwitchSource(item)) ({
                                currentItem()?.let { sourceTarget = SourceTarget(player.currentMediaItemIndex, it) }
                            }) else null,
                            subtitles = subtitleOptions,
                            subtitlesDisabled = subtitlesDisabled,
                            onPickSubtitle = ::pickSubtitle,
                            onDisableSubtitles = ::disableSubtitles,
                            canSearchExternalSubtitles = canSearchExternalSubtitles(item),
                            externalSubtitles = externalSubtitles,
                            externalSubtitlesLoading = externalSubtitlesLoading,
                            externalSubtitlesError = externalSubtitlesError,
                            activeExternalSubtitleId = activeExternalSubtitle?.id,
                            onSearchExternalSubtitles = ::searchExternalSubtitles,
                            onPickExternalSubtitle = ::pickExternalSubtitle,
                            speed = if (req.live) null else playbackSpeed,
                            onPickSpeed = ::pickSpeed,
                        )
                    }
                }
            }
        }
        // Landscape phones have about 360 dp of height: a compact box keeps every line of Stats for nerds on screen.
        val compactStats = !isTv && resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val statsSide = if (compactStats) tvPx(16) else tvPx(20)
        statsView = TextView(this).apply {
            setTextColor(Palette.text.toArgb())
            textSize = if (compactStats) 10f else 12f
            typeface = Typeface.MONOSPACE
            if (compactStats) setPadding(statsSide, tvPx(8), statsSide, tvPx(8))
            else setPadding(statsSide, tvPx(14), statsSide, tvPx(14))
            readableOverVideo(this)
            visibility = View.GONE
        }
        statsBadges = ComposeView(this).apply {
            setContent {
                RelayTheme {
                    androidx.compose.foundation.layout.Row(
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp),
                        // Flush with the stats text below: the same side padding, converted from pixels.
                        modifier = androidx.compose.ui.Modifier.padding(
                            horizontal = (statsSide / resources.displayMetrics.density).dp,
                            vertical = if (compactStats) 4.dp else 6.dp,
                        ),
                    ) { statsBadgeNames.forEach { dev.relay.tv.ui.QualityBadge(it, 16.dp) } }
                }
            }
            visibility = View.GONE
        }
        // The poster while loading sits in the player's overlay frame: above the video, below the controls.
        view.overlayFrameLayout?.addView(
            ComposeView(this).apply {
                backdropView = this
                visibility = if (backdropOn) View.VISIBLE else View.GONE
                setContent {
                    val item = backdropItem
                    if (backdropOn && item != null) {
                        RelayTheme {
                            LoadingBackdrop(
                                image = item.image, title = item.title, subtitle = item.subtitle,
                                live = item.kind == "live",
                            )
                        }
                    }
                }
            },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                val shown = visibility == View.VISIBLE
                // The full controls replace the seek bar.
                if (shown && ::seekHud.isInitialized) {
                    handler.removeCallbacks(hideSeekHud)
                    hideSeekHud.run()
                }
                vm.controls(shown, if (shown) topButtonsNow() else emptyList())
                // The top bar goes with the controls: if it had focus, the remote's keys go back to the player, and
                // the controls' usual time-out (held at 0 while a top button had focus) comes back.
                if (!shown) {
                    view.controllerShowTimeoutMs = 4_000
                    if (::chromeView.isInitialized && chromeView.hasFocus() && !failing) view.requestFocus()
                }
            },
        )
        val playOnTvView = ComposeView(this).apply {
            setContent {
                if (playOnTvOpen) {
                    RelayTheme {
                        dev.relay.tv.ui.PlayOnTvDialog(
                            command = {
                                currentItem()?.let {
                                    dev.relay.tv.sync.PlayOnTvClient.commandFor(it, player.currentPosition, app.store.deviceId)
                                }
                            },
                            onSent = { message ->
                                playOnTvOpen = false
                                Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_LONG).show()
                                // The TV has it now: stop here so the provider sees one connection, not two.
                                saveProgress(finished = false)
                                finish()
                            },
                            onDismiss = {
                                playOnTvOpen = false
                                updatePauseTitle()
                            },
                        )
                    }
                }
            }
        }

        val root = FrameLayout(this)
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        seekHudText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = if (isTv) 20f else 16f
            typeface = Typeface.DEFAULT_BOLD
        }
        seekHudBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Palette.accent.toArgb())
        }
        seekHud = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
            setPadding(tvPx(36), tvPx(20), tvPx(36), tvPx(24))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Palette.overlay.toArgb())
                cornerRadius = tvPx(12).toFloat()
            }
            addView(seekHudText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(seekHudBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tvPx(16)).apply { topMargin = tvPx(12) })
            visibility = View.GONE
        }
        root.addView(
            seekHud,
            FrameLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.6f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = tvPx(96) },
        )
        val topLabels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(pauseTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(this@PlayerActivity.overlay, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(
            topLabels,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ).apply { setMargins(tvPx(48), tvPx(40), tvPx(48), 0) },
        )
        root.addView(
            infoView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START,
            ).apply { setMargins(tvPx(48), 0, tvPx(48), tvPx(48)) },
        )
        root.addView(playOnTvView, FrameLayout.LayoutParams(0, 0))
        // One Compose layer over the video for the top bar, failure panel, timeshift bar, Up next and reminder.
        // Media3's control bar stays a View for the remote's speed; focus crosses between them in dispatchKeyEvent.
        chromeView = ComposeView(this).apply {
            setContent {
                RelayTheme {
                    PlayerChrome(chrome, tv = isTv, actions = chromeActions)
                }
            }
        }
        root.addView(chromeView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val statsBox = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(statsBadges, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(statsView, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(
            statsBox,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ).apply {
                val landscapePhone = !isTv && resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                // Below the title card either way; on a landscape phone the smaller text is what makes it fit.
                if (landscapePhone) setMargins(tvPx(32), tvPx(146), tvPx(32), 0) else setMargins(tvPx(48), tvPx(190), tvPx(48), 0)
            },
        )
        root.addView(channelsView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(optionsView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        if (statsOn) handler.post(statsTick)
        fillScreen(root)
        view.requestFocus()
    }

    /**
     * Video uses the whole screen on phones: the status and navigation bars are hidden (a swipe from the
     * edge shows them for a moment), and everything keeps clear of a camera cut-out, which would otherwise
     * sit over the picture or the channel name. TVs have neither, so nothing changes there.
     */
    private fun fillScreen(root: View) {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root.setBackgroundColor(Color.BLACK)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val cut = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(cut.left, cut.top, cut.right, cut.bottom)
            insets
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The bars come back when a dialog or the notification shade takes the window; put them away again.
        if (hasFocus && !isInPictureInPictureMode) hideSystemBars()
    }

    private val failing: Boolean get() = chrome.failing

    /** A phone in a sync household, playing something a TV can take over (not catch-up). */
    private fun canPlayOnTv(): Boolean {
        if (isTv || !app.sync.enabled) return false
        val item = currentItem() ?: return false
        return dev.relay.tv.sync.PlayOnTvClient.commandFor(item, 0, app.store.deviceId) != null
    }

    /** Stops trying and offers Retry (and Next channel on live TV, or source recovery on VOD). */
    private fun showFailure(message: String) {
        val item = currentItem()
        AppLog.e("Player", "Gave up: $message (${item?.title})")
        // The poster must not hide the failure panel.
        backdropOn = false
        failPos = if (req.live) 0L else player.currentPosition
        player.stop()
        stopTimeshift()
        overlay.visibility = View.GONE
        view.hideController()
        val externalFailed = !req.live && item != null && hostAttempt < item.externalUrls
        if (externalFailed) {
            diagnoseJob?.cancel()
            val srcName = item?.sourceLabel ?: "This source"
            val httpHint = lastHttp?.let { " (HTTP $it)" }.orEmpty()
            vm.showFailure(
                FailureInfo(
                    message, "$srcName failed to play$httpHint. Choose another source or play your IPTV copy.",
                    canSkip = false,
                    canChooseSource = canSwitchSource(item),
                    canPlayIptv = item != null && item.urls.size > item.externalUrls,
                    canReturnToDetails = true,
                ),
            )
        } else {
            vm.showFailure(
                FailureInfo(
                    message, "Checking what went wrong…",
                    canSkip = req.live && req.items.size > 1,
                    canChooseSource = !req.live && canSwitchSource(item),
                    canPlayIptv = false,
                    canReturnToDetails = !req.live,
                ),
            )
            diagnose()
        }
    }

    /** Checks the account and the last error, then explains the failure in plain words. */
    private fun diagnose() {
        diagnoseJob?.cancel()
        val http = lastHttp
        val err = lastErrorName
        diagnoseJob = lifecycleScope.launch {
            val login = try {
                kotlinx.coroutines.withTimeoutOrNull(8_000) { app.api.authenticate() }
                    ?.let { PlaybackDiagnosis.Login.Ok(it, System.currentTimeMillis() / 1000) }
                    ?: PlaybackDiagnosis.Login.Unreachable
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.message?.contains("rejected", ignoreCase = true) == true) PlaybackDiagnosis.Login.Rejected(e.message.orEmpty())
                else PlaybackDiagnosis.Login.Unreachable
            }
            val r = PlaybackDiagnosis.diagnose(http, err, login, req.live)
            AppLog.w("Player", "Diagnosis: ${r.title} (error $err, HTTP ${http ?: "-"})")
            if (failing) vm.setFailureMessage(r.title, r.hint)
        }
    }

    private fun httpCodeOf(e: Throwable?): Int? {
        var c = e
        while (c != null) {
            if (c is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return c.responseCode
            c = c.cause
        }
        return null
    }

    private fun hideFailure() {
        vm.hideFailure()
        view.requestFocus()
    }

    /** A button on the failure panel. */
    private fun onFailureAction(action: FailureAction) {
        when (action) {
            // Close (time's up) goes through Retry too: with the kids limit reached it leaves the player.
            FailureAction.RETRY, FailureAction.CLOSE -> retryAfterFailure()
            FailureAction.KEEP_WATCHING -> keepWatching()
            FailureAction.NEXT_CHANNEL -> {
                hideFailure()
                switchLive(liveIndex + 1)
            }
            FailureAction.CHOOSE_SOURCE -> {
                val item = currentItem() ?: return
                sourceTarget = SourceTarget(player.currentMediaItemIndex, item)
                optionsView.visibility = View.VISIBLE
                optionsView.requestFocus()
            }
            FailureAction.PLAY_IPTV -> {
                val item = currentItem() ?: return
                switchVodSource(SourceTarget(player.currentMediaItemIndex, item), null, emptyMap(), null, null)
            }
            FailureAction.RETURN_TO_DETAILS -> {
                saveProgress(finished = false)
                finish()
            }
        }
    }

    private val chromeActions by lazy {
        PlayerChromeActions(
            onTop = ::onTopButton,
            onTopBarFocus = { has ->
                // Don't let the controls (and with them the top bar) time out under the viewer's finger.
                view.controllerShowTimeoutMs = if (has) 0 else 4_000
                if (has) view.showController()
            },
            onFailure = ::onFailureAction,
            onTimeshiftSeek = ::tsSeek,
            onTimeshiftLive = ::tsGoLive,
            onUpNext = ::upNextPlayNow,
            onReminder = ::watchReminder,
        )
    }

    /** OK or a tap on the reminder banner: leave for the programme. */
    private fun watchReminder() {
        val r = vm.takeReminder() ?: return
        saveProgress(finished = false)
        ReminderCenter.watch(this, r)
        finish()
    }

    private fun retryAfterFailure() {
        if (limits.reached) {
            finish()
            return
        }
        hideFailure()
        val item = currentItem() ?: return
        AppLog.i("Player", "Retry requested for ${item.title}")
        if (req.live) {
            playLive(liveIndex)
            return
        }
        hostAttempt = 0
        vodStalls = 0
        activeHeaderScope = SourceHeaders.scopeFor(item, 0)
        if (!req.live) showBackdrop(item)
        val idx = player.currentMediaItemIndex
        player.replaceMediaItem(idx, mediaItem(item, 0))
        player.seekTo(idx, failPos)
        player.prepare()
        player.playWhenReady = true
    }

    /** Runs every second: reconnects when playback has been stuck buffering too long. */
    private fun checkStall() {
        if (!::player.isInitialized || failing || stoppedInBackground) return
        val buffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
        val watch = if (req.live) liveWatch else vodWatch
        if (watch.tick(buffering)) {
            onStall("buffering")
            return
        }
        if (req.live) {
            // A picture that stopped while the player still says it is playing: no buffering to notice.
            val shouldMove = FrozenPictureWatch.eligible(
                player.isPlaying, firstFrameSeen, player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
            )
            val frames = player.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount }
            if (frozenWatch.tick(shouldMove, frames)) {
                if (frozenWatch.off) {
                    AppLog.w("Player", "Picture froze ${frozenWatch.fires} times on this channel; not reconnecting for a still picture again")
                }
                onStall("frozen picture")
            }
        }
    }

    private fun onStall(cause: String = "buffering") {
        val item = currentItem() ?: return
        lastErrorName = "STALL"
        lastHttp = null
        val urls = if (req.live) liveUrls else urlsFor(item)
        if (req.live) {
            liveStalls++
            if (freezeStartedAt == 0L) {
                freezeStartedAt = SystemClock.elapsedRealtime()
                freezeCause = cause
            }
            val vFmt = player.videoFormat?.let { "${it.sampleMimeType ?: "?"}(${it.codecs ?: "?"})" } ?: "none"
            val aFmt = player.audioFormat?.let { "${it.sampleMimeType ?: "?"}" } ?: "none"
            val bps = if (::bandwidth.isInitialized) bandwidth.bitrateEstimate else -1L
            AppLog.w(
                "Player",
                "Live '${item.title}' froze ($cause; reconnect $liveStalls of ${StallWatchdog.LIVE_TRIES}; " +
                    "v=$vFmt vDec=${videoDecoder ?: "none"}, a=$aFmt aDec=${audioDecoder ?: "none"}, " +
                    "buf=${player.totalBufferedDuration}ms, bw=${if (bps > 0) "${bps / 1000}kbps" else "?"})",
            )
            frozenWatch.reset()
            // The second freeze in a minute: this version is unreliable right now, so try another version first.
            if (liveFreezes.record() && tryNextVersion()) return
            if (liveStalls > StallWatchdog.LIVE_TRIES || (!liveReady && liveStalls > 1)) {
                if (tryNextVersion()) return
                showFailure("This channel isn't responding")
                return
            }
            if (timeshift != null) {
                // The recorder may be stuck too: play this channel directly from now on.
                tsDisabled += item.key
                stopTimeshift()
            }
            hostAttempt = if (urls.isEmpty()) 0 else (hostAttempt + 1) % urls.size
            showOverlay("Reconnecting…")
            setDirectLiveSource(item, hostAttempt)
            player.prepare()
            player.playWhenReady = true
            return
        }
        vodStalls++
        AppLog.w("Player", "'${item.title}' stuck buffering (attempt $vodStalls of ${urls.size})")
        if (hostAttempt < item.externalUrls) {
            if (hostAttempt + 1 < item.externalUrls && vodStalls <= item.externalUrls) {
                hostAttempt++
            } else {
                showFailure("This source isn't responding")
                return
            }
        } else {
            if (vodStalls > urls.size.coerceAtLeast(1)) {
                showFailure("This video isn't responding")
                return
            }
            hostAttempt = if (urls.isEmpty()) 0 else (hostAttempt + 1) % urls.size
        }
        activeHeaderScope = SourceHeaders.scopeFor(item, hostAttempt)
        if (!req.live) showBackdrop(item)
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition
        player.replaceMediaItem(idx, mediaItem(item, hostAttempt))
        player.seekTo(idx, pos)
        player.prepare()
        player.playWhenReady = true
        showOverlay(if (urls.size > 1) "Trying backup server…" else "Reconnecting…")
    }

    // ---------- Loading ----------

    private fun urlsFor(item: PlayItem): List<String> =
        item.urls.ifEmpty { app.api.streamUrls(item.kind, item.streamId, item.ext) }

    private fun mediaItem(
        item: PlayItem,
        attempt: Int,
        subtitleConfig: MediaItem.SubtitleConfiguration? =
            if (!req.live && item.key == externalSubtitlesForKey) activeSubtitleConfig else null,
    ): MediaItem {
        val urls = if (req.live) liveUrls else urlsFor(item)
        val url = if (urls.isEmpty()) "" else urls[attempt % urls.size]
        val hls = isHlsSource(url)
        if (req.live) probeLiveUrl = if (hls) null else url.toHttpUrlOrNull()?.toString()
        val b = MediaItem.Builder()
            .setUri(url)
            .setMediaId(item.key)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(item.title).setSubtitle(item.subtitle).build(),
            )
        if (hls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (subtitleConfig != null) b.setSubtitleConfigurations(listOf(subtitleConfig))
        return b.build()
    }

    private fun setDirectLiveSource(item: PlayItem, attempt: Int) {
        activeHeaderScope = SourceHeaders.scopeFor(item, attempt)
        showBackdrop(item)
        val mi = mediaItem(item, attempt)
        if (mi.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
            player.setMediaSource(hlsSource.createMediaSource(mi))
        } else {
            player.setMediaItem(mi)
        }
    }

    private fun startVod() {
        tuneStartedAt = SystemClock.elapsedRealtime()
        val start = req.index.coerceIn(0, req.items.lastIndex)
        activeHeaderScope = SourceHeaders.scopeFor(req.items[start], 0)
        showBackdrop(req.items[start])
        trackPrefs.apply(player, req.items[start])
        player.setMediaItems(req.items.map { mediaItem(it, 0) }, start, req.items[start].resumeMs.coerceAtLeast(0))
        player.pauseAtEndOfMediaItems = !app.store.settings.autoNext
        player.prepare()
        player.playWhenReady = true
        lastItem = req.items[start]
        infoPending = true
        showOverlay(label(req.items[start]))
    }

    private fun previousAllowedChannel(): Int? {
        if (app.session.profileId != req.profileId) return null
        val index = previousLiveIndex ?: return null
        val id = req.items.getOrNull(index)?.streamId?.toIntOrNull() ?: return null
        val access = app.catalog.restrictions(app.session.restrict(app.store.settings))
        return index.takeIf { it != liveIndex && access.allowsChannel(id) }
    }

    /** Changes channel and remembers the previous selection for the channel overlay. */
    private fun switchLive(index: Int) {
        val n = req.items.size
        val target = ((index % n) + n) % n
        if (target == liveIndex) return
        previousLiveIndex = liveIndex
        playLive(target)
    }

    /** Makes the account server that [url] is on the preferred one (see [dev.relay.tv.data.XtreamApi.preferHost]). */
    private fun preferServerOf(url: String) {
        dev.relay.tv.data.HostOrder.accountHostOf(url, app.api.account?.hosts.orEmpty())?.let(app.api::preferHost)
    }

    private fun playLive(index: Int, playlistUrl: String? = null, keepRetries: Boolean = false) {
        handler.removeCallbacks(retryLiveRunnable)
        handler.removeCallbacks(clearLiveRetries)
        tuneStartedAt = SystemClock.elapsedRealtime()
        val n = req.items.size
        liveIndex = ((index % n) + n) % n
        hostAttempt = 0
        if (!keepRetries) liveRetries = 0
        behindLiveRetries = 0
        liveStalls = 0
        liveReady = false
        liveWatch.reset()
        // Another channel or version is watched afresh; a retry of the same one keeps its frozen-picture count.
        if (keepRetries) frozenWatch.reset() else frozenWatch.newChannel()
        if (!keepRetries) liveFreezes.clear()
        tsReadySinceAnchor = false
        tsRebuffered = false
        freezeStartedAt = 0L
        viewerShifted = false
        bufferCapLogged = false
        audioPassthrough = false
        if (failing) hideFailure()
        val item = req.items[liveIndex]
        stopTimeshift()
        pausedItemKey = null
        probeLiveUrl = null
        liveUrls = urlsFor(item)
        if (playlistUrl != null) liveUrls = listOf(playlistUrl) + liveUrls.filterNot { it == playlistUrl }
        val s = app.store.settings
        val maxBytes = if (!s.timeshift || s.timeshiftMaxMb <= 0) 0L else s.timeshiftMaxMb.toLong() * 1024L * 1024L
        // An HLS source plays directly. Only MPEG-TS candidates go to the recorder.
        if (maxBytes > 0L && item.key !in tsDisabled && liveUrls.firstOrNull()?.let { !isHlsSource(it) } == true) {
            val ts = TimeshiftBuffer(
                TimeshiftBuffer.sessionDir(cacheDir), app.http, liveUrls.filterNot(::isHlsSource),
                s.userAgent.ifBlank { "RelayTV/1.0" }, s.timeshiftMinutes,
                maxBytes = maxBytes,
                // The server that delivered the stream becomes the preferred one (saved and logged like any other
                // switch). A channel's own stream failing says nothing about the server's API, so it never marks the
                // server as failing for the guide and library: one dead channel no longer demotes a working server.
                onHostAnswered = { url, _ -> preferServerOf(url) },
            )
            timeshift = ts
            ts.start()
            tsOffset = 0L
            player.setMediaSource(tsSource.createMediaSource(tsItem(item, 0L)))
        } else {
            setDirectLiveSource(item, 0)
        }
        player.prepare()
        player.playWhenReady = true
        infoPending = true
        showOverlay(label(item))
        // Recorded as watched only once it has played for a while, so channels passed while zapping
        // don't fill Recently watched or cost a write each.
        val entry = WatchEntry(
            key = item.key, kind = "live", title = item.title, subtitle = item.subtitle,
            image = item.image, streamId = item.streamId, ext = item.ext,
            updated = System.currentTimeMillis(),
        )
        handler.removeCallbacks(recordLiveWatch)
        recordLiveWatch = Runnable { app.store.record(req.profileId, entry.copy(updated = System.currentTimeMillis())) }
        handler.postDelayed(recordLiveWatch, LIVE_WATCH_AFTER_MS)
    }

    private fun reconnectLive() {
        if (stoppedInBackground) return
        if (timeshift != null) {
            // The pause buffer reconnects on its own; restart cleanly at live without wiping retry count.
            playLive(liveIndex, keepRetries = true)
            return
        }
        val item = currentItem() ?: return
        setDirectLiveSource(item, hostAttempt)
        player.prepare()
        player.playWhenReady = true
    }

    private fun tsItem(item: PlayItem, offset: Long): MediaItem = MediaItem.Builder()
        .setUri(TimeshiftBuffer.uriAt(offset))
        .setMediaId(item.key)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setSubtitle(item.subtitle).build())
        .build()

    private fun stopTimeshift() {
        timeshift?.close()
        timeshift = null
        vm.timeshift(null)
    }

    /** Byte position of what's on screen now, estimated from the recording's average bitrate. */
    private fun tsPlayingByte(): Long {
        val b = timeshift ?: return 0L
        return TimeshiftMath.playingByte(tsOffset, player.currentPosition, b.bytesPerSecond)
    }

    private fun tsBehindSec(): Int {
        val b = timeshift ?: return 0
        return TimeshiftMath.behindSec(b.written, tsPlayingByte(), b.bytesPerSecond)
    }

    private fun tsSeek(deltaSec: Int) {
        val b = timeshift ?: return
        viewerShifted = true
        val rate = b.bytesPerSecond
        if (rate <= 0) {
            showOverlay("Pause buffer is still filling…")
            return
        }
        val playing = tsPlayingByte()
        // Checked on the requested place, before it is clamped: a skip that lands near the newest byte goes live.
        if (TimeshiftMath.goesLive(playing, deltaSec, rate, b.written)) {
            tsGoLive()
            return
        }
        tsPlayAt(TimeshiftMath.seekTarget(playing, deltaSec, rate, b.written, b.firstAvailable))
    }

    /** Back to live: the buffer again, [TimeshiftMath.LIVE_LEAD_SEC] behind the newest byte so it starts at once. */
    private fun tsGoLive() {
        val b = timeshift ?: return
        viewerShifted = false
        val rate = b.bytesPerSecond
        if (rate <= 0) {
            showOverlay("Pause buffer is still filling…")
            return
        }
        tsPlayAt(TimeshiftMath.liveTarget(rate, b.written, b.firstAvailable))
    }

    private fun tsPlayAt(target: Long) {
        val item = currentItem() ?: return
        tsOffset = target
        tsReadySinceAnchor = false
        tsRebuffered = false
        player.setMediaSource(tsSource.createMediaSource(tsItem(item, target)))
        player.prepare()
        player.play()
        updateTsBar()
    }

    /** Playback in the pause buffer reached READY since it was last placed, and has stalled since (see [LiveCatchUp]). */
    private var tsReadySinceAnchor = false
    private var tsRebuffered = false

    /** After rebuffering has left live playback far behind (and not by the viewer's choice), jump back near live. */
    private fun catchUpWithLive() {
        if (timeshift == null || !::player.isInitialized) return
        val behind = tsBehindSec()
        if (LiveCatchUp.shouldJump(behind, player.isPlaying, viewerShifted, tsRebuffered)) {
            AppLog.i("Player", "Live fell $behind s behind after rebuffering; catching up")
            tsGoLive()
        }
    }

    private fun updateTsBar() {
        catchUpWithLive()
        val b = timeshift
        if (b == null || channelOverlayOpen) {
            vm.timeshift(null)
            return
        }
        vm.timeshift(TimeshiftMath.barText(tsBehindSec(), paused = !player.playWhenReady, tv = isTv))
    }

    private fun currentItem(): PlayItem? =
        if (req.live) req.items.getOrNull(liveIndex) else req.items.getOrNull(player.currentMediaItemIndex)

    private fun label(item: PlayItem): String = when (item.kind) {
        "live" -> listOfNotNull(item.subtitle, item.title).joinToString("   ")
        else -> listOfNotNull(item.title, item.subtitle).joinToString("  ·  ")
    }

    private fun isHlsSource(url: String): Boolean =
        TimeshiftSupport.isHls(url) || url in playlistSources

    private fun isPlaylistError(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { it is LivePlaylist }

    private fun updatePauseTitle() {
        if (!::pauseTitle.isInitialized) return
        val item = currentItem()
        val state = player.playbackState
        if (item == null || player.playWhenReady || state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
            pausedItemKey = null
            pauseGuideJob?.cancel()
            pauseTitle.visibility = View.GONE
            return
        }
        if (isInPictureInPictureMode || failing || stillWatching.asking || channelOverlayOpen || playOnTvOpen) {
            pauseTitle.visibility = View.GONE
            return
        }

        val channel = item.streamId.toIntOrNull()?.takeIf { item.kind == "live" }
        val newPause = pausedItemKey != item.key
        if (newPause) {
            pausedItemKey = item.key
            pausedAtSec = if (channel != null) liveFrameTime() else null
            handler.removeCallbacks(hideOverlay)
            overlay.visibility = View.GONE
            pauseGuideJob?.cancel()
        }
        val time = pausedAtSec
        val programme = if (channel != null && time != null) app.catalog.programmeAt(channel, time)?.title else null
        val details = item.subtitle?.takeIf { it.isNotBlank() }
        val (title, subtitle) = when (item.kind) {
            "live" -> if (programme.isNullOrBlank()) item.title to null else programme to item.title
            "catchup" -> if (details == null) item.title to null else details to item.title
            else -> item.title to details
        }
        pauseTitle.text = SpannableStringBuilder(title).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (subtitle != null) {
                append('\n')
                val start = length
                append(subtitle)
                setSpan(RelativeSizeSpan(0.8f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        pauseTitle.visibility = View.VISIBLE
        if (newPause && channel != null && time != null && programme == null) {
            pauseGuideJob = lifecycleScope.launch {
                withTimeoutOrNull(5_000) { app.catalog.shortEpgOrNull(channel) }
                updatePauseTitle()
            }
        }
    }

    private fun liveFrameTime(): Long? {
        val now = System.currentTimeMillis() / 1000
        val buffer = timeshift
        if (buffer != null) return if (buffer.bytesPerSecond > 0) now - tsBehindSec() else null
        val liveOffset = player.currentLiveOffset
        return if (liveOffset >= 0) now - liveOffset / 1000 else now
    }

    // ---------- Events ----------

    private val listener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!req.live && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST &&
                player.playbackState == Player.STATE_READY
            ) {
                saveProgress(finished = false)
                lastSyncCheckpoint = SystemClock.elapsedRealtime()
                app.sync.afterPlayback()
            }
            // Paused by the viewer on live TV: playing behind live from now on is their choice, not a lag to fix.
            if (req.live && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) viewerShifted = true
        }

        override fun onPlayerError(error: PlaybackException) {
            if (restoreSubtitle(error.errorCodeName)) return
            playingDownloadId = null
            bingePrefetch.switching(null)
            upNextBingeJob?.cancel()
            val previous = previousSource
            previousSource = null
            if (previous != null && player.currentMediaItemIndex == previous.target.index &&
                currentItem()?.key == previous.target.item.key) {
                loadSource(previous.target.index, previous.target.item, previous.attempt, previous.position, previous.playing)
                showOverlay("That source didn't play. Restoring the previous source…")
                return
            }
            handleError(error)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY)) {
                pausedItemKey = null
            }
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_STATE_CHANGED,
                )
            ) showDurationIfKnown()
            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYER_ERROR,
                )
            ) updatePauseTitle()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // A different item (the next episode, another channel) starts its own wait for a first picture; a seek
            // in the pause buffer keeps the same item and doesn't.
            val id = mediaItem?.mediaId
            if (id != pictureItemId) {
                if (pictureItemId != null) openedAt = SystemClock.elapsedRealtime()
                pictureItemId = id
                firstFrameSeen = false
            }
            if (req.live) return
            if (replacingSubtitle) return
            if (id != externalSubtitlesForKey) {
                cancelSubtitleWork()
                activeExternalSubtitle = null
                activeSubtitleConfig = null
            }
            val previousDownloadId = playingDownloadId
            val prevHostAttempt = hostAttempt
            playingDownloadId = null
            hostAttempt = 0
            activeHeaderScope = SourceHeaders.scopeFor(currentItem(), 0)
            val alreadyReady = player.playbackState == Player.STATE_READY
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && !alreadyReady) {
                showBackdrop(currentItem())
            } else if (alreadyReady) {
                backdropOn = false
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                lastItem?.let { prev ->
                    if (lastDuration > 0) {
                        record(prev, lastDuration, lastDuration, previousDownloadId, prevHostAttempt)
                        app.sync.afterPlayback()
                    }
                }
            }
            lastItem = currentItem()
            lastItem?.let { item ->
                playbackStartedAt.getOrPut(item.key) { System.currentTimeMillis() }
            }
            lastDuration = 0
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                infoPending = true
                bufferCapLogged = false
                audioPassthrough = false
                activeExternalSubtitle = null
                activeSubtitleConfig = null
            }
            currentItem()?.let { trackPrefs.apply(player, it, externalSubtitlesForKey.takeIf { activeExternalSubtitle != null }) }
            currentItem()?.let { showOverlay(label(it)) }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && stillWatching.onAutoAdvance(SystemClock.elapsedRealtime())) {
                askStillWatching()
            }
            if (alreadyReady) {
                playingDownloadId = localDownloadBeingPlayed()
                if (player.duration != C.TIME_UNSET) lastDuration = player.duration
                onReady()
            }
            prefetchUpNextSimilar(currentItem())
            prefetchNextEpisodeBingeMatch()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_BUFFERING && tsReadySinceAnchor && player.playWhenReady) tsRebuffered = true
            if (state == Player.STATE_READY) {
                tsReadySinceAnchor = true
                confirmSubtitle(player.currentTracks)
                previousSource = null
                commitBingeSwitch()
                playingDownloadId = localDownloadBeingPlayed()
                if (liveRetries > 0 || hostAttempt > 0) AppLog.i("Player", "Recovered after retry")
                // Live, played directly, on another server than the first: later channels start on the one that
                // works instead of waiting out the dead one each time. The earlier server isn't marked as failing
                // (one channel's stream says nothing about the server's guide and library).
                if (req.live && timeshift == null && hostAttempt > 0) liveUrls.getOrNull(hostAttempt)?.let(::preferServerOf)
                val activeUrl = timeshift?.activeUrl
                    ?: currentItem()?.let { (if (req.live && liveUrls.isNotEmpty()) liveUrls else urlsFor(it)).getOrNull(hostAttempt) }
                AppLog.d("Player", "Ready: ${currentItem()?.title} via ${hostOf(activeUrl)}")
                behindLiveRetries = 0
                liveStalls = 0
                vodStalls = 0
                if (freezeStartedAt > 0L) {
                    AppLog.i("Player", "Live freeze over after ${(SystemClock.elapsedRealtime() - freezeStartedAt) / 100 / 10.0} s ($freezeCause)")
                    freezeStartedAt = 0L
                }
                frozenWatch.reset()
                if (req.live) {
                    liveReady = true
                    // Clear the retry count only once the stream stays up for a few seconds, so a stream
                    // that buffers one packet and immediately closes does not loop forever.
                    handler.removeCallbacks(clearLiveRetries)
                    handler.postDelayed(clearLiveRetries, 8_000)
                } else {
                    liveRetries = 0
                    prefetchUpNextSimilar(currentItem())
                }
                if (player.duration != C.TIME_UNSET) lastDuration = player.duration
                // A stream with sound but no picture never renders a first frame: the poster gives way to the controls.
                if (backdropOn && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
                    backdropOn = false
                }
                onReady()
            }
            if (state == Player.STATE_ENDED) {
                if (req.live) {
                    handler.removeCallbacks(clearLiveRetries)
                    // The server closed the stream. Reconnect, but not forever.
                    if (liveRetries < 3) {
                        liveRetries++
                        AppLog.w("Player", "Live stream ended; reconnecting ($liveRetries of 3)")
                        handler.removeCallbacks(retryLiveRunnable)
                        handler.postDelayed(retryLiveRunnable, 1_500)
                    } else if (!tryNextVersion()) {
                        showFailure("This channel isn't responding")
                    }
                } else if (!upNextLaunching) {
                    finishedOnLeave = true
                    saveProgress(finished = true)
                    app.store.flush()
                    finish()
                }
            }
        }

        // Auto picture-in-picture follows whether something is playing and the picture's shape.
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) frozenWatch.reset()
            refreshPipParams()
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = refreshPipParams()

        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
            if (!replacingSubtitle && attaching == null) trackPrefs.onSelectionChanged()
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!replacingSubtitle && attaching == null) trackPrefs.onTracksChanged(currentItem(), tracks)
            else if (!replacingSubtitle) confirmSubtitle(tracks)
            if (optionsOpen) {
                audioOptions = AudioTracks.options(tracks)
                subtitleOptions = SubtitleTracks.options(tracks)
                subtitlesDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            }
        }

        // The poster gives way to the picture.
        override fun onRenderedFirstFrame() {
            backdropOn = false
            firstFrameSeen = true
        }
    }

    /** First READY of each item: match the refresh rate and flash the stream info. */
    private fun onReady() {
        if (tuneStartedAt > 0) {
            val ms = SystemClock.elapsedRealtime() - tuneStartedAt
            tuneStartedAt = 0
            val line = "First picture after $ms ms: ${currentItem()?.title}; ${AppLog.memoryNow()}"
            if (ms > 1_500) AppLog.i("Player", line) else AppLog.d("Player", line)
            // A real measurement now exists, so the Sources list may weigh file size against it.
            if (::bandwidth.isInitialized) bandwidth.bitrateEstimate.takeIf { it > 0 }?.let { DeviceCapsProbe.measuredBandwidthBps = it }
        }
        val video = player.videoFormat
        if (FrameRateMode.of(app.store.settings) == FrameRateMode.ALWAYS && isTv) {
            video?.frameRate?.let { frameRate.match(it) }
        }
        prefetchNextEpisodeBingeMatch()
        if (infoPending) {
            infoPending = false
            val audioFormat = player.audioFormat
            val vKind = videoDecoder?.let(::decoderKind) ?: DecoderLabel.Kind.UNKNOWN
            val aKind = audioDecoder?.let(::decoderKind) ?: DecoderLabel.Kind.UNKNOWN
            val decoders = DecoderLabel.line(videoDecoder, vKind, audioDecoder, aKind, audioFormat?.sampleMimeType)
            val source = currentItem()?.takeIf { it.externalUrls > hostAttempt }?.sourceLabel?.let { "Source: $it" }
            val streamDesc = StreamInfo.describe(video, audioFormat, bandwidth.bitrateEstimate).ifBlank { null }
            val audioRoute = DeviceCapsProbe.audioRoute(this)
            val screenHdr = DeviceCapsProbe.screenHdr(this)?.joinToString(",") { it.name }?.ifBlank { "SDR" } ?: "SDR"
            val vDesc = video?.let { "${it.sampleMimeType ?: "?"}(${it.codecs ?: "?"}) ${it.width}x${it.height}" } ?: "none"
            val aDesc = audioFormat?.let { "${it.sampleMimeType ?: "?"}(${it.codecs ?: "?"}) ${it.channelCount}ch" } ?: "none"
            val aDecLabel = when {
                audioDecoder != null -> "${audioDecoder}(${aKind.name.lowercase()})"
                audioPassthrough -> "passthrough"
                else -> "none(${aKind.name.lowercase()})"
            }
            AppLog.i(
                "Player",
                "Playback ready: ${currentItem()?.title ?: "?"} | video=$vDesc vDec=${videoDecoder ?: "none"}(${vKind.name.lowercase()}) | " +
                    "audio=$aDesc aDec=$aDecLabel route=$audioRoute | " +
                    "screenHdr=$screenHdr" + (source?.let { " | $it" } ?: ""),
            )
            if (app.store.settings.showStreamInfo) {
                val text = listOfNotNull(source, streamDesc, decoders).joinToString("\n")
                if (text.isNotBlank()) {
                    infoView.text = text
                    infoView.visibility = View.VISIBLE
                    handler.removeCallbacks(hideInfo)
                    handler.postDelayed(hideInfo, 5_000)
                }
            }
        }
    }

    /** Hardware or software, as Android reports it (Android 10 and later), else from the name. */
    private fun decoderKind(name: String): DecoderLabel.Kind = decoderKinds.getOrPut(name) {
        if (DecoderLabel.isFfmpeg(name)) return@getOrPut DecoderLabel.Kind.SOFTWARE
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }
            }.getOrNull()?.let { info ->
                return@getOrPut when {
                    info.isHardwareAccelerated -> DecoderLabel.Kind.HARDWARE
                    info.isSoftwareOnly -> DecoderLabel.Kind.SOFTWARE
                    else -> DecoderLabel.kindByName(name)
                }
            }
        }
        DecoderLabel.kindByName(name)
    }

    private fun handleError(e: PlaybackException) {
        handler.removeCallbacks(clearLiveRetries)
        val item = currentItem() ?: return
        lastErrorName = e.errorCodeName
        lastHttp = httpCodeOf(e)
        val recorderPlaylist = timeshift?.playlistUrl
        val directPlaylist = if (req.live && isPlaylistError(e)) liveUrls.getOrNull(hostAttempt) else null
        val playlist = recorderPlaylist ?: directPlaylist
        if (playlist != null && playlistSources.add(playlist)) {
            AppLog.i("Player", "Playing detected HLS directly from ${hostOf(playlist)}")
            playLive(liveIndex, playlist)
            if (recorderPlaylist != null) showOverlay("Pause and rewind aren't available on this HLS stream")
            return
        }
        val urls = if (req.live && liveUrls.isNotEmpty()) liveUrls else urlsFor(item)
        AppLog.e("Player", "${e.errorCodeName} on ${item.kind} '${item.title}' via ${hostOf(urls.getOrNull(hostAttempt))}", e)
        if (req.live && timeshift != null) {
            AppLog.w("Timeshift", "Pause buffer playback failed for ${item.title}; playing directly")
            tsDisabled += item.key
            playLive(liveIndex, keepRetries = true)
            showOverlay("Pause isn't available on this channel")
            return
        }
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && behindLiveRetries < 3) {
            behindLiveRetries++
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        behindLiveRetries = 0
        if (!req.live && hostAttempt < item.externalUrls) {
            if (hostAttempt + 1 < item.externalUrls) {
                hostAttempt++
                activeHeaderScope = SourceHeaders.scopeFor(item, hostAttempt)
                showBackdrop(item)
                val pos = player.currentPosition
                val idx = player.currentMediaItemIndex
                player.replaceMediaItem(idx, mediaItem(item, hostAttempt))
                if (pos > 0) player.seekTo(idx, pos)
                player.prepare()
                player.playWhenReady = true
                showOverlay("Trying backup source…")
                AppLog.w("Player", "Switching to server ${hostOf(urls.getOrNull(hostAttempt))}")
                return
            }
            showFailure("Can't play this source (${e.errorCodeName})")
            return
        }
        if (hostAttempt + 1 < urls.size) {
            hostAttempt++
            activeHeaderScope = SourceHeaders.scopeFor(item, hostAttempt)
            if (!req.live) showBackdrop(item)
            if (req.live) {
                setDirectLiveSource(item, hostAttempt)
            } else {
                val pos = player.currentPosition
                val idx = player.currentMediaItemIndex
                player.replaceMediaItem(idx, mediaItem(item, hostAttempt))
                if (pos > 0) player.seekTo(idx, pos)
            }
            player.prepare()
            player.playWhenReady = true
            showOverlay(if (!req.live && item.externalUrls > 0 && hostAttempt == item.externalUrls) "That copy didn't play. Trying your IPTV copy…" else "Trying backup server…")
            AppLog.w("Player", "Switching to server ${hostOf(urls.getOrNull(hostAttempt))}")
            return
        }
        // A version that never started is likely broken: go straight to the next one.
        if (req.live && !liveReady && tryNextVersion()) return
        if (req.live && liveRetries < 3) {
            liveRetries++
            hostAttempt = 0
            showOverlay("Reconnecting…")
            handler.removeCallbacks(retryLiveRunnable)
            handler.postDelayed(retryLiveRunnable, 2_000)
            return
        }
        if (req.live && tryNextVersion()) return
        showFailure(if (req.live) "This channel isn't responding" else "Can't play this video (${e.errorCodeName})")
    }

    /** Swaps the current channel for its next version (HD, FHD, backup), if it has one left. */
    private fun tryNextVersion(): Boolean {
        if (!req.live) return false
        val item = req.items.getOrNull(liveIndex) ?: return false
        // Entries from long lists don't carry their versions yet; work them out the first time a channel fails.
        val alts = if (item.alternatesKnown) item.alternates
        else item.streamId.toIntOrNull()?.let { req.fallbacks?.invoke(it) }.orEmpty()
        val altId = alts.firstOrNull() ?: return false
        val ch = altId.toIntOrNull()?.let { app.catalog.channelById[it] } ?: return false
        val next = item.copy(
            key = "live:${ch.id}", title = ch.name, streamId = altId, image = ch.logo ?: item.image,
            alternates = alts.drop(1), alternatesKnown = true,
        )
        val queue = req.items
        req = req.copy(items = (queue as? LazyItems)?.with(liveIndex, next) ?: queue.toMutableList().also { it[liveIndex] = next })
        AppLog.w("Player", "'${item.title}' failed; trying another version: ${ch.name}")
        playLive(liveIndex)
        showOverlay("Trying another version\n${ch.name}")
        return true
    }

    // ---------- Up next card (last 30 seconds) ----------

    private var upNextHiddenFor: String? = null
    private var upNextPick: dev.relay.tv.data.Recommendations.Pick? = null
    private var upNextLaunching = false
    private var finishedOnLeave = false
    private var upNextSimilarFor: String? = null
    private var upNextSimilar: List<dev.relay.tv.data.TitleRef> = emptyList()
    private var upNextSimilarJob: Job? = null
    private var upNextBingeJob: Job? = null
    private val bingePrefetch = BingePrefetch { SystemClock.elapsedRealtime() }
    private val automaticBingeItems = mutableMapOf<Int, PlayItem>()

    private fun currentTitleRef(item: PlayItem): dev.relay.tv.data.TitleRef? = when (item.kind) {
        "movie" -> item.streamId.toIntOrNull()?.let { app.suggestions.ref(false, it) }
        "episode" -> item.seriesId?.let { app.suggestions.ref(true, it) }
        else -> null
    }

    private fun prefetchNextEpisodeBingeMatch() {
        if (req.live || !::player.isInitialized || !player.hasNextMediaItem()) return
        val nextIdx = player.currentMediaItemIndex + 1
        val next = req.items.getOrNull(nextIdx) ?: return
        if (next.kind != "episode" || next.externalUrls > 0) return
        val cur = currentItem()
        val binge = next.bingeMatch
            ?: cur?.bingeMatch
            ?: cur?.sourceChoice?.takeIf { !it.bingeGroup.isNullOrBlank() }
            ?: return
        if (binge.bingeGroup.isNullOrBlank() || binge.addonId.isNullOrBlank()) return
        val stamp = "${next.key}|${binge.bingeGroup}|${binge.addonId}"
        val generation = bingePrefetch.begin(stamp) ?: return
        upNextBingeJob?.cancel()
        val currentIndex = nextIdx - 1
        upNextBingeJob = lifecycleScope.launch {
            try {
                val series = next.seriesId?.let { app.catalog.seriesById[it] }
                val coords = episodeCoordinates(next.subtitle) ?: next.seriesId?.let { sid ->
                    app.suggestions.loadEpisodesFor(sid, next.streamId)?.firstOrNull { it.id == next.streamId }
                        ?.let { it.season to it.number }
                }
                if (coords == null) {
                    bingePrefetch.failed(generation)
                    return@launch
                }
                val s = app.store.settings
                val query = dev.relay.tv.data.SourceQueries.forTitle(
                    app,
                    tv = true,
                    title = series?.name ?: next.title,
                    year = series?.year,
                    tmdbId = series?.tmdbId,
                    season = coords.first,
                    episode = coords.second,
                    knownImdbId = next.imdbId ?: binge.imdbId,
                )
                val outcome = app.sourcesLookup.resolveBingeNextOutcome(binge, query, s.torboxKey, s.addonUrls, s.disabledAddonIds)
                if (!bingePrefetch.current(generation) || player.currentMediaItemIndex != currentIndex ||
                    currentItem()?.key != cur?.key || req.items.getOrNull(nextIdx) !== next
                ) return@launch
                when (outcome) {
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.Found -> {
                        val play = outcome.play
                        val chosen = outcome.source
                        val label = "${chosen.originName} · ${dev.relay.tv.data.SourceParser.badge(chosen.traits)}"
                        val saved = chosen.toSavedSource(query.imdbId ?: next.imdbId)
                        val updated = next.copy(
                            urls = listOf(play.url) + app.api.streamUrls(next.kind, next.streamId, next.ext),
                            externalUrls = 1,
                            sourceLabel = label,
                            urlHeaders = if (play.headers.isEmpty()) emptyMap() else mapOf(play.url to play.headers),
                            sourceChoice = saved,
                            bingeMatch = saved.takeIf { !it.bingeGroup.isNullOrBlank() } ?: binge,
                            imdbId = query.imdbId ?: next.imdbId,
                        )
                        val currentNext = req.items.getOrNull(nextIdx)
                        if (currentNext?.key == updated.key && ::player.isInitialized && player.currentMediaItemIndex < nextIdx) {
                            automaticBingeItems[nextIdx] = next
                            req = req.copy(items = req.items.toMutableList().apply { set(nextIdx, updated) })
                            player.replaceMediaItem(nextIdx, mediaItem(updated, 0))
                            AppLog.i("Sources", "Prefetched binge-matched source for ${updated.key}: $label")
                        }
                    }
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.TemporaryFailure -> {
                        bingePrefetch.failed(generation)
                        AppLog.d("Sources", "Binge prefetch temporary failure for ${next.key}: ${outcome.reason}")
                    }
                    is dev.relay.tv.data.SourcesLookup.ResolveOutcome.NotFound -> {
                        AppLog.d("Sources", "No binge-matched source for ${next.key}: ${outcome.reason}")
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                bingePrefetch.failed(generation)
                AppLog.w("Sources", "Binge prefetch failed for ${next.key}", e)
            }
        }
    }

    private fun prefetchUpNextSimilar(item: PlayItem?) {
        if (req.live || item == null || item.key == upNextSimilarFor) return
        val ref = currentTitleRef(item) ?: return
        upNextSimilarFor = item.key
        upNextSimilar = emptyList()
        upNextSimilarJob?.cancel()
        upNextSimilarJob = lifecycleScope.launch {
            try {
                upNextSimilar = app.suggestions.moreLikeThis(ref)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
        }
    }

    private fun updateUpNext() {
        if (!::player.isInitialized || req.live) return
        // Not over a failure, time's-up or still-watching panel: OK belongs to that panel then.
        if (failing || upNextLaunching || (::stillWatching.isInitialized && stillWatching.asking)) return vm.hideUpNext()
        val item = currentItem() ?: return vm.hideUpNext()
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: return vm.hideUpNext()
        if (player.hasNextMediaItem() && dur - player.currentPosition <= 75_000L) {
            prefetchNextEpisodeBingeMatch()
        }
        val offer = UpNextRules.offer(item.kind, dur, player.currentPosition, player.hasNextMediaItem(), app.store.settings.autoNext, upNextHiddenFor == item.key)
        when (offer) {
            null -> vm.hideUpNext()
            is UpNextRules.NextEpisode -> {
                prefetchNextEpisodeBingeMatch()
                val next = req.items.getOrNull(player.currentMediaItemIndex + 1)
                vm.showUpNext("Up next in ${offer.secondsLeft} s", listOfNotNull(next?.title, next?.subtitle, next?.sourceLabel).joinToString(" · "))
            }
            UpNextRules.Recommend -> {
                // Prefer titles similar to what just finished (e.g. another Bengali film), then profile's Watch Next.
                val state = app.suggestions.state.takeIf { it.stamp.startsWith(req.profileId + "|") }
                val currentRef = currentTitleRef(item)
                val currentKey = if (item.kind == "episode" && item.seriesId != null) "series:${item.seriesId}" else item.key
                fun inCatalog(t: dev.relay.tv.data.TitleRef) =
                    t.key != currentKey && (if (t.tv) app.catalog.seriesById.containsKey(t.id) else app.catalog.movieById.containsKey(t.id))
                val simPick = upNextSimilar.firstOrNull(::inCatalog)?.let { sim ->
                    val label = "Similar to ${dev.relay.tv.data.TitleParts.parse(item.title).title}"
                    dev.relay.tv.data.Recommendations.Pick(sim, label, 1.0)
                }
                val pick = simPick
                    ?: currentRef?.lang?.let { lang ->
                        state?.rows?.forYou?.firstOrNull { p ->
                            inCatalog(p.title) && dev.relay.tv.data.Recommendations.sameLangFamily(lang, p.title.lang)
                        }
                    }
                    ?: state?.rows?.forYou?.firstOrNull { p -> inCatalog(p.title) }
                upNextPick = pick
                if (pick == null) return vm.hideUpNext()
                vm.showUpNext(pick.reason, dev.relay.tv.data.TitleParts.parse(pick.title.name).title)
            }
        }
    }

    private fun upNextPlayNow() {
        if (upNextLaunching) return
        vm.hideUpNext()
        if (player.hasNextMediaItem()) {
            saveProgress(finished = true)
            player.seekToNextMediaItem()
            return
        }
        val pick = upNextPick ?: return
        val t = pick.title
        if (!t.tv) {
            val m = app.catalog.movieById[t.id] ?: return
            if (Playback.movie(applicationContext, m, m.ext, 0)) {
                finishedOnLeave = true
                saveProgress(finished = true)
                app.store.flush()
                finish()
            }
        } else {
            val s = app.catalog.seriesById[t.id] ?: return
            upNextLaunching = true
            lifecycleScope.launch {
                try {
                    val raw = app.suggestions.loadEpisodesFor(s.id)
                    val ordered = dev.relay.tv.data.UpNext.ordered(raw.orEmpty())
                    if (ordered.isNotEmpty() && Playback.episodes(applicationContext, s, ordered, 0, 0)) {
                        finishedOnLeave = true
                        saveProgress(finished = true)
                        app.store.flush()
                        finish()
                    } else {
                        Toast.makeText(this@PlayerActivity, "Couldn't start ${dev.relay.tv.data.TitleParts.parse(s.name).title}", Toast.LENGTH_SHORT).show()
                        if (player.playbackState == Player.STATE_ENDED) finish()
                    }
                } finally {
                    upNextLaunching = false
                }
            }
        }
    }

    // ---------- Back ----------

    private fun onBack() {
        if (sourceTarget != null) {
            sourceTarget = null
            if (!optionsOpen) {
                handler.postDelayed({ if (!optionsOpen && sourceTarget == null) optionsView.visibility = View.GONE }, 400)
                // Opened from the failure panel's "Choose another source": focus goes back to that panel.
                if (failing) chrome.focusFailure() else view.requestFocus()
            }
            return
        }
        if (failing) {
            saveProgress(finished = false)
            finish()
            return
        }
        if (chrome.reminder != null) {
            vm.dismissReminder()
            return
        }
        if (channelOverlayOpen) {
            closeChannelOverlay()
            return
        }
        if (optionsOpen) {
            closeOptions()
            return
        }
        if (::seekHud.isInitialized && seekHud.visibility == View.VISIBLE) {
            handler.removeCallbacks(hideSeekHud)
            hideSeekHud.run()
            return
        }
        // The controls close before the Up next card, so leaving during the last 30 s takes the usual presses.
        if (view.isControllerFullyVisible) {
            view.hideController()
            return
        }
        if (chrome.upNext != null) {
            upNextHiddenFor = currentItem()?.key
            vm.hideUpNext()
            return
        }
        saveProgress(finished = false)
        finish()
    }

    // ---------- Buttons above the controls (Options, Play on TV, Favourite, Channels) ----------

    /** The top bar's buttons that apply now, left to right. */
    private fun topButtonsNow(): List<TopButton> = buildList {
        add(TopButton(TopId.OPTIONS, "Options"))
        if (canPlayOnTv()) add(TopButton(TopId.PLAY_ON_TV, "Play on TV"))
        if (req.live) {
            add(TopButton(TopId.FAVOURITE, Favourites.buttonLabel(isFavourite())))
            add(TopButton(TopId.CHANNELS, "☰  Channels"))
        }
    }

    private fun onTopButton(id: TopId) {
        when (id) {
            TopId.OPTIONS -> {
                view.hideController()
                openOptions()
            }
            TopId.CHANNELS -> {
                view.hideController()
                openChannelOverlay()
            }
            TopId.FAVOURITE -> toggleFavourite()
            TopId.PLAY_ON_TV -> {
                view.hideController()
                playOnTvOpen = true
                updatePauseTitle()
            }
        }
    }

    /** Media3's controls, in the order Down from the top bar should try them. */
    private val transportIds = listOf(
        androidx.media3.ui.R.id.exo_play_pause, androidx.media3.ui.R.id.exo_progress,
        androidx.media3.ui.R.id.exo_ffwd, androidx.media3.ui.R.id.exo_rew,
        androidx.media3.ui.R.id.exo_next, androidx.media3.ui.R.id.exo_prev,
    )

    /**
     * Media3 prints an unknown length as "00:00", so a stream without one read "00:07 · 00:00". The duration
     * (and the "·" before it) shows only once the length is known.
     */
    private fun showDurationIfKnown() {
        if (!::view.isInitialized) return
        val duration = view.findViewById<TextView>(androidx.media3.ui.R.id.exo_duration) ?: return
        val known = player.duration != C.TIME_UNSET && player.duration > 0
        val shown = if (known) View.VISIBLE else View.GONE
        duration.visibility = shown
        // The separator is the unnamed text just before the duration in Media3's time row.
        (duration.parent as? android.view.ViewGroup)?.let { row ->
            val at = row.indexOfChild(duration)
            (row.getChildAt(at - 1) as? TextView)?.takeIf { it.id == View.NO_ID }?.visibility = shown
        }
    }

    /** Opens the controls with focus on [id] (or the first transport control that is shown). */
    private fun showControlsOn(id: Int) {
        view.showController()
        handler.post {
            val target = view.findViewById<View>(id)?.takeIf { it.isShown }
                ?: transportIds.firstNotNullOfOrNull { tid -> view.findViewById<View>(tid)?.takeIf { it.isShown } }
            target?.requestFocus()
        }
    }

    /** One step of a seek with the controls hidden; quick steps add up and the seek bar shows the total. */
    private fun seekBy(forward: Boolean) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val step = (if (forward) skipForwardSec else -skipBackSec) * 1_000L
        val target = seekRun.step(player.currentPosition, duration, step, SystemClock.elapsedRealtime())
        player.seekTo(target)
        showSeekHud(PlayerKeys.SeekRun.label(seekRun.deltaMs), target, duration)
    }

    /** Shows where playback is after OK played or paused (the seek bar, without a seek). */
    private fun showPlaybackHud(label: String) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        seekRun.end()
        showSeekHud(label, player.currentPosition, duration)
    }

    private fun showSeekHud(head: String, positionMs: Long, durationMs: Long) {
        if (!::seekHud.isInitialized) return
        val clock = PlayerKeys.SeekRun.Companion::clock
        seekHudText.text = if (durationMs > 0) "$head    ${clock(positionMs)} / ${clock(durationMs)}" else "$head    ${clock(positionMs)}"
        seekHudBar.visibility = if (durationMs > 0) View.VISIBLE else View.GONE
        if (durationMs > 0) seekHudBar.progress = (positionMs * 1000 / durationMs).toInt().coerceIn(0, 1000)
        seekHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeekHud)
        handler.postDelayed(hideSeekHud, 1_500)
    }

    private fun currentChannelId(): Int? = req.items.getOrNull(liveIndex)?.streamId?.toIntOrNull()

    private fun isFavourite(): Boolean = currentChannelId()?.let { app.store.isFav(req.profileId, "live", it) } == true

    private fun toggleFavourite() {
        val id = currentChannelId() ?: return
        val item = req.items[liveIndex]
        val ch = app.catalog.channelById[id]
        val added = Favourites.toggleChannel(app.store, req.profileId, id, ch?.name ?: item.title, ch?.logo ?: item.image)
        vm.relabel(TopId.FAVOURITE, Favourites.buttonLabel(added))
        Toast.makeText(this, Favourites.message(added), Toast.LENGTH_SHORT).show()
    }

    // ---------- Player options: audio and Stats for nerds ----------

    private fun canSwitchSource(item: PlayItem?): Boolean =
        item != null && !req.live && (item.kind == "movie" || item.kind == "episode") &&
            req.profileId == app.session.profileId && dev.relay.tv.ui.sourcesOffered() &&
            app.catalog.restrictions(app.session.restrict(app.store.settings)).allows(item)

    @androidx.compose.runtime.Composable
    private fun PlayerSourcePicker(target: SourceTarget) {
        val item = target.item
        val tv = item.kind == "episode"
        // PlayItem subtitle is created by Relay. Older history entries may lack these coordinates.
        val coordinates = if (tv) episodeCoordinates(item.subtitle) else null
        var resolvedCoordinates by androidx.compose.runtime.remember(target) { mutableStateOf(coordinates) }
        val runtimeSec = androidx.compose.runtime.remember(target) {
            player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000L)?.toInt()
        }
        val state = rememberSources(target, runtimeSec, initiallyOpen = true) {
            val series = item.seriesId?.let { app.catalog.seriesById[it] }
            val movie = if (tv) null else item.streamId.toIntOrNull()?.let { app.catalog.movieById[it] }
            val episode = if (tv && coordinates == null && series != null) {
                val episodes = app.suggestions.episodesOf(series.id) ?: try {
                    app.api.seriesInfo(series.id).seasons.values.flatten()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                episodes.firstOrNull { it.id == item.streamId }
            } else null
            val season = coordinates?.first ?: episode?.season
            val number = coordinates?.second ?: episode?.number
            if (season != null && number != null) resolvedCoordinates = season to number
            if (tv && (season == null || number == null)) return@rememberSources null
            val title = series?.name ?: movie?.name ?: item.title
            val year = series?.year ?: movie?.year
            val tmdbId = series?.tmdbId ?: movie?.tmdbId
            val key = app.store.settings.tmdbKey
            val info = app.tmdb.cachedOrDisk(tv, tmdbId, title, year)
                ?: key.takeIf { it.isNotBlank() }?.let { app.tmdb.lookup(it, tv, tmdbId, title, year) }
            SourcesLookup.Query(tv, title, year, app.tmdb.imdbId(key, tv, info), season, number,
                iptvSource(item.key, item.streamId, title), app.tmdb.titles(key, tv, info))
        }
        SourcesSheet(state, resolvedCoordinates?.first, resolvedCoordinates?.second,
            playIptv = {
                AppLog.i("Sources", "User switched source to IPTV for ${item.key}")
                switchVodSource(target, null, emptyMap(), null, null)
            },
            playResolved = { url, headers, label ->
                val matched = state.ranked.firstOrNull {
                    (it.kind as? Source.Kind.DirectUrl)?.url == url ||
                        (it.origin != Source.Origin.IPTV && "${it.originName} · ${SourceParser.badge(it.traits)}" == label)
                }
                val imdbId = state.imdbId ?: item.imdbId
                val saved = matched?.toSavedSource(imdbId)
                    ?: SavedSource(kind = "addon", originName = label.substringBefore(" · "), label = label, imdbId = imdbId)
                AppLog.i("Sources", "User switched source to ${saved.originName}: ${saved.label}")
                switchVodSource(target, url, headers, label, saved)
            },
            onClose = {
                sourceTarget = null
                if (!optionsOpen) {
                    handler.postDelayed({ if (!optionsOpen && sourceTarget == null) optionsView.visibility = View.GONE }, 400)
                    if (!failing) view.requestFocus()
                }
            },
            onlyChosen = true,
            onSourcePicked = { chosen, url, headers, label ->
                val imdbId = state.imdbId ?: item.imdbId
                val saved = chosen.toSavedSource(imdbId)
                AppLog.i("Sources", "User switched source to ${saved.originName}: ${saved.label}")
                switchVodSource(target, url, headers, label, saved)
            },
        )
    }

    private fun currentSelectedLanguage(trackType: Int): String? {
        for (g in player.currentTracks.groups) {
            if (g.type != trackType || !g.isSelected) continue
            for (i in 0 until g.length) {
                if (g.isTrackSelected(i)) {
                    return g.getTrackFormat(i).language?.takeIf { it.isNotBlank() && it != "und" }
                }
            }
        }
        return null
    }

    private fun switchVodSource(
        target: SourceTarget,
        url: String?,
        headers: Map<String, String>,
        label: String?,
        sourceChoice: SavedSource? = null,
    ) {
        val item = currentItem()
        if (item !== target.item || player.currentMediaItemIndex != target.index || !canSwitchSource(item)) return
        val urls = listOfNotNull(url) + app.api.streamUrls(target.item.kind, target.item.streamId, target.item.ext)
        if (urls.isEmpty()) return
        val wasFailing = failing
        val position = if (wasFailing) failPos.coerceAtLeast(0) else player.currentPosition.coerceAtLeast(0)
        val playing = if (wasFailing) true else player.playWhenReady
        if (wasFailing) hideFailure()
        vodStalls = 0
        saveProgress(finished = false)
        previousSource = if (wasFailing) null else PreviousSource(target, hostAttempt, position, playing)
        val nextImdbId = target.item.imdbId ?: sourceChoice?.imdbId
        val nextBinge = if (url == null) null else sourceChoice?.takeIf { !it.bingeGroup.isNullOrBlank() }
        val replacement = target.item.copy(
            urls = urls,
            externalUrls = if (url == null) 0 else 1,
            sourceLabel = label,
            urlHeaders = if (url == null || headers.isEmpty()) emptyMap() else mapOf(url to headers),
            downloadId = null,
            sourceChoice = if (url == null) SavedSource(kind = "iptv", originName = "IPTV", label = "IPTV") else sourceChoice,
            bingeMatch = nextBinge,
            imdbId = nextImdbId,
        )
        if (replacement.kind == "episode") {
            bingePrefetch.switching(replacement)
            upNextBingeJob?.cancel()
        }
        val audioLang = currentSelectedLanguage(C.TRACK_TYPE_AUDIO)
        val textDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val textLang = if (textDisabled) null else currentSelectedLanguage(C.TRACK_TYPE_TEXT)
        loadSource(target.index, replacement, 0, position, playing, audioLang, textLang, textDisabled)
        closeOptions()
    }

    private fun commitBingeSwitch() {
        val item = currentItem() ?: return
        if (!bingePrefetch.ready(item)) return
        val updated = req.items.toMutableList()
        for (i in (player.currentMediaItemIndex + 1) until updated.size) {
            val original = automaticBingeItems.remove(i)?.takeIf { it.key == updated[i].key }
            val next = original ?: updated[i]
            updated[i] = next.copy(bingeMatch = item.bingeMatch, imdbId = next.imdbId ?: item.imdbId)
            if (original != null) player.replaceMediaItem(i, mediaItem(updated[i], 0))
        }
        req = req.copy(items = updated)
        prefetchNextEpisodeBingeMatch()
    }

    private fun loadSource(
        index: Int,
        item: PlayItem,
        attempt: Int,
        position: Long,
        playing: Boolean,
        audioLang: String? = null,
        textLang: String? = null,
        textDisabled: Boolean = false,
    ) {
        cancelSubtitleWork()
        activeExternalSubtitle = null
        activeSubtitleConfig = null
        externalSubtitlesForKey = null
        req = req.copy(items = req.items.toMutableList().apply { set(index, item) })
        activeHeaderScope = SourceHeaders.scopeFor(item, attempt)
        val b = player.trackSelectionParameters.buildUpon().clearOverrides()
        if (audioLang != null) b.setPreferredAudioLanguages(*TrackPrefs.preferring(audioLang, trackPrefs.audioOrder()).toTypedArray())
        if (textDisabled) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            if (textLang != null) b.setPreferredTextLanguages(*TrackPrefs.preferring(textLang, trackPrefs.textOrder()).toTypedArray())
        }
        player.trackSelectionParameters = b.build()
        player.replaceMediaItem(index, mediaItem(item, attempt))
        hostAttempt = attempt
        activeHeaderScope = SourceHeaders.scopeFor(item, attempt)
        player.seekTo(index, position)
        player.playWhenReady = playing
        player.prepare()
        infoPending = true
        bufferCapLogged = false
        audioPassthrough = false
    }

    private fun canSearchExternalSubtitles(item: PlayItem?): Boolean {
        if (req.live || item == null || (item.kind != "movie" && item.kind != "episode")) return false
        if (req.profileId != app.session.profileId) return false
        if (app.session.profile?.kids != false) return false
        if (!app.catalog.restrictions(app.session.restrict(app.store.settings)).allows(item)) return false
        val s = app.store.settings
        val metas = app.store.addonMeta()
        return s.addonUrls.any { base ->
            val id = AddonClient.addonIdentity(base)
            id !in s.disabledAddonIds && AddonClient.supportsSubtitles(metas[id], if (item.kind == "episode") "series" else "movie")
        }
    }

    private fun openOptions() {
        audioOptions = AudioTracks.options(player.currentTracks)
        subtitleOptions = SubtitleTracks.options(player.currentTracks)
        subtitlesDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val key = currentItem()?.key
        if (key != externalSubtitlesForKey) {
            subtitleSearchJob?.cancel()
            subtitleFetchJob?.cancel()
            externalSubtitles = emptyList()
            externalSubtitlesError = null
            externalSubtitlesLoading = false
            activeExternalSubtitle = null
            activeSubtitleConfig = null
            externalSubtitlesForKey = key
        }
        optionsOpen = true
        optionsView.visibility = View.VISIBLE
        optionsView.requestFocus()
    }

    private fun closeOptions() {
        sourceTarget = null
        optionsOpen = false
        // Hidden only once the panel's window has been taken down: its dialog leaves with the next recomposition,
        // and a view hidden in the same moment left the dialog on screen (the screenshots showed it).
        handler.postDelayed({ if (!optionsOpen && sourceTarget == null) optionsView.visibility = View.GONE }, 400)
        view.requestFocus()
    }

    /** Plays the chosen audio track; [PlayerTracks] then remembers it for the series like any viewer choice. */
    private fun pickAudio(o: AudioTracks.Option) {
        val group = player.currentTracks.groups.getOrNull(o.group) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || o.track !in 0 until group.length) return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, o.track))
            .build()
        val fmt = group.getTrackFormat(o.track)
        val route = DeviceCapsProbe.audioRoute(this)
        AppLog.i("Player", "Audio track chosen: ${o.label} (mime=${fmt.sampleMimeType}, ch=${fmt.channelCount}, route=$route)")
        closeOptions()
    }

    private fun pickSubtitle(o: SubtitleTracks.Option) {
        val group = player.currentTracks.groups.getOrNull(o.group) ?: return
        if (group.type != C.TRACK_TYPE_TEXT || o.track !in 0 until group.length) return
        cancelSubtitleWork()
        activeExternalSubtitle = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, o.track))
            .build()
        subtitlesDisabled = false
        AppLog.i("Player", "Subtitle track chosen: ${o.label}")
        closeOptions()
    }

    private fun disableSubtitles() {
        cancelSubtitleWork()
        activeExternalSubtitle = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        subtitlesDisabled = true
        AppLog.i("Player", "Subtitles turned off")
        closeOptions()
    }

    private fun searchExternalSubtitles() {
        val item = currentItem() ?: return
        if (!canSearchExternalSubtitles(item)) return
        subtitleSearchJob?.cancel()
        externalSubtitlesLoading = true
        externalSubtitlesError = null
        val targetKey = item.key
        subtitleSearchJob = lifecycleScope.launch {
            try {
                val tv = item.kind == "episode"
                val coordinates = if (tv) episodeCoordinates(item.subtitle) else null
                val series = item.seriesId?.let { app.catalog.seriesById[it] }
                val movie = if (tv) null else item.streamId.toIntOrNull()?.let { app.catalog.movieById[it] }
                val episode = if (tv && coordinates == null && series != null) {
                    app.suggestions.loadEpisodesFor(series.id, required = item.streamId)?.firstOrNull { it.id == item.streamId }
                } else null
                val season = coordinates?.first ?: episode?.season
                val number = coordinates?.second ?: episode?.number
                if (tv && (season == null || number == null)) {
                    if (externalSubtitlesForKey == targetKey) externalSubtitlesError = "Couldn't identify episode for subtitles."
                    return@launch
                }
                val parts = SubtitleSearch.title(series?.name ?: movie?.name ?: item.title, series?.year ?: movie?.year)
                val saved = item.downloadId?.let { id ->
                    dev.relay.tv.data.DownloadCenter.ready(item.key)?.takeIf { it.localId == id }?.let { it.source ?: it.match }
                }
                val known = SubtitleSearch.knownId(item, saved)
                val query = if (known != null) SourcesLookup.Query(tv, parts.title, parts.year, known, season, number)
                    else dev.relay.tv.data.SourceQueries.forTitle(app, tv, parts.title, parts.year,
                        series?.tmdbId ?: movie?.tmdbId, season, number)
                if (currentItem() !== item || !canSearchExternalSubtitles(item)) return@launch
                val s = app.store.settings
                val results = app.sourcesLookup.fetchSubtitles(query, s.addonUrls, s.disabledAddonIds, app.store.addonMeta()) {
                    AppLog.i("Subtitles", it)
                }
                val preferred = trackPrefs.textOrder() + trackPrefs.audioOrder()
                val release = (item.sourceChoice ?: saved ?: item.bingeMatch)?.fileName ?: item.sourceLabel
                val sorted = kotlinx.coroutines.withContext(Dispatchers.Default) {
                    SubtitleSearch.ranked(results.hits, preferred, release)
                }
                if (externalSubtitlesForKey != targetKey || currentItem() !== item || !canSearchExternalSubtitles(item)) return@launch
                externalSubtitles = sorted
                externalSubtitlesError = results.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (failure: Exception) {
                AppLog.w("Subtitles", "Search failed (${failure.javaClass.simpleName})")
                if (externalSubtitlesForKey == targetKey) externalSubtitlesError = "Couldn't search subtitles."
            } finally {
                if (isActive && externalSubtitlesForKey == targetKey) externalSubtitlesLoading = false
            }
        }
    }

    private fun pickExternalSubtitle(sub: AddonClient.ExternalSubtitle) {
        val targetItem = currentItem() ?: return
        if (attaching != null || !canSearchExternalSubtitles(targetItem)) return
        subtitleFetchJob?.cancel()
        subtitleFetchJob = lifecycleScope.launch {
            val downloaded = subtitleFetcher.fetch(sub.url, cacheDir, sub.langCode) { AppLog.w("Subtitles", it) }
            if (currentItem() !== targetItem || !canSearchExternalSubtitles(targetItem)) return@launch
            if (downloaded == null) {
                Toast.makeText(this@PlayerActivity, "Couldn't load that subtitle", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val media = player.currentMediaItem ?: return@launch
            val trackId = "relay-${java.util.UUID.randomUUID()}"
            val config = MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(downloaded.file))
                .setId(trackId)
                .setMimeType(downloaded.mimeType)
                .setLanguage(downloaded.langCode.ifBlank { sub.langCode }.ifBlank { null })
                .setLabel(sub.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            val idx = player.currentMediaItemIndex
            val pos = player.currentPosition.coerceAtLeast(0L)
            val audioLang = currentSelectedLanguage(C.TRACK_TYPE_AUDIO)
            attaching = SubtitleAttempt(targetItem, idx, media, player.trackSelectionParameters,
                activeExternalSubtitle, activeSubtitleConfig, trackId, pos)
            trackPrefs.beginSubtitleReload()
            activeExternalSubtitle = sub
            activeSubtitleConfig = config
            subtitlesDisabled = false
            val b = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setSelectUndeterminedTextLanguage(true)
            config.language?.let { lang ->
                b.setPreferredTextLanguages(*TrackPrefs.preferring(lang, trackPrefs.textOrder()).toTypedArray())
            }
            if (audioLang != null) {
                b.setPreferredAudioLanguages(*TrackPrefs.preferring(audioLang, trackPrefs.audioOrder()).toTypedArray())
            }
            handler.postDelayed(subtitleTimeout, 15_000)
            reloadSubtitle(idx, media.buildUpon().setSubtitleConfigurations(listOf(config)).build(), pos, b.build())
            closeOptions()
        }
    }

    private fun cancelSubtitleWork() {
        handler.removeCallbacks(subtitleTimeout)
        attaching = null
        subtitleFetchJob?.cancel()
        subtitleSearchJob?.cancel()
        externalSubtitlesLoading = false
    }

    private fun reloadSubtitle(index: Int, media: MediaItem, position: Long, parameters: TrackSelectionParameters) {
        val playing = player.playWhenReady
        val speed = player.playbackParameters
        replacingSubtitle = true
        try {
            player.trackSelectionParameters = parameters
            SubtitleAttachment.reload(index, media, position, player::addMediaItem, player::removeMediaItem, player::seekTo)
            player.playbackParameters = speed
            player.playWhenReady = playing
            player.prepare()
        } finally {
            replacingSubtitle = false
        }
    }

    private fun confirmSubtitle(tracks: Tracks) {
        val pending = attaching ?: return
        if (replacingSubtitle || currentItem() !== pending.item) return
        for (group in tracks.groups) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                when (SubtitleAttachment.action(pending.id, format.id, group.isTrackSelected(i),
                    player.playbackState == Player.STATE_READY)) {
                    SubtitleAttachment.Action.WAIT -> continue
                    SubtitleAttachment.Action.SELECT -> {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, i))
                            .build()
                    }
                    SubtitleAttachment.Action.CONFIRM -> {
                        handler.removeCallbacks(subtitleTimeout)
                        attaching = null
                        AppLog.i("Subtitles", "External track selected (${format.language})")
                    }
                }
                return
            }
        }
    }

    private fun restoreSubtitle(reason: String): Boolean {
        val pending = attaching ?: return false
        attaching = null
        handler.removeCallbacks(subtitleTimeout)
        if (currentItem() !== pending.item || player.currentMediaItemIndex != pending.index) return false
        activeExternalSubtitle = pending.previous
        activeSubtitleConfig = pending.config
        subtitlesDisabled = C.TRACK_TYPE_TEXT in pending.parameters.disabledTrackTypes
        AppLog.w("Subtitles", "Restoring previous track ($reason)")
        val position = player.currentPosition.takeIf { it > 0 } ?: pending.position
        reloadSubtitle(pending.index, pending.media, position, pending.parameters)
        showOverlay("Couldn’t play that subtitle. Restored the previous track.")
        return true
    }

    private fun toggleStats() {
        statsOn = !statsOn
        statsOnThisSession = statsOn
        handler.removeCallbacks(statsTick)
        if (statsOn) {
            statsView.visibility = View.VISIBLE
            handler.post(statsTick)
        } else {
            statsView.visibility = View.GONE
            statsBadges.visibility = View.GONE
        }
    }

    private fun updateStats() {
        val item = currentItem()
        val external = item != null && item.externalUrls > hostAttempt
        val url = item?.let { (if (req.live && liveUrls.isNotEmpty()) liveUrls else urlsFor(it)).getOrNull(hostAttempt) }
        val snap = StatsLines.Snapshot(
            video = player.videoFormat, audio = player.audioFormat,
            videoDecoder = videoDecoder?.let { "$it (${kindWord(decoderKind(it))})" },
            audioDecoder = audioDecoder?.let { "$it (${kindWord(decoderKind(it))})" },
            networkBps = if (::bandwidth.isInitialized) bandwidth.bitrateEstimate else 0,
            bufferAheadMs = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0),
            droppedFrames = droppedFrames,
            source = StatsLines.sourceName(external, item?.sourceLabel),
            // The host only: links can carry account keys. A file on this device has none.
            host = url?.takeIf { !PlaybackSources.isLocal(it) }?.let { hostOf(it) }?.takeIf { it != "?" },
            state = when (player.playbackState) {
                Player.STATE_BUFFERING -> "buffering"
                Player.STATE_READY -> if (player.isPlaying) "playing" else "paused"
                Player.STATE_ENDED -> "ended"
                else -> "idle"
            },
        )
        statsView.text = StatsLines.build(snap).joinToString("\n")
        statsView.visibility = View.VISIBLE
        statsBadgeNames = StreamBadges.of(player.videoFormat, player.audioFormat)
        statsBadges.visibility = if (statsBadgeNames.isEmpty()) View.GONE else View.VISIBLE
    }

    /** For device tests: what the options panel, the stats overlay and the loading poster are doing. */
    @androidx.annotation.VisibleForTesting internal val optionsShownForTest get() = optionsOpen
    @androidx.annotation.VisibleForTesting internal val audioOptionsForTest get() = audioOptions
    @androidx.annotation.VisibleForTesting internal val backdropShownForTest get() = backdropOn
    @androidx.annotation.VisibleForTesting internal val statsTextForTest: String get() = if (statsView.visibility == View.VISIBLE) statsView.text.toString() else ""

    private fun kindWord(k: DecoderLabel.Kind) = when (k) {
        DecoderLabel.Kind.HARDWARE -> "hardware"
        DecoderLabel.Kind.SOFTWARE -> "software"
        DecoderLabel.Kind.UNKNOWN -> "?"
    }

    private fun showBackdrop(item: PlayItem?) {
        backdropItem = item
        backdropOn = item != null
    }

    // ---------- Channel list overlay ----------

    private fun openChannelOverlay() {
        channelOverlayOpen = true
        channelsView.visibility = View.VISIBLE
        channelsView.requestFocus()
        updatePauseTitle()
    }

    private fun closeChannelOverlay() {
        channelOverlayOpen = false
        channelsView.visibility = View.GONE
        view.requestFocus()
        updatePauseTitle()
    }

    // ---------- Number keys ----------

    private fun digitPressed(d: Int) {
        showOverlay("Channel  ${digits.press(d)}", 1_800)
        handler.removeCallbacks(applyDigits)
        handler.postDelayed(applyDigits, 1_500)
    }

    /** Finds the number in the current list first, then across all channels. */
    private fun jumpToNumber() {
        val num = digits.take() ?: return
        val inList = (req.items as? LazyItems)?.indexOfNumber(num) ?: req.items.indexOfFirst { it.subtitle == num.toString() }
        if (inList >= 0) {
            switchLive(inList)
            return
        }
        // Restricted profiles can't reach a channel by number that they couldn't browse to.
        val access = app.catalog.restrictions(app.session.restrict(app.store.settings))
        val ch = access.findByNumber(app.catalog.channels, num)
        if (ch == null) {
            showOverlay("No channel $num")
            return
        }
        // Switch to that channel's category so Up/Down keep making sense.
        val list = app.catalog.channelsByCat[ch.categoryId].orEmpty().filter { access.allowsCategory(it.categoryId) }.ifEmpty { listOf(ch) }
        val items = Playback.liveItems(list)
        val prevItem = req.items.getOrNull(liveIndex)
        req = req.copy(items = items, index = items.indexOfChannel(ch.id).coerceAtLeast(0))
        // Keep the flip-back target valid in the new list when possible.
        previousLiveIndex = prevItem?.streamId?.toIntOrNull()?.let { items.indexOfChannel(it) }?.takeIf { it >= 0 }
        playLive(req.index)
    }

    // ---------- Keys ----------

    private val NAV_KEYS = setOf(
        PlayerKeys.Key.UP, PlayerKeys.Key.DOWN, PlayerKeys.Key.LEFT, PlayerKeys.Key.RIGHT, PlayerKeys.Key.CENTER,
    )

    // Lint calls super.dispatchKeyEvent "restricted" (a known false alarm for ComponentActivity);
    // overriding it and calling super is how every Activity handles keys.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) noteInput()
        if (sourceTarget != null) {
            return super.dispatchKeyEvent(event)
        }
        if (failing && event.keyCode != KeyEvent.KEYCODE_BACK) {
            // The panel's buttons take the remote while it is up. If focus isn't on one yet (it opened a
            // moment ago, or focus was elsewhere), an arrow or OK puts it there instead of acting behind it.
            if (event.action == KeyEvent.ACTION_DOWN && !chrome.failureFocused && PlayerKeys.keyOf(event.keyCode) in NAV_KEYS) {
                chrome.focusFailure()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (channelOverlayOpen || optionsOpen) {
            // The overlay handles navigation; Back is routed through onBack().
            return super.dispatchKeyEvent(event)
        }
        val key = PlayerKeys.keyOf(event.keyCode)
        // Play/pause keys on some remotes reach the activity with no focused control: they are always ours,
        // the key going up included, so nothing else acts on them.
        val transport = key == PlayerKeys.Key.PLAY || key == PlayerKeys.Key.PAUSE || key == PlayerKeys.Key.PLAY_PAUSE
        if (event.action != KeyEvent.ACTION_DOWN) {
            return if (transport) true else super.dispatchKeyEvent(event)
        }
        val controlsUp = view.isControllerFullyVisible
        // The controls are up but no shown control has focus (Media3 opened them on its own, the focused
        // button went away, or the chrome layer holds focus with no button in it): the arrow or OK press
        // puts focus on Play/Pause instead of going nowhere.
        val chromeEmpty = ::chromeView.isInitialized && chromeView.hasFocus() && !chrome.topBarFocused && !chrome.failureFocused
        if (controlsUp && key in NAV_KEYS && event.repeatCount == 0 && (currentFocus?.isShown != true || chromeEmpty)) {
            showControlsOn(androidx.media3.ui.R.id.exo_play_pause)
            return true
        }
        // Between Media3's buttons and the top bar: two toolkits, so focus is moved across here.
        if (controlsUp && event.repeatCount == 0) {
            when (PlayerKeys.handoff(focusZone(), key, chrome.topBarVisible)) {
                PlayerKeys.Handoff.TO_TOP_BAR -> {
                    if (!chrome.focusTopBar()) AppLog.d("Focus", "Top bar not drawn yet; Up ignored")
                    return true
                }
                PlayerKeys.Handoff.TO_CONTROLS -> {
                    showControlsOn(androidx.media3.ui.R.id.exo_play_pause)
                    return true
                }
                PlayerKeys.Handoff.STAY -> return true
                null -> Unit
            }
        }
        val state = PlayerKeys.State(
            live = req.live,
            controlsVisible = controlsUp,
            timeshift = req.live && timeshift != null,
            behindLive = req.live && timeshift != null && (!player.playWhenReady || tsBehindSec() > TimeshiftMath.AT_LIVE_SEC),
            upNextShown = chrome.upNext != null,
            reminderShown = chrome.reminder != null,
        )
        val handled = when (val action = PlayerKeys.route(state, key, event.repeatCount)) {
            PlayerKeys.Action.PassThrough -> false
            PlayerKeys.Action.Stats -> { toggleStats(); true }
            PlayerKeys.Action.Options -> { view.hideController(); openOptions(); true }
            PlayerKeys.Action.WatchReminder -> { watchReminder(); true }
            PlayerKeys.Action.PlayUpNext -> { upNextPlayNow(); true }
            PlayerKeys.Action.Play -> { player.play(); true }
            PlayerKeys.Action.Pause -> { player.pause(); true }
            PlayerKeys.Action.PlayPause -> {
                player.playWhenReady = !player.playWhenReady
                if (!req.live) showPlaybackHud(if (player.playWhenReady) "Playing" else "Paused")
                true
            }
            PlayerKeys.Action.PlayPauseWithControls -> {
                player.playWhenReady = !player.playWhenReady
                view.showController()
                true
            }
            is PlayerKeys.Action.Seek -> { seekBy(action.forward); true }
            is PlayerKeys.Action.BufferSeek -> { tsSeek(if (action.forward) skipForwardSec else -skipBackSec); true }
            PlayerKeys.Action.NextChannel -> { switchLive(liveIndex + 1); true }
            PlayerKeys.Action.PreviousChannel -> { switchLive(liveIndex - 1); true }
            PlayerKeys.Action.ChannelList -> { openChannelOverlay(); true }
            PlayerKeys.Action.Digit -> { digitPressed(event.keyCode - KeyEvent.KEYCODE_0); true }
            PlayerKeys.Action.Controls -> { showControlsOn(androidx.media3.ui.R.id.exo_play_pause); true }
        }
        if (handled) return true
        return super.dispatchKeyEvent(event)
    }

    /** Where focus is while the controls show, for [PlayerKeys.handoff]. */
    private fun focusZone(): PlayerKeys.Zone {
        if (chrome.topBarFocused && chrome.topBarVisible && chromeView.hasFocus()) return PlayerKeys.Zone.TOP_BAR
        val f = currentFocus ?: return PlayerKeys.Zone.OTHER
        if (f.id == androidx.media3.ui.R.id.exo_progress) return PlayerKeys.Zone.SEEK_BAR
        var v: View? = f
        while (v != null) {
            if (v === view) return PlayerKeys.Zone.CONTROLS
            v = v.parent as? View
        }
        return PlayerKeys.Zone.OTHER
    }

    // ---------- Picture-in-picture (phones) ----------

    private val pipSupported: Boolean
        get() = Build.VERSION.SDK_INT >= 26 && !isTv &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val size = player.videoSize
        val (w, h) = PipRatio.safe(size.width, size.height)
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(w, h))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(player.isPlaying)
        return b.build()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters automatically via setAutoEnterEnabled; older phones need this call.
        if (pipSupported && Build.VERSION.SDK_INT in 26..30 && player.isPlaying) {
            pipParams()?.let { enterPictureInPictureMode(it) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        view.useController = !isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            overlay.visibility = View.GONE
            infoView.visibility = View.GONE
            if (channelOverlayOpen) closeChannelOverlay()
        }
        updatePauseTitle()
    }

    private fun refreshPipParams() {
        if (!pipSupported || Build.VERSION.SDK_INT < 31 || isFinishing || isDestroyed) return
        try {
            pipParams()?.let { setPictureInPictureParams(it) }
        } catch (e: IllegalStateException) {
            AppLog.w("Player", "Couldn't update picture-in-picture", e)
        }
    }

    // ---------- Progress ----------

    private fun saveProgress(finished: Boolean) {
        if (!::player.isInitialized || req.live) return
        val item = currentItem() ?: return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        lastDuration = dur
        record(item, if (finished) dur else player.currentPosition, dur, localDownloadBeingPlayed())
        if (finished) app.sync.afterPlayback()
    }

    private fun record(
        item: PlayItem,
        position: Long,
        duration: Long,
        downloadId: String?,
        attempt: Int = hostAttempt,
    ) {
        if (item.kind != "movie" && item.kind != "episode") return
        val savedSource = when {
            downloadId != null || item.downloadId != null -> null
            item.externalUrls > attempt -> item.sourceChoice
            else -> SavedSource(kind = "iptv", originName = "IPTV", label = "IPTV")
        }
        val entry = WatchEntry(
            key = item.key, kind = item.kind, title = item.title, subtitle = item.subtitle,
            image = item.image, streamId = item.streamId, ext = item.ext, seriesId = item.seriesId,
            position = position, duration = duration, updated = System.currentTimeMillis(),
            source = savedSource,
            playbackStartedAt = playbackStartedAt.getOrPut(item.key) { System.currentTimeMillis() },
        )
        app.store.record(req.profileId, entry)
        // The first time this title reaches its end in this session: it counts as watched everywhere.
        if (entry.finished && finishedKeys.add(item.key)) dev.relay.tv.data.MarkActions.onFinished(req.profileId, item)
        if (entry.finished && downloadId != null && req.downloadAccountId == dev.relay.tv.data.DownloadCenter.accountId()) {
            finishedDownloads += downloadId
        }
        val pid = req.profileId
        val ctx = applicationContext
        app.appScope.launch(Dispatchers.IO) { WatchNext.update(ctx, pid, entry) }
    }

    private val finishedKeys = HashSet<String>()
    private val finishedDownloads = HashSet<String>()
    private var playingDownloadId: String? = null

    private fun localDownloadBeingPlayed(): String? {
        val item = currentItem() ?: return null
        val uri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        return item.downloadId.takeIf { uri != null && uri == item.urls.firstOrNull() }
    }

    private fun hostOf(url: String?): String = url?.let { android.net.Uri.parse(it).host } ?: "?"

    private fun showOverlay(text: String, ms: Long = 3_000) {
        overlay.text = text
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        handler.postDelayed(hideOverlay, ms)
    }

    override fun onResume() {
        super.onResume()
        refreshPipParams()
    }

    override fun onStart() {
        super.onStart()
        dev.relay.tv.data.DownloadGate.enterPlayer()
        val blockedByPrompt = failing ||
            (::stillWatching.isInitialized && stillWatching.asking) ||
            (::limits.isInitialized && limits.reached)
        if (blockedByPrompt) return
        if (stoppedInBackground) {
            // Came back after leaving the app: resume live, with a fresh pause buffer.
            stoppedInBackground = false
            playLive(liveIndex)
        } else if (::player.isInitialized) {
            if (req.live) {
                player.play()
            } else {
                resumeVodAfterStop?.let { player.playWhenReady = it }
                resumeVodAfterStop = null
            }
        }
    }

    override fun onStop() {
        super.onStop()
        dev.relay.tv.data.DownloadGate.leavePlayer(applicationContext)
        handler.removeCallbacks(retryLiveRunnable)
        handler.removeCallbacks(clearLiveRetries)
        if (::limits.isInitialized) {
            limits.flush()
            limits.pause()
        }
        if (::player.isInitialized) {
            if (!finishedOnLeave) saveProgress(finished = false)
            if (!req.live) resumeVodAfterStop = player.playWhenReady
            player.pause()
            val screenOn = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
            val keepPipPlaying = isInPictureInPictureMode && screenOn
            // Don't keep recording (or holding a live connection) while Relay is in the background or the screen is off.
            if (req.live && !keepPipPlaying) {
                stoppedInBackground = true
                player.stop()
                stopTimeshift()
            }
        }
    }

    /** Another screen's "Play on TV" is about to start something here: keep this one's place, then close. */
    fun finishForHandover() {
        if (isFinishing) return
        AppLog.i("Player", "Closing for Play on TV")
        saveProgress(finished = false)
        finish()
    }

    internal fun onProviderAccountChanged() {
        if (::req.isInitialized && req.downloadAccountId != null &&
            req.downloadAccountId != dev.relay.tv.data.DownloadCenter.accountId()) {
            if (::player.isInitialized) player.stop()
            finish()
        }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        // Progress and kids viewing time are sent to the other screens now, not every few seconds.
        app.sync.afterPlayback()
        handler.removeCallbacksAndMessages(null)
        stopTimeshift()
        subtitleSearchJob?.cancel()
        subtitleFetchJob?.cancel()
        runCatching { cacheDir.resolve("subs").deleteRecursively() }
        if (::frameRate.isInitialized) frameRate.restore()
        // A player that never drew a picture: say whether the viewer left or Android closed it, and how far it got.
        if (openedAt > 0 && !firstFrameSeen && ::player.isInitialized) {
            AppLog.i(
                "Player",
                "Closed before the first picture after ${SystemClock.elapsedRealtime() - openedAt} ms " +
                    "(${if (isFinishing) "left" else "system"}; state ${player.playbackState}; " +
                    "error ${player.playerError?.errorCodeName ?: "none"})",
            )
        }
        if (::player.isInitialized) {
            player.removeListener(listener)
            player.release()
            // The released buffer (up to the byte cap) and decoders are garbage now; collect them before Home
            // draws its pictures again, so the process shrinks instead of peaking (Android closed Relay there).
            Runtime.getRuntime().gc()
            AppLog.i("Player", "Closed; ${AppLog.memoryNow()}")
        }
        val isKidsProfile = ::req.isInitialized && app.store.profiles.firstOrNull { it.id == req.profileId }?.kids != false
        if (::req.isInitialized && !isKidsProfile && app.store.settings.downloadDeleteWatched && req.downloadAccountId != null &&
            req.downloadAccountId == dev.relay.tv.data.DownloadCenter.accountId()) {
            finishedDownloads.forEach(dev.relay.tv.data.DownloadCenter::removeId)
        }
        // Let the play list go, unless a newer request (Play on TV, a reminder) is already waiting.
        if (isFinishing && openedWith != null && app.pendingPlay === openedWith) app.pendingPlay = null
        openedWith = null
        super.onDestroy()
    }

    companion object {
        /** Stats for nerds stays on for the rest of the session once turned on. */
        @Volatile var statsOnThisSession = false

        /** The player on screen, if any (for "Play on TV" handing over to this screen). Main thread. */
        var current: java.lang.ref.WeakReference<PlayerActivity>? = null
            private set


        /** A live channel counts as watched after this long. */
        private const val LIVE_WATCH_AFTER_MS = 5_000L
    }
}
