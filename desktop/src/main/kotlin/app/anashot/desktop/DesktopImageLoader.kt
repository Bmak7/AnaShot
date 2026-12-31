package app.anashot.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage
import java.util.Collections
import java.util.concurrent.TimeUnit

internal enum class LogoPlate { DARK, LIGHT, NONE }

internal data class LoadedDesktopImage(
    val bitmap: ImageBitmap,
    val plate: LogoPlate
)

internal object DesktopImageLoader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val cache: MutableMap<String, LoadedDesktopImage> = Collections.synchronizedMap(
        object : LinkedHashMap<String, LoadedDesktopImage>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LoadedDesktopImage>?): Boolean =
                size > 120
        }
    )

    suspend fun load(url: String?, maxDim: Int = 160): LoadedDesktopImage? {
        val clean = url?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        val cacheKey = if (maxDim == 160) clean else "$clean@$maxDim"
        cache[cacheKey]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(clean)
                    .header("User-Agent", "okhttp/4.12.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val bytes = resp.body?.bytes() ?: return@runCatching null
                    if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return@runCatching null
                    val rawImg = SkiaImage.makeFromEncoded(bytes)
                    try {
                        val plate = detectLogoPlate(rawImg)
                        val scaled = downscaleIfNeeded(rawImg, maxDim = maxDim)
                        val bitmap = try {
                            scaled.toComposeImageBitmap()
                        } finally {
                            if (scaled !== rawImg) scaled.close()
                        }
                        val loaded = LoadedDesktopImage(bitmap, plate)
                        cache[cacheKey] = loaded
                        loaded
                    } finally {
                        rawImg.close()
                    }
                }
            }.getOrNull()
        }
    }

    private fun downscaleIfNeeded(src: SkiaImage, maxDim: Int): SkiaImage {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(dstW, dstH)
        return try {
            surface.canvas.drawImageRect(
                src,
                org.jetbrains.skia.Rect.makeWH(dstW.toFloat(), dstH.toFloat())
            )
            surface.makeImageSnapshot()
        } finally {
            surface.close()
        }
    }

    private fun detectLogoPlate(image: SkiaImage): LogoPlate {
        return runCatching {
            val bmp = Bitmap.makeFromImage(image)
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            val stepX = (w / 20).coerceAtLeast(1)
            val stepY = (h / 20).coerceAtLeast(1)
            var transparent = 0
            var visible = 0
            var brightWhite = 0
            var lumSum = 0.0
            var total = 0
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val c = bmp.getColor(x, y)
                    val a = (c ushr 24) and 0xFF
                    total++
                    if (a < 100) {
                        transparent++
                    } else {
                        val r = ((c ushr 16) and 0xFF) / 255.0
                        val g = ((c ushr 8) and 0xFF) / 255.0
                        val b = (c and 0xFF) / 255.0
                        val lum = 0.299 * r + 0.587 * g + 0.114 * b
                        lumSum += lum
                        if (lum >= 0.80) brightWhite++
                        visible++
                    }
                    x += stepX
                }
                y += stepY
            }
            if (visible == 0) return@runCatching LogoPlate.DARK
            if (transparent < total * 0.08) {
                val corner = bmp.getColor((w / 20).coerceAtMost(w - 1), (h / 20).coerceAtMost(h - 1))
                val ca = (corner ushr 24) and 0xFF
                if (ca < 100) return@runCatching LogoPlate.DARK
                val cr = ((corner ushr 16) and 0xFF) / 255.0
                val cg = ((corner ushr 8) and 0xFF) / 255.0
                val cb = (corner and 0xFF) / 255.0
                val cLum = 0.299 * cr + 0.587 * cg + 0.114 * cb
                return@runCatching if (cLum >= 0.72) LogoPlate.LIGHT else LogoPlate.NONE
            }
            val whiteRatio = brightWhite.toDouble() / visible
            val avgLum = lumSum / visible
            if (whiteRatio >= 0.12 || avgLum >= 0.45) LogoPlate.DARK else LogoPlate.LIGHT
        }.getOrDefault(LogoPlate.DARK)
    }
}
