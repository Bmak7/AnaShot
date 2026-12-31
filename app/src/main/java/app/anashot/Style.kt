package app.anashot

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import java.util.Locale

// Stadium Broadcast OS Dark Palette (Carbon Obsidian + Pitch Lime + Electric Sky)
internal val Navy = Color(0xFF05080F)
internal val NavyElevated = Color(0xFF0A101A)
internal val Panel = Color(0xFF0F1724)
internal val PanelAlt = Color(0xFF152032)
internal val PanelHigh = Color(0xFF1D2C44)
internal val GlassSurface = Color(0xE80B121E)
internal val White = Color(0xFFF7FAFF)
internal val Muted = Color(0xFF9AB0CC)
internal val Dim = Color(0xFF647792)
internal val Lime = Color(0xFFC4FF4D)
internal val Coral = Color(0xFFFF4769)
internal val Gold = Color(0xFFF7B23B)
internal val Sky = Color(0xFF38BDF8)
internal val Pill = RoundedCornerShape(50)

@Composable
internal fun Label(
    value: String,
    size: Int,
    color: Color = White,
    weight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    center: Boolean = false,
    letterSpacing: TextUnit = TextUnit.Unspecified
) {
    Text(
        text = value,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontWeight = weight,
        letterSpacing = letterSpacing,
        lineHeight = (size * 1.28).sp,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        overflow = TextOverflow.Ellipsis,
        maxLines = lines
    )
}

