package app.anashot

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import app.anashot.api.Format
import app.anashot.api.Stream
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

private val client = OkHttpClient.Builder().followSslRedirects(false).build()
private fun HttpUrl.allowed() = username.isEmpty() && password.isEmpty() &&
    (isHttps || (BuildConfig.PILOT && host == "127.0.0.1" && port == 18731))

// Add headers at the network layer, after redirects. Each playlist, segment and key
// request must independently match the original stream origin.
internal fun streamClient(stream: Stream): OkHttpClient {
    val origin = stream.url.toHttpUrl()
    require(origin.allowed())
    val headers = stream.headers.filterKeys {
        it.lowercase() !in setOf("host", "connection", "content-length", "transfer-encoding", "range")
    }
    return client.newBuilder().addNetworkInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        if (!url.allowed()) throw IOException("Disallowed stream address")
        if (url.host == origin.host && url.port == origin.port && url.scheme == origin.scheme) {
            val builder = request.newBuilder()
            try {
                for ((key, value) in headers) builder.header(key, value)
            } catch (_: IllegalArgumentException) {
                throw IOException("Invalid stream headers")
            }
            chain.proceed(builder.build())
        } else chain.proceed(request)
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
        Format.HLS -> HlsMediaSource.Factory(factory).setLoadErrorHandlingPolicy(LiveLoadPolicy)
            .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
        Format.DASH -> DashMediaSource.Factory(factory).setLoadErrorHandlingPolicy(LiveLoadPolicy)
            .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_MPD).build())
    }
}
