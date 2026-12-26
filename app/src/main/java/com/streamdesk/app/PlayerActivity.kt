package com.streamdesk.app

import android.annotation.SuppressLint
import androidx.activity.result.contract.ActivityResultContracts
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.Manifest
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.View
import android.widget.Toast
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.remember
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.rtmp.RtmpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class Status(val text: String, val isError: Boolean = false)

private data class Stats(
    val format: String = "–",
    val resolution: String = "–",
    val codec: String = "–",
    val bitrate: String = "–",
    val buffer: String = "–",
    val dropped: String = "–",
    val latency: String = "–",
)

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    // The player keeps its controls left to right in every language
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(newBase.withAppDirection(rtlAllowed = false))

    private lateinit var store: ChannelStore
    private lateinit var player: ExoPlayer
    private lateinit var http: DefaultHttpDataSource.Factory
    private lateinit var mediaSources: DefaultMediaSourceFactory
    private var playerView: PlayerView? = null   // the phone's picture with its controls (for the full-screen button)
    private val handler = Handler(Looper.getMainLooper())

    private var queue: List<Channel> = emptyList()
    private var index = 0
    private var requestedFormat = StreamFormat.Auto
    private var detectedFormat = StreamFormat.Auto
    private var tryingFormat = StreamFormat.Auto
    private var retries = 0
    private var busyRetries = 0
    private var slowStarts = 0   // times this channel didn't start within START_TIMEOUT_MS
    private val startTimeout = Runnable { onSlowStart() }
    private var streamOpen = false   // a stream is open (or opening) with the provider
    private var clientAttempt = 0   // index into CLIENT_USER_AGENTS for channels without their own
    private var reachedReady = false
    private var droppedFrames = 0
    private var pausedByStop = false
    // Off the screen, a live stream that stops playing (paused, the screen locked, a call) still holds the account's
    // one screen while its connection stays open: after IDLE_CLOSE_MS it is closed, and opened again on return
    private val idleHandler = Handler(Looper.getMainLooper())
    private val closeIdle = Runnable {
        if (player.isPlaying || !streamOpen || !liveLike()) return@Runnable
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            // A TV box whose TV was switched off: Android pauses the sound, but the player stays "on screen" for days
            if (!isTv || player.playWhenReady) return@Runnable
            AppLog.i("player", "  paused for ${IDLE_CLOSE_MS / 1000}s on the TV: closing the stream so the account's screen is free")
            handler.removeCallbacksAndMessages(null)
            player.stop()
            streamOpen = false
            status = Status("Paused. Press OK to keep watching.")
            return@Runnable
        }
        AppLog.i("player", "  not playing for ${IDLE_CLOSE_MS / 1000}s off the screen: closing the stream so the account's screen is free")
        player.stop()
        streamOpen = false
        closedInBackground = true
        pausedByStop = true
        stopService(Intent(this, PlaybackService::class.java))
    }

    /** Starts (again) the wait before a stream that isn't playing is closed: off the screen, or paused on a TV. */
    private fun watchIdle() {
        idleHandler.removeCallbacks(closeIdle)
        if (player.isPlaying || castTarget != null) return
        val onScreen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (!onScreen || (isTv && !player.playWhenReady)) idleHandler.postDelayed(closeIdle, IDLE_CLOSE_MS)
    }

    /** TV: Android paused the channel (the TV was off, another app took the sound) and nothing starts it again by itself. */
    private fun pausedOnTv() = isTv && castTarget == null && !player.playWhenReady

    /** TV: carries on after a pause. Live TV is opened again, at what's on now; a movie goes on where it was. */
    private fun resumeOnTv() {
        AppLog.i("tap", "Keep watching after a pause")
        if (liveLike() || !streamOpen) play(index) else player.play()
    }

    private var videoOffInBackground = false   // the sound plays on in the background, so the picture was switched off
    private var closedInBackground = false   // a live stream was closed (not just paused) when the app left the screen

    // Compose state
    private var current by mutableStateOf<Channel?>(null)
    private var status by mutableStateOf<Status?>(null)
    private var stats by mutableStateOf(Stats())
    private var isLive by mutableStateOf(false)
    private var inPip by mutableStateOf(false)
    private var controlsVisible by mutableStateOf(true)
    private var showStats by mutableStateOf(false)
    private val isTv by lazy { isTelevision() }
    private var listOpen by mutableStateOf(false)   // TV: the channel list opened with OK

    // Phone: the TV this phone is currently controlling ("Play on TV"), and the code it was paired with
    private var castTarget by mutableStateOf<TvDevice?>(null)
    private var castCode = ""
    private var showTvPicker by mutableStateOf(false)
    private var banner by mutableStateOf<String?>(null)   // "12 · channel name", shown briefly after switching channel
    private var guideBanner by mutableStateOf<GuideBannerInfo?>(null)   // TV: the bar along the bottom with the channel and its guide
    private val bannerHandler = Handler(Looper.getMainLooper())
    private val hideBanner = Runnable { banner = null; guideBanner = null }
    private val typedNumber = NumberEntry()
    private val goToTypedNumber = Runnable { commitTypedNumber() }
    private var hasQualities by mutableStateOf(false)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.i("player", "Player screen opened")
        // The screen stays on for as long as the player is open, whatever the phone's screen timeout is
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = ChannelStore.get(this)

        http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(VLC_USER_AGENT)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        mediaSources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http))

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)   // keeps the CPU and Wi-Fi awake while a stream plays with the screen off
            .build()
        // Always start on the best picture the stream and this phone's decoder offer, not whatever the connection speed suggests
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setForceHighestSupportedBitrate(true)
            .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, false)
            .build()
        player.addListener(playerListener)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                AppLog.i("player", "  video decoder: $decoderName")
            }

            override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
                AppLog.e("player", "  video decoder problem", videoCodecError)
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                this@PlayerActivity.droppedFrames += droppedFrames
            }
        })

        // Every error the player ends up showing is written down for the problem report
        lifecycleScope.launch {
            snapshotFlow { status }.collect { s ->
                if (s?.isError == true) {
                    Watch.done(WATCH_KEY)   // the error itself is the problem written down
                    Problems.record(this@PlayerActivity, "playback", "${current?.displayName() ?: "?"}: ${s.text}")
                }
            }
        }
        if (!isTv) {
            // The Stop button on the "playing in the background" notification
            lifecycleScope.launch { BackgroundAudio.stopRequests.collect { finish() } }
            if (Build.VERSION.SDK_INT >= 33 && BackgroundAudio.enabled(this) &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (isTv) {   // commands from a phone paired with this TV
            lifecycleScope.launch {
                LinkBus.commands.collect { action ->
                    when (action) {
                        "next" -> zap(1)
                        "prev" -> zap(-1)
                        "stop" -> finish()
                    }
                }
            }
        }

        if (isTv) lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { tellAboutUpdates() } }

        // Record when the phone turns its screen off, so a black screen can be told apart from a stopped video
        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        goFullscreen()
        addOnPictureInPictureModeChangedListener {
            inPip = it.isInPictureInPictureMode
            // The small window was swiped away (it left picture-in-picture without coming back on screen): stop, as Back does
            if (!it.isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                AppLog.i("player", "  the small window was closed")
                finish()
            }
        }
        setContent { StreamDeskTheme(isTv = isTv, alwaysDark = true) { PlayerScreen() } }   // video is watched on black, in any theme

        if (!loadFromIntent(intent)) {
            finish()
            return
        }
        // Runs for as long as the player is open, also in the background while only the sound plays,
        // so a stream that freezes with the screen off still reconnects
        lifecycleScope.launch {
            var seconds = 0
            var bufferingFor = 0
            var quietAliveAt = -QUIET_ALIVE_SECONDS
            while (true) {
                val onScreen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isInPictureInPictureMode
                if (onScreen) updateStats()
                val watched = onScreen || videoOffInBackground   // on screen, or its sound playing in the background
                // (paused while it was still loading isn't frozen: reconnecting would start it again by itself)
                bufferingFor = if (watched && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING && castTarget == null) bufferingFor + 1 else 0
                if (bufferingFor >= STALL_SECONDS && reachedReady && liveLike()) {
                    bufferingFor = 0
                    reconnectLive("frozen for $STALL_SECONDS s")
                }
                // A line every 30 s while playing: if the picture goes black, the log shows whether playback was still running.
                // While paused or stopped, one line every 10 minutes, so a long pause doesn't push the rest out of the log.
                if (++seconds % 30 == 0 && (player.isPlaying || seconds - quietAliveAt >= QUIET_ALIVE_SECONDS)) {
                    if (!player.isPlaying) quietAliveAt = seconds
                    AppLog.i("player", "  alive ${seconds}s: ${stateName(player.playbackState)}, playing=${player.isPlaying}, buffer ${stats.buffer}, dropped ${stats.dropped}")
                }
                delay(1000)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Only a new channel replaces what the player holds; the "Playing" notification just brings it back
        if (loadFromIntent(intent)) setIntent(intent)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppLog.i("player", "  phone screen turned OFF (screen timeout, power button or lock)")
        }
    }

    private fun stateName(state: Int) = when (state) {
        Player.STATE_IDLE -> "idle"
        Player.STATE_BUFFERING -> "buffering"
        Player.STATE_READY -> "ready"
        Player.STATE_ENDED -> "ended"
        else -> "state $state"
    }

    override fun onPause() {
        super.onPause()
        if (lockedSideways != null) turnWatcher.disable()
    }

    override fun onResume() {
        super.onResume()
        if (lockedSideways != null && turnWatcher.canDetectOrientation()) turnWatcher.enable()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        AppLog.i("player", "  screen-on flag set: ${window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0}")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) AppLog.i("player", "  window lost focus (a popup, notification shade or another app is on top)")
    }

    override fun onStart() {
        super.onStart()
        idleHandler.removeCallbacks(closeIdle)
        if (videoOffInBackground) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
            videoOffInBackground = false
        }
        if (pausedByStop) AppLog.i("player", "  app is back on screen; resuming")
        if (pausedByStop || (player.playWhenReady && status?.isError != true)) current?.let { startBackgroundService(it.displayName()) }
        if (pausedByStop && closedInBackground) load() else if (pausedByStop) player.play()
        closedInBackground = false
        pausedByStop = false
        if (!player.playWhenReady) watchIdle()   // still paused: on a TV it closes after a while here too
    }

    override fun onStop() {
        super.onStop()
        AppLog.i("player", "  app left the screen (playing=${player.isPlaying}, picture-in-picture=$isInPictureInPictureMode)")
        if (isInPictureInPictureMode) return   // the small window keeps playing
        // "Playing" also covers a stream that is starting, buffering or about to reconnect: it would otherwise
        // carry on in the background unseen, using the account's one screen
        val active = castTarget == null && player.playWhenReady && status?.isError != true
        if (!active) {
            // Nothing is playing (paused, failed, or on the TV): no background sound and no "Playing" notice
            handler.removeCallbacksAndMessages(null)
            stopService(Intent(this, PlaybackService::class.java))
            // Already paused when leaving: no pause follows to start the wait, so start it here
            if (castTarget == null && !player.playWhenReady && status?.isError != true) watchIdle()
            return
        }
        if (!isTv && BackgroundAudio.enabled(this)) {
            // The sound goes on; the picture isn't needed while nothing is looking at it
            AppLog.i("player", "  the sound keeps playing in the background")
            if (!player.isPlaying) idleHandler.postDelayed(closeIdle, IDLE_CLOSE_MS)
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            videoOffInBackground = true
            return
        }
        stopService(Intent(this, PlaybackService::class.java))
        handler.removeCallbacksAndMessages(null)
        if (liveLike()) {
            // A paused live stream still holds its connection, and so uses up one of the account's screens
            AppLog.i("player", "  closing the live stream because the app is in the background")
            player.stop()
            streamOpen = false
            closedInBackground = true
        } else {
            AppLog.i("player", "  pausing because the app is in the background")
            player.pause()
        }
        pausedByStop = true
    }

    // Opened straight into the player (sent from the phone, or Android had closed the app's home screen):
    // leaving it should land on the app's channels, not on the TV's own home screen
    override fun finish() {
        if (isTv && isTaskRoot) {
            AppLog.i("player", "  back to the channels")
            runCatching { startActivity(Intent(this, MainActivity::class.java)) }
        }
        super.finish()
    }

    override fun onDestroy() {
        // Gave up waiting: closed the player while the channel still showed nothing
        if (Watch.isWatching(WATCH_KEY)) {
            Watch.done(WATCH_KEY)
            val waited = (System.currentTimeMillis() - watchStartedAt) / 1000
            if (waited >= 6) Problems.record(this, "no response", "Closed the player after $waited s: \"${current?.displayName() ?: "?"}\" never started")
        }
        if (isTv) NowPlaying.clear()
        handler.removeCallbacksAndMessages(null)
        idleHandler.removeCallbacksAndMessages(null)
        bannerHandler.removeCallbacksAndMessages(null)
        typedNumber.clear()
        runCatching { unregisterReceiver(screenReceiver) }
        stopService(Intent(this, PlaybackService::class.java))
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters PiP on its own via setAutoEnterEnabled
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && player.isPlaying && PlayerPrefs.pipOnLeave(this)) enterPip()
    }

    // ---------- loading ----------

    private fun loadFromIntent(intent: Intent): Boolean {
        val passed = intent.getStringArrayListExtra(EXTRA_QUEUE)?.map { Channel.fromJson(JSONObject(it)) }
        val start: Int
        queue = when {
            !passed.isNullOrEmpty() -> {
                start = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(passed.indices)
                passed
            }
            intent.action == Intent.ACTION_VIEW && intent.data != null -> {
                start = 0
                listOf(channelFor(intent.data.toString()))
            }
            intent.action == Intent.ACTION_SEND -> {
                val link = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { LINK.find(it)?.value } ?: return false
                start = 0
                listOf(channelFor(link))
            }
            else -> return false
        }
        requestedFormat = StreamFormat.entries.getOrElse(intent.getIntExtra(EXTRA_FORMAT, 0)) { StreamFormat.Auto }
        play(start)
        if (isTv) showBanner()
        return true
    }

    private fun channelFor(url: String) = store.find(url) ?: Channel(url, nameFromUrl(url))

    private var watchStartedAt = 0L

    private fun play(i: Int) {
        val previous = current
        index = i
        val ch = queue[i]
        // Nothing on screen 20 s after a tap or CH +/− is written down as a problem, with the log of those moments
        if (castTarget == null) {
            watchStartedAt = System.currentTimeMillis()
            val what = if (previous == null) "Open \"${ch.displayName()}\"" else if (previous.url == ch.url) "Try \"${ch.displayName()}\" again" else "Switch from \"${previous.displayName()}\" to \"${ch.displayName()}\""
            Watch.start(this, WATCH_KEY, what, WATCH_MS)
        }
        if (isTv) NowPlaying.set(queue, i)
        startBackgroundService(ch.displayName())
        current = ch
        retries = 0
        busyRetries = 0
        slowStarts = 0
        clientAttempt = 0
        reachedReady = false
        droppedFrames = 0
        isLive = false
        // A quality chosen by hand on the previous channel doesn't carry over: every channel opens on its best
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
        detectedFormat = detectFormat(ch.url)
        tryingFormat = if (requestedFormat != StreamFormat.Auto) requestedFormat else detectedFormat
        store.markPlayed(ch)
        AppLog.i("player", "Open \"${ch.name}\": ${ch.url}")
        // Switching channel: close the old stream first, and give the provider a moment to count it as closed.
        // A one-screen account otherwise sees two streams at once and refuses the new one (HTTP 458).
        // Pressing CH+ several times quickly only opens the channel you stop on.
        handler.removeCallbacksAndMessages(null)
        if (streamOpen) {
            player.stop()
            streamOpen = false
            status = Status("Switching…")
            handler.postDelayed({ load() }, SWITCH_GAP_MS)
        } else {
            load()
        }
    }

    /** Phone: lets the sound go on with the screen off. Started while the app is on screen, which Android requires. */
    private fun startBackgroundService(title: String) {
        if (isTv || castTarget != null || !BackgroundAudio.enabled(this)) return
        runCatching { ContextCompat.startForegroundService(this, PlaybackService.intent(this, title)) }
            .onFailure { AppLog.e("player", "Couldn't start the service that keeps the sound on", it) }
    }

    private fun load() {
        val ch = queue[index]
        handler.removeCallbacksAndMessages(null)
        val scheme = Uri.parse(ch.url).scheme?.lowercase().orEmpty()
        if (scheme in UNSUPPORTED_SCHEMES) {
            player.stop()
            status = Status("${scheme.uppercase()} links aren't supported yet. Re-stream it as HLS or RTSP, or open it in VLC.", isError = true)
            return
        }
        http.setUserAgent(ch.userAgent.ifBlank { CLIENT_USER_AGENTS[clientAttempt] })
        http.setDefaultRequestProperties(if (ch.referrer.isBlank()) emptyMap() else mapOf("Referer" to ch.referrer))

        status = Status("Connecting…")
        streamOpen = true
        handler.postDelayed(startTimeout, START_TIMEOUT_MS)
        AppLog.i("player", "  loading as ${tryingFormat.label} with ${agentName(ch.userAgent.ifBlank { CLIENT_USER_AGENTS[clientAttempt] })}")
        player.setMediaSource(buildSource(ch, tryingFormat))
        player.prepare()
        player.play()
    }

    private fun buildSource(ch: Channel, format: StreamFormat): MediaSource {
        val uri = Uri.parse(ch.url)
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(ch.name).build())
            .setMimeType(
                when (format) {
                    StreamFormat.Hls -> MimeTypes.APPLICATION_M3U8
                    StreamFormat.Dash -> MimeTypes.APPLICATION_MPD
                    else -> null
                }
            )
            .build()
        return when (uri.scheme?.lowercase()) {
            "rtmp" -> ProgressiveMediaSource.Factory(RtmpDataSource.Factory()).createMediaSource(item)
            "rtsp" -> RtspMediaSource.Factory().createMediaSource(item)
            else ->
                if (format == StreamFormat.Direct) ProgressiveMediaSource.Factory(DefaultDataSource.Factory(this, http)).createMediaSource(item)
                else mediaSources.createMediaSource(item)
        }
    }

    private fun zap(delta: Int) {
        if (queue.size < 2) {
            // CH +/− with nothing to move to: say so instead of doing nothing
            AppLog.i("tap", "CH ${if (delta > 0) "+" else "−"} with only one channel in the list")
            android.widget.Toast.makeText(this, "There's only one channel in this list.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val tv = castTarget
        if (tv != null) {
            // The TV changes channel; this phone only follows along so "Play here" starts on the same one
            index = (index + delta + queue.size) % queue.size
            current = queue[index]
            sendToTv(tv, if (delta > 0) "next" else "prev")
            return
        }
        play((index + delta + queue.size) % queue.size)
        showBanner()
    }

    private fun sendToTv(tv: TvDevice, action: String) {
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { LinkClient.command(tv, castCode, action) } }
                .onFailure { Toast.makeText(this@PlayerActivity, it.message ?: "Couldn't reach the TV.", Toast.LENGTH_LONG).show() }
        }
    }

    /** "Play here": the TV stops and says which channel it was on (it may have changed with its own remote). */
    private fun takeBack(tv: TvDevice) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { LinkClient.takeOver(tv, castCode) } }
            castTarget = null
            result.onSuccess { (q, i) ->
                queue = q
                play(i)
            }.onFailure {
                sendToTv(tv, "stop")
                play(index)
            }
        }
    }

    private fun playOnTv(tv: TvDevice, code: String) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { LinkClient.play(tv, code, queue, index) } }
            result.onSuccess {
                LinkPrefs.save(this@PlayerActivity, tv.host, code)
                castTarget = tv
                castCode = code
                stopService(Intent(this@PlayerActivity, PlaybackService::class.java))
                // Stop, don't pause: a paused stream keeps its connection to the provider, which counts as a second screen
                handler.removeCallbacksAndMessages(null)
                player.stop()
            }.onFailure { Toast.makeText(this@PlayerActivity, it.message ?: "Couldn't reach the TV.", Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * TV: a box often goes straight to a channel and stays there for days, so the new-version page on the channels screen
     * is never seen. Says so over the picture, at most once a day; Back then shows how to get it.
     */
    private suspend fun tellAboutUpdates() {
        delay(UPDATE_FIRST_LOOK_MS)
        var found: UpdateInfo? = null
        var nextCheck = 0L
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (player.isPlaying && now >= nextCheck) {
                val result = runCatching { Updates.check(this) }
                found = result.getOrNull()
                nextCheck = now + if (result.isSuccess) Updates.LOOK_AGAIN_MS else Updates.RECHECK_MS
            }
            val info = found
            if (info != null && player.isPlaying && status == null && banner == null && !listOpen && Updates.shouldTell(info)) {
                Updates.told(info)
                AppLog.i("update", "Livio ${info.name} is ready: said so over the picture")
                banner = "Livio ${info.name} is ready. Press Back to see how to get it."
                bannerHandler.removeCallbacks(hideBanner)
                bannerHandler.postDelayed(hideBanner, UPDATE_NOTICE_MS)
            }
            delay(60_000)
        }
    }

    /** A number key on the remote: wait a moment for more digits (or OK), then go to that channel. */
    private fun typeNumber(digit: Int) {
        typedNumber.press(digit)
        guideBanner = null
        banner = "Channel ${typedNumber.text}_"
        bannerHandler.removeCallbacks(hideBanner)
        bannerHandler.removeCallbacks(goToTypedNumber)
        bannerHandler.postDelayed(goToTypedNumber, 1500)
    }

    private fun commitTypedNumber() {
        bannerHandler.removeCallbacks(goToTypedNumber)
        val n = typedNumber.take() ?: return
        if (n in 1..queue.size) {
            if (n - 1 != index) play(n - 1)
            showBanner()
        } else {
            banner = "No channel $n (1–${queue.size})"
            bannerHandler.removeCallbacks(hideBanner)
            bannerHandler.postDelayed(hideBanner, 2500)
        }
    }

    private fun showBanner() {
        val ch = queue[index]
        // The guide in the banner: what's on now and next (fetched now if this channel's isn't known yet)
        store.sources.value.firstOrNull { it.url == ch.source }?.xtream?.let { NowOn.want(ch.url, it) }
        val air = NowNext.of(NowOn.guides.value[ch.url], System.currentTimeMillis() / 1000)
        if (isTv) {
            banner = null
            guideBanner = GuideBannerInfo(ch, index + 1, queue.size, air)
        } else {
            banner = listOfNotNull(
                "${index + 1} / ${queue.size}  ·  ${ch.displayName()}",
                air?.now,
                air?.next?.let { "Next: $it" },
            ).joinToString("\n")
        }
        bannerHandler.removeCallbacks(hideBanner)
        bannerHandler.postDelayed(hideBanner, if (isTv) 4000 else 2500)
    }

    // TV remote: up/down change channel, OK opens the channel list (or retries after an error), Menu opens quality or stream info.
    // Overriding here (not onKeyDown) catches the keys before any view does; lint's restriction is meant for library authors.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {   // Esc on a keyboard goes back, like the Back key
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onBackPressedDispatcher.onBackPressed()
            return true
        }
        if (isTv && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            AppLog.i("keys", "Remote key: ${KeyEvent.keyCodeToString(event.keyCode)}")   // to see which keys a TV's remote passes on
        }
        if (isTv && !listOpen && event.action == KeyEvent.ACTION_DOWN) {
            val digit = NumberKeys.digit(event.keyCode)
            if (digit != null && queue.size > 1 && castTarget == null) {
                if (event.repeatCount == 0) typeNumber(digit)
                return true
            }
            val action = TvKeys.map(event.keyCode)
            if (action == TvAction.Select && typedNumber.text.isNotEmpty()) {
                if (event.repeatCount == 0) commitTypedNumber()
                return true
            }
            if (action != null) {
                if (event.repeatCount == 0) when (action) {
                    TvAction.ChannelUp -> zap(1)
                    TvAction.ChannelDown -> zap(-1)
                    TvAction.Select -> if (status?.isError == true) play(index) else if (pausedOnTv()) resumeOnTv() else if (queue.size > 1) listOpen = true else showBanner()
                    TvAction.Menu -> if (hasQualities) showQualityPicker() else showStats = !showStats
                    TvAction.ShowInfo -> showBanner()
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // Channel up/down keys, as on a Bluetooth remote or keyboard
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { zap(1); true }
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { zap(-1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    // ---------- errors & reconnect ----------

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val why = when (reason) {
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "you"
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "another app took the audio"
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "headphones or Bluetooth disconnected"
                Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "a remote control"
                else -> "reason $reason"
            }
            AppLog.i("player", "  ${if (playWhenReady) "play" else "pause"} requested by $why")
            if (!playWhenReady) watchIdle()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            watchIdle()
        }

        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            if (reason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) AppLog.i("player", "  sound held back by Android (reason $reason)")
        }

        override fun onPlaybackStateChanged(state: Int) {
            AppLog.i("player", "  ${stateName(state)} at ${player.currentPosition / 1000}s")
            when (state) {
                Player.STATE_READY -> {
                    if (!reachedReady) {
                        val v = player.videoFormat
                        AppLog.i("player", "  playing: ${v?.width ?: 0}×${v?.height ?: 0} ${v?.sampleMimeType ?: "no video"}, live=${player.isCurrentMediaItemLive}")
                    }
                    status = null
                    retries = 0
                    reachedReady = true
                    Watch.done(WATCH_KEY)
                    handler.removeCallbacks(startTimeout)
                }
                Player.STATE_ENDED -> if (liveLike()) reconnectLive("the stream ended") else status = Status("Finished playing.")
                else -> Unit
            }
            isLive = liveLike()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            runCatching { setPictureInPictureParams(pipParams()) }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            hasQualities = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.length > 1 }
            val sizes = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it) } }
                .filter { it.height > 0 }.map { "${it.width}×${it.height}" }.distinct()
            if (sizes.isNotEmpty()) AppLog.i("player", "  video quality available: ${sizes.joinToString(", ")}")
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    private fun handleError(e: PlaybackException) {
        val code = e.errorCode
        AppLog.e("player", "  ${e.errorCodeName}" + (httpErrorCode(e)?.let { " (HTTP $it)" } ?: ""), e.cause ?: e)

        // Live stream moved past our position: jump back to the live edge
        if (code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }

        // The link has no telling extension: try it as HLS, then DASH
        if (requestedFormat == StreamFormat.Auto && detectedFormat == StreamFormat.Auto && code in PARSING_ERRORS && tryingFormat != StreamFormat.Dash) {
            tryingFormat = if (tryingFormat == StreamFormat.Hls) StreamFormat.Dash else StreamFormat.Hls
            AppLog.i("player", "  not a direct file; trying as ${tryingFormat.label}")
            load()
            return
        }

        // The server refused this client: try again under another common player's name
        val httpCode = httpErrorCode(e)
        if (httpCode in REFUSED_CODES && queue[index].userAgent.isBlank() && clientAttempt < CLIENT_USER_AGENTS.lastIndex) {
            clientAttempt++
            AppLog.i("player", "  server refused the client; retrying as ${agentName(CLIENT_USER_AGENTS[clientAttempt])}")
            load()
            return
        }

        // The account's screen limit: another screen may still be closing its stream, which takes a few seconds
        if (httpCode in ACCOUNT_BUSY_CODES && busyRetries < BUSY_MAX_RETRIES) {
            busyRetries++
            AppLog.i("player", "  account busy (HTTP $httpCode); trying again ($busyRetries of $BUSY_MAX_RETRIES)")
            if (busyRetries == 1) Watch.done(WATCH_KEY)   // the reason is known: not a channel that doesn't answer
            status = Status(
                if (busyRetries <= 2) "Your account is in use on another screen. Waiting for it to be free…"
                else "Your account is being watched on another screen (a TV or another phone). Still waiting… (${busyRetries * BUSY_RETRY_MS / 1000} s)"
            )
            player.stop()
            handler.postDelayed({ load() }, if (busyRetries == 1) SWITCH_GAP_MS * 2 else BUSY_RETRY_MS)
            return
        }

        // A stream that was playing dropped: reconnect with backoff. Live TV gets many more tries than a movie.
        val live = liveLike()
        if (reachedReady && live && (code in NETWORK_ERRORS || code in PARSING_ERRORS)) {
            reconnectLive(e.errorCodeName)
            return
        }
        if (reachedReady && code in NETWORK_ERRORS && retries < MAX_RETRIES) {
            retries++
            AppLog.i("player", "  connection lost; reconnecting ($retries of $MAX_RETRIES)")
            status = Status("Connection lost. Reconnecting ($retries of $MAX_RETRIES)…")
            handler.postDelayed({ player.prepare() }, Recovery.delayMs(retries))
            return
        }

        status = Status(explain(e), isError = true)
    }

    /**
     * The channel connected but no picture came within START_TIMEOUT_MS. Some providers keep a refused connection open
     * instead of answering, which looks like an endless black screen: try once more, then say why if we can tell.
     */
    private fun onSlowStart() {
        if (reachedReady || castTarget != null || status?.isError == true) return
        if (pausedOnTv() && liveLike()) { closeIdle.run(); return }   // paused before it started
        slowStarts++
        AppLog.e("player", "  no picture after ${START_TIMEOUT_MS / 1000}s (attempt $slowStarts)")
        player.stop()
        streamOpen = false
        if (slowStarts == 1) {
            status = Status("Still connecting… trying again")
            handler.postDelayed({ load() }, SWITCH_GAP_MS)
            return
        }
        status = Status("This channel isn't starting. Checking your account…")
        checkAccountInUse()
    }

    /** Asks the provider how many screens are in use, to tell "another screen is playing" from a channel problem. */
    private fun checkAccountInUse() {
        val ch = queue.getOrNull(index) ?: return
        val login = store.sources.value.firstOrNull { it.url == ch.source }?.xtream
        lifecycleScope.launch {
            val user = login?.let {
                withContext(Dispatchers.IO) {
                    runCatching { JSONObject(fetchText(it.api(), it.userAgent.ifBlank { null }).text).optJSONObject("user_info") }.getOrNull()
                }
            }
            val active = user?.optString("active_cons")?.toIntOrNull()
            val max = user?.optString("max_connections")?.toIntOrNull()
            AppLog.i("player", "  account: ${active ?: "?"} of ${max ?: "?"} screens in use")
            status = if (active != null && max != null && max > 0 && active >= max) {
                Status(
                    "Your account is already playing on another screen ($active of $max in use), maybe your phone with the sound on in the background. " +
                        "Stop it there, then press OK to try again.",
                    isError = true,
                )
            } else {
                Status("This channel isn't starting right now. Press OK to try again, or choose another channel.", isError = true)
            }
        }
    }

    /** Is this a live stream (as opposed to a movie)? Providers' .ts streams don't announce that themselves. */
    private fun liveLike(): Boolean =
        player.isCurrentMediaItemLive || queue.getOrNull(index)?.let { looksLikeLiveStream(it.url, it.kind) } == true

    /** A live stream stopped (the provider closed it, the network blinked, or it froze): open it again, with growing pauses. */
    private fun reconnectLive(reason: String) {
        if (pausedOnTv()) {   // opening it again would also start it, with the TV off
            AppLog.i("player", "  $reason while paused: not reconnecting")
            closeIdle.run()
            return
        }
        if (retries >= LIVE_MAX_RETRIES) {
            AppLog.e("player", "  gave up after $LIVE_MAX_RETRIES reconnects ($reason)")
            status = Status("The stream keeps stopping. Press OK or tap Try again, or check the internet connection.", isError = true)
            return
        }
        if (retries == 0) Problems.record(this, "stall", "\"${current?.displayName() ?: "?"}\" stopped while playing ($reason)")
        retries++
        AppLog.i("player", "  $reason; reconnecting ($retries of $LIVE_MAX_RETRIES)")
        status = Status("Connection lost. Reconnecting…")
        handler.postDelayed({ load() }, Recovery.delayMs(retries))
    }

    private fun explain(e: PlaybackException): String {
        val httpCode = httpErrorCode(e)
        val code = e.errorCode
        return when {
            httpCode != null -> httpProblem(httpCode).replaceFirstChar { it.uppercase() } + "."
            generateSequence<Throwable>(e) { it.cause }.any { it is java.net.UnknownHostException } ->
                "Can't find the server. If other apps work, a VPN or the DNS may be blocking it: turn the VPN off, or set Private DNS to dns.google (Settings → Network → Private DNS)."
            code in NETWORK_ERRORS -> "Can't reach the server. Check the link and your internet connection."
            code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "That file doesn't exist."
            code in PARSING_ERRORS ->
                "This link doesn't look like a playable stream. If you know its format, pick HLS or DASH on the main screen and try again."
            code in DECODER_ERRORS -> "This device can't decode the stream's video format."
            code in 6000..6999 -> "This stream is DRM-protected and can't be played here."
            else -> "Playback failed (${e.errorCodeName})."
        }
    }

    private fun httpErrorCode(e: PlaybackException): Int? =
        generateSequence(e.cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

    // ---------- stats ----------

    private fun updateStats() {
        if (current == null) return
        val f = player.videoFormat
        val size = player.videoSize
        val scheme = Uri.parse(current!!.url).scheme?.lowercase()
        val fmt = when {
            scheme == "rtsp" -> "RTSP"
            scheme == "rtmp" -> "RTMP"
            player.currentManifest is HlsManifest -> "HLS"
            player.currentManifest is DashManifest -> "DASH"
            player.playbackState == Player.STATE_IDLE -> "–"
            else -> "Direct"
        }
        val liveOffset = player.currentLiveOffset
        stats = Stats(
            format = fmt,
            resolution = if (size.width > 0) "${size.width}×${size.height}" else "–",
            codec = f?.codecs ?: f?.sampleMimeType?.substringAfter('/') ?: "–",
            bitrate = f?.bitrate?.takeIf { it > 0 }?.let(::formatBitrate) ?: "–",
            buffer = "%.1f s".format(player.totalBufferedDuration / 1000.0),
            dropped = droppedFrames.toString(),
            latency = if (player.isCurrentMediaItemLive && liveOffset != C.TIME_UNSET) "%.1f s".format(liveOffset / 1000.0) else "–",
        )
        isLive = liveLike()
    }

    // ---------- window ----------

    private fun isSideways() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // The ⛶ button turns the picture whichever way the phone is held. After that, turning the phone still works:
    // once the phone is held the way the button chose, turning it the other way turns the picture with it.
    private var lockedSideways: Boolean? = null    // the way the screen is held by the button (or by turning since)
    private var heldAsLocked = false               // the phone has been held that way since
    private var turnedTo: Boolean? = null          // the way the phone now points (sideways?), while it settles
    private var turnedAt = 0L
    private val turnWatcher by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                val locked = lockedSideways ?: return
                val sideways = when {
                    degrees == ORIENTATION_UNKNOWN -> return
                    degrees in 60..120 || degrees in 240..300 -> true
                    degrees <= 25 || degrees >= 335 || degrees in 155..205 -> false
                    else -> return   // in between: wait
                }
                val now = android.os.SystemClock.uptimeMillis()
                if (sideways != turnedTo) { turnedTo = sideways; turnedAt = now; return }
                if (now - turnedAt < TURN_SETTLE_MS) return
                if (sideways == locked) heldAsLocked = true
                else if (heldAsLocked) {
                    AppLog.i("player", "  phone turned ${if (sideways) "sideways" else "upright"}: the picture follows")
                    applyOrientation(sideways)
                }
            }
        }
    }

    private fun lockOrientation(sideways: Boolean) {
        heldAsLocked = false
        turnedTo = null
        applyOrientation(sideways)
        heldAsLocked = false
        if (turnWatcher.canDetectOrientation()) turnWatcher.enable()
    }

    private fun applyOrientation(sideways: Boolean) {
        lockedSideways = sideways
        heldAsLocked = true
        requestedOrientation = if (sideways) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        playerView?.setFullscreenButtonState(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    private fun goFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun pipParams(): PictureInPictureParams {
        val s = player.videoSize
        val ratio = if (s.width > 0 && s.height > 0) s.width.toFloat() / s.height else 16f / 9
        // Android rejects aspect ratios outside 1:2.39 – 2.39:1
        val clamped = ratio.coerceIn(1 / 2.39f, 2.39f)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((clamped * 1000).toInt(), 1000))
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(PlayerPrefs.pipOnLeave(this@PlayerActivity)) }
            .build()
    }

    private fun enterPip() {
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    private fun showQualityPicker() {
        TrackSelectionDialogBuilder(this, "Video quality", player, C.TRACK_TYPE_VIDEO)
            .setShowDisableOption(false)
            .setAllowAdaptiveSelections(true)
            .build()
            .show()
    }

    // ---------- UI ----------

    @Composable
    private fun PlayerScreen() {
        val channels by store.channels.collectAsState()
        val favorite = channels.any { it.url == current?.url && it.favorite }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = NoSpeedPlayer(this@PlayerActivity.player)   // live TV: no "Playback speed" in the ⚙ menu
                        if (isTv) {   // the remote is handled by the activity, not by the view
                            isFocusable = false
                            isFocusableInTouchMode = false
                            // A mouse on the TV: click = OK (channel list, or try again after an error), wheel = channel up / down
                            setOnClickListener {
                                if (status?.isError == true) play(index) else if (queue.size > 1) listOpen = true else showBanner()
                            }
                            setOnGenericMotionListener { _, e ->
                                if (e.actionMasked == android.view.MotionEvent.ACTION_SCROLL && !listOpen && queue.size > 1 && castTarget == null) {
                                    zap(if (e.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL) > 0) 1 else -1)
                                    true
                                } else false
                            }
                        }
                        keepScreenOn = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                        setShowSubtitleButton(true)
                        // ⛶ in the bottom bar: turns the picture sideways to fill the screen, and back upright,
                        // whichever way the phone is held or its auto-rotate is set
                        if (!isTv) {
                            setFullscreenButtonState(isSideways())
                            setFullscreenButtonClickListener { full ->
                                AppLog.i("tap", if (full) "full screen (sideways)" else "upright")
                                lockOrientation(full)
                            }
                            playerView = this
                        }
                        // Live TV: nothing to rewind or skip; CH + / − and the guide bar do the channel changing
                        setShowRewindButton(false)
                        setShowFastForwardButton(false)
                        setShowPreviousButton(false)
                        setShowNextButton(false)
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                            controlsVisible = v == View.VISIBLE
                        })
                    }
                },
                update = { it.useController = !inPip && !isTv },
                modifier = Modifier.fillMaxSize(),
            )

            if (inPip) return@Box

            BackHandler(enabled = listOpen) { listOpen = false }

            if (!isTv) AnimatedVisibility(
                visible = controlsVisible || status?.isError == true,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                TopBar(favorite)
            }

            if (!isTv && queue.size > 1) {
                AnimatedVisibility(
                    // ☰ → CH + / − buttons on the picture can hide them (the channel list in the player still changes channel)
                    visible = controlsVisible && PlayerPrefs.channelButtons(this@PlayerActivity),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                        .padding(end = 12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        ChannelButton("+", "Next channel") { zap(1) }
                        ChannelButton("−", "Previous channel") { zap(-1) }
                    }
                }
            }

            banner?.let { text ->
                Text(
                    text,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        .padding(top = 96.dp, start = 16.dp, end = 16.dp)
                        .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }

            // Phone: a tap on the picture shows the controls and, with them, the channel and its guide as a glass bar
            if (!isTv) {
                val guides by NowOn.guides.collectAsState()
                val ch = current
                val nowSeconds = rememberNowSeconds()
                // The guide shows for GUIDE_PHONE_MS with the controls, even when the player keeps its controls up longer
                // (while a channel starts, it does)
                var guideShown by remember { mutableStateOf(false) }
                LaunchedEffect(controlsVisible, index) {
                    guideShown = controlsVisible
                    if (controlsVisible) { delay(GUIDE_PHONE_MS); guideShown = false }
                }
                // Sideways the picture is short: a narrow bar in the bottom corner, clear of the pause button in the middle.
                // Measured from the player's own size, which is right whatever the phone reports about its orientation
                BoxWithConstraints(Modifier.fillMaxSize()) {
                val sideways = maxWidth > maxHeight
                AnimatedVisibility(
                    visible = guideShown && ch != null && castTarget == null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(if (sideways) Alignment.BottomStart else Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(bottom = if (sideways) 84.dp else 96.dp)   // above the player's own bar at the bottom
                        .then(if (sideways) Modifier.fillMaxWidth(0.46f).widthIn(max = 380.dp) else Modifier),
                ) {
                    if (ch != null) GuideBar(GuideBannerInfo(ch, index + 1, queue.size, NowNext.of(guides[ch.url], nowSeconds)), compact = true)
                }
                }
            }

            // TV: the channel and its guide as a bar along the bottom of the picture
            val shownGuide = guideBanner
            var lastGuide by remember { mutableStateOf<GuideBannerInfo?>(null) }
            if (shownGuide != null) lastGuide = shownGuide
            AnimatedVisibility(
                visible = shownGuide != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                lastGuide?.let { GuideBar(it) }
            }

            status?.let { s ->
                StatusCard(s, Modifier.align(Alignment.Center))
            }

            if (isTv && listOpen) {
                ChannelPicker(Modifier.align(Alignment.CenterStart))
            }

            castTarget?.let { tv ->
                CastPanel(tv, Modifier.fillMaxSize())
            }

            if (showTvPicker) {
                TvPickerDialog(
                    title = "Play on TV",
                    onDismiss = { showTvPicker = false },
                    onChosen = { tv, code -> showTvPicker = false; playOnTv(tv, code) },
                )
            }

            if (showStats) {
                StatsPanel(
                    Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Top))
                        .padding(top = 72.dp, end = 12.dp)
                )
            }
        }
    }

    /** Phone: while a TV plays, this screen is its remote control. */
    @Composable
    private fun CastPanel(tv: TvDevice, modifier: Modifier) {
        Column(
            modifier.background(Color.Black.copy(alpha = 0.92f)).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon3d(R.drawable.ic3d_cast, contentDescription = null, size = 48.dp)
            Text("Playing on ${tv.name}", color = Color.White, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
            Text(
                current?.displayName().orEmpty(),
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
            )
            if (queue.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    ChannelButton("−", "Previous channel on the TV") { zap(-1) }
                    ChannelButton("+", "Next channel on the TV") { zap(1) }
                }
            }
            Row(Modifier.padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = {
                    sendToTv(tv, "stop")
                    castTarget = null
                    status = Status("Stopped on the TV. Tap + or − to watch here, or Back for the channels.")
                }) { Text("Stop the TV") }
                Button(onClick = { takeBack(tv) }) { Text("Play here") }
            }
            Text(
                "Back leaves the TV playing.",
                color = Color.White.copy(alpha = 0.5f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }

    /** TV: the channel list, opened with OK. Up/down to choose, OK to switch, Back to close. */
    @Composable
    private fun ChannelPicker(modifier: Modifier) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (index - 3).coerceAtLeast(0))
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(80)
            runCatching { focus.requestFocus() }
        }
        Column(modifier.width(460.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.94f)).padding(vertical = 20.dp)) {
            Text(
                "Channels",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                itemsIndexed(queue) { i, ch ->
                    var focused by remember { mutableStateOf(false) }
                    val now = i == index
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .then(if (now) Modifier.focusRequester(focus) else Modifier)
                            .onFocusChanged { focused = it.isFocused }
                            .background(if (focused) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable {
                                listOpen = false
                                if (i != index) play(i) else if (pausedOnTv()) resumeOnTv()
                                showBanner()
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            if (i == index) "▶" else "%02d".format(i + 1),
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                focused -> if (now) FocusAmberDark else FocusInkSoft
                                now -> Amber
                                else -> Color.White.copy(alpha = 0.75f)
                            },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                ch.displayName(),
                                color = when {
                                    focused -> if (now) FocusAmberDark else FocusInk
                                    now -> Amber
                                    else -> Color.White
                                },
                                fontWeight = if (now || focused) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (ch.group.isNotBlank()) Text(ch.group, color = if (focused) FocusInkSoft else Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    /** A big round channel up/down button, easy to hit while watching. */
    @Composable
    private fun ChannelButton(sign: String, description: String, onClick: () -> Unit) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.6f),
            contentColor = Color.White,
            modifier = Modifier.size(68.dp).semantics { contentDescription = description },
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("CH", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                Text(sign, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
            }
        }
    }

    @Composable
    private fun TopBar(favorite: Boolean) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent)))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::finish) {
                Icon3d(R.drawable.ic3d_arrow_back, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    current?.displayName().orEmpty(),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isLive) {
                        Text(
                            "LIVE",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.background(OnAir, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    if (queue.size > 1) {
                        Text(
                            "${index + 1} / ${queue.size}",
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            IconButton(onClick = { current?.let(store::toggleFavorite) }) {
                if (favorite) Icon3d(R.drawable.tab_favorites, "Remove from favorites")
                else Icon3d(R.drawable.ic3d_star_off, "Add to favorites")
            }
            if (hasQualities) {
                IconButton(onClick = ::showQualityPicker) { Icon3d(R.drawable.ic3d_hq, "Video quality") }
            }
            IconButton(onClick = { showTvPicker = true }) { Icon3d(R.drawable.ic3d_cast, "Play on TV") }
        }
    }

    @Composable
    private fun StatusCard(s: Status, modifier: Modifier) {
        if (!s.isError) {
            Text(
                s.text,
                color = Color.White,
                modifier = modifier.padding(top = 96.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            return
        }
        Surface(
            modifier = modifier.padding(24.dp).widthIn(max = 420.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The pulled-out plug (rendered by design/blender/render_assets.py, 2:1) across the top of the card
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(R.drawable.error_stream),
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.CenterHorizontally).size(width = 192.dp, height = 96.dp),
                )
                Text("Can't play this stream", style = MaterialTheme.typography.titleMedium, color = OnAir)
                Text(s.text, style = MaterialTheme.typography.bodyMedium)
                if (isTv) Text("Press OK to try again, or ▲ ▼ to change channel.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { play(index) }) { Text("Try again") }
                    if (queue.size > 1) OutlinedButton(onClick = { zap(1) }) { Text("Next channel") }
                }
            }
        }
    }

    @Composable
    private fun StatsPanel(modifier: Modifier) {
        val rows = listOf(
            "Format" to stats.format,
            "Resolution" to stats.resolution,
            "Codec" to stats.codec,
            "Bitrate" to stats.bitrate,
            "Buffer" to stats.buffer,
            "Dropped frames" to stats.dropped,
            "Behind live" to stats.latency,
        )
        Column(
            modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            rows.forEach { (label, value) ->
                Row {
                    Text(label, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, modifier = Modifier.widthIn(min = 104.dp))
                    Spacer(Modifier.padding(start = 8.dp))
                    Text(value, color = Color.White, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    companion object {
        private const val EXTRA_QUEUE = "queue"
        private const val EXTRA_INDEX = "index"
        private const val EXTRA_FORMAT = "format"
        private const val MAX_RETRIES = 5
        private const val LIVE_MAX_RETRIES = 12
        private val ACCOUNT_BUSY_CODES = setOf(458, 429)   // providers answer this when the account's screen limit is reached
        private const val BUSY_MAX_RETRIES = 11   // about 45 seconds: a provider can take that long to free a closed screen
        private const val IDLE_CLOSE_MS = 60_000L
        private const val UPDATE_FIRST_LOOK_MS = 15_000L
        private const val UPDATE_NOTICE_MS = 10_000L
        private const val TURN_SETTLE_MS = 400L   // the phone must point the new way this long before the picture turns
        private const val BUSY_RETRY_MS = 4_000L
        private const val SWITCH_GAP_MS = 1_200L
        private const val START_TIMEOUT_MS = 15_000L
        private const val WATCH_KEY = "player"
        private const val WATCH_MS = 20_000L
        /** How long the phone shows the guide bar after the controls come up. */
        private const val GUIDE_PHONE_MS = 5_000L
        private const val STALL_SECONDS = 25
        private const val QUIET_ALIVE_SECONDS = 600   // "alive" lines while not playing: one per 10 minutes

        private val LINK = Regex("""(https?|rtsp|rtmp)://\S+""", RegexOption.IGNORE_CASE)
        private val UNSUPPORTED_SCHEMES = setOf("udp", "rtp", "srt", "mms", "rtmps")

        private val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        private val PARSING_ERRORS = setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        )
        private val DECODER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        )

        fun formatBitrate(bps: Int): String =
            if (bps >= 1_000_000) "%.1f Mbps".format(bps / 1e6) else "${bps / 1000} kbps"

        fun intent(context: Context, queue: List<Channel>, index: Int, format: StreamFormat): Intent =
            Intent(context, PlayerActivity::class.java)
                .putStringArrayListExtra(EXTRA_QUEUE, ArrayList(queue.map { it.toJson().toString() }))
                .putExtra(EXTRA_INDEX, index)
                .putExtra(EXTRA_FORMAT, format.ordinal)
    }
}

/**
 * The player as the on-screen controls see it: without the speed command, so their ⚙ menu has no "Playback speed"
 * (the menu shows it only when the player says it can change speed). Everything else goes to the real player.
 */
@OptIn(UnstableApi::class)
internal class NoSpeedPlayer(player: Player) : ForwardingPlayer(player) {
    override fun isCommandAvailable(command: Int): Boolean =
        command != Player.COMMAND_SET_SPEED_AND_PITCH && super.isCommandAvailable(command)

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().remove(Player.COMMAND_SET_SPEED_AND_PITCH).build()
}