/**
 * Unified touch, keyboard, and 10-foot TV D-pad interactive modifier.
 * Renders an unmistakable outer glow + crisp Lime focus ring on D-pad/keyboard focus
 * without shifting layout metrics, and supports optional long-press actions on both touch & TV.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.action(
    shape: RoundedCornerShape = Pill,
    fill: Color = Color.Transparent,
    scaleOnTvFocus: Boolean = false,
    longClick: (() -> Unit)? = null,
    click: () -> Unit
): Modifier {
    val tv = LocalTv.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (tv && scaleOnTvFocus && focused) 1.032f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "tv_action_scale"
    )
    val activeFill = if (tv && focused && fill == Color.Transparent) White.copy(alpha = 0.08f) else fill
    val clickModifier = if (longClick != null) {
        Modifier.combinedClickable(role = Role.Button, onClick = click, onLongClick = longClick)
    } else {
        Modifier.clickable(role = Role.Button, onClick = click)
    }
    return zIndex(if (tv && focused) 2f else 0f)
        .scale(scale)
        .onFocusChanged { focused = it.isFocused }
        .drawBehind {
            if (focused) {
                val glowPad = 6.dp.toPx()
                val glowOutline = shape.createOutline(
                    Size(size.width + 2 * glowPad, size.height + 2 * glowPad),
                    layoutDirection,
                    this
                )
                translate(-glowPad, -glowPad) {
                    drawOutline(glowOutline, Lime.copy(alpha = 0.22f), style = Stroke(6.dp.toPx()))
                }
                val ringPad = 3.5.dp.toPx()
                val ringOutline = shape.createOutline(
                    Size(size.width + 2 * ringPad, size.height + 2 * ringPad),
                    layoutDirection,
                    this
                )
                translate(-ringPad, -ringPad) {
                    drawOutline(ringOutline, Lime, style = Stroke(2.4.dp.toPx()))
                }
            }
        }
        .clip(shape)
        .background(activeFill)
        .then(clickModifier)
}

@Composable
internal fun Action(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    compact: Boolean = false,
    icon: (@Composable (Color) -> Unit)? = null,
    onClick: () -> Unit
) {
    val tv = LocalTv.current
    val ink = if (primary) Navy else White
    val minHeight = when {
        compact -> 38.dp
        tv -> 44.dp
        else -> 46.dp
    }
    Row(
        modifier
            .heightIn(min = minHeight)
            .border(
                width = 1.dp,
                color = if (primary) Lime.copy(alpha = 0.55f) else White.copy(alpha = 0.13f),
                shape = Pill
            )
            .action(
                shape = Pill,
                fill = if (primary) Lime else White.copy(alpha = 0.07f),
                click = onClick
            )
            .padding(
                horizontal = if (compact) 14.dp else if (tv) 20.dp else 16.dp,
                vertical = if (compact) 6.dp else 9.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            icon(ink)
            Spacer(Modifier.width(7.dp))
        }
        Label(text, if (compact) 13 else 14, ink, FontWeight.Bold)
    }
}

@Composable
internal fun IconOrb(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    active: Boolean = false,
    badgeDot: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = description }
            .border(
                1.dp,
                if (active) Lime.copy(alpha = 0.48f) else White.copy(alpha = 0.10f),
                shape
            )
            .action(
                shape = shape,
                fill = if (active) Lime.copy(alpha = 0.16f) else Panel.copy(alpha = 0.85f),
                click = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) Lime else White,
            modifier = Modifier.size(20.dp)
        )
        if (badgeDot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(7.dp)
                    .background(Lime, CircleShape)
            )
        }
    }
}

@Composable
internal fun PulsingDot(color: Color = Coral, size: Dp = 7.dp) {
    val transition = rememberInfiniteTransition(label = "live_dot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "live_dot_alpha"
    )
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size * 1.75f)
                .alpha(alpha * 0.28f)
                .background(color, CircleShape)
        )
        Box(
            Modifier
                .size(size)
                .alpha(alpha)
                .background(color, CircleShape)
        )
    }
}

@Composable
internal fun SourceBadgePill(text: String, highlighted: Boolean = false, accent: Color = Lime) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlighted) accent.copy(alpha = 0.14f) else White.copy(alpha = 0.07f),
        border = BorderStroke(
            0.8.dp,
            if (highlighted) accent.copy(alpha = 0.45f) else White.copy(alpha = 0.11f)
        )
    ) {
        Text(
            text = text,
            color = if (highlighted) accent else Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun QualityBadgePill(quality: String?) {
    val clean = quality?.trim()?.takeIf { it.isNotBlank() } ?: return
    val upper = clean.uppercase(Locale.ROOT)
    val accent = when {
        "4K" in upper || "UHD" in upper || "2160" in upper -> Gold
        "FHD" in upper || "1080" in upper -> Sky
        "HD" in upper || "720" in upper -> Lime
        else -> Muted
    }
    val highlighted = accent != Muted
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = if (highlighted) accent.copy(alpha = 0.15f) else White.copy(alpha = 0.07f),
        border = BorderStroke(0.8.dp, if (highlighted) accent.copy(alpha = 0.42f) else White.copy(alpha = 0.10f))
    ) {
        Text(
            text = upper,
            color = accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.4.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun BoxScope.AmbientStadiumBackground() {
    Canvas(Modifier.matchParentSize()) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF162C46).copy(alpha = 0.42f), Color.Transparent),
                center = Offset(size.width * 0.18f, -size.height * 0.08f),
                radius = size.width.coerceAtLeast(size.height) * 0.62f
            ),
            radius = size.width.coerceAtLeast(size.height) * 0.62f,
            center = Offset(size.width * 0.18f, -size.height * 0.08f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Lime.copy(alpha = 0.06f), Color.Transparent),
                center = Offset(size.width * 0.86f, size.height * 0.04f),
                radius = size.width.coerceAtLeast(size.height) * 0.45f
            ),
            radius = size.width.coerceAtLeast(size.height) * 0.45f,
            center = Offset(size.width * 0.86f, size.height * 0.04f)
        )
    }
}

private fun path(data: String) = PathParser().parsePathString(data).toPath()
private val brand = path("M1 37 16 3h9L42 36H31L20 15 11 37Z")
private val arrow = path("M16 38 21 25 28 34Z")
private val trophy = path("M6 3h12v6a6 6 0 0 1-12 0ZM6 5H2q0 7 5 7m11-7h4q0 7-5 7m-5 3v5m-4 1h8")
private val layers = path("M2 7 12 2 22 7 12 12ZM2 12 12 17 22 12M2 17 12 22 22 17")
private val shield = path("M11 16 50 5 89 16V49Q89 78 50 96 11 78 11 49Z")
private val bird = path("M19 33 44 39 49 50 54 39 81 33 67 46 76 45 58 58 50 73 42 58 24 45 33 46ZM43 35 50 26 57 35 50 44Z")
private val boat = path("M49 22 30 54H49ZM53 30V54H71ZM26 58H73L64 66H36Z")

@Composable
internal fun Brand(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .size(if (compact) 36.dp else 32.dp)
                .then(
                    if (compact) Modifier
                        .background(Lime.copy(alpha = 0.12f), RoundedCornerShape(11.dp))
                        .border(1.dp, Lime.copy(alpha = 0.28f), RoundedCornerShape(11.dp))
                        .padding(6.dp)
                    else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                scale(size.width / 42f, pivot = Offset.Zero) {
                    drawPath(brand, Lime)
                    drawPath(arrow, White)
                }
            }
        }
        if (!compact) {
            Text(
                "AnaShot",
                color = White,
                fontSize = 23.sp,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.8).sp
            )
        }
    }
}

@Composable
internal fun LineIcon(color: Color, cup: Boolean = false) {
    Canvas(Modifier.size(if (cup) 16.dp else 18.dp)) {
        scale(size.width / 24, pivot = Offset.Zero) {
            drawPath(
                if (cup) trophy else layers,
                color,
                style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

private val colors = listOf(
    0xffed4050, 0xff125dd5, 0xff804ddb, 0xffffba34, 0xff0ab694, 0xfff1592b,
    0xffa3daed, 0xffed3861, 0xff009464, 0xffd44632, 0xff786edf, 0xffe8a832
).map { Color(it) }

@Composable
internal fun Emblem(index: Int, initial: String, diameter: Dp) {
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val color = colors[Math.floorMod(index, colors.size)]
            val edge = if (index == 0) Color(0xfffff3ce) else if (index == 1) Color(0xffa8e6ff) else White
            val inside = lerp(color, Navy, .5f)
            scale(size.width / 100f, pivot = Offset.Zero) {
                if (index % 3 == 1) {
                    drawCircle(color, 44f, Offset(50f, 50f))
                    drawCircle(edge, 44f, Offset(50f, 50f), style = Stroke(3.5f))
                    drawCircle(inside, 38f, Offset(50f, 50f))
                    drawCircle(edge, 29f, Offset(50f, 50f), style = Stroke(2f))
                } else {
                    drawPath(shield, color)
                    drawPath(shield, edge, style = Stroke(3.5f))
                    scale(.84f, pivot = Offset(50f, 50f)) {
                        drawPath(shield, inside)
                        drawPath(shield, edge, style = Stroke(1.8f))
                    }
                }
                if (index == 0) drawPath(bird, edge)
                if (index == 1) drawPath(boat, White)
            }
        }
        if (index > 1) {
            Text(
                initial,
                color = White,
                fontSize = (diameter.value * .39f).sp,
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
        }
    }
}

/** Loads real team crest or league artwork via Coil, gracefully falling back to [Emblem]. */
@Composable
internal fun TeamCrest(
    imageUrl: String?,
    fallbackIndex: Int,
    name: String,
    diameter: Dp,
    modifier: Modifier = Modifier
) {
    val cleanUrl = imageUrl?.trim()?.takeIf { it.startsWith("http") }
    val initial = name.trim().take(1).uppercase()
    if (cleanUrl == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Emblem(fallbackIndex, initial, diameter)
        }
        return
    }
    val context = LocalContext.current
    val request = remember(cleanUrl) {
        ImageRequest.Builder(context)
            .data(cleanUrl)
            .addHeader("User-Agent", "okhttp/4.12.0")
            .crossfade(true)
            .build()
    }
    Box(
        modifier
            .size(diameter)
            .clip(CircleShape)
            .background(White.copy(alpha = 0.06f))
            .border(1.dp, White.copy(alpha = 0.12f), CircleShape)
            .padding((diameter * 0.12f).coerceAtLeast(3.dp)),
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        ) {
            when (painter.state) {
                is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent()
                else -> Emblem(fallbackIndex, initial, diameter * 0.78f)
            }
        }
    }
}

