package app.anashot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Certificate-verified HTTPS client for FootArchives' public Blogger JSON feed and
 * hosted `s3.g.megas4.com` `*_player.html` quality descriptors.
 *
 * Enforces:
 * - Standard system TLS truststore verification (never bypasses certificate validation)
 * - 4 MiB metadata payload cap
 * - Short TTL caching for feeds/search and 30-minute caching for resolved direct MP4 links
 * - Graceful backoff on HTTP 401/403/429 responses
 */
object FootArchivesClient {
    private const val MAX_METADATA_BYTES = 4 * 1024 * 1024
    private const val FEED_TTL_MS = 5 * 60_000L
    private const val PLAYER_HTML_TTL_MS = 30 * 60_000L
    private const val DAILYMOTION_TTL_MS = 15 * 60_000L
    private const val BACKOFF_MS = 90_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    private data class CachedPage(val page: FootArchivesPage, val fetchedAtMs: Long)
    private data class CachedMedia(val options: List<ReplayMediaOption>, val fetchedAtMs: Long)

    private val pageCache: MutableMap<String, CachedPage> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedPage>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPage>?): Boolean =
                size > 48
        }
    )

    private val hostedPlayerCache: MutableMap<String, CachedMedia> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedMedia>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMedia>?): Boolean =
                size > 64
        }
    )

    @Volatile
    private var cachedCategories: List<String> = emptyList()

    private val feedBackoffUntilMs = AtomicLong(0L)
    private val hostedBackoffUntilMs = AtomicLong(0L)

    fun knownCategories(): List<String> = cachedCategories

    suspend fun listLatest(
        startIndex: Int = 1,
        limit: Int = 18,
        force: Boolean = false
    ): FootArchivesPage? {
        val url = FootArchivesParser.buildFeedUrl(startIndex = startIndex, limit = limit)
        return fetchFeedPage(url, force)
    }

    suspend fun listByLabel(
        label: String,
        startIndex: Int = 1,
        limit: Int = 18,
        force: Boolean = false
    ): FootArchivesPage? {
        val clean = label.trim()
        if (clean.isEmpty()) return listLatest(startIndex, limit, force)
        val url = FootArchivesParser.buildFeedUrl(startIndex = startIndex, limit = limit, label = clean)
        return fetchFeedPage(url, force)
    }

    suspend fun search(
        query: String,
        startIndex: Int = 1,
        limit: Int = 18,
        force: Boolean = false
    ): FootArchivesPage? {
        val effectiveQuery = FootArchivesParser.toFootArchivesSearchQuery(query)
        if (effectiveQuery.isBlank()) return listLatest(startIndex, limit, force)
        val url = FootArchivesParser.buildFeedUrl(startIndex = startIndex, limit = limit, query = effectiveQuery)
        return fetchFeedPage(url, force)
    }

    suspend fun getPost(postId: String, force: Boolean = false): ReplayPost? {
        val cleanId = postId.trim()
        if (cleanId.isEmpty()) return null
        val url = runCatching { FootArchivesParser.buildFeedUrl(postId = cleanId) }.getOrNull() ?: return null
        return fetchFeedPage(url, force)?.posts?.firstOrNull()
    }

    /**
     * Resolves hosted `https://s3.g.megas4.com/.../<match>_player.html` and Dailymotion embeds
     * on [post] in parallel into direct `.mp4` / `.m3u8` [ReplayMediaOption]s while preserving
     * every original embed entry as backup.
     */
    suspend fun resolvePlayablePost(post: ReplayPost, force: Boolean = false): ReplayPost {
        val resolvableEmbeds = post.media.filter { it.isHostedMegas4Player || it.isDailymotionEmbed }
        if (resolvableEmbeds.isEmpty()) return post

        val now = System.currentTimeMillis()
        val additions = coroutineScope {
            resolvableEmbeds.map { embed ->
                async(Dispatchers.IO) {
                    val alreadyAttached = !force && post.media.any { it.isDirect && it.playerUrl == embed.url }
                    if (alreadyAttached) return@async emptyList<ReplayMediaOption>()

                    val ttl = if (embed.isDailymotionEmbed) DAILYMOTION_TTL_MS else PLAYER_HTML_TTL_MS
                    val cached = if (!force) hostedPlayerCache[embed.url]?.takeIf {
                        now - it.fetchedAtMs < ttl
                    } else null
                    if (cached != null) return@async cached.options

                    val fetched = when {
                        embed.isDailymotionEmbed -> fetchDailymotionDirectMedia(embed)
                        now < hostedBackoffUntilMs.get() -> null
                        else -> fetchHostedPlayerDirectMedia(embed)
                    } ?: return@async emptyList<ReplayMediaOption>()

                    if (fetched.isNotEmpty()) {
                        hostedPlayerCache[embed.url] = CachedMedia(fetched, System.currentTimeMillis())
                    }
                    fetched
                }
            }.awaitAll().flatten()
        }

        if (additions.isEmpty()) return post
        val merged = (post.media + additions).distinctBy { Triple(it.url, it.part, it.quality) }
        return post.copy(media = merged)
    }

    private suspend fun fetchDailymotionDirectMedia(embed: ReplayMediaOption): List<ReplayMediaOption>? =
        withContext(Dispatchers.IO) {
            runCatching {
                DailymotionExtractor.extract(
                    embedUrl = embed.url,
                    videoIdOverride = embed.videoId,
                    client = client
                ).map { extracted ->
                    ReplayMediaOption(
                        kind = ReplayMediaKind.DIRECT_MEDIA,
                        url = extracted.url,
                        format = extracted.format,
                        part = embed.part,
                        quality = extracted.quality,
                        evidence = "dailymotion_metadata",
                        videoId = embed.videoId ?: DailymotionExtractor.extractVideoId(embed.url),
                        playerId = embed.playerId,
                        playerUrl = embed.url,
                        playbackHeaders = extracted.headers
                    )
                }
            }.getOrNull()
        }

    private suspend fun fetchFeedPage(url: String, force: Boolean): FootArchivesPage? {
        val now = System.currentTimeMillis()
        if (!force) {
            pageCache[url]?.takeIf { now - it.fetchedAtMs < FEED_TTL_MS }?.let { return it.page }
        }
        if (now < feedBackoffUntilMs.get()) {
            return pageCache[url]?.page
        }
        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.code in listOf(401, 403, 429)) {
                        feedBackoffUntilMs.set(System.currentTimeMillis() + BACKOFF_MS)
                        return@use null
                    }
                    if (!response.isSuccessful) return@use null
                    val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                    if ("json" !in contentType) return@use null
                    val text = readBoundedBody(response) ?: return@use null
                    FootArchivesParser.parseResponse(text)
                }
            }.getOrNull()
        }
        if (fetched != null) {
            pageCache[url] = CachedPage(fetched, System.currentTimeMillis())
            if (fetched.labels.isNotEmpty()) {
                cachedCategories = fetched.labels
            }
            return fetched
        }
        return pageCache[url]?.page
    }

    private suspend fun fetchHostedPlayerDirectMedia(embed: ReplayMediaOption): List<ReplayMediaOption>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(embed.url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Referer", "$FOOTARCHIVES_BASE_URL/")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.code in listOf(401, 403, 429)) {
                        hostedBackoffUntilMs.set(System.currentTimeMillis() + BACKOFF_MS)
                        return@use null
                    }
                    if (!response.isSuccessful) return@use null
                    val finalUrl = response.request.url
                    if (!finalUrl.isHttps) return@use null
                    val html = readBoundedBody(response) ?: return@use null
                    FootArchivesParser.extractMedia(html, finalUrl.toString())
                        .filter { it.isDirect }
                        .map { direct ->
                            direct.copy(
                                part = direct.part ?: embed.part,
                                playerUrl = embed.url
                            )
                        }
                }
            }.getOrNull()
        }

    private fun readBoundedBody(response: okhttp3.Response): String? {
        val body = response.body ?: return null
        val declaredLen = body.contentLength()
        if (declaredLen > MAX_METADATA_BYTES) return null
        val source = body.source()
        source.request((MAX_METADATA_BYTES + 1).toLong())
        if (source.buffer.size > MAX_METADATA_BYTES) return null
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return source.readString(charset)
    }
}
