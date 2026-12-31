package app.anashot.desktop

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Ephemeral loopback (`127.0.0.1`) HTTP relay bridging `libmpv` through JVM OkHttpClient.
 * Guarantees JDK 17 TLS truststore compatibility, verbatim UTF-8 custom headers (e.g. YacineTV),
 * HLS playlist rewriting, and obfuscated TS segment MIME normalization on Windows.
 */
internal class LocalStreamRelay(baseClient: OkHttpClient = defaultRelayClient()) : Closeable {

    companion object {
        private const val MAX_PLAYLIST_BYTES = 4 * 1024 * 1024

        fun defaultRelayClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 12
            }
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
                .cookieJar(CookieJar.NO_COOKIES)
                .callTimeout(0, TimeUnit.SECONDS)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private class SessionCookies {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()
        fun save(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val list = store.computeIfAbsent(url.host) { mutableListOf() }
            synchronized(list) {
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    list.add(c)
                }
            }
        }
        fun load(url: HttpUrl): List<Cookie> {
            val list = store[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            synchronized(list) {
                return list.filter { it.expiresAt >= now }
            }
        }
    }

    private class Session(
        val targetUrl: String,
        val headers: Map<String, String>,
        val cookies: SessionCookies = SessionCookies()
    ) {
        private val calls = mutableSetOf<Call>()
        var closed = false
            private set

        @Synchronized
        fun track(call: Call): Boolean {
            if (closed) return false
            calls.add(call)
            return true
        }

        @Synchronized
        fun untrack(call: Call) {
            calls.remove(call)
        }

        @Synchronized
        fun close() {
            closed = true
            calls.forEach(Call::cancel)
            calls.clear()
        }
    }