/**
 * GPU hardware-accelerated TV channel logo tile with zero main-thread bitmap pixel scanning.
 * Uses a balanced mid-slate glass plate so both light and dark channel logos contrast crisply
 * while scrolling thousands of Drama Live / IPTV channels at 120fps.
 */
@Composable
internal fun ChannelLogo(
    imageUrl: String?,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val cleanUrl = imageUrl?.trim()?.takeIf { it.startsWith("http") }
    val monogram = remember(name) {
        name.split(" ").filter { it.isNotBlank() }.take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "TV" }
    }
    val shape = RoundedCornerShape(13.dp)

    @Composable
    fun Fallback() {
        Box(
            Modifier
                .fillMaxSize()
                .background(Lime.copy(alpha = 0.12f), shape),
            contentAlignment = Alignment.Center
        ) {
            Text(monogram, color = Lime, fontWeight = FontWeight.Black, fontSize = (size.value * 0.28f).sp)
        }
    }

    if (cleanUrl == null) {
        Box(
            modifier
                .size(size)
                .clip(shape)
                .background(PanelAlt)
                .border(1.dp, White.copy(alpha = 0.08f), shape)
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) { Fallback() }
        return
    }

    val context = LocalContext.current
    val request = remember(cleanUrl) {
        ImageRequest.Builder(context)
            .data(cleanUrl)
            .memoryCacheKey(cleanUrl)
            .diskCacheKey(cleanUrl)
            .addHeader("User-Agent", "okhttp/4.12.0")
            .allowHardware(true)
            .crossfade(false)
            .build()
    }
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF1E2B40), Color(0xFF141E2E))
                )
            )
            .border(1.dp, White.copy(alpha = 0.12f), shape)
            .padding(3.dp),
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = request,
            contentDescription = name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        ) {
            when (painter.state) {
                is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent()
                else -> Fallback()
            }
        }
    }
}

