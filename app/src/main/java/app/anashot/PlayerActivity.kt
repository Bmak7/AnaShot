package app.anashot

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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@UnstableApi
class PlayerActivity : ComponentActivity() {
    companion object {
        // Only one foreground player. Keep provider instances pinned across a registry refresh.
        internal var pending: Fixture? = null
    }

    private var broadcast by mutableStateOf<Broadcast?>(null)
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
    private var choosing by mutableStateOf(false)
    private var interaction by mutableIntStateOf(0)
    private var wakingKey = 0
    private var settings by mutableStateOf(false)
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
        val buffers = DefaultLoadControl.Builder()
            .setBufferDurationsMs(6_000, 18_000, 1_000, 2_000)
            .setTargetBufferBytes(16 * 1024 * 1024)
            .build()
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        engine = ExoPlayer.Builder(this)
            .setRenderersFactory(renderers)
            .setLoadControl(buffers)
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
        val preference = Variant(preferences.getString("quality", null), preferences.getString("commentary", null))
        val queue = PlaybackQueue(game.broadcasts, selected, preference)
        resolution = lifecycleScope.launch {
            LivePlayback(player, queue, onAttempt = { choice, reason ->
                if (broadcast != choice.broadcast) {
                    switched = true
                    controls = true
                }
                broadcast = choice.broadcast
                selectedStream = choice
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
        settings = false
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
        BackHandler(locked) { locked = false; controls = true; interaction++ }
        LaunchedEffect(switched, buffering, selectedStream) {
            if (switched && !buffering) {
                delay(4000)
                switched = false
            }
        }
        LaunchedEffect(controls, playing, interaction, failed, choosing, settings, buffering, scrubbing, locked) {
            if (controls && (playing || locked) && !failed && !choosing && !settings && !buffering && !scrubbing) {
                delay(if (locked) 2000 else 5000)
                controls = false
            }
        }
        val pipSupported = !tv && Build.VERSION.SDK_INT >= 26 &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply { useController = false; isFocusable = false }
                },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.player = player
                    view.resizeMode = when (resize) {
                        1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                }
            )
            if (pip) return@Box

            GestureSurface(
                locked = locked,
                player = player,
                tap = { controls = !controls || failed; interaction++ },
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
                                    if (tv) 21 else 17,
                                    White,
                                    FontWeight.Bold
                                )
                            }
                            val sub = listOfNotNull(
                                game.league(ar).takeIf { it.isNotBlank() },
                                game.broadcastChannel,
                                game.commentary
                            ).joinToString("  ·  ")
                            if (sub.isNotBlank()) Label(sub, 13, Muted)
                        }
                        // Quick server/source status pill
                        val serverCount = selectedStream?.variants?.size ?: game.broadcasts.size
                        val qualityShort = selectedStream?.stream?.quality?.substringBefore('·')?.trim()
                        val activeLabel = listOfNotNull(
                            broadcast?.source?.entry?.name,
                            qualityShort?.takeIf { it.isNotBlank() }
                        ).joinToString(" · ")
                        if (activeLabel.isNotBlank() && !tv) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = White.copy(alpha = 0.10f),
                                border = BorderStroke(1.dp, Lime.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .widthIn(max = 175.dp)
                                    .action(Pill, Color.Transparent) { choosing = true }
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(Icons.Default.Dns, null, tint = Lime, modifier = Modifier.size(14.dp))
                                    Label(
                                        if (serverCount > 1) "$activeLabel ($serverCount)" else activeLabel,
                                        12,
                                        White,
                                        FontWeight.Bold
                                    )
                                }
                            }
                        }
                        PlayerStatusInfo()
                        if (pipSupported) {
                            ControlButton(tr("Picture in picture", "صورة داخل صورة"), ::minimize) {
                                Icon(Icons.Default.PictureInPictureAlt, null, Modifier.size(20.dp), tint = White)
                            }
                        }
                        if (!tv && !failed) {
                            ControlButton(tr("Lock controls", "قفل التحكم"), {
                                locked = true
                                interaction++
                            }) { Icon(Icons.Default.Lock, null, Modifier.size(20.dp), tint = White) }
                        }
                    }

                    if (!buffering || failed) {
                        Box(Modifier.align(Alignment.Center)) {
                            Transport(playing, failed, canSeek, ::toggle, ::move)
                        }
                    }

                    val status = when {
                        failed -> tr(
                            "Playback interrupted. Retry or choose another source.",
                            "توقف البث. أعد المحاولة أو اختر مصدراً آخر."
                        )
                        switched -> tr("Switched to ", "تم التبديل إلى ") + broadcast?.source?.entry?.name.orEmpty()
                        recovering == Failure.EXPIRED -> tr("Refreshing stream…", "جارٍ تحديث رابط البث…")
                        recovering == Failure.BEHIND_LIVE -> tr("Returning to live…", "جارٍ العودة للبث المباشر…")
                        recovering != null -> tr("Reconnecting…", "جارٍ إعادة الاتصال…")
                        else -> null
                    }
                    if (status != null) {
                        Column(
                            Modifier
                                .align(Alignment.Center)
                                .offset(y = if (tv) 76.dp else 64.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Label(
                                status,
                                14,
                                if (failed) Coral else Lime,
                                FontWeight.Bold,
                                Modifier
                                    .background(Navy.copy(alpha = .92f), Pill)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                            if (failed && game.broadcasts.size > 1) {
                                Action(
                                    text = tr("Switch source", "تغيير المصدر"),
                                    icon = { Icon(Icons.Default.Dns, null, Modifier.size(16.dp), tint = it) }
                                ) { choosing = true }
                            }
                        }
                    }

                    val description = broadcast?.let {
                        listOfNotNull(it.source.entry.name, selectedStream?.stream?.commentary).joinToString("  ·  ")
                    }.orEmpty()
                    val quality = if (videoHeight > 0) "${videoHeight}p"
                    else selectedStream?.stream?.quality?.take(10) ?: tr("Auto", "تلقائي")
                    val resizeLabel = when (resize) {
                        1 -> tr("Zoom", "تكبير")
                        2 -> tr("Stretch", "تمديد")
                        else -> tr("Fit", "احتواء")
                    }
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        PlaybackBar(
                            player = player,
                            goLive = ::goLive,
                            source = description,
                            sources = { choosing = true },
                            quality = quality,
                            settings = { settings = true },
                            resizeLabel = resizeLabel,
                            cycleResize = {
                                resize = (resize + 1) % 3
                                preferences.edit().putInt("resize", resize).apply()
                                interaction++
                            }
                        ) {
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

            if (settings) {
                PlayerSettings(
                    player = player,
                    resize = resize,
                    cycleSize = {
                        resize = (resize + 1) % 3
                        preferences.edit().putInt("resize", resize).apply()
                    },
                    pip = if (pipSupported) ::minimize else null
                ) { settings = false }
            }

            if (choosing && broadcast != null) {
                BroadcastPanel(game, broadcast, { choosing = false }, selectedStream) { chosen, variant ->
                    choosing = false
                    if (variant != null) {
                        preferences.edit()
                            .putString("quality", variant.quality)
                            .putString("commentary", variant.commentary)
                            .apply()
                    }
                    broadcast = chosen
                    startStream()
                }
            }
        }
    }
}
