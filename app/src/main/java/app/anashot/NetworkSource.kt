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
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

private val trustAllManagers = arrayOf<TrustManager>(
    object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
)

private val streamSslSocketFactory by lazy {
    SSLContext.getInstance("TLS").apply {
        init(null, trustAllManagers, SecureRandom())
    }.socketFactory
}

private val baseClient = OkHttpClient.Builder()
    .sslSocketFactory(streamSslSocketFactory, trustAllManagers[0] as X509TrustManager)
    .hostnameVerifier { _, _ -> true }
    .followRedirects(true)
    .followSslRedirects(true)
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .build()

private fun HttpUrl.allowed(): Boolean {
    if (username.isNotEmpty() || password.isNotEmpty()) return false
    if (isHttps) return true
    if (BuildConfig.LAB) return host == "127.0.0.1" && port == 18731
    return scheme.equals("http", ignoreCase = true)
}

/**
 * Add headers at the network layer, preserving redirects/CDN cookies and forwarding Referer,
 * Origin, User-Agent, and custom non-ASCII UTF-8 headers (used by YacineTV and OS TV CDNs)
 * across CDN edge redirects and HLS sub-playlists.
 */
internal fun streamClient(stream: Stream): OkHttpClient {
    val origin = stream.url.toHttpUrl()
    require(origin.allowed()) { "Disallowed stream origin" }
    val blocked = setOf("host", "connection", "content-length", "transfer-encoding", "range")
    val headers = stream.headers.filterKeys { it.lowercase() !in blocked }
    val hostOnly = setOf("authorization", "cookie")
    val sessionCookies = object : CookieJar {
        private val store = ConcurrentHashMap<String, List<Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            store[url.host] = cookies
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store[url.host].orEmpty()
    }

    return baseClient.newBuilder()
        .cookieJar(sessionCookies)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (!url.allowed()) throw IOException("Disallowed stream address")
            val sameHost = url.host.equals(origin.host, ignoreCase = true)
            val builder = request.newBuilder()
            val headerBuilder = request.headers.newBuilder()
            try {
                for ((key, value) in headers) {
                    val lower = key.lowercase()
                    if (lower in hostOnly && !sameHost) continue
                    val clean = value.replace("\r", "").replace("\n", "")
                    headerBuilder.removeAll(key)
                    headerBuilder.addUnsafeNonAscii(key, clean)
                }
            } catch (_: IllegalArgumentException) {
                throw IOException("Invalid stream headers")
            }
            builder.headers(headerBuilder.build())
            chain.proceed(builder.build())
        }
        .build()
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
                stream.url.contains(".m3u8", ignoreCase = true) || clean.endsWith(".css") -> MimeTypes.APPLICATION_M3U8
                stream.url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
                else -> null
            }
            if (mime != null) item.setMimeType(mime)
            DefaultMediaSourceFactory(factory)
                .setLoadErrorHandlingPolicy(LiveLoadPolicy)
                .createMediaSource(item.build())
        }
    }
}