/** GPU-accelerated circular player portrait with jersey/monogram fallback. */
@Composable
internal fun PlayerPortrait(
    imageUrl: String?,
    name: String,
    diameter: Dp,
    badgeText: String? = null,
    modifier: Modifier = Modifier
) {
    val cleanUrl = imageUrl?.trim()?.takeIf { it.startsWith("http") }
    val initials = remember(name) {
        name.split(" ").filter { it.isNotBlank() }.take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "P" }
    }
    val context = LocalContext.current
    val request = remember(cleanUrl) {
        cleanUrl?.let {
            ImageRequest.Builder(context)
                .data(it)
                .memoryCacheKey(it)
                .diskCacheKey(it)
                .addHeader("User-Agent", "okhttp/4.12.0")
                .addHeader("Accept", "image/webp,image/png,image/*;q=0.8")
                .allowHardware(true)
                .crossfade(true)
                .build()
        }
    }
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(PanelHigh, PanelAlt)
                    )
                )
                .border(1.dp, White.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (request == null) {
                Text(
                    initials,
                    color = Lime,
                    fontSize = (diameter.value * 0.32f).sp,
                    fontWeight = FontWeight.Black
                )
            } else {
                SubcomposeAsyncImage(
                    model = request,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize()
                ) {
                    when (painter.state) {
                        is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent()
                        else -> Text(
                            initials,
                            color = Lime,
                            fontSize = (diameter.value * 0.32f).sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }
        }
        if (!badgeText.isNullOrBlank()) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .background(NavyElevated, Pill)
                    .border(1.dp, Lime.copy(alpha = 0.55f), Pill)
                    .padding(horizontal = 4.5.dp, vertical = 1.dp)
            ) {
                Text(
                    badgeText,
                    color = Lime,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    }
}

@Composable
internal fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp)
) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val shift by transition.animateFloat(
        initialValue = -300f,
        targetValue = 700f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_shift"
    )
    val brush = Brush.linearGradient(
        colors = listOf(Panel, PanelAlt, Panel),
        start = Offset(shift, 0f),
        end = Offset(shift + 280f, 0f)
    )
    Box(modifier.clip(shape).background(brush))
}

@Composable
internal fun BoxScope.MatchBackdrop(isLive: Boolean = false) {
    Canvas(Modifier.matchParentSize()) {
        drawRect(
            Brush.horizontalGradient(
                listOf(
                    Color(0xFF281322),
                    Color(0xFF0C1422),
                    Color(0xFF0F213F)
                )
            )
        )
        // Subtle pitch geometry: halfway line + center circle
        val pitchColor = White.copy(alpha = 0.045f)
        val centerX = size.width * 0.5f
        val centerY = size.height * 0.5f
        drawLine(
            color = pitchColor,
            start = Offset(centerX, size.height * 0.08f),
            end = Offset(centerX, size.height * 0.92f),
            strokeWidth = 1.2.dp.toPx()
        )
        drawCircle(
            color = pitchColor,
            radius = (size.height * 0.28f).coerceAtMost(size.width * 0.14f),
            center = Offset(centerX, centerY),
            style = Stroke(width = 1.2.dp.toPx())
        )
        if (isLive) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Coral.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(centerX, size.height * 0.16f),
                    radius = size.height * 0.65f
                ),
                radius = size.height * 0.65f,
                center = Offset(centerX, size.height * 0.16f)
            )
        }
        for (side in 0..1) {
            val x = size.width * side
            val tint = if (side == 0) Color(0xFFD9364E) else Color(0xFF1467F0)
            drawRect(
                Brush.radialGradient(
                    listOf(tint.copy(alpha = .62f), Color.Transparent),
                    Offset(x, size.height * 1.22f),
                    size.width * .48f + size.height * .36f
                )
            )
            scale(if (side == 0) 1f else -1f, 1f) {
                scale(size.width / 1100, size.height / 322, pivot = Offset.Zero) {
                    repeat(18) { i ->
                        val wave = Path().apply {
                            moveTo(-50f, 36f + i * 14)
                            quadraticTo(42f + i * 10, 300f - i * 6, 405f + i * 4, 372f)
                        }
                        drawPath(
                            wave,
                            lerp(tint, White, .36f).copy(alpha = .30f - i * .013f),
                            style = Stroke(1.4f)
                        )
                    }
                }
            }
        }
    }
}
