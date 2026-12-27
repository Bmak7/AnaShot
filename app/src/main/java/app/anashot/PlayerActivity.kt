package app.anashot

import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class LastPlayed(
    val fixture: Fixture,
    val providerId: String,
    val providerName: String,
    val ref: String,
    val qualityLabel: String?
)

@UnstableApi
class PlayerActivity : ComponentActivity() {
    companion object {
        // Only one foreground player. Keep provider instances pinned across a registry refresh.
        internal var pending: Fixture? = null
        internal var lastPlayed by mutableStateOf<LastPlayed?>(null)
    }

    private var broadcast by mutableStateOf<Broadcast?>(null)
    private var sessionVariant by mutableStateOf(Variant(null, null))
    private var selectedStream by mutableStateOf<Selection?>(null)
    private var recovering by mutableStateOf<Failure?>(null)
    private var switched by mutableStateOf(false)
    private var resolution: Job? = null
    private lateinit var game: Fixture
    private var engine by mutableStateOf<ExoPlayer?>(null)
    private var buffering by mutableStateOf(true)
    private var playing by mutableStateOf(true)
    private var failed by mutableStateOf(false)
    private var controls by mutableStateOf(true)
    private var openMenu by mutableStateOf<PlayerMenu?>(null)
    private var interaction by mutableIntStateOf(0)
    private var wakingKey = 0
    private var locked by mutableStateOf(false)
    private var scrubbing by mutableStateOf(false)
    private var pip by mutableStateOf(false)
    private var resize by mutableIntStateOf(0)
    private var canSeek by mutableStateOf(false)
    private var videoHeight by mutableIntStateOf(0)
    private var hint by mutableStateOf<String?>(null)
    private var hintJob: Job? = null

    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val maxAudioVolume by lazy { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val event = intent.getStringExtra("event")
        val snapshot = pending?.takeIf { it.key == event }
        if (snapshot == null) {
            finish()
            return
        }
        game = snapshot
        val preferred = savedInstanceState?.getString("provider") ?: intent.getStringExtra("provider")
            ?: preferences.getString("provider", null)
        val preferredRef = savedInstanceState?.getString("ref") ?: intent.getStringExtra("ref")
        broadcast = game.broadcasts.find { it.source.entry.id == preferred && preferredRef != null && it.ref == preferredRef }
            ?: game.broadcasts.find { it.source.entry.id == preferred }
            ?: game.broadcasts.firstOrNull()
        resize = preferences.getInt("resize", 0)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent { ShotTheme(television, arabic) { Screen() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("provider", broadcast?.source?.entry?.id)
        outState.putString("ref", broadcast?.ref)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val lowRam = am?.isLowRamDevice == true
        // 4K sports HLS segments (e.g., beIN 4K) can be ~15-16 MB per 10s segment.
        // The old 16 MB targetBufferBytes stopped prefetching after 1 segment, causing 10s stalls.
        val allocator = DefaultAllocator(/* trimOnReset = */ true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        val buffers = DefaultLoadControl.Builder()
            .setAllocator(allocator)
            .apply {
                if (lowRam) {
                    setBufferDurationsMs(8_000, 22_000, 1_500, 3_000)
                    setTargetBufferBytes(28 * 1024 * 1024)
                    setBackBuffer(8_000, true)
                    setPrioritizeTimeOverSizeThresholds(false)
                } else {
                    setBufferDurationsMs(12_000, 35_000, 2_000, 4_000)
                    setTargetBufferBytes(64 * 1024 * 1024)
                    setBackBuffer(15_000, true)
                    setPrioritizeTimeOverSizeThresholds(true)
                }
            }
            .build()
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing()
        engine = ExoPlayer.Builder(this)
            .setRenderersFactory(renderers)
            .setLoadControl(buffers)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build().apply {
                setHandleAudioBecomingNoisy(true)
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        videoHeight = videoSize.height
                    }

                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        canSeek = seekWindow().enabled
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState != Player.STATE_IDLE) buffering = playbackState == Player.STATE_BUFFERING
                        if (playbackState == Player.STATE_READY) recovering = null
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (broadcast == null) showFailure()
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        playing = playWhenReady
                    }
                })
            }
        startStream()
    }

    private fun showFailure() {
        failed = true
        locked = false
        buffering = false
        controls = true
        recovering = null
        switched = false
    }

    private fun recordLastPlayed(selected: Broadcast, quality: String?) {
        lastPlayed = LastPlayed(
            fixture = game,
            providerId = selected.source.entry.id,
            providerName = selected.source.entry.name,
            ref = selected.ref,
            qualityLabel = quality
        )
    }

    private fun startStream() {
        val selected = broadcast ?: return showFailure()
        val player = engine ?: return
        resolution?.cancel()
        player.stop()
        player.playWhenReady = true
        failed = false
        buffering = true
        selectedStream = null
        recovering = null
        switched = false
        interaction++
        recordLastPlayed(selected, selected.qualityLabel ?: cleanStreamQuality(sessionVariant.quality))
        val queue = PlaybackQueue(game.broadcasts, selected, sessionVariant)
        resolution = lifecycleScope.launch {
            LivePlayback(player, queue, onAttempt = { choice, reason ->
                if (broadcast != choice.broadcast) {
                    switched = true
                    controls = true
                }
                broadcast = choice.broadcast
                selectedStream = choice
                recordLastPlayed(
                    choice.broadcast,
                    choice.broadcast.qualityLabel ?: cleanStreamQuality(choice.stream.quality)
                )
                recovering = reason
                buffering = true
                interaction++
            }, onRecover = {
                controls = true
                recovering = it
                buffering = true
            }).run()
            showFailure()
        }
    }

    override fun onStop() {
        resolution?.cancel()
        hintJob?.cancel()
        hint = null
        engine?.release()
        engine = null
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing && ::game.isInitialized && pending === game) pending = null
        super.onDestroy()
    }

    private fun toggle() {
        interaction++
        if (failed) startStream() else engine?.playWhenReady = !playing
    }

    private fun move(delta: Long) {
        val player = engine ?: return
        val timeline = player.seekWindow()
        interaction++
        val target = timeline.shift(delta)
        if (timeline.enabled) player.seekInWindow(target)
        hint = when {
            !timeline.enabled -> if (arabic) "بث مباشر" else "Live broadcast"
            timeline.live && target == timeline.edge -> if (arabic) "مباشر" else "Live"
            else -> (if (delta < 0) "−" else "+") + kotlin.math.abs(target - timeline.position) / 1000 +
                (if (arabic) " ث" else " s")
        }
        hintJob?.cancel()
        hintJob = lifecycleScope.launch { delay(850); hint = null }
    }

    private fun goLive() {
        interaction++
        if (failed) startStream()
        else engine?.apply { seekToDefaultPosition(); play() }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
        controls = !pip
        interaction++
    }

    private fun minimize() {
        if (Build.VERSION.SDK_INT < 26) return
        openMenu = null
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
        enterPictureInPictureMode(params)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == wakingKey && event.action == KeyEvent.ACTION_UP) {
            wakingKey = 0
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            interaction++
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.repeatCount == 0) toggle()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { engine?.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { engine?.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { move(-10_000); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { move(10_000); return true }
            }
            if (!controls && !locked) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { move(-10_000); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { move(10_000); return true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        controls = true
                        wakingKey = event.keyCode
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Composable
    private fun Screen() {
        val ar = LocalArabic.current
        val tv = LocalTv.current
        val player = engine ?: return
        BackHandler(openMenu != null) { openMenu = null; interaction++ }
        BackHandler(locked) { locked = false; controls = true; interaction++ }
        LaunchedEffect(switched, buffering, selectedStream) {
            if (switched && !buffering) {
                delay(4000)
                switched = false
            }
        }
        LaunchedEffect(controls, playing, interaction, failed, openMenu, buffering, scrubbing, locked) {
            if (controls && (playing || locked) && !failed && openMenu == null && !buffering && !scrubbing) {
                delay(if (locked) 2000 else 5000)
                controls = false
            }
        }
        val pipSupported = !tv && Build.VERSION.SDK_INT >= 26 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        isFocusable = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    if (view.player !== player) view.player = player
                    val targetMode = when (resize) {
                        1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    if (view.resizeMode != targetMode) view.resizeMode = targetMode
                }
            )
            if (pip) return@Box

            GestureSurface(
                locked = locked,
                player = player,
                tap = {
                    if (openMenu != null) {
                        openMenu = null
                    } else {
                        controls = !controls || failed
                    }
                    interaction++
                },
                toggle = ::toggle,
                move = ::move,
                brightness = {
                    window.attributes.screenBrightness.takeIf { it >= 0f }
                        ?: (Settings.System.getInt(
                            contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS,
                            128
                        ) / 255f).coerceIn(.02f, 1f)
                },
                volume = {
                    audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxAudioVolume
                },
                adjust = { isBrightness, value ->
                    controls = failed
                    if (isBrightness) {
                        window.attributes = window.attributes.apply { screenBrightness = value }
                    } else {
                        val target = (value * maxAudioVolume).toInt().coerceIn(0, maxAudioVolume)
                        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
                        player.volume = if (target == 0) 0f else 1f
                    }
                },
                onInteraction = { interaction++ }
            )

            if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Lime)

            if (controls && locked) {
                ControlButton(
                    tr("Unlock", "إلغاء القفل"),
                    { locked = false; interaction++ },
                    Modifier.align(Alignment.TopEnd).padding(20.dp),
                    fill = Lime
                ) {
                    Icon(Icons.Default.Lock, null, tint = Navy)
                }
            } else if (controls) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(.88f),
                                .36f to Color.Black.copy(.14f),
                                .56f to Color.Black.copy(.14f),
                                1f to Color.Black.copy(.94f)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(horizontal = if (tv) 34.dp else 20.dp, vertical = if (tv) 24.dp else 12.dp)
                ) {
                    Row(
                        Modifier.align(Alignment.TopCenter),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ControlButton(tr("Back to matches", "العودة للمباريات"), { finish() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = White)
                        }
                        if (game.live) {
                            LiveTag(game.match.minute, true)
                        }
                        Column(Modifier.weight(1f)) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Label(
                                    game.channel ?: (game.home(ar) + "   " + game.score(ar) + "   " + game.away(ar)),
                                    if (tv) 20 else 16,
                                    White,
                                    FontWeight.Bold
                                )
                            }
                            if (!game.isChannel) {
                                val sub = listOfNotNull(
                                    game.league(ar).takeIf { it.isNotBlank() },
                                    game.broadcastChannel,
                                    game.commentary
                                ).joinToString("  ·  ")
                                if (sub.isNotBlank()) Label(sub, 12, Muted)
                            }
                        }
                        PlayerStatusInfo()
                        if (pipSupported) {
                            ControlButton(tr("Picture in picture", "صورة داخل صورة"), ::minimize, size = 40.dp) {
                                Icon(Icons.Default.PictureInPictureAlt, null, Modifier.size(18.dp), tint = White)
                            }
                        }
                        if (!tv && !failed) {
                            ControlButton(tr("Lock controls", "قفل التحكم"), {
                                openMenu = null
                                locked = true
                                interaction++
                            }, size = 40.dp) { Icon(Icons.Default.Lock, null, Modifier.size(18.dp), tint = White) }
                        }
                    }

                    val currentBroadcast = broadcast
                    val currentProviderId = currentBroadcast?.source?.entry?.id
                    val providerOptions = remember(game.broadcasts, currentProviderId) {
                        game.broadcasts
                            .groupBy { it.source.entry.id }
                            .values
                            .map { list ->
                                val best = list.maxBy { it.qualityRank }
                                PlayerProviderOption(
                                    providerId = best.source.entry.id,
                                    name = best.source.entry.name,
                                    broadcast = best,
                                    selected = best.source.entry.id == currentProviderId
                                )
                            }
                    }
                    val nextProviderOption = remember(providerOptions, currentProviderId) {
                        val idx = providerOptions.indexOfFirst { it.providerId == currentProviderId }
                        if (providerOptions.size > 1 && idx >= 0) {
                            providerOptions[(idx + 1) % providerOptions.size]
                        } else {
                            providerOptions.firstOrNull { it.providerId != currentProviderId }
                        }
                    }

                    // Center: Normal transport when active, OR 1-tap Recovery overlay when stream fails
                    if (failed) {
                        Column(
                            Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Label(
                                tr("Stream interrupted", "توقف البث مؤقتاً"),
                                14,
                                Coral,
                                FontWeight.Bold,
                                Modifier
                                    .background(Coral.copy(alpha = 0.16f), Pill)
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                nextProviderOption?.let { nextOpt ->
                                    Action(
                                        text = tr("Switch to ${nextOpt.name}", "التبديل إلى ${nextOpt.name}"),
                                        primary = true
                                    ) {
                                        openMenu = null
                                        preferences.edit().putString("provider", nextOpt.providerId).apply()
                                        sessionVariant = Variant(null, null)
                                        broadcast = nextOpt.broadcast
                                        startStream()
                                    }
                                }
                                Action(
                                    text = tr("Retry", "إعادة المحاولة"),
                                    primary = nextProviderOption == null
                                ) { startStream() }
                            }
                        }
                    } else {
                        if (!buffering) {
                            Box(Modifier.align(Alignment.Center)) {
                                Transport(playing, false, canSeek, ::toggle, ::move)
                            }
                        }
                        val status = when {
                            switched -> tr("Switched to ", "تم التبديل إلى ") + broadcast?.source?.entry?.name.orEmpty()
                            recovering == Failure.EXPIRED -> tr("Refreshing stream…", "جارٍ تحديث البث…")
                            recovering == Failure.BEHIND_LIVE -> tr("Returning to live…", "جارٍ العودة للبث المباشر…")
                            recovering != null -> tr("Reconnecting…", "جارٍ إعادة الاتصال…")
                            else -> null
                        }
                        if (status != null) {
                            Label(
                                status,
                                13,
                                Lime,
                                FontWeight.Bold,
                                Modifier
                                    .align(Alignment.Center)
                                    .offset(y = if (tv) 74.dp else 60.dp)
                                    .background(Navy.copy(alpha = .92f), Pill)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }

                    val qualityOptions = remember(game.broadcasts, currentBroadcast, selectedStream, videoHeight) {
                        val siblingQualities = if (currentProviderId != null) {
                            game.broadcasts
                                .filter { it.source.entry.id == currentProviderId && !it.qualityLabel.isNullOrBlank() }
                                .groupBy { it.qualityLabel!! }
                                .values
                                .map { group -> group.first() }
                                .sortedByDescending { it.qualityRank }
                        } else emptyList()

                        if (siblingQualities.size > 1) {
                            siblingQualities.map { b ->
                                PlayerQualityOption(
                                    label = b.qualityLabel!!,
                                    rank = b.qualityRank,
                                    broadcast = b,
                                    selected = b.ref == currentBroadcast?.ref
                                )
                            }
                        } else {
                            val activeStreamQ = cleanStreamQuality(selectedStream?.stream?.quality)
                            selectedStream?.variants.orEmpty()
                                .mapNotNull { variant ->
                                    val lbl = cleanStreamQuality(variant.quality) ?: return@mapNotNull null
                                    Triple(lbl, streamQualityRank(variant.quality), variant)
                                }
                                .distinctBy { it.first }
                                .sortedByDescending { it.second }
                                .map { (lbl, rank, variant) ->
                                    PlayerQualityOption(
                                        label = lbl,
                                        rank = rank,
                                        variant = variant,
                                        selected = lbl == activeStreamQ
                                    )
                                }
                        }
                    }

                    val activeQualityLabel = broadcast?.qualityLabel
                        ?: cleanStreamQuality(selectedStream?.stream?.quality)
                        ?: if (videoHeight > 0) "${videoHeight}p" else ""
                    val activeProviderLabel = broadcast?.source?.entry?.name.orEmpty()
                    val resizeLabel = when (resize) {
                        1 -> tr("Zoom", "تكبير")
                        2 -> tr("Stretch", "تمديد")
                        else -> tr("Fit", "احتواء")
                    }

                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (openMenu == PlayerMenu.QUALITY && qualityOptions.size > 1) {
                            PlayerMenuPopover(
                                title = tr("Quality", "الجودة"),
                                items = qualityOptions.map { it.label to it.selected },
                                onSelect = { idx ->
                                    val option = qualityOptions.getOrNull(idx) ?: return@PlayerMenuPopover
                                    openMenu = null
                                    interaction++
                                    val targetBroadcast = option.broadcast
                                    if (targetBroadcast != null) {
                                        sessionVariant = Variant(null, null)
                                        broadcast = targetBroadcast
                                        startStream()
                                    } else if (option.variant != null && currentBroadcast != null) {
                                        sessionVariant = option.variant
                                        startStream()
                                    }
                                },
                                modifier = Modifier.padding(start = 64.dp)
                            )
                        } else if (openMenu == PlayerMenu.PROVIDER && providerOptions.size > 1) {
                            PlayerMenuPopover(
                                title = tr("Provider", "المصدر"),
                                items = providerOptions.map { it.name to it.selected },
                                onSelect = { idx ->
                                    val option = providerOptions.getOrNull(idx) ?: return@PlayerMenuPopover
                                    openMenu = null
                                    interaction++
                                    if (option.providerId != currentProviderId) {
                                        preferences.edit().putString("provider", option.providerId).apply()
                                        sessionVariant = Variant(null, null)
                                        broadcast = option.broadcast
                                        startStream()
                                    }
                                },
                                modifier = Modifier.padding(start = 136.dp)
                            )
                        }

                        PlaybackBar(
                            player = player,
                            goLive = ::goLive,
                            qualityLabel = activeQualityLabel,
                            hasMultipleQualities = qualityOptions.size > 1,
                            providerLabel = activeProviderLabel,
                            hasMultipleProviders = providerOptions.size > 1,
                            openMenu = openMenu,
                            onToggleMenu = { menu ->
                                interaction++
                                openMenu = if (openMenu == menu) null else menu
                            },
                            onPip = if (pipSupported) ({
                                openMenu = null
                                minimize()
                            }) else null,
                            resizeLabel = resizeLabel,
                            cycleResize = {
                                openMenu = null
                                resize = (resize + 1) % 3
                                preferences.edit().putInt("resize", resize).apply()
                                interaction++
                            }
                        ) {
                            if (it) openMenu = null
                            scrubbing = it
                            interaction++
                        }
                    }
                }
            }

            hint?.let {
                Label(
                    it,
                    16,
                    Lime,
                    FontWeight.Bold,
                    Modifier
                        .align(Alignment.Center)
                        .background(Navy.copy(alpha = 0.92f), Pill)
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                )
            }
        }
    }
}
