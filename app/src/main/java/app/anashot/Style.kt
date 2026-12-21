package app.anashot

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal val Navy = Color(0xff091019)
internal val Panel = Color(0xff151e2b)
internal val White = Color(0xfff6f8fc)
internal val Muted = Color(0xffabb9cc)
internal val Lime = Color(0xffc1fc59)
internal val Coral = Color(0xffff7184)
internal val Pill = RoundedCornerShape(50)

@Composable
internal fun Label(
    value: String, size: Int, color: Color = White, weight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier, lines: Int = 1, center: Boolean = false
) {
    Text(value, modifier, color, fontSize = size.sp, fontWeight = weight,
        lineHeight = (size * 1.3).sp, textAlign = if (center) TextAlign.Center else TextAlign.Start,
        overflow = TextOverflow.Ellipsis, maxLines = lines)
}

/** Keep focus independent of the selected tab. The ring is outside the hit area. */
@Composable
internal fun Modifier.action(
    shape: RoundedCornerShape = Pill, fill: Color = Color.Transparent, click: () -> Unit
): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }
        .drawBehind {
            if (focused) {
                val extra = 4.dp.toPx()
                val outline = shape.createOutline(
                    androidx.compose.ui.geometry.Size(size.width + 2*extra, size.height + 2*extra),
                    layoutDirection, this
                )
                translate(-extra, -extra) { drawOutline(outline, Lime, style = Stroke(2.dp.toPx())) }
            }
        }
        .clip(shape).background(fill).clickable(role = Role.Button, onClick = click)
}

@Composable
internal fun Action(
    text: String, modifier: Modifier = Modifier, primary: Boolean = false,
    icon: (@Composable (Color) -> Unit)? = null, onClick: () -> Unit
) {
    val ink = if (primary) Navy else White
    Row(modifier.heightIn(min = if (LocalTv.current) 42.dp else 48.dp)
        .border(1.dp, White.copy(alpha = .12f), Pill)
        .action(fill = if (primary) Lime else White.copy(alpha = .09f), click = onClick)
        .padding(horizontal = if (LocalTv.current) 20.dp else 15.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) {
            icon(ink)
            Spacer(Modifier.width(6.dp))
        }
        Label(text, 15, ink, FontWeight.Bold)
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
internal fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(30.dp)) {
            scale(size.width / 42f, pivot = Offset.Zero) {
                drawPath(brand, Lime)
                drawPath(arrow, White)
            }
        }
        Text("AnaShot", color = White, fontSize = 25.sp, fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
    }
}

@Composable
internal fun LineIcon(color: Color, cup: Boolean = false) {
    Canvas(Modifier.size(if (cup) 16.dp else 19.dp)) {
        scale(size.width/24, pivot = Offset.Zero) {
            drawPath(if (cup) trophy else layers, color, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val colors = listOf(0xffed4050, 0xff125dd5, 0xff804ddb, 0xffffba34, 0xff0ab694, 0xfff1592b,
    0xffa3daed, 0xffed3861, 0xff009464, 0xffd44632, 0xff786edf, 0xffe8a832).map { Color(it) }

@Composable
internal fun Emblem(index: Int, initial: String, diameter: Dp) {
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val color = colors[index % colors.size]
            val edge = if (index == 0) Color(0xfffff3ce) else if (index == 1) Color(0xffa8e6ff) else White
            val inside = lerp(color, Navy, .5f)
            scale(size.width/100f, pivot = Offset.Zero) {
                if (index % 3 == 1) {
                    drawCircle(color, 44f, Offset(50f,50f))
                    drawCircle(edge, 44f, Offset(50f,50f), style = Stroke(3.5f))
                    drawCircle(inside, 38f, Offset(50f,50f))
                    drawCircle(edge, 29f, Offset(50f,50f), style = Stroke(2f))
                } else {
                    drawPath(shield, color)
                    drawPath(shield, edge, style = Stroke(3.5f))
                    scale(.84f, pivot = Offset(50f,50f)) {
                        drawPath(shield, inside)
                        drawPath(shield, edge, style = Stroke(1.8f))
                    }
                }
                if (index == 0) drawPath(bird, edge)
                if (index == 1) drawPath(boat, White)
            }
        }
        if (index > 1) Text(initial, color = White, fontSize = (diameter.value * .41f).sp,
            fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
internal fun BoxScope.MatchBackdrop() {
    Canvas(Modifier.matchParentSize()) {
        drawRect(Brush.horizontalGradient(listOf(Color(0xff321c2b), Color(0xff111b27), Color(0xff132545))))
        for (side in 0..1) {
            val x = size.width * side
            val tint = if (side == 0) Color(0xffc63542) else Color(0xff0958df)
            drawRect(Brush.radialGradient(listOf(tint.copy(alpha=.75f), Color.Transparent),
                Offset(x, size.height*1.29f), size.width*.47f + size.height*.36f))
            scale(if (side == 0) 1f else -1f, 1f) {
                scale(size.width/1100, size.height/322, pivot = Offset.Zero) {
                    repeat(23) { i ->
                        val wave = Path().apply {
                            moveTo(-50f, 30f + i*12)
                            quadraticTo(40f + i*9, 300f-i*6, 405f + i*4, 372f)
                        }
                        drawPath(wave, lerp(tint, White, .36f).copy(alpha=.38f-i*.012f), style = Stroke(1.5f))
                    }
                }
            }
        }
    }
}
