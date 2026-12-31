package app.anashot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val glass = Color(0xCC0D1522)
private val HOLD_SPEED_STEPS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.25f, 2.5f, 2.75f, 3.0f)
private const val HOLD_SPEED_BASE_INDEX = 6 // 2.0x
private const val HOLD_SPEED_STEP_DP = 42f
private const val HOLD_SPEED_ACTIVATION_MS = 400L

private enum class GestureMode { PENDING, SPEED, SEEK, VOLUME, BRIGHTNESS, CONSUMED }
internal enum class HudFeedback { BRIGHTNESS, VOLUME, SEEK }

internal data class SeekWindow(val position: Long = 0, val edge: Long = 0, val live: Boolean = false) {
    val enabled get() = edge > 0
    val behind get() = (edge - position).coerceAtLeast(0)
    fun shift(delta: Long) = (position + delta).coerceIn(0, edge)
}

internal fun Player.seekWindow(): SeekWindow {
    if (!isCurrentMediaItemSeekable || currentTimeline.isEmpty || duration <= 0) return SeekWindow()
    val target = currentTimeline.getWindow(currentMediaItemIndex, Timeline.Window()).defaultPositionMs
    val edge = if (isCurrentMediaItemLive && target > 0) target.coerceAtMost(duration) else duration
    return SeekWindow(currentPosition.coerceIn(0, edge), edge, isCurrentMediaItemLive)
}

internal fun Player.seekInWindow(position: Long) {
    val window = seekWindow()
    if (!window.enabled) return
    if (window.live && position >= window.edge - 500) seekToDefaultPosition()
    else seekTo(position.coerceIn(0, window.edge))
}

@Composable
internal fun ControlButton(
    label: String,
    click: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    fill: Color = glass,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = label }
            .border(1.dp, if (fill == Lime) Lime.copy(alpha = 0.55f) else White.copy(alpha = 0.14f), CircleShape)
            .action(CircleShape, fill, click = click),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun Jump(forward: Boolean, move: (Long) -> Unit) {
    val metrics = LocalWindowMetrics.current
    val label = if (forward) tr("Forward 10 seconds", "تقديم ١٠ ثوانٍ")
    else tr("Rewind 10 seconds", "إرجاع ١٠ ثوانٍ")
    val btnSize = when (metrics.formFactor) {
        FormFactor.TV -> 58.dp
        FormFactor.EXPANDED -> 54.dp
        else -> 50.dp
    }
    ControlButton(label, { move(if (forward) 10_000 else -10_000) }, size = btnSize) {
        Canvas(Modifier.size(30.dp)) {
            scale(if (forward) 1f else -1f, 1f) {
                val s = size.width / 32
                drawArc(
                    White, -55f, 312f, false, Offset(3 * s, 5 * s), Size(26 * s, 25 * s),
                    style = Stroke(2 * s, cap = StrokeCap.Round)
                )
                drawPath(Path().apply { moveTo(15 * s, 0f); lineTo(22 * s, 5 * s); lineTo(15 * s, 10 * s); close() }, White)
            }
        }
        Label(tr("10", "١٠"), 11, White, FontWeight.Bold, Modifier.padding(top = 3.dp))
    }
}

@Composable
internal fun Transport(
    playing: Boolean,
    failed: Boolean,
    canSeek: Boolean,
    toggle: () -> Unit,
    move: (Long) -> Unit
) {
    val focus = remember { FocusRequester() }
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val playSize = when (metrics.formFactor) {
        FormFactor.TV -> 78.dp
        FormFactor.EXPANDED -> 72.dp
        else -> 66.dp
    }
    val label = when {
        failed -> tr("Retry", "إعادة المحاولة")
        playing -> tr("Pause", "إيقاف مؤقت")
        else -> tr("Play", "تشغيل")
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (tv) 44.dp else 32.dp)
        ) {
            if (canSeek && !failed) Jump(false, move)
            ControlButton(label, toggle, Modifier.focusRequester(focus), playSize, Lime) {
                when {
                    failed -> Icon(Icons.Default.Refresh, null, Modifier.size(34.dp), tint = Navy)
                    !playing -> Icon(Icons.Default.PlayArrow, null, Modifier.size(42.dp), tint = Navy)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(2) { Box(Modifier.size(7.dp, 25.dp).background(Navy, Pill)) }
                    }
                }
            }
            if (canSeek && !failed) Jump(true, move)
        }
    }
    if (tv) LaunchedEffect(failed) { runCatching { focus.requestFocus() } }
}

