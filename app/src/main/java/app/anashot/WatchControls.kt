package app.anashot

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val glass = Color(0xb0131b24)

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
internal fun ControlButton(label: String, click: () -> Unit, modifier: Modifier = Modifier,
                           size: Dp = 48.dp, fill: Color = glass, content: @Composable () -> Unit) {
    Box(modifier.size(size).semantics { contentDescription = label }.action(CircleShape, fill, click),
        contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Jump(forward: Boolean, move: (Long) -> Unit) {
    val label = if (forward) tr("Forward 10 seconds", "تقديم ١٠ ثوانٍ")
        else tr("Rewind 10 seconds", "إرجاع ١٠ ثوانٍ")
    ControlButton(label, { move(if (forward) 10_000 else -10_000) }, size = if (LocalTv.current) 58.dp else 50.dp) {
        Canvas(Modifier.size(32.dp)) {
            scale(if (forward) 1f else -1f, 1f) {
                val s = size.width / 32
                drawArc(White, -55f, 312f, false, Offset(3*s, 5*s), Size(26*s, 25*s),
                    style = Stroke(2*s, cap = StrokeCap.Round))
                drawPath(Path().apply { moveTo(15*s,0f); lineTo(22*s,5*s); lineTo(15*s,10*s); close() }, White)
            }
        }
        Label(tr("10","١٠"), 12, White, FontWeight.Bold, Modifier.padding(top=3.dp))
    }
}

@Composable
internal fun Transport(playing: Boolean, failed: Boolean, canSeek: Boolean, toggle: () -> Unit, move: (Long) -> Unit) {
    val focus = remember { FocusRequester() }
    val tv = LocalTv.current
    val label = when {
        failed -> tr("Retry","إعادة المحاولة")
        playing -> tr("Pause","إيقاف مؤقت")
        else -> tr("Play","تشغيل")
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(if (tv) 44.dp else 30.dp)) {
            if (canSeek && !failed) Jump(false, move)
            ControlButton(label, toggle, Modifier.focusRequester(focus), if (tv) 76.dp else 62.dp, Lime) {
                when {
                    failed -> Icon(Icons.Default.Refresh, null, Modifier.size(34.dp), tint=Navy)
                    !playing -> Icon(Icons.Default.PlayArrow, null, Modifier.size(42.dp), tint=Navy)
                    else -> Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        repeat(2) { Box(Modifier.size(7.dp, 25.dp).background(Navy, Pill)) }
                    }
                }
            }
            if (canSeek && !failed) Jump(true, move)
        }
    }
    if (tv) LaunchedEffect(failed) { focus.requestFocus() }
}

private fun elapsed(ms: Long, ar: Boolean): String =
    String.format(if (ar) Locale("ar") else Locale.US, "%d:%02d", ms / 60_000, ms / 1_000 % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackBar(player: Player, goLive: () -> Unit, source: String, sources: () -> Unit,
                         quality: String, settings: () -> Unit, scrubbing: (Boolean) -> Unit) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    var timeline by remember(player) { mutableStateOf(player.seekWindow()) }
    var drag by remember(player) { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (true) {
            timeline = player.seekWindow()
            delay(500)
        }
    }
    DisposableEffect(Unit) { onDispose { scrubbing(false) } }
    Column {
        if (timeline.enabled) {
            val pos = drag?.let { (timeline.edge * it).toLong() } ?: timeline.position
            val lag = timeline.edge - pos
            val label = tr("Seek in broadcast", "التنقل في البث")
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(if (tv) 32.dp else 38.dp)) {
                    if (lag > 1500 || !timeline.live || drag != null) {
                        Label(if (timeline.live) "−" + elapsed(lag, ar) else elapsed(pos, ar), 14, White, FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                    }
                    if (tv) {
                        Box(Modifier.weight(1f).height(4.dp).background(White.copy(.32f), Pill)) {
                            Box(Modifier.fillMaxWidth(pos.toFloat()/timeline.edge).fillMaxHeight().background(Lime, Pill))
                        }
                    } else {
                        Slider(value=drag ?: (pos.toFloat()/timeline.edge), onValueChange = {
                            drag = it
                            scrubbing(true)
                        }, onValueChangeFinished = {
                            drag?.let { player.seekInWindow((timeline.edge * it).toLong()) }
                            drag = null
                            scrubbing(false)
                        }, modifier=Modifier.weight(1f).semantics { contentDescription = label },
                            colors=SliderDefaults.colors(thumbColor=Lime, activeTrackColor=Lime, inactiveTrackColor=White.copy(.32f)),
                            thumb = { Box(Modifier.size(13.dp).background(Lime, CircleShape)) },
                            track = { state ->
                                Box(Modifier.fillMaxWidth().height(4.dp).background(White.copy(.32f), Pill)) {
                                    Box(Modifier.fillMaxWidth(state.value).fillMaxHeight().background(Lime, Pill))
                                }
                            })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.height(48.dp).action(Pill, glass, goLive).padding(horizontal=14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(Coral, CircleShape))
                Spacer(Modifier.width(7.dp))
                Label(if (timeline.live && timeline.behind <= 1500) tr("LIVE", "مباشر") else tr("Go live","البث المباشر"),
                    14, White, FontWeight.Black)
            }
            Label(source, 15, White, FontWeight.Medium, Modifier.weight(1f))
            Action(quality, icon = { Icon(Icons.Default.Settings, null, Modifier.size(19.dp), tint=it) }, onClick=settings)
            Action(tr("Sources","المصادر"), icon = { LineIcon(it) }, onClick=sources)
        }
    }
}

@Composable
internal fun GestureSurface(locked: Boolean, tap: () -> Unit, toggle: () -> Unit, move: (Long) -> Unit,
                            brightness: () -> Float, volume: () -> Float, adjust: (Boolean, Float) -> Unit) {
    val tv = LocalTv.current
    val onTap by rememberUpdatedState(tap)
    val onToggle by rememberUpdatedState(toggle)
    val onMove by rememberUpdatedState(move)
    var left by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf<Float?>(null) }
    Box(Modifier.fillMaxSize().pointerInput(tv, locked) {
        if (locked || tv) detectTapGestures { onTap() }
        else detectTapGestures(onTap = { onTap() }, onDoubleTap = { point ->
            when {
                point.x < size.width * .35 -> onMove(-10_000)
                point.x > size.width * .65 -> onMove(10_000)
                else -> onToggle()
            }
        })
    }.pointerInput(tv, locked) {
        if (!tv && !locked) detectVerticalDragGestures(
            onDragStart = { left = it.x < size.width / 2; level = if (left) brightness() else volume() },
            onDragEnd = { level = null }, onDragCancel = { level = null }
        ) { change, dy ->
            change.consume()
            level = ((level ?: 0f) - 1.35f * dy / size.height).coerceIn(if (left) .02f else 0f, 1f)
            adjust(left, level!!)
        }
    }, contentAlignment = Alignment.Center) {
        level?.let {
            val name = if (left) tr("Brightness", "السطوع") else tr("Volume", "الصوت")
            Label("$name   ${(it * 100).roundToInt()}%", 17, Lime, FontWeight.Bold,
                Modifier.background(Navy.copy(alpha=.94f), Pill).padding(horizontal=20.dp, vertical=12.dp))
        }
    }
}
