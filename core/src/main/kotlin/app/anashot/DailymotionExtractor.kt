package app.anashot

import app.anashot.api.Format
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class ExtractedDailymotionStream(
    val url: String,
    val format: Format,
    val quality: String? = null,
    val headers: Map<String, String> = DailymotionExtractor.PLAYBACK_HEADERS
)

/**
 * Extracts playable direct HLS (`.m3u8`) and MP4 (`.mp4`) streams from Dailymotion embed/video URLs
 * using Dailymotion's player metadata API (adapted from AnaStream's `DailyMotionExtractor` and
 * extended for FootArchives' `geo.dailymotion.com/player/{pid}.html?video={id}` embeds).
 */
object DailymotionExtractor {
    private const val MAX_METADATA_BYTES = 2 * 1024 * 1024
    private const val MAX_PLAYLIST_PEEK_BYTES = 256 * 1024

    internal const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    val PLAYBACK_HEADERS: Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Referer" to "https://www.dailymotion.com/",
        "Origin" to "https://www.dailymotion.com"
    )

    private val PATH_VIDEO_ID_REGEX = Regex(
        """dailymotion\.com/(?:video|embed/video|player/metadata/video)/([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE
    )
    private val SHORT_LINK_ID_REGEX = Regex(
        """(?:^|//)(?:www\.)?dai\.ly/([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE
    )
    private val VALID_ID_REGEX = Regex("""^[A-Za-z0-9]{4,20}$""")
    private val HLS_RESOLUTION_REGEX = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE)
    private val HLS_NAME_FALLBACK_REGEX = Regex("""NAME="(\d{3,4})p?"""", RegexOption.IGNORE_CASE)

    fun isDailymotionUrl(url: String?): Boolean {
        val parsed = url?.trim()?.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase(Locale.ROOT)
        return host == "dailymotion.com" ||
            host.endsWith(".dailymotion.com") ||
            host == "dai.ly" ||
            host.endsWith(".dai.ly")
    }

    fun extractVideoId(url: String?): String? {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parsed = raw.toHttpUrlOrNull()
        if (parsed != null && isDailymotionUrl(raw)) {
            parsed.queryParameter("video")?.trim()?.takeIf { VALID_ID_REGEX.matches(it) }?.let { return it }
            parsed.queryParameter("id")?.trim()?.takeIf { VALID_ID_REGEX.matches(it) }?.let { return it }
        }
        PATH_VIDEO_ID_REGEX.find(raw)?.groupValues?.getOrNull(1)?.takeIf { VALID_ID_REGEX.matches(it) }?.let { return it }
        SHORT_LINK_ID_REGEX.find(raw)?.groupValues?.getOrNull(1)?.takeIf { VALID_ID_REGEX.matches(it) }?.let { return it }
        return null
    }

    /**
     * Pure parser for Dailymotion `/player/metadata/video/{id}` JSON responses.
     * Prioritizes direct `qualities` MP4/HLS streams and falls back to `advertising.ad_url` when `.m3u8`.
     */
    fun parseMetadataStreams(jsonText: String): List<ExtractedDailymotionStream> = runCatching {
        val root = JSONObject(jsonText)
        val out = mutableListOf<ExtractedDailymotionStream>()
        val seen = HashSet<String>()

        fun addStream(rawUrl: String?, mimeType: String?, qualityKey: String?) {
            val clean = rawUrl?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return
            if (!seen.add(clean)) return
            val lowerUrl = clean.lowercase(Locale.ROOT)
            val lowerType = mimeType.orEmpty().lowercase(Locale.ROOT)
            val format = when {
                "mpegurl" in lowerType || ".m3u8" in lowerUrl -> Format.HLS
                "mp4" in lowerType || ".mp4" in lowerUrl -> Format.MP4
                else -> return
            }
            val cleanQuality = when {
                qualityKey.isNullOrBlank() || qualityKey.equals("auto", ignoreCase = true) -> null
                qualityKey.all(Char::isDigit) -> "${qualityKey}p"
                else -> cleanStreamQuality(qualityKey) ?: qualityKey
            }
            out += ExtractedDailymotionStream(
                url = clean,
                format = format,
                quality = cleanQuality,
                headers = PLAYBACK_HEADERS
            )
        }

        val qualities = root.optJSONObject("qualities")
        if (qualities != null) {
            // 1. Check explicit numeric qualities (prefer highest resolution first, e.g. 1080 -> 720 -> 480)
            val numericKeys = mutableListOf<Pair<Int, String>>()
            val keys = qualities.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val num = k.removeSuffix("p").toIntOrNull()
                if (num != null) numericKeys += num to k
            }
            numericKeys.sortedByDescending { it.first }.forEach { (_, key) ->
                val arr: JSONArray = qualities.optJSONArray(key) ?: return@forEach
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    addStream(item.optString("url"), item.optString("type"), key)
                }
            }

            // 2. Adaptive HLS master playlist in qualities["auto"] (carries all video + AAC audio tracks + subtitles)
            val autoArr = qualities.optJSONArray("auto")
            if (autoArr != null) {
                for (i in 0 until autoArr.length()) {
                    val item = autoArr.optJSONObject(i) ?: continue
                    addStream(item.optString("url"), item.optString("type"), "auto")
                }
            }
        }

        // 3. Fallback matching AnaStream's DailyMotionExtractor (`advertising.ad_url` when it points to `.m3u8`)
        if (out.isEmpty()) {
            val adUrl = root.optJSONObject("advertising")?.optString("ad_url")?.trim()
            if (!adUrl.isNullOrBlank() && ".m3u8" in adUrl.lowercase(Locale.ROOT)) {
                addStream(adUrl, "application/x-mpegURL", null)
            }
        }

        out
    }.getOrDefault(emptyList())

    /**
     * Parses a Dailymotion `#EXTM3U` master playlist to detect the highest available video resolution label
     * (e.g., `"1080p"`, `"720p"`, `"480p"`). Returns `null` if the payload is not a valid `#EXTM3U` playlist
     * (for instance, a VMAP XML ad response).
     */
    fun inspectMasterPlaylistQuality(playlistText: String): Pair<Boolean, String?> {
        val trimmed = playlistText.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (!trimmed.startsWith("#EXTM3U", ignoreCase = true)) {
            return false to null
        }
        var maxHeight = 0
        for (m in HLS_RESOLUTION_REGEX.findAll(trimmed)) {
            val h = m.groupValues[1].toIntOrNull() ?: 0
            if (h > maxHeight) maxHeight = h
        }
        if (maxHeight == 0) {
            for (m in HLS_NAME_FALLBACK_REGEX.findAll(trimmed)) {
                val h = m.groupValues[1].toIntOrNull() ?: 0
                if (h > maxHeight) maxHeight = h
            }
        }
        val label = when {
            maxHeight >= 2160 -> "4K"
            maxHeight >= 1080 -> "1080p"
            maxHeight >= 720 -> "720p"
            maxHeight >= 480 -> "480p"
            maxHeight >= 360 -> "360p"
            maxHeight > 0 -> "${maxHeight}p"
            else -> "Auto HLS"
        }
        return true to label
    }

    /**
     * Fetches Dailymotion metadata API with the required embed `Referer` header and verifies any
     * returned HLS master playlist actually serves `#EXTM3U` (never VMAP XML).
     */
    fun extract(
        embedUrl: String,
        videoIdOverride: String? = null,
        client: OkHttpClient
    ): List<ExtractedDailymotionStream> {
        val videoId = videoIdOverride?.trim()?.takeIf { VALID_ID_REGEX.matches(it) }
            ?: extractVideoId(embedUrl)
            ?: return emptyList()

        val metadataUrl = "https://www.dailymotion.com/player/metadata/video/$videoId"
        val referer = embedUrl.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: "https://www.dailymotion.com/embed/video/$videoId"

        val metadataJson = runCatching {
            val req = Request.Builder()
                .url(metadataUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referer)
                .header("Accept", "application/json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                readBounded(resp, MAX_METADATA_BYTES)
            }
        }.getOrNull() ?: return emptyList()

        val candidates = parseMetadataStreams(metadataJson)
        if (candidates.isEmpty()) return emptyList()

        val verified = mutableListOf<ExtractedDailymotionStream>()
        for (stream in candidates) {
            if (stream.format == Format.MP4) {
                verified += stream
                continue
            }
            // Verify HLS playlist returns real #EXTM3U (rejects VMAP XML ad URLs) and detect peak resolution
            val playlistText = runCatching {
                val req = Request.Builder()
                    .url(stream.url)
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.dailymotion.com/")
                    .header("Origin", "https://www.dailymotion.com")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    readBounded(resp, MAX_PLAYLIST_PEEK_BYTES)
                }
            }.getOrNull()

            if (playlistText != null) {
                val (isValidHls, detectedQuality) = inspectMasterPlaylistQuality(playlistText)
                if (isValidHls) {
                    verified += stream.copy(quality = stream.quality ?: detectedQuality)
                }
            }
        }
        return verified
    }

    private fun readBounded(response: okhttp3.Response, maxBytes: Int): String? {
        val body = response.body ?: return null
        if (body.contentLength() > maxBytes) return null
        val source = body.source()
        source.request((maxBytes + 1).toLong())
        if (source.buffer.size > maxBytes) return null
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return source.readString(charset)
    }
}
