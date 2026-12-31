package app.anashot.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight inline vector icons replacing the ~20 MB `material-icons-extended` dependency.
 */
internal object DesktopIcons {
    private fun vec(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    val Matches: ImageVector by lazy {
        vec("Matches") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(6f, 4f); lineTo(18f, 4f); lineTo(18f, 10f)
                curveTo(18f, 13.5f, 15.5f, 16f, 12f, 16f)
                curveTo(8.5f, 16f, 6f, 13.5f, 6f, 10f); close()
                moveTo(6f, 6f); lineTo(3f, 6f); curveTo(3f, 10f, 4.5f, 11.5f, 6f, 11.5f)
                moveTo(18f, 6f); lineTo(21f, 6f); curveTo(21f, 10f, 19.5f, 11.5f, 18f, 11.5f)
                moveTo(12f, 16f); lineTo(12f, 20f)
                moveTo(8f, 20f); lineTo(16f, 20f)
            }
        }
    }

    val Tv: ImageVector by lazy {
        vec("Tv") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3f, 6f); lineTo(21f, 6f); lineTo(21f, 17f); lineTo(3f, 17f); close()
                moveTo(8f, 20f); lineTo(16f, 20f)
                moveTo(12f, 17f); lineTo(12f, 20f)
            }
        }
    }

    val BarChart: ImageVector by lazy {
        vec("BarChart") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 13f); lineTo(8f, 13f); lineTo(8f, 20f); lineTo(5f, 20f); close()
                moveTo(10.5f, 5f); lineTo(13.5f, 5f); lineTo(13.5f, 20f); lineTo(10.5f, 20f); close()
                moveTo(16f, 9f); lineTo(19f, 9f); lineTo(19f, 20f); lineTo(16f, 20f); close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        vec("Pause") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
                moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
            }
        }
    }

    val Replay10: ImageVector by lazy {
        vec("Replay10") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 5f); lineTo(9f, 2.5f); moveTo(12f, 5f); lineTo(9f, 7.5f)
                moveTo(12f, 5f)
                curveTo(16.4f, 5f, 20f, 8.6f, 20f, 13f)
                curveTo(20f, 17.4f, 16.4f, 21f, 12f, 21f)
                curveTo(7.6f, 21f, 4f, 17.4f, 4f, 13f)
            }
        }
    }

    val Forward10: ImageVector by lazy {
        vec("Forward10") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 5f); lineTo(15f, 2.5f); moveTo(12f, 5f); lineTo(15f, 7.5f)
                moveTo(12f, 5f)
                curveTo(7.6f, 5f, 4f, 8.6f, 4f, 13f)
                curveTo(4f, 17.4f, 7.6f, 21f, 12f, 21f)
                curveTo(16.4f, 21f, 20f, 17.4f, 20f, 13f)
            }
        }
    }

    val VolumeUp: ImageVector by lazy {
        vec("VolumeUp") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 9f); lineTo(7f, 9f); lineTo(12f, 4f); lineTo(12f, 20f); lineTo(7f, 15f); lineTo(3f, 15f); close()
            }
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(15.5f, 8.5f); curveTo(17.2f, 10.2f, 17.2f, 13.8f, 15.5f, 15.5f)
                moveTo(18.5f, 6f); curveTo(21.5f, 9.2f, 21.5f, 14.8f, 18.5f, 18f)
            }
        }
    }

    val VolumeOff: ImageVector by lazy {
        vec("VolumeOff") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 9f); lineTo(7f, 9f); lineTo(12f, 4f); lineTo(12f, 20f); lineTo(7f, 15f); lineTo(3f, 15f); close()
            }
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(16f, 9f); lineTo(21f, 15f)
                moveTo(21f, 9f); lineTo(16f, 15f)
            }
        }
    }

    val Quality: ImageVector by lazy {
        vec("Quality") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f); lineTo(20f, 6f); lineTo(20f, 18f); lineTo(4f, 18f); close()
                moveTo(7f, 9.5f); lineTo(7f, 14.5f)
                moveTo(11f, 9.5f); lineTo(11f, 14.5f)
                moveTo(7f, 12f); lineTo(11f, 12f)
                moveTo(14f, 9.5f); lineTo(16.5f, 9.5f); curveTo(17.8f, 9.5f, 17.8f, 14.5f, 16.5f, 14.5f); lineTo(14f, 14.5f); close()
            }
        }
    }

    val Fullscreen: ImageVector by lazy {
        vec("Fullscreen") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
                moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
                moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
                moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
            }
        }
    }

    val FullscreenExit: ImageVector by lazy {
        vec("FullscreenExit") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 4f); lineTo(9f, 9f); lineTo(4f, 9f)
                moveTo(15f, 4f); lineTo(15f, 9f); lineTo(20f, 9f)
                moveTo(20f, 15f); lineTo(15f, 15f); lineTo(15f, 20f)
                moveTo(4f, 15f); lineTo(9f, 15f); lineTo(9f, 20f)
            }
        }
    }

    val ErrorOutline: ImageVector by lazy {
        vec("ErrorOutline") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                moveTo(12f, 3f)
                curveTo(17f, 3f, 21f, 7f, 21f, 12f)
                curveTo(21f, 17f, 17f, 21f, 12f, 21f)
                curveTo(7f, 21f, 3f, 17f, 3f, 12f)
                curveTo(3f, 7f, 7f, 3f, 12f, 3f)
                moveTo(12f, 8f); lineTo(12f, 13f)
                moveTo(12f, 16.5f); lineTo(12f, 16.7f)
            }
        }
    }

    val Replays: ImageVector by lazy {
        vec("Replays") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f); lineTo(20f, 6f); lineTo(20f, 18f); lineTo(4f, 18f); close()
                moveTo(8f, 3.5f); lineTo(16f, 3.5f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(10f, 9.2f); lineTo(15.5f, 12f); lineTo(10f, 14.8f); close()
            }
        }
    }

    val StarOutline: ImageVector by lazy {
        vec("StarOutline") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f); lineTo(14.8f, 8.7f); lineTo(21f, 9.6f); lineTo(16.5f, 14f)
                lineTo(17.6f, 20.2f); lineTo(12f, 17.3f); lineTo(6.4f, 20.2f); lineTo(7.5f, 14f)
                lineTo(3f, 9.6f); lineTo(9.2f, 8.7f); close()
            }
        }
    }

    val Explore: ImageVector by lazy {
        vec("Explore") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f)
                curveTo(17f, 3f, 21f, 7f, 21f, 12f)
                curveTo(21f, 17f, 17f, 21f, 12f, 21f)
                curveTo(7f, 21f, 3f, 17f, 3f, 12f)
                curveTo(3f, 7f, 7f, 3f, 12f, 3f)
            }
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineJoin = StrokeJoin.Round) {
                moveTo(16.2f, 7.8f); lineTo(14.1f, 14.1f); lineTo(7.8f, 16.2f); lineTo(9.9f, 9.9f); close()
            }
        }
    }

    val ArrowBack: ImageVector by lazy {
        vec("ArrowBack") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(15f, 6f); lineTo(9f, 12f); lineTo(15f, 18f)
            }
        }
    }
}
