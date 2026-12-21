package app.anashot

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.media3.ui.AspectRatioFrameLayout
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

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
    private var camera by mutableStateOf(Camera.WIDE)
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
    private var volume = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val event = intent.getStringExtra("event")
        val snapshot = pending?.takeIf { it.key == event }
            ?: if (BuildConfig.PILOT || BuildConfig.DEBUG) {
                demoFixtures(System.currentTimeMillis()).firstOrNull { it.key == event && it.live }
            } else null
        if (snapshot == null) {
            finish()
            return
        }
        game = snapshot
        val preferred = savedInstanceState?.getString("provider") ?: intent.getStringExtra("provider")
            ?: preferences.getString("provider", null)
        broadcast = game.broadcasts.find { it.source.entry.id == preferred } ?: game.broadcasts.firstOrNull()
        val selected = savedInstanceState?.getString("camera") ?: intent.getStringExtra("camera")
            ?: preferences.getString("camera", null)
        camera = Camera.entries.find { it.name == selected } ?: Camera.WIDE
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
        outState.putString("camera", camera.name)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        val buffers = DefaultLoadControl.Builder()
            .setBufferDurationsMs(6_000, 18_000, 1_000, 2_000)
            .setTargetBufferBytes(16 * 1024 * 1024)
            .build()
        engine = ExoPlayer.Builder(this).setLoadControl(buffers).build().apply {
            volume = this@PlayerActivity.volume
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
        val selected = broadcast ?: return tune(camera)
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

    private fun tune(next: Camera) {
        camera = next
        failed = false
        buffering = true
        interaction++
        val source = HlsMediaSource.Factory(androidx.media3.datasource.DataSource.Factory { DemoSource(assets, next) })
            .createMediaSource(MediaItem.fromUri("demo://local/${next.asset}/live.m3u8"))
        engine?.apply {
            setMediaSource(source)
            prepare()
            play()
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
            !timeline.enabled -> if (arabic) "التنقل غير متاح" else "Seeking unavailable"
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

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        pip = inPip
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
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { ctx ->
                PlayerView(ctx).apply { useController = false; isFocusable = false }
            }, modifier = Modifier.fillMaxSize(), update = { view ->
                view.player = player
                view.resizeMode = when (resize) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            })
            if (pip) return@Box
            GestureSurface(locked, tap = { controls = !controls || failed; interaction++ },
                toggle = ::toggle, move = ::move, brightness = {
                    window.attributes.screenBrightness.takeIf { it >= 0f } ?:
                        (android.provider.Settings.System.getInt(contentResolver,
                            android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(.02f, 1f)
                }, volume = { volume }) { brightness, value ->
                controls = failed
                if (brightness) window.attributes = window.attributes.apply { screenBrightness = value }
                else {
                    volume = value
                    player.volume = value
                }
            }
            if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Lime)
            if (controls && locked) {
                ControlButton(tr("Unlock", "إلغاء القفل"), { locked = false; interaction++ },
                    Modifier.align(Alignment.TopEnd).padding(20.dp), fill = Lime) {
                    Icon(Icons.Default.Lock, null, tint = Navy)
                }
            } else if (controls) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.88f), .37f to Color.Black.copy(.17f),
                    .56f to Color.Black.copy(.14f), 1f to Color.Black.copy(.93f)
                )).windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal=if (tv) 34.dp else 20.dp, vertical=if (tv) 24.dp else 12.dp)) {
                    Row(Modifier.align(Alignment.TopCenter), verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        ControlButton(tr("Back to matches","العودة للمباريات"), { finish() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint=White)
                        }
                        Column(Modifier.weight(1f)) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Label(game.home(ar) + "   " + game.score(ar) + "   " + game.away(ar),
                                    if (tv) 22 else 18, White, FontWeight.Bold)
                            }
                            Label(game.league(ar), 14, White.copy(.8f))
                        }
                        LiveTag(game.match.minute, true)
                        if (!tv && !failed) ControlButton(tr("Lock controls", "قفل التحكم"), {
                            locked = true
                            interaction++
                        }) { Icon(Icons.Default.Lock, null, Modifier.size(21.dp), tint=White) }
                    }
                    if (!buffering || failed) Box(Modifier.align(Alignment.Center)) {
                        Transport(playing, failed, canSeek, ::toggle, ::move)
                    }
                    val status = when {
                        failed -> tr("Playback interrupted. Retry or choose a source.", "توقف البث. أعد المحاولة أو اختر مصدراً.")
                        switched -> tr("Switched to ", "تم التبديل إلى ") + broadcast?.source?.entry?.name.orEmpty()
                        recovering == Failure.EXPIRED -> tr("Refreshing stream…", "جارٍ تحديث رابط البث…")
                        recovering == Failure.BEHIND_LIVE -> tr("Returning to live…", "جارٍ العودة للبث المباشر…")
                        recovering != null -> tr("Reconnecting…", "جارٍ إعادة الاتصال…")
                        else -> null
                    }
                    if (status != null) Label(status, 15, if (failed) Coral else Lime, FontWeight.Bold,
                        Modifier.align(Alignment.Center).offset(y=if (tv) 70.dp else 53.dp)
                            .background(Navy.copy(alpha=.92f), Pill).padding(horizontal=14.dp, vertical=6.dp))
                    val description = broadcast?.let {
                        listOfNotNull(it.source.entry.name, selectedStream?.stream?.commentary).joinToString("  ·  ")
                    } ?: (tr("Demo  ·  ", "تجريبي  ·  ") + camera.title())
                    val quality = if (videoHeight > 0) "${videoHeight}p"
                        else selectedStream?.stream?.quality?.take(8) ?: tr("Auto", "تلقائي")
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        PlaybackBar(player, ::goLive, description, { choosing = true }, quality, { settings = true }) {
                            scrubbing = it
                            interaction++
                        }
                    }
                }
            }
            hint?.let { Label(it, 16, Lime, FontWeight.Bold, Modifier.align(Alignment.Center)
                .background(Navy, Pill).padding(horizontal=18.dp, vertical=12.dp)) }
            if (settings) PlayerSettings(player, resize, {
                resize = (resize + 1) % 3
                preferences.edit().putInt("resize", resize).apply()
            }, if (!tv && Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE)) ::minimize else null) { settings = false }
            if (choosing && broadcast != null) BroadcastPanel(game, broadcast, { choosing = false }, selectedStream) {
                choosing = false
                broadcast = it
                startStream()
            } else if (choosing) CameraPanel(camera, { choosing = false }) {
                choosing = false
                tune(it)
            }
        }
    }
}
