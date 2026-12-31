package app.anashot.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Navy = Color(0xff05080f)
internal val Panel = Color(0xff0e1525)
internal val PanelAlt = Color(0xff151f34)
internal val White = Color(0xfff6f9ff)
internal val Muted = Color(0xff94a5c0)
internal val Dim = Color(0xff62738e)
internal val Lime = Color(0xffc4ff4d)
internal val Coral = Color(0xffff4769)
internal val Gold = Color(0xfffbb124)
internal val Pill = RoundedCornerShape(50)

private fun parsePath(data: String) = PathParser().parsePathString(data).toPath()
private val brandPath = parsePath("M1 37 16 3h9L42 36H31L20 15 11 37Z")
private val arrowPath = parsePath("M16 38 21 25 28 34Z")
private val shieldPath = parsePath("M11 16 50 5 89 16V49Q89 78 50 96 11 78 11 49Z")
private val emblemColors = listOf(
    0xffed4050, 0xff125dd5, 0xff804ddb, 0xffffba34, 0xff0ab694, 0xfff1592b,
    0xffa3daed, 0xffed3861, 0xff009464, 0xffd44632, 0xff786edf, 0xffe8a832
).map { Color(it) }

@Composable
internal fun DesktopBrand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(28.dp)) {
            scale(size.width / 42f, pivot = Offset.Zero) {
                drawPath(brandPath, Lime)
                drawPath(arrowPath, White)
            }
        }
        Text(
            "AnaShot",
            color = White,
            fontSize = 22.sp,
            fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.8).sp
        )
    }
}

@Composable
internal fun DesktopLabel(
    value: String,
    size: Int,
    color: Color = White,
    weight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    center: Boolean = false
) {
    Text(
        text = value,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        fontWeight = weight,
        lineHeight = (size * 1.28).sp,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        overflow = TextOverflow.Ellipsis,
        maxLines = lines
    )
}

@Composable
internal fun DesktopPulsingDot(color: Color = Coral, size: Dp = 7.dp) {
    val transition = rememberInfiniteTransition()
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        )
    )
    Box(Modifier.size(size).alpha(alpha).background(color, CircleShape))
}

@Composable
internal fun DesktopBadgePill(text: String, highlighted: Boolean = false, accent: Color = Lime) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlighted) accent.copy(alpha = 0.14f) else White.copy(alpha = 0.08f),
        border = BorderStroke(
            0.8.dp,
            if (highlighted) accent.copy(alpha = 0.45f) else White.copy(alpha = 0.12f)
        )
    ) {
        Text(
            text = text,
            color = if (highlighted) accent else Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun DesktopEmblem(index: Int, initial: String, diameter: Dp) {
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = emblemColors[Math.floorMod(index, emblemColors.size)]
            val inside = lerp(c, Navy, 0.5f)
            scale(size.width / 100f, pivot = Offset.Zero) {
                drawPath(shieldPath, c)
                drawPath(shieldPath, White, style = Stroke(3.5f))
                scale(0.84f, pivot = Offset(50f, 50f)) {
                    drawPath(shieldPath, inside)
                }
            }
        }
        Text(
            initial,
            color = White,
            fontSize = (diameter.value * 0.38f).sp,
            fontWeight = FontWeight.Black,
            maxLines = 1
        )
    }
}

@Composable
internal fun DesktopTeamCrest(
    imageUrl: String?,
    fallbackIndex: Int,
    name: String,
    diameter: Dp,
    modifier: Modifier = Modifier
) {
    val initial = name.trim().take(1).uppercase().ifBlank { "?" }
    val loaded by produceState<LoadedDesktopImage?>(initialValue = null, imageUrl) {
        value = DesktopImageLoader.load(imageUrl)
    }
    Box(
        modifier
            .size(diameter)
            .clip(CircleShape)
            .background(White.copy(alpha = 0.05f))
            .border(1.dp, White.copy(alpha = 0.10f), CircleShape)
            .padding((diameter * 0.12f).coerceAtLeast(3.dp)),
        contentAlignment = Alignment.Center
    ) {
        val img = loaded?.bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            DesktopEmblem(fallbackIndex, initial, diameter * 0.8f)
        }
    }
}

@Composable
internal fun DesktopPlayerPortrait(
    imageUrl: String?,
    name: String,
    diameter: Dp,
    badgeText: String? = null,
    modifier: Modifier = Modifier
) {
    val initials = name.trim().split(" ").filter { it.isNotBlank() }.take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "P" }
    val loaded by produceState<LoadedDesktopImage?>(initialValue = null, imageUrl) {
        value = DesktopImageLoader.load(imageUrl)
    }
    Box(modifier.size(diameter)) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(PanelAlt)
                .border(1.dp, White.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val img = loaded?.bitmap
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    initials,
                    color = Lime,
                    fontWeight = FontWeight.Black,
                    fontSize = (diameter.value * 0.30f).sp
                )
            }
        }
        if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = Pill,
                color = Navy,
                border = BorderStroke(1.dp, Lime.copy(alpha = 0.45f)),
                modifier = Modifier.align(Alignment.BottomEnd)
            ) {
                Text(
                    badgeText,
                    color = Lime,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
    }
}

@Composable
internal fun DesktopChannelLogo(
    imageUrl: String?,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val monogram = name.split(" ").filter { it.isNotBlank() }.take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "TV" }
    val shape = RoundedCornerShape(12.dp)
    val loaded by produceState<LoadedDesktopImage?>(initialValue = null, imageUrl) {
        value = DesktopImageLoader.load(imageUrl)
    }
    val plateColor = when (loaded?.plate) {
        LogoPlate.LIGHT -> Color(0xFFF4F6FA)
        LogoPlate.NONE -> Color.Transparent
        else -> PanelAlt
    }
    val innerPad = when (loaded?.plate) {
        LogoPlate.NONE -> 0.dp
        null -> 3.dp
        else -> 2.dp
    }
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(plateColor)
            .border(1.dp, White.copy(alpha = if (loaded?.plate == LogoPlate.LIGHT) 0.16f else 0.08f), shape)
            .padding(innerPad),
        contentAlignment = Alignment.Center
    ) {
        val img = loaded?.bitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(Lime.copy(alpha = 0.12f), shape),
                contentAlignment = Alignment.Center
            ) {
                Text(monogram, color = Lime, fontWeight = FontWeight.Black, fontSize = (size.value * 0.28f).sp)
            }
        }
    }
}

@Composable
internal fun BoxScope.DesktopMatchBackdrop() {
    Canvas(Modifier.matchParentSize()) {
        drawRect(Brush.horizontalGradient(listOf(Color(0xff2a1523), Color(0xff0d1522), Color(0xff102241))))
        for (side in 0..1) {
            val x = size.width * side
            val tint = if (side == 0) Color(0xffd23648) else Color(0xff1162ea)
            drawRect(
                Brush.radialGradient(
                    listOf(tint.copy(alpha = 0.58f), Color.Transparent),
                    Offset(x, size.height * 1.2f),
                    size.width * 0.45f + size.height * 0.35f
                )
            )
        }
    }
}