internal fun elapsed(ms: Long, ar: Boolean): String {
    val totalSec = (ms / 1_000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    val locale = if (ar) Locale("ar") else Locale.US
    return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, s)
    else String.format(locale, "%d:%02d", m, s)
}

@Composable
internal fun PlayerStatusInfo(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val tv = LocalTv.current
    var clock by remember { mutableStateOf(DateFormat.getTimeFormat(context).format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = DateFormat.getTimeFormat(context).format(Date())
            delay(20_000)
        }
    }
    var batteryPct by remember { mutableStateOf<Int?>(null) }
    var charging by remember { mutableStateOf(false) }
    if (!tv) {
        DisposableEffect(context) {
            fun read(intent: Intent?) {
                intent ?: return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) batteryPct = level * 100 / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) = read(intent)
            }
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val initial = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    context.registerReceiver(receiver, filter)
                }
            }.getOrNull()
            read(initial)
            onDispose { runCatching { context.unregisterReceiver(receiver) } }
        }
    }
    Row(
        modifier = modifier
            .border(1.dp, White.copy(alpha = 0.12f), Pill)
            .background(glass, Pill)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(clock, color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        if (!tv && batteryPct != null) {
            val low = !charging && (batteryPct ?: 100) <= 15
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(
                    imageVector = if (charging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                    contentDescription = null,
                    tint = if (low) Coral else Lime,
                    modifier = Modifier.size(15.dp)
                )
                Text("${batteryPct}%", color = if (low) Coral else White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

internal enum class PlayerMenu { QUALITY, PROVIDER }

internal data class PlayerQualityOption(
    val label: String,
    val rank: Int,
    val broadcast: Broadcast? = null,
    val variant: Variant? = null,
    val selected: Boolean = false
)

internal data class PlayerProviderOption(
    val providerId: String,
    val name: String,
    val broadcast: Broadcast,
    val selected: Boolean
)

/**
 * Floating dark-glass popover anchored directly above the bottom player bar.
 * Compact enough to never block the center of the video in landscape.
 */
@Composable
internal fun PlayerMenuPopover(
    title: String,
    items: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = remember { FocusRequester() }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = Color(0xF50B111B),
        border = BorderStroke(1.dp, White.copy(alpha = 0.15f)),
        shadowElevation = 20.dp,
        modifier = modifier.widthIn(min = 160.dp, max = 240.dp)
    ) {
        Column(
            Modifier
                .padding(7.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Label(
                title,
                11,
                Muted,
                FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
            items.forEachIndexed { idx, (label, isSelected) ->
                val itemShape = RoundedCornerShape(12.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (isSelected) Modifier.focusRequester(focus) else Modifier)
                        .action(
                            shape = itemShape,
                            fill = if (isSelected) Lime.copy(alpha = 0.16f) else Color.Transparent
                        ) { onSelect(idx) }
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Label(
                        label,
                        13,
                        if (isSelected) Lime else White,
                        FontWeight.Bold,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isSelected) {
                        Spacer(Modifier.width(10.dp))
                        Icon(Icons.Default.Check, null, tint = Lime, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    if (LocalTv.current) {
        LaunchedEffect(items) { runCatching { focus.requestFocus() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackBar(
    player: Player,
    goLive: () -> Unit,
    isLiveStream: Boolean = true,
    qualityLabel: String,
    hasMultipleQualities: Boolean,
    providerLabel: String,
    hasMultipleProviders: Boolean,
    hasExtraTracks: Boolean = false,
    openMenu: PlayerMenu?,
    onToggleMenu: (PlayerMenu) -> Unit,
    onOpenTracks: () -> Unit = {},
    onOpenStats: (() -> Unit)? = null,
    onPip: (() -> Unit)?,
    resizeLabel: String,
    cycleResize: () -> Unit,
    scrubbing: (Boolean) -> Unit
) {
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val ar = LocalArabic.current
    val pillHeight = if (metrics.isExpanded || tv) 38.dp else 36.dp
    var timeline by remember(player) { mutableStateOf(player.seekWindow()) }
    var buffered by remember(player) { mutableLongStateOf(player.bufferedPosition.coerceAtLeast(0L)) }
    var drag by remember(player) { mutableStateOf<Float?>(null) }

    LaunchedEffect(player) {
        while (true) {
            timeline = player.seekWindow()
            buffered = player.bufferedPosition.coerceAtLeast(0L)
            delay(500)
        }
    }
    DisposableEffect(Unit) { onDispose { scrubbing(false) } }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (timeline.enabled) {
            val pos = drag?.let { (timeline.edge * it).toLong() } ?: timeline.position
            val lag = timeline.edge - pos
            val bufFrac = (buffered.toFloat() / timeline.edge.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val label = tr("Seek in broadcast", "التنقل في البث")
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(if (tv) 28.dp else 30.dp)) {
                    if (lag > 1500 || !timeline.live || drag != null) {
                        val timeReadout = if (timeline.live) {
                            "−" + elapsed(lag, ar)
                        } else {
                            "${elapsed(pos, ar)} / ${elapsed(timeline.edge, ar)}"
                        }
                        Label(timeReadout, 12, White, FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                    }
                    if (tv) {
                        Box(Modifier.weight(1f).height(4.dp).clip(Pill).background(White.copy(.24f))) {
                            Box(Modifier.fillMaxWidth(bufFrac).fillMaxHeight().background(White.copy(.42f), Pill))
                            Box(Modifier.fillMaxWidth(pos.toFloat() / timeline.edge).fillMaxHeight().background(Lime, Pill))
                        }
                    } else {
                        Slider(
                            value = drag ?: (pos.toFloat() / timeline.edge),
                            onValueChange = {
                                drag = it
                                scrubbing(true)
                            },
                            onValueChangeFinished = {
                                drag?.let { player.seekInWindow((timeline.edge * it).toLong()) }
                                drag = null
                                scrubbing(false)
                            },
                            modifier = Modifier.weight(1f).semantics { contentDescription = label },
                            colors = SliderDefaults.colors(
                                thumbColor = Lime,
                                activeTrackColor = Lime,
                                inactiveTrackColor = White.copy(.26f)
                            ),
                            thumb = { Box(Modifier.size(13.dp).background(Lime, CircleShape)) },
                            track = { state ->
                                Box(Modifier.fillMaxWidth().height(4.dp).clip(Pill).background(White.copy(.24f))) {
                                    Box(Modifier.fillMaxWidth(bufFrac).fillMaxHeight().background(White.copy(.38f), Pill))
                                    Box(Modifier.fillMaxWidth(state.value).fillMaxHeight().background(Lime, Pill))
                                }
                            }
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Start group: LIVE / Replay + Quality + Source/Provider + Audio Tracks (when multi-track)
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isVod = !isLiveStream || (timeline.enabled && !timeline.live)
                if (isVod) {
                    Row(
                        Modifier
                            .height(pillHeight)
                            .border(1.dp, Sky.copy(alpha = 0.42f), Pill)
                            .action(Pill, glass, click = {
                                player.seekTo(0L)
                                player.play()
                            })
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Replay, null, tint = Sky, modifier = Modifier.size(15.dp))
                        Label(
                            tr("REPLAY", "إعادة"),
                            12,
                            White,
                            FontWeight.Bold
                        )
                    }
                } else {
                    val atLiveEdge = timeline.live && timeline.behind <= 1500
                    Row(
                        Modifier
                            .height(pillHeight)
                            .border(1.dp, if (atLiveEdge || !timeline.enabled) Coral.copy(alpha = 0.35f) else Gold.copy(alpha = 0.4f), Pill)
                            .action(Pill, glass, click = goLive)
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PulsingDot(if (atLiveEdge || !timeline.enabled) Coral else Gold, 7.dp)
                        Spacer(Modifier.width(6.dp))
                        Label(
                            if (atLiveEdge || !timeline.enabled) tr("LIVE", "مباشر") else tr("Go live", "العودة للمباشر"),
                            12,
                            White,
                            FontWeight.Bold
                        )
                    }
                }

                if (qualityLabel.isNotBlank()) {
                    val qualOpen = openMenu == PlayerMenu.QUALITY
                    val bg = if (qualOpen) Lime else glass
                    val fg = if (qualOpen) Navy else if (hasMultipleQualities) White else White.copy(alpha = 0.80f)
                    Row(
                        Modifier
                            .height(pillHeight)
                            .border(1.dp, if (qualOpen) Lime else White.copy(alpha = 0.14f), Pill)
                            .then(
                                if (hasMultipleQualities) Modifier.action(Pill, bg) { onToggleMenu(PlayerMenu.QUALITY) }
                                else Modifier.clip(Pill).background(bg)
                            )
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.HighQuality, null, tint = fg, modifier = Modifier.size(15.dp))
                        Label(qualityLabel, 12, fg, FontWeight.Bold)
                        if (hasMultipleQualities) {
                            Icon(Icons.Default.KeyboardArrowUp, null, tint = fg, modifier = Modifier.size(15.dp))
                        }
                    }
                }

                if (providerLabel.isNotBlank()) {
                    val provOpen = openMenu == PlayerMenu.PROVIDER
                    val bg = if (provOpen) White else glass
                    val fg = if (provOpen) Navy else if (hasMultipleProviders) White else White.copy(alpha = 0.80f)
                    val sourcesDesc = tr("Sources", "المصادر")
                    Row(
                        Modifier
                            .height(pillHeight)
                            .semantics { contentDescription = sourcesDesc }
                            .border(1.dp, if (provOpen) White else White.copy(alpha = 0.14f), Pill)
                            .then(
                                if (hasMultipleProviders) Modifier.action(Pill, bg) { onToggleMenu(PlayerMenu.PROVIDER) }
                                else Modifier.clip(Pill).background(bg)
                            )
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Dns, null, tint = fg, modifier = Modifier.size(14.dp))
                        Label(providerLabel, 12, fg, FontWeight.Bold)
                        if (hasMultipleProviders) {
                            Icon(Icons.Default.KeyboardArrowUp, null, tint = fg, modifier = Modifier.size(15.dp))
                        }
                    }
                }

                if (hasExtraTracks) {
                    Row(
                        Modifier
                            .height(pillHeight)
                            .border(1.dp, Lime.copy(alpha = 0.35f), Pill)
                            .action(Pill, glass, click = onOpenTracks)
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Audiotrack, null, tint = Lime, modifier = Modifier.size(15.dp))
                        Label(tr("Audio", "الصوت"), 12, White, FontWeight.Bold)
                    }
                }

                if (onOpenStats != null) {
                    Row(
                        Modifier
                            .height(pillHeight)
                            .border(1.dp, Lime.copy(alpha = 0.35f), Pill)
                            .action(Pill, glass, click = onOpenStats)
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.QueryStats, null, tint = Lime, modifier = Modifier.size(15.dp))
                        Label(tr("Stats", "الإحصائيات"), 12, White, FontWeight.Bold)
                    }
                }
            }

            // End group: Aspect Ratio + Picture-in-Picture
            Row(
                Modifier
                    .height(pillHeight)
                    .border(1.dp, White.copy(alpha = 0.14f), Pill)
                    .action(Pill, glass, click = cycleResize)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(Icons.Default.AspectRatio, null, Modifier.size(15.dp), tint = White)
                Label(resizeLabel, 12, White, FontWeight.SemiBold)
            }
            if (onPip != null) {
                ControlButton(tr("Picture in picture", "صورة داخل صورة"), onPip, size = pillHeight) {
                    Icon(Icons.Default.PictureInPictureAlt, null, Modifier.size(17.dp), tint = White)
                }
            }
        }
    }
}

@Composable
internal fun GestureSurface(
    locked: Boolean,
    player: Player,
    tap: () -> Unit,
    toggle: () -> Unit,
    move: (Long) -> Unit,
    brightness: () -> Float,
    volume: () -> Float,
    adjust: (Boolean, Float) -> Unit,
    onInteraction: () -> Unit
) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val liveText = tr("LIVE", "مباشر")
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val onTap by rememberUpdatedState(tap)
    val onToggle by rememberUpdatedState(toggle)
    val onMove by rememberUpdatedState(move)
    val currentLocked by rememberUpdatedState(locked)

    var feedback by remember { mutableStateOf<HudFeedback?>(null) }
    var feedbackLevel by remember { mutableFloatStateOf(0f) }
    var seekPreviewTime by remember { mutableStateOf("") }
    var seekPreviewDelta by remember { mutableStateOf("") }
    var seekPreviewForward by remember { mutableStateOf(true) }
    var rippleAmount by remember { mutableIntStateOf(0) }
    var speedActive by remember { mutableStateOf(false) }
    var activeSpeed by remember { mutableFloatStateOf(1.0f) }

    LaunchedEffect(rippleAmount) {
        if (rippleAmount != 0) {
            delay(750)
            rippleAmount = 0
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(tv) {
                val slop = viewConfiguration.touchSlop
                val doubleTapMs = viewConfiguration.doubleTapTimeoutMillis
                val speedStepPx = HOLD_SPEED_STEP_DP.dp.toPx()
                val edgeIgnorePx = 24.dp.toPx()
                val doubleTapRadiusPx = 96.dp.toPx()
                var lastTapUp = 0L
                var lastTapPos = Offset.Zero
                var singleTapJob: Job? = null

                awaitEachGesture {
                    val down = awaitFirstDown()
                    val downPos = down.position
                    val downTime = System.currentTimeMillis()
                    onInteraction()

                    var mode = GestureMode.PENDING
                    var holdJob: Job? = null
                    var speedBefore = 1.0f
                    val isLockedNow = currentLocked

                    val isDoubleTap = !tv && !isLockedNow &&
                        downTime - lastTapUp <= doubleTapMs &&
                        (downPos - lastTapPos).getDistance() < doubleTapRadiusPx

                    if (isDoubleTap) {
                        singleTapJob?.cancel()
                        when {
                            downPos.x < size.width * 0.36f -> {
                                rippleAmount = if (rippleAmount < 0) rippleAmount - 10 else -10
                                onMove(-10_000)
                            }
                            downPos.x > size.width * 0.64f -> {
                                rippleAmount = if (rippleAmount > 0) rippleAmount + 10 else 10
                                onMove(10_000)
                            }
                            else -> onToggle()
                        }
                        mode = GestureMode.CONSUMED
                    } else if (!tv && !isLockedNow) {
                        holdJob = scope.launch {
                            delay(HOLD_SPEED_ACTIVATION_MS)
                            if (mode == GestureMode.PENDING) {
                                mode = GestureMode.SPEED
                                speedBefore = player.playbackParameters.speed
                                activeSpeed = HOLD_SPEED_STEPS[HOLD_SPEED_BASE_INDEX]
                                runCatching { player.setPlaybackSpeed(activeSpeed) }
                                speedActive = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onInteraction()
                            }
                        }
                    }

                    var totalDrag = Offset.Zero
                    var speedAccumY = 0f
                    var seekWindow = SeekWindow()
                    var seekTarget = 0L
                    var levelVal = 0f

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (mode != GestureMode.PENDING) change.consume()
                                break
                            }
                            val delta = change.position - change.previousPosition
                            totalDrag += delta

                            if (mode == GestureMode.PENDING && totalDrag.getDistance() > slop) {
                                holdJob?.cancel()
                                seekWindow = player.seekWindow()
                                mode = when {
                                    tv || currentLocked -> GestureMode.CONSUMED
                                    abs(totalDrag.y) >= abs(totalDrag.x) &&
                                        (downPos.y < edgeIgnorePx || downPos.y > size.height - edgeIgnorePx) ->
                                        GestureMode.CONSUMED
                                    abs(totalDrag.x) > abs(totalDrag.y) -> {
                                        if (seekWindow.enabled) {
                                            seekTarget = seekWindow.position
                                            GestureMode.SEEK
                                        } else GestureMode.CONSUMED
                                    }
                                    downPos.x < size.width / 2 -> {
                                        levelVal = brightness()
                                        GestureMode.BRIGHTNESS
                                    }
                                    else -> {
                                        levelVal = volume()
                                        GestureMode.VOLUME
                                    }
                                }
                            }

                            when (mode) {
                                GestureMode.SPEED -> {
                                    speedAccumY += delta.y
                                    val steps = (-speedAccumY / speedStepPx).roundToInt()
                                    val idx = (HOLD_SPEED_BASE_INDEX + steps).coerceIn(0, HOLD_SPEED_STEPS.lastIndex)
                                    val nextSpeed = HOLD_SPEED_STEPS[idx]
                                    if (nextSpeed != activeSpeed) {
                                        activeSpeed = nextSpeed
                                        runCatching { player.setPlaybackSpeed(nextSpeed) }
                                    }
                                }
                                GestureMode.SEEK -> {
                                    val span = (seekWindow.edge / 2).coerceIn(30_000L, 300_000L)
                                    seekTarget = (seekWindow.position + (totalDrag.x / size.width) * span)
                                        .toLong().coerceIn(0L, seekWindow.edge)
                                    val diff = seekTarget - seekWindow.position
                                    seekPreviewForward = diff >= 0
                                    seekPreviewDelta = (if (diff >= 0) "+" else "−") + elapsed(abs(diff), ar)
                                    seekPreviewTime = if (seekWindow.live) {
                                        val lag = seekWindow.edge - seekTarget
                                        if (lag <= 1500) liveText else "−" + elapsed(lag, ar)
                                    } else elapsed(seekTarget, ar)
                                    feedback = HudFeedback.SEEK
                                }
                                GestureMode.BRIGHTNESS -> {
                                    levelVal = (levelVal - 1.35f * delta.y / size.height).coerceIn(0.02f, 1f)
                                    feedbackLevel = levelVal
                                    feedback = HudFeedback.BRIGHTNESS
                                    adjust(true, levelVal)
                                }
                                GestureMode.VOLUME -> {
                                    levelVal = (levelVal - 1.35f * delta.y / size.height).coerceIn(0f, 1f)
                                    feedbackLevel = levelVal
                                    feedback = HudFeedback.VOLUME
                                    adjust(false, levelVal)
                                }
                                else -> {}
                            }

                            if (mode != GestureMode.PENDING) {
                                change.consume()
                                onInteraction()
                            }
                        }

                        when (mode) {
                            GestureMode.SEEK -> player.seekInWindow(seekTarget)
                            GestureMode.PENDING -> {
                                lastTapUp = System.currentTimeMillis()
                                lastTapPos = downPos
                                if (!tv && !currentLocked && rippleAmount != 0 &&
                                    ((downPos.x < size.width * 0.36f && rippleAmount < 0) ||
                                        (downPos.x > size.width * 0.64f && rippleAmount > 0))
                                ) {
                                    val leftSide = downPos.x < size.width * 0.36f
                                    rippleAmount = if (leftSide) rippleAmount - 10 else rippleAmount + 10
                                    onMove(if (leftSide) -10_000 else 10_000)
                                } else {
                                    singleTapJob?.cancel()
                                    singleTapJob = scope.launch {
                                        delay(if (tv) 0L else doubleTapMs)
                                        onTap()
                                    }
                                }
                            }
                            GestureMode.CONSUMED -> {
                                if (isDoubleTap && totalDrag.getDistance() <= slop) {
                                    lastTapUp = System.currentTimeMillis()
                                    lastTapPos = downPos
                                }
                            }
                            else -> {}
                        }
                    } finally {
                        holdJob?.cancel()
                        if (speedActive) {
                            speedActive = false
                            runCatching { player.setPlaybackSpeed(speedBefore) }
                        }
                        feedback = null
                        onInteraction()
                    }
                }
            }
    ) {
        // Double-tap ripple HUD
        AnimatedVisibility(
            visible = rippleAmount != 0,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.fillMaxSize()
        ) {
            val isLeft = rippleAmount < 0
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = if (isLeft) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.38f)
                        .clip(
                            if (isLeft) RoundedCornerShape(topEndPercent = 100, bottomEndPercent = 100)
                            else RoundedCornerShape(topStartPercent = 100, bottomStartPercent = 100)
                        )
                        .background(White.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            if (isLeft) Icons.Default.FastRewind else Icons.Default.FastForward,
                            contentDescription = null,
                            tint = Lime,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                        Label(
                            "${abs(rippleAmount)} " + tr("sec", "ث"),
                            15,
                            White,
                            FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Long-press speed boost badge
        AnimatedVisibility(
            visible = speedActive,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 26.dp)
        ) {
            Row(
                Modifier
                    .clip(Pill)
                    .background(GlassSurface)
                    .border(1.dp, Lime.copy(alpha = 0.5f), Pill)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val txt = if (activeSpeed % 1f == 0f) "${activeSpeed.toInt()}×"
                else "${activeSpeed.toString().trimEnd('0').trimEnd('.')}×"
                Label(txt, 16, Lime, FontWeight.Black)
                Icon(Icons.Default.FastForward, null, tint = Lime, modifier = Modifier.size(18.dp))
            }
        }

        // Vertical brightness / volume pill bars
        AnimatedVisibility(
            visible = feedback == HudFeedback.BRIGHTNESS,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.92f),
            exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.92f),
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 28.dp)
        ) {
            VerticalHudBar(
                value = feedbackLevel,
                icon = when {
                    feedbackLevel < 0.08f -> Icons.Default.BrightnessLow
                    feedbackLevel < 0.5f -> Icons.Default.BrightnessMedium
                    else -> Icons.Default.BrightnessHigh
                }
            )
        }

        AnimatedVisibility(
            visible = feedback == HudFeedback.VOLUME,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.92f),
            exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.92f),
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 28.dp)
        ) {
            VerticalHudBar(
                value = feedbackLevel,
                icon = when {
                    feedbackLevel <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
                    feedbackLevel < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                }
            )
        }

        AnimatedVisibility(
            visible = feedback == HudFeedback.SEEK,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Column(
                Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassSurface)
                    .border(1.dp, Lime.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        if (seekPreviewForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                        null,
                        tint = Lime,
                        modifier = Modifier.size(22.dp)
                    )
                    Label(seekPreviewTime, 22, White, FontWeight.Black)
                }
                Spacer(Modifier.height(2.dp))
                Label(seekPreviewDelta, 14, Lime, FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun VerticalHudBar(value: Float, icon: ImageVector) {
    Column(
        Modifier
            .width(50.dp)
            .height(180.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(GlassSurface)
            .border(1.dp, White.copy(alpha = 0.14f), RoundedCornerShape(25.dp))
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(icon, null, tint = White, modifier = Modifier.size(20.dp))
        Box(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
                .width(6.dp)
                .clip(Pill)
                .background(White.copy(alpha = 0.25f)),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(value.coerceIn(0f, 1f))
                    .background(Lime, Pill)
            )
        }
        Label("${(value.coerceIn(0f, 1f) * 100).roundToInt()}%", 11, Lime, FontWeight.Bold)
    }
}
