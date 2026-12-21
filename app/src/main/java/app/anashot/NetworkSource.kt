package app.anashot

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.anashot.api.Format
import app.anashot.api.Stream
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

private val baseClient = OkHttpClient.Builder()
    .followRedirects(true)
    .followSslRedirects(true)
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()

private fun HttpUrl.allowed(): Boolean {
    if (username.isNotEmpty() || password.isNotEmpty()) return false
    if (isHttps) return true
    if (BuildConfig.LAB) return host == "127.0.0.1" && port == 18731
    return scheme.equals("http", ignoreCase = true)
}

/**
 * Add headers at the network layer, preserving origin scoping for sensitive headers while safely
 * allowing non-ASCII UTF-8 headers (used by live CDNs such as YacineTV) via addUnsafeNonAscii.
 */
internal fun streamClient(stream: Stream): OkHttpClient {
    val origin = stream.url.toHttpUrl()
    require(origin.allowed()) { "Disallowed stream origin" }
    val blocked = setOf("host", "connection", "content-length", "transfer-encoding", "range")
    val headers = stream.headers.filterKeys { it.lowercase() !in blocked }
    val userAgent = headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value

    return baseClient.newBuilder().addNetworkInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        if (!url.allowed()) throw IOException("Disallowed stream address")
        val sameOrigin = url.host == origin.host && url.port == origin.port && url.scheme == origin.scheme
        val builder = request.newBuilder()
        val headerBuilder = request.headers.newBuilder()
        try {
            if (sameOrigin) {
                for ((key, value) in headers) {
                    val clean = value.replace("\r", "").replace("\n", "")
                    headerBuilder.removeAll(key)
                    headerBuilder.addUnsafeNonAscii(key, clean)
                }
            } else if (!userAgent.isNullOrBlank()) {
                val cleanUa = userAgent.replace("\r", "").replace("\n", "")
                headerBuilder.removeAll("User-Agent")
                headerBuilder.addUnsafeNonAscii("User-Agent", cleanUa)
            }
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid stream headers")
        }
        builder.headers(headerBuilder.build())
        chain.proceed(builder.build())
    }.build()
}

@UnstableApi
private object LiveLoadPolicy : DefaultLoadErrorHandlingPolicy(1) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val http = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
        // Return expired links to the provider immediately. Limit Media3's own retries
        // so the outer recovery loop can move on to another source.
        if (http?.responseCode in listOf(401, 403, 410) || loadErrorInfo.errorCount > 1) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

@UnstableApi
internal fun networkSource(stream: Stream): MediaSource {
    val factory = OkHttpDataSource.Factory(streamClient(stream))
    val item = MediaItem.Builder().setUri(stream.url)
    return when (stream.format) {
        Format.HLS -> HlsMediaSource.Factory(factory)
            .setAllowChunklessPreparation(true)
            .setLoadErrorHandlingPolicy(LiveLoadPolicy)
            .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
        Format.DASH -> DashMediaSource.Factory(factory)
            .setLoadErrorHandlingPolicy(LiveLoadPolicy)
            .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_MPD).build())
        Format.MP4 -> DefaultMediaSourceFactory(factory)
            .setLoadErrorHandlingPolicy(LiveLoadPolicy)
            .createMediaSource(item.build())
        Format.AUTO -> {
            val clean = stream.url.substringBefore('#').substringBefore('?').lowercase()
            val mime = when {
                clean.endsWith(".m3u8") || clean.endsWith(".css") -> MimeTypes.APPLICATION_M3U8
                clean.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
                else -> null
            }
            if (mime != null) item.setMimeType(mime)
            DefaultMediaSourceFactory(factory)
                .setLoadErrorHandlingPolicy(LiveLoadPolicy)
                .createMediaSource(item.build())
        }
    }
}