    private val client: OkHttpClient = baseClient.newBuilder()
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            val session = req.tag(Session::class.java) ?: return@addNetworkInterceptor chain.proceed(req)
            val learned = session.cookies.load(req.url)
            val sameHost = req.url.host == session.targetUrl.toHttpUrlOrNull()?.host
            val supplied = req.header("Cookie").orEmpty().split(';').map(String::trim)
                .filter { it.isNotBlank() && sameHost }
            val merged = (learned.map { "${it.name}=${it.value}" } + supplied)
                .distinctBy { it.substringBefore('=') }
                .joinToString("; ")
            val updated = req.newBuilder().removeHeader("Cookie").apply {
                if (merged.isNotEmpty()) header("Cookie", merged)
            }.build()
            chain.proceed(updated).also { resp ->
                session.cookies.save(req.url, Cookie.parseAll(req.url, resp.headers))
            }
        }
        .build()

    private val sessions = ConcurrentHashMap<String, Session>()
    private val serverSocket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "anashot-stream-relay").apply { isDaemon = true }
    }

    @Volatile private var running = true
    @Volatile var lastErrorDetail: String? = null
        private set

    val port: Int get() = serverSocket.localPort

    init {
        executor.execute { acceptLoop() }
    }

    fun register(targetUrl: String, headers: Map<String, String>, forceHls: Boolean = false): String {
        val token = UUID.randomUUID().toString().replace("-", "")
        val effectiveTarget = if (forceHls && !targetUrl.endsWith("#.m3u8", ignoreCase = true)) {
            "$targetUrl#.m3u8"
        } else {
            targetUrl
        }
        sessions[token] = Session(effectiveTarget, headers)
        val ext = if (forceHls) ".m3u8" else guessExtension(effectiveTarget, asMediaSegment = false)
        return "http://127.0.0.1:$port/stream/$token$ext"
    }

    fun clearSessions() {
        sessions.values.forEach(Session::close)
        sessions.clear()
        lastErrorDetail = null
    }

    private fun reportFailure(session: Session, detail: String) = synchronized(session) {
        if (!session.closed) lastErrorDetail = detail
    }

    private fun acceptLoop() {
        while (running && !serverSocket.isClosed) {
            try {
                val clientSocket = serverSocket.accept()
                executor.execute { handleClient(clientSocket) }
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            runCatching {
                s.tcpNoDelay = true
                s.sendBufferSize = 256 * 1024
            }
            val input = BufferedInputStream(s.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(s.getOutputStream(), 128 * 1024)

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1]

            var rangeHeader: String? = null
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    if (name.equals("Range", ignoreCase = true)) rangeHeader = value
                }
            }

            val (session, rawUpstreamUrl) = resolveTarget(rawPath) ?: run {
                writeSimpleResponse(output, 404, "Not Found")
                return
            }
            val upstreamUrl = rawUpstreamUrl.substringBefore('#')
            val hasM3u8Hint = rawUpstreamUrl.endsWith("#.m3u8", ignoreCase = true)
            val requestedPathOnly = rawPath.substringBefore('?').lowercase()
            val requestedAsTs = requestedPathOnly.endsWith(".ts")

            val reqBuilder = Request.Builder().url(upstreamUrl).tag(Session::class.java, session)
            if (method == "HEAD") reqBuilder.head() else reqBuilder.get()
            val headersBuilder = Headers.Builder()
            session.headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    val clean = v.replace("\r", "").replace("\n", "")
                    val effective = if (requestedAsTs && k.equals("Accept", ignoreCase = true) && clean.contains("mpegurl", ignoreCase = true)) {
                        "*/*"
                    } else clean
                    headersBuilder.removeAll(k)
                    headersBuilder.addUnsafeNonAscii(k, effective)
                }
            }
            val playlistReq = hasM3u8Hint || requestedPathOnly.endsWith(".m3u8")
            if (!rangeHeader.isNullOrBlank() && !(playlistReq && rangeHeader == "bytes=0-")) {
                headersBuilder.removeAll("Range")
                headersBuilder.add("Range", rangeHeader)
            }
            reqBuilder.headers(headersBuilder.build())

            val call = client.newCall(reqBuilder.build())
            if (!session.track(call)) return
            try {
                call.execute().use { resp ->
                    // Object storage hosts like s3.g.megas4.com reject HEAD with HTTP 400/403/405
                    // while supporting GET with Range: bytes=0-0 (HTTP 206). Synthesize HEAD via 1-byte Range GET.
                    if (method == "HEAD" && resp.code in listOf(400, 403, 405)) {
                        val probeHeaders = headersBuilder.build().newBuilder()
                            .removeAll("Range")
                            .add("Range", "bytes=0-0")
                            .build()
                        val probeReq = Request.Builder()
                            .url(upstreamUrl)
                            .get()
                            .headers(probeHeaders)
                            .tag(Session::class.java, session)
                            .build()
                        val probeCall = client.newCall(probeReq)
                        if (session.track(probeCall)) {
                            try {
                                probeCall.execute().use { probeResp ->
                                    if (probeResp.isSuccessful || probeResp.code == 206) {
                                        val ct = probeResp.header("Content-Type") ?: "application/octet-stream"
                                        val totalLen = probeResp.header("Content-Range")
                                            ?.substringAfter('/', "")
                                            ?.trim()
                                            ?.takeIf { it.isNotEmpty() && it != "*" }
                                            ?: probeResp.header("Content-Length")
                                        val acceptRanges = probeResp.header("Accept-Ranges")
                                            ?: if (probeResp.code == 206) "bytes" else null
                                        val hdr = buildString {
                                            append("HTTP/1.1 200 OK\r\n")
                                            append("Content-Type: $ct\r\n")
                                            totalLen?.let { append("Content-Length: $it\r\n") }
                                            acceptRanges?.let { append("Accept-Ranges: $it\r\n") }
                                            append("Cache-Control: no-cache\r\nConnection: close\r\n\r\n")
                                        }
                                        output.write(hdr.toByteArray(Charsets.US_ASCII))
                                        output.flush()
                                        return
                                    }
                                }
                            } finally {
                                session.untrack(probeCall)
                            }
                        }
                    }

                    if (!resp.isSuccessful && resp.code != 206) {
                        reportFailure(session, "HTTP ${resp.code} from ${resp.request.url.host}")
                    }
                    val finalUrl = resp.request.url.toString()
                    val rawContentType = resp.header("Content-Type") ?: "application/octet-stream"
                    val contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    val cleanFinal = finalUrl.substringBefore('?').lowercase()
                    val cleanUpstream = upstreamUrl.substringBefore('?').lowercase()

                    val obviousPlaylist = hasM3u8Hint ||
                        cleanUpstream.endsWith(".m3u8") ||
                        cleanFinal.endsWith(".m3u8") ||
                        rawContentType.contains("mpegurl", ignoreCase = true)
                    // Many CDNs disguise HLS playlists as .css, .json, extensionless paths, or image/png.
                    // Always peek small non-.ts responses for the #EXTM3U magic header.
                    val maybeDisguised = !requestedAsTs &&
                        (contentLength == -1L || contentLength in 1..2_097_152L)

                    if (resp.isSuccessful && method != "HEAD" && (obviousPlaylist || maybeDisguised)) {
                        val bodyStream = resp.body?.byteStream()
                        if (bodyStream != null) {
                            val buffered = BufferedInputStream(bodyStream, 16 * 1024)
                            buffered.mark(64)
                            val probe = buffered.readNBytes(32)
                            buffered.reset()
                            val probeText = probe.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                            if (probeText.startsWith("#EXTM3U")) {
                                val playlistBytes = buffered.readNBytes(MAX_PLAYLIST_BYTES + 1)
                                if (playlistBytes.size > MAX_PLAYLIST_BYTES) {
                                    reportFailure(session, "HLS playlist too large")
                                    writeSimpleResponse(output, 502, "Playlist Too Large")
                                    return
                                }
                                val rawPlaylist = playlistBytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                                val rewritten = rewriteM3u8(rawPlaylist, finalUrl, extractToken(rawPath))
                                writeManifest(output, "application/vnd.apple.mpegurl", rewritten.toByteArray(Charsets.UTF_8))
                                return
                            }
                            if (obviousPlaylist) {
                                reportFailure(session, "Invalid HLS playlist from ${resp.request.url.host}")
                                writeSimpleResponse(output, 502, "Invalid HLS Playlist")
                                return
                            }
                            writeStreamHeaders(output, resp.code, resp.message, normalizeSegmentMime(rawContentType, requestedAsTs), resp)
                            streamBody(buffered, output)
                            return
                        }
                    }

                    writeStreamHeaders(output, resp.code, resp.message, normalizeSegmentMime(rawContentType, requestedAsTs), resp)
                    if (method != "HEAD") {
                        resp.body?.byteStream()?.use { streamBody(it, output) }
                    } else {
                        output.flush()
                    }
                }
            } catch (e: Exception) {
                if (call.isCanceled()) return
                reportFailure(session, "Stream request failed (${e.javaClass.simpleName})")
                runCatching { writeSimpleResponse(output, 502, "Bad Gateway") }
            } finally {
                session.untrack(call)
            }
        }
    }

    private fun normalizeSegmentMime(raw: String, requestedAsTs: Boolean): String {
        if (!requestedAsTs) return raw
        val lower = raw.lowercase()
        return if (lower.contains("javascript") || lower.contains("json") ||
            lower.contains("text/css") || lower.contains("text/html") ||
            lower.contains("pdf") || lower.startsWith("image/") || lower.startsWith("text/plain")
        ) "video/mp2t" else raw
    }

    private fun writeStreamHeaders(output: BufferedOutputStream, code: Int, message: String, contentType: String, resp: Response) {
        val statusMsg = message.ifBlank { if (code == 206) "Partial Content" else "OK" }
        val hdr = buildString {
            append("HTTP/1.1 $code $statusMsg\r\n")
            append("Content-Type: $contentType\r\n")
            resp.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
            resp.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
            resp.header("Accept-Ranges")?.let { append("Accept-Ranges: $it\r\n") }
            append("Cache-Control: no-cache\r\nConnection: close\r\n\r\n")
        }
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeManifest(output: BufferedOutputStream, contentType: String, bytes: ByteArray) {
        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nCache-Control: no-cache, no-store\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun streamBody(input: InputStream, output: BufferedOutputStream) {
        val buf = ByteArray(128 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
        }
        output.flush()
    }

    private fun extractToken(rawPath: String): String {
        val clean = rawPath.substringBefore('?').trimStart('/')
        return clean.split('/').getOrNull(1).orEmpty().substringBefore('.')
    }

    private fun resolveTarget(rawPath: String): Pair<Session, String>? {
        val pathOnly = rawPath.substringBefore('?')
        val query = rawPath.substringAfter('?', "")
        val parts = pathOnly.trimStart('/').split('/')
        if (parts.size < 2) return null
        val route = parts[0]
        val token = parts[1].substringBefore('.')
        val session = sessions[token] ?: return null
        return when (route) {
            "stream" -> session to session.targetUrl
            "proxy" -> {
                val encoded = query.split('&').firstOrNull { it.startsWith("u=") }?.substringAfter("u=") ?: return null
                val decoded = String(Base64.getUrlDecoder().decode(URLDecoder.decode(encoded, "UTF-8")), Charsets.UTF_8)
                session to decoded
            }
            else -> null
        }
    }

    private fun rewriteM3u8(playlist: String, playlistUrl: String, token: String): String {
        val base = playlistUrl.toHttpUrlOrNull()
        val isMedia = playlist.contains("#EXTINF", ignoreCase = true)
        var prevStreamInf = false
        return playlist.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("#") -> {
                    prevStreamInf = trimmed.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)
                    rewriteTagUri(line, base, token)
                }
                else -> {
                    val resolved = base?.resolve(trimmed)?.toString() ?: return@joinToString line
                    val isVariant = prevStreamInf || (!isMedia && resolved.substringBefore('?').lowercase().let {
                        it.endsWith(".m3u8") || it.endsWith(".m3u") || it.endsWith(".css") || it.endsWith(".json")
                    })
                    prevStreamInf = false
                    buildProxyUrl(token, resolved, asMediaSegment = isMedia && !isVariant, forceM3u8 = isVariant)
                }
            }
        }
    }

    private fun rewriteTagUri(line: String, base: HttpUrl?, token: String): String {
        val regex = Regex("""URI="([^"]+)"""")
        val isPlaylistTag = line.startsWith("#EXT-X-MEDIA", ignoreCase = true) ||
            line.startsWith("#EXT-X-I-FRAME-STREAM-INF", ignoreCase = true)
        return regex.replace(line) { m ->
            val resolved = base?.resolve(m.groupValues[1])?.toString() ?: return@replace m.value
            """URI="${buildProxyUrl(token, resolved, asMediaSegment = false, forceM3u8 = isPlaylistTag)}""""
        }
    }

    private fun buildProxyUrl(token: String, target: String, asMediaSegment: Boolean, forceM3u8: Boolean): String {
        val effective = if (forceM3u8 && !target.endsWith("#.m3u8", ignoreCase = true)) "$target#.m3u8" else target
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(effective.toByteArray(Charsets.UTF_8))
        val ext = if (forceM3u8) ".m3u8" else guessExtension(effective, asMediaSegment)
        return "http://127.0.0.1:$port/proxy/$token$ext?u=${URLEncoder.encode(b64, "UTF-8")}"
    }

    private fun guessExtension(url: String, asMediaSegment: Boolean): String {
        if (url.endsWith("#.m3u8", ignoreCase = true)) return ".m3u8"
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> ".m3u8"
            path.endsWith(".mp4") -> ".mp4"
            path.endsWith(".m4s") -> ".m4s"
            path.endsWith(".ts") -> ".ts"
            path.endsWith(".aac") -> ".aac"
            path.endsWith(".key") -> ".key"
            asMediaSegment -> ".ts"
            path.endsWith(".css") -> ".m3u8"
            else -> ""
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    private fun writeSimpleResponse(output: BufferedOutputStream, code: Int, message: String) {
        val body = "$code $message".toByteArray(Charsets.UTF_8)
        val hdr = "HTTP/1.1 $code $message\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    override fun close() {
        running = false
        clearSessions()
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}
